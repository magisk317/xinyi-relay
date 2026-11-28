package io.github.magisk317.relay.xp.hook.battery

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Process
import android.os.UserHandle
import io.github.magisk317.relay.contract.constant.RelayPrefConst
import io.github.magisk317.relay.hookentry.BuildConfig
import io.github.magisk317.relay.xp.HookTargetDiagnostics
import io.github.magisk317.relay.xp.notification.RelayForwardDispatchConfig
import io.github.magisk317.forward.capture.ForwardDispatchEndpoint
import io.github.magisk317.xposed.BaseHook
import io.github.magisk317.xposed.HookEnv
import io.github.magisk317.xposed.LoadParam
import io.github.magisk317.xposed.MethodHook
import io.github.magisk317.xposed.MethodHookParam
import io.github.magisk317.xposed.logging.MagiskOtel
import io.github.magisk317.xposed.logging.XLog
import java.io.File
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.atomic.AtomicReference

data class BatteryServiceClassInventory(
    val className: String,
    val classLoader: String,
    val methodDescriptors: List<String>,
    val fieldDescriptors: List<String>,
    val methodErrorClass: String?,
    val fieldErrorClass: String?,
    val codeSource: String,
    val candidateMethodNames: List<String>,
    val candidateFieldTokens: List<String>,
) {
    val state: String
        get() = when {
            methodErrorClass != null || fieldErrorClass != null -> "reflection_error"
            methodDescriptors.isNotEmpty() || fieldDescriptors.isNotEmpty() -> "found"
            else -> "no_candidate_members"
        }
}

internal object GreezeBatteryBypassPolicy {
    private val allowedActions = setOf(Intent.ACTION_POWER_CONNECTED, Intent.ACTION_POWER_DISCONNECTED)

    fun shouldBypass(action: String?, packageName: String): Boolean =
        packageName == "io.github.magisk317.xinyi.relay" && action in allowedActions

    fun shouldThaw(action: String?, packageName: String): Boolean = shouldBypass(action, packageName)
}

class RelayBatteryServiceProbeHook : BaseHook() {
    private val eventExecutor = AtomicReference<ExecutorService?>(null)

    // system_server receives systemServerStarting but does not always emit a later
    // packageReady callback for the android package. Install directly at that boundary.
    override fun deferUntilPackageReady(): Boolean = false

    override fun onLoadPackage(param: LoadParam) {
        if (param.packageName !in SYSTEM_PACKAGES) return
        if (param.processName !in SYSTEM_PROCESSES) return
        val probeKey = "${param.packageName}|${param.processName}|${classLoaderId(param.classLoader)}"
        if (!probeKeys.add(probeKey)) return
        val uid = Process.myUid()
        val selinuxDomain = selinuxDomain()
        if (!isSystemServerProbeTarget(param.packageName, param.processName, uid, selinuxDomain)) {
            emitTargetGuardSkip(param.packageName, param.processName, uid, selinuxDomain)
            return
        }

        installGreezeBatteryBypass(param.classLoader)
        BATTERY_CLASSES.forEach { className ->
            val result = runCatching {
                val clazz = Class.forName(className, false, param.classLoader)
                describeBatteryServiceClass(clazz)
            }
            val inventory = result.getOrNull()
            if (inventory == null) {
                emitProbe(
                    className = className,
                    state = if (result.exceptionOrNull()?.javaClass?.simpleName == "ClassNotFoundException") {
                        "class_missing"
                    } else {
                        "reflection_error"
                    },
                    classLoader = classLoaderId(param.classLoader),
                    processName = param.processName,
                    methods = emptyList(),
                    fields = emptyList(),
                    candidateMethods = BATTERY_METHODS.sorted(),
                    candidateFields = BATTERY_FIELD_TOKENS,
                    codeSource = "unknown",
                    errorClass = result.exceptionOrNull()?.javaClass?.simpleName ?: "ClassNotFound",
                )
                return@forEach
            }
            emitProbe(
                className = className,
                state = inventory.state,
                classLoader = inventory.classLoader,
                processName = param.processName,
                methods = inventory.methodDescriptors,
                fields = inventory.fieldDescriptors,
                candidateMethods = inventory.candidateMethodNames,
                candidateFields = inventory.candidateFieldTokens,
                codeSource = inventory.codeSource,
                errorClass = inventory.methodErrorClass ?: inventory.fieldErrorClass,
            )
            if (className == BATTERY_SERVICE_CLASS) {
                installEventHook(
                    clazz = runCatching { Class.forName(className, false, param.classLoader) }.getOrNull(),
                    systemContext = HookTargetDiagnostics.resolveProcessContext(),
                )
            }
        }
    }

    private fun installGreezeBatteryBypass(classLoader: ClassLoader) {
        val clazz = runCatching {
            Class.forName(GREEZE_QUEUE_IMPL_CLASS, false, classLoader)
        }.getOrNull() ?: run {
            emitInstall("greeze_class_missing", GREEZE_QUEUE_IMPL_CLASS)
            return
        }
        val methods = clazz.declaredMethods.filter { method ->
            method.name == GREEZE_RESTRICTION_METHOD &&
                method.parameterTypes.size == 4 &&
                method.returnType == Boolean::class.javaPrimitiveType
        }
        if (methods.size != 1) {
            emitInstall(
                "greeze_method_missing_or_ambiguous",
                methods.joinToString(",") { methodDescriptor(it) }.ifBlank { GREEZE_RESTRICTION_METHOD },
            )
            return
        }
        val target = methods.single().apply { isAccessible = true }
        val hookResult = runCatching {
            HookEnv.api.hookMethod(
                target,
                object : MethodHook() {
                    override val stableId: String = "battery.greeze_receiver_restriction_bypass"

                    override fun beforeHookedMethod(param: MethodHookParam) {
                        val record = param.args.getOrNull(1)
                        val app = param.args.getOrNull(2)
                        val action = readObjectField(record, "intent") as? Intent ?: return
                        val packageName = readObjectField(readObjectField(app, "info"), "packageName") as? String
                            ?: readObjectField(app, "processName") as? String
                            ?: return
                        if (!GreezeBatteryBypassPolicy.shouldBypass(action.action, packageName)) return
                        param.result = false
                        XLog.w(
                            message = "Greeze battery restriction bypassed: pkg=%s action=%s",
                            packageName,
                            action.action.orEmpty(),
                        )
                    }
                },
            )
        }
        if (hookResult.getOrNull() == null) {
            emitInstall(
                "greeze_hook_error",
                hookResult.exceptionOrNull()?.javaClass?.simpleName ?: "null_handle",
            )
        } else {
            XLog.i("Greeze battery restriction hook installed: %s", methodDescriptor(target))
            emitInstall("greeze_installed", methodDescriptor(target))
        }
    }

    override fun onHotReloading() {
        eventExecutor.getAndSet(null)?.shutdownNow()
        probeKeys.clear()
    }

    private fun installEventHook(clazz: Class<*>?, systemContext: Context?) {
        if (clazz == null) {
            emitInstall("class_missing", "BatteryService")
            return
        }
        if (systemContext == null) {
            emitInstall("system_context_missing", "BatteryService")
            return
        }
        val targets = BatteryServiceEventPolicy.selectEventMethods(clazz.declaredMethods)
        if (targets.isEmpty()) {
            emitInstall(
                "method_missing",
                BATTERY_EVENT_METHOD_NAMES.joinToString(","),
            )
            return
        }
        var installed = 0
        targets.forEach { target ->
            target.isAccessible = true
            val hookResult = runCatching {
                HookEnv.api.hookMethod(target, BatteryEventMethodHook(systemContext))
            }
            val handle = hookResult.getOrNull()
            if (handle == null) {
                val error = hookResult.exceptionOrNull()
                XLog.e(
                    message = "BatteryService event hook install failed: %s",
                    error?.javaClass?.simpleName ?: "null_handle",
                )
                emitInstall("hook_error", error?.javaClass?.simpleName ?: "null_handle")
            } else {
                installed += 1
                XLog.i("BatteryService event hook installed: %s", methodDescriptor(target))
                emitInstall("installed", methodDescriptor(target))
            }
        }
        if (installed > 0) ensureEventExecutor()
    }

    private inner class BatteryEventMethodHook(
        private val systemContext: Context,
    ) : MethodHook() {
        private val previousPlugType = ThreadLocal<Int?>()

        override fun beforeHookedMethod(param: MethodHookParam) {
            // mLastBroadcastPlugType is updated near the end of this method. Capture the
            // pre-call mPlugType so the after-hook still sees the actual 0/non-zero edge.
            previousPlugType.set(readIntField(param.thisObject, "mPlugType"))
        }

        override fun afterHookedMethod(param: MethodHookParam) {
            val previous = previousPlugType.get()
            previousPlugType.remove()
            val current = readIntField(param.thisObject, "mPlugType") ?: return
            if (!BatteryServiceEventPolicy.isPlugEdge(previous, current)) {
                if (previous != current) {
                    XLog.w(
                        message = "BatteryService edge ignored: previous=%s current=%s",
                        previous,
                        current,
                    )
                }
                return
            }
            XLog.i(
                message = "BatteryService edge observed: previous=%s current=%s",
                previous,
                current,
            )

            val action = if (current != 0) Intent.ACTION_POWER_CONNECTED else Intent.ACTION_POWER_DISCONNECTED
            val eventId = "battery_${System.currentTimeMillis()}_${current}"
            val executor = eventExecutor.get() ?: run {
                XLog.e("BatteryService edge ignored: executor_missing")
                return
            }
            try {
                executor.execute {
                    dispatchBatteryEvent(systemContext, action, eventId, current)
                }
            } catch (_: RejectedExecutionException) {
                emitInstall("executor_closed", action)
            }
        }

        private fun readIntField(target: Any?, vararg fieldNames: String): Int? = runCatching {
            var type = target?.javaClass
            while (type != null) {
                for (fieldName in fieldNames) {
                    val field = runCatching { type.getDeclaredField(fieldName) }.getOrNull()
                    if (field != null) {
                        field.isAccessible = true
                        return@runCatching field.getInt(target)
                    }
                }
                type = type.superclass
            }
            null
        }.getOrNull()
    }

    private fun dispatchBatteryEvent(
        systemContext: Context,
        action: String,
        eventId: String,
        plugged: Int,
    ) {
        val endpoint = RelayForwardDispatchConfig.endpointResolver.resolve(systemContext)
        if (endpoint == null) {
            emitInstall("dispatch_endpoint_missing", action)
            return
        }
        if (GreezeBatteryBypassPolicy.shouldThaw(action, endpoint.packageName)) {
            attemptGreezeBatteryThaw(systemContext, endpoint.packageName, action)
        }
        val intent = Intent(action).apply {
            component = ComponentName(endpoint.packageName, BATTERY_RECEIVER_CLASS)
            addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES)
            addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
            putExtra(EXTRA_HOOK_EVENT, true)
            putExtra(EXTRA_EVENT_ID, eventId)
            putExtra(EXTRA_PLUGGED, plugged)
        }
        runCatching {
            RelayForwardDispatchConfig.dispatcher.dispatch(
                systemContext = systemContext,
                intent,
                sourcePackage = BuildConfig.APPLICATION_ID,
                eventId = eventId,
                endpoint = endpoint,
                forceRecoveryOverride = true,
            )
            XLog.i(
                message = "BatteryService event forwarded: action=%s event=%s plugged=%d recovery=on_demand",
                action,
                eventId,
                plugged,
            )
            MagiskOtel.event(
                name = "battery_hook",
                attributes = mapOf(
                    "result" to "ok",
                    "duration_ms" to "0",
                    "process" to "system_server",
                    "stage" to "event_forward",
                    "reason" to action,
                    "event_id" to eventId,
                    "plugged" to plugged.toString(),
                ),
                statusOk = true,
            )
        }.onFailure { error ->
            XLog.w(message = "BatteryService event forward failed: %s", error.javaClass.simpleName)
            emitInstall("dispatch_error", error.javaClass.simpleName)
        }
    }

    private fun attemptGreezeBatteryThaw(systemContext: Context, packageName: String, action: String) {
        val result = runCatching {
            val uid = systemContext.packageManager.getPackageUid(packageName, 0)
            val clazz = Class.forName(GREEZE_INTERNAL_CLASS, false, systemContext.classLoader)
            val internal = clazz.getMethod(GREEZE_GET_INSTANCE_METHOD).invoke(null)
                ?: return@runCatching "instance_missing"
            val frozen = clazz.getMethod(GREEZE_IS_UID_FROZEN_METHOD, Int::class.javaPrimitiveType)
                .invoke(internal, uid) as? Boolean ?: false
            if (!frozen) return@runCatching "not_frozen"
            val thawed = clazz.getMethod(
                GREEZE_THAW_UID_METHOD,
                Int::class.javaPrimitiveType,
                Int::class.javaPrimitiveType,
                String::class.java,
            ).invoke(internal, uid, Process.SYSTEM_UID, GREEZE_THAW_REASON)
            if (thawed is Boolean && !thawed) "thaw_rejected" else "thawed"
        }
        val detail = result.getOrElse { error -> "error:${error.javaClass.simpleName}" }
        XLog.i(
            message = "Greeze battery thaw: pkg=%s action=%s result=%s",
            packageName,
            action,
            detail,
        )
        emitInstall("greeze_thaw_$detail", packageName)
    }

    private fun emitInstall(reason: String, detail: String) {
        XLog.w(
            message = "BatteryService event hook: result=%s detail=%s",
            reason,
            detail,
        )
        MagiskOtel.event(
            name = "battery_hook",
            attributes = mapOf(
                "result" to if (reason == "installed") "ok" else "skip",
                "duration_ms" to "0",
                "process" to "system_server",
                "stage" to "event_hook_install",
                "reason" to reason,
                "detail" to detail.take(MAX_DETAIL_LENGTH),
            ),
            statusOk = reason != "hook_error" && reason != "dispatch_error",
        )
    }

    private fun readObjectField(target: Any?, fieldName: String): Any? = runCatching {
        var type = target?.javaClass
        while (type != null) {
            val field = runCatching { type.getDeclaredField(fieldName) }.getOrNull()
            if (field != null) {
                field.isAccessible = true
                return@runCatching field.get(target)
            }
            type = type.superclass
        }
        null
    }.getOrNull()

    private fun emitProbe(
        className: String,
        state: String,
        classLoader: String,
        processName: String,
        methods: List<String>,
        fields: List<String>,
        candidateMethods: List<String>,
        candidateFields: List<String>,
        codeSource: String,
        errorClass: String?,
    ) {
        val methodSummary = methods.joinToString(";").take(MAX_DETAIL_LENGTH)
        val fieldSummary = fields.joinToString(";").take(MAX_DETAIL_LENGTH)
        val candidateMethodSummary = candidateMethods.joinToString(",")
        val candidateFieldSummary = candidateFields.joinToString(",")
        XLog.w(
            message = "BatteryService probe: owner=%s state=%s process=%s loader=%s source=%s " +
                "candidates=%s methods=%s fieldCandidates=%s fields=%s error=%s",
            className,
            state,
            processName,
            classLoader,
            codeSource,
            candidateMethodSummary,
            methodSummary.ifBlank { "<none>" },
            candidateFieldSummary,
            fieldSummary.ifBlank { "<none>" },
            errorClass ?: "<none>",
        )
        MagiskOtel.event(
            name = "battery_hook",
            attributes = mapOf(
                "result" to if (state == "found") "ok" else "skip",
                "duration_ms" to "0",
                "process" to "system_server",
                "stage" to "descriptor_probe",
                "reason" to state,
                "source" to className,
                "code_source" to codeSource,
                "classloader" to classLoader,
                "method_descriptors" to methodSummary,
                "field_descriptors" to fieldSummary,
                "candidate_methods" to candidateMethodSummary,
                "candidate_field_tokens" to candidateFieldSummary,
                "error_class" to errorClass.orEmpty(),
                "api" to android.os.Build.VERSION.SDK_INT.toString(),
                "build_fingerprint" to android.os.Build.FINGERPRINT.take(MAX_FINGERPRINT_LENGTH),
                "rom_build" to android.os.Build.DISPLAY.take(MAX_FINGERPRINT_LENGTH),
                "boot_id" to bootId(),
            ),
            statusOk = state != "reflection_error",
        )
    }

    private fun classLoaderId(classLoader: ClassLoader): String =
        "${classLoader.javaClass.name}@${Integer.toHexString(System.identityHashCode(classLoader))}"

    private fun bootId(): String = runCatching {
        File("/proc/sys/kernel/random/boot_id").readText().trim().take(MAX_BOOT_ID_LENGTH)
    }.getOrDefault("")

    private fun selinuxDomain(): String = runCatching {
        normalizeSelinuxDomain(File("/proc/self/attr/current").readText()).take(MAX_SELINUX_DOMAIN_LENGTH)
    }.getOrDefault("")

    private fun emitTargetGuardSkip(packageName: String, processName: String, uid: Int, domain: String) {
        val key = "guard|$packageName|$processName|$uid|$domain"
        if (!probeKeys.add(key)) return
        XLog.w(
            message = "BatteryService probe skipped: pkg=%s process=%s uid=%d domain=%s",
            packageName,
            processName,
            uid,
            domain.ifBlank { "unknown" },
        )
        MagiskOtel.event(
            name = "battery_hook",
            attributes = mapOf(
                "result" to "skip",
                "duration_ms" to "0",
                "process" to "system_server",
                "process_name" to processName,
                "stage" to "target_guard",
                "reason" to "system_server_identity_mismatch",
                "source" to packageName,
                "uid" to uid.toString(),
                "selinux_domain" to domain.ifBlank { "unknown" },
                "api" to android.os.Build.VERSION.SDK_INT.toString(),
                "build_fingerprint" to android.os.Build.FINGERPRINT.take(MAX_FINGERPRINT_LENGTH),
            ),
            statusOk = true,
        )
    }

    companion object {
        const val MAX_DETAIL_LENGTH = 1_200
        const val MAX_FINGERPRINT_LENGTH = 180
        const val GREEZE_QUEUE_IMPL_CLASS = "com.android.server.am.BroadcastQueueModernStubImpl"
        const val GREEZE_RESTRICTION_METHOD = "checkReceiverIfRestricted"
        const val GREEZE_INTERNAL_CLASS = "com.miui.server.greeze.GreezeManagerInternal"
        const val GREEZE_GET_INSTANCE_METHOD = "getInstance"
        const val GREEZE_IS_UID_FROZEN_METHOD = "isUidFrozen"
        const val GREEZE_THAW_UID_METHOD = "thawUid"
        const val GREEZE_THAW_REASON = "xinyi_battery"
        val SYSTEM_PACKAGES = setOf("android", "system")
        val SYSTEM_PROCESSES = setOf("android", "system", "system_server")
        val probeKeys = ConcurrentHashMap.newKeySet<String>()
        internal val BATTERY_METHODS = setOf(
            "processValuesLocked",
            "sendBatteryChangedIntentLocked",
            "updateHealthInfo",
            "updatePowerStateLocked",
            "updateBatteryLocked",
            "onBatteryChanged",
            "handleMessage",
            "onUEvent",
            "lambda\$setChargerAcOnline\$4",
            "lambda\$setChargerAcOnline\$3",
            "lambda\$setChargerAcOnline\$0",
            "m82lambda\$setChargerAcOnline\$1\$comandroidserverBatteryService",
        )
        internal val BATTERY_FIELD_TOKENS = listOf("healthInfo", "plug", "level", "status", "powered", "battery")
        internal fun isSystemServerProbeTarget(packageName: String, processName: String, uid: Int, domain: String): Boolean =
            packageName in SYSTEM_PACKAGES &&
                processName in SYSTEM_PROCESSES &&
                uid == Process.SYSTEM_UID &&
                normalizeSelinuxDomain(domain) == SYSTEM_SERVER_DOMAIN
        internal fun normalizeSelinuxDomain(domain: String): String =
            domain.trimEnd('\u0000', '\r', '\n', ' ', '\t')
        private const val SYSTEM_SERVER_DOMAIN = "u:r:system_server:s0"
        val BATTERY_CLASSES = listOf(
            "com.android.server.BatteryService",
            "com.android.server.BatteryService\$BinderService",
            "com.android.server.BatteryService\$LocalService",
            // BatteryPropertiesRegistrar is a private nested class of BatteryService on
            // the Android 17/HyperOS framework dump, not a top-level class.
            "com.android.server.BatteryService\$BatteryPropertiesRegistrar",
            "com.android.server.MiuiBatteryServiceStub",
            "com.android.server.MiuiBatteryServiceImpl",
            "com.android.server.MiuiBatteryServiceImpl\$BatteryHandler",
            "com.android.server.MiuiBatteryServiceImpl\$BatteryHandler\$BatteryUEventObserver",
        )
        private const val MAX_BOOT_ID_LENGTH = 64
        private const val MAX_SELINUX_DOMAIN_LENGTH = 120
        const val BATTERY_SERVICE_CLASS = "com.android.server.BatteryService"
        const val BATTERY_RECEIVER_CLASS = "io.github.magisk317.relay.receiver.BatteryPowerChangeReceiver"
        const val EXTRA_HOOK_EVENT = "io.github.magisk317.relay.extra.BATTERY_HOOK_EVENT"
        const val EXTRA_EVENT_ID = "io.github.magisk317.relay.extra.BATTERY_EVENT_ID"
        const val EXTRA_PLUGGED = "io.github.magisk317.relay.extra.BATTERY_PLUGGED"
        val BATTERY_EVENT_METHOD_NAMES = setOf(
            "lambda\$setChargerAcOnline\$4",
            "lambda\$setChargerAcOnline\$3",
            "lambda\$setChargerAcOnline\$0",
            "m82lambda\$setChargerAcOnline\$1\$comandroidserverBatteryService",
        )
    }

    private fun ensureEventExecutor() {
        while (true) {
            val current = eventExecutor.get()
            if (current != null && !current.isShutdown && !current.isTerminated) return
            val fresh = Executors.newSingleThreadExecutor { runnable ->
                Thread(runnable, "xinyi-battery-edge").apply { isDaemon = true }
            }
            if (eventExecutor.compareAndSet(current, fresh)) return
            fresh.shutdownNow()
        }
    }
}

internal object BatteryServiceEventPolicy {
    private val methodNames = setOf(
        "processValuesLocked",
        "lambda\$setChargerAcOnline\$4",
        "lambda\$setChargerAcOnline\$3",
        "lambda\$setChargerAcOnline\$0",
        "m82lambda\$setChargerAcOnline\$1\$comandroidserverBatteryService",
    )

    fun selectEventMethod(methods: Array<Method>): Method? =
        selectEventMethods(methods).singleOrNull()

    fun selectEventMethods(methods: Array<Method>): List<Method> {
        return methods.filter { method ->
            method.name in methodNames &&
                method.parameterTypes.size == 1 &&
                method.parameterTypes[0] == Boolean::class.javaPrimitiveType &&
                method.returnType == Void.TYPE
        }.sortedBy { it.name }
    }

    fun isPlugEdge(previous: Int?, current: Int): Boolean =
        previous != null &&
            previous >= 0 &&
            current >= 0 &&
            previous != current &&
            (previous != 0) != (current != 0)
}

fun describeBatteryServiceClass(clazz: Class<*>): BatteryServiceClassInventory {
    val methods = runCatching {
        clazz.declaredMethods
            .filter { it.name in RelayBatteryServiceProbeHook.BATTERY_METHODS }
            .map(::methodDescriptor)
            .sorted()
    }
    val fields = runCatching {
        clazz.declaredFields
            .filter { field ->
                val name = field.name.lowercase()
                RelayBatteryServiceProbeHook.BATTERY_FIELD_TOKENS.any { token -> name.contains(token.lowercase()) }
            }
            .map(::fieldDescriptor)
            .sorted()
    }
    val codeSource = runCatching {
        clazz.protectionDomain?.codeSource?.location?.toString()
    }.getOrNull().orEmpty().ifBlank { "unknown" }
    val loader = clazz.classLoader?.let {
        "${it.javaClass.name}@${Integer.toHexString(System.identityHashCode(it))}"
    } ?: "boot"
    return BatteryServiceClassInventory(
        className = clazz.name,
        classLoader = loader,
        methodDescriptors = methods.getOrDefault(emptyList()),
        fieldDescriptors = fields.getOrDefault(emptyList()),
        methodErrorClass = methods.exceptionOrNull()?.javaClass?.simpleName,
        fieldErrorClass = fields.exceptionOrNull()?.javaClass?.simpleName,
        codeSource = codeSource,
        candidateMethodNames = RelayBatteryServiceProbeHook.BATTERY_METHODS.sorted(),
        candidateFieldTokens = RelayBatteryServiceProbeHook.BATTERY_FIELD_TOKENS,
    )
}

private fun methodDescriptor(method: Method): String =
    "${method.declaringClass.name}.${method.name}(${method.parameterTypes.joinToString(",") { it.name }}):${method.returnType.name}"

private fun fieldDescriptor(field: Field): String =
    "${field.declaringClass.name}.${field.name}:${field.type.name}"
