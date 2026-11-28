package io.github.magisk317.relay.xp

import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import io.github.libxposed.api.XposedModuleInterface.ModuleLoadedParam
import io.github.magisk317.relay.android.platform.clipboard.AndroidClipboardPlatformBridge
import io.github.magisk317.relay.android.platform.notification.AndroidNotificationPlatformBridge
import io.github.magisk317.relay.android.platform.sms.AndroidSmsRuntimeBridge
import io.github.magisk317.relay.android.platform.xpbridge.AndroidXpDiagnosticsBridge
import io.github.magisk317.relay.android.platform.xpbridge.AndroidXpPrefsBridge
import io.github.magisk317.relay.hookentry.BuildConfig
import io.github.magisk317.relay.platform.xpbridge.RuntimeXpAppConfigBridge
import io.github.magisk317.relay.platform.xpbridge.RuntimeXpRecordBridge
import io.github.magisk317.relay.platform.xpbridge.RuntimeXpSmsDispatchBridge
import io.github.magisk317.relay.xp.hook.code.SmsHandlerHook
import io.github.magisk317.relay.xp.hook.forward.SmsForwardHook
import io.github.magisk317.relay.xp.hook.me.ModuleUtilsHook
import io.github.magisk317.relay.xp.hook.mms.MmsMessagesHook
import io.github.magisk317.relay.xp.hook.helper.XinyiBugleReadStateHost
import io.github.magisk317.smscode.xposed.hook.vendor.MiuiBugleReadStateHook
import io.github.magisk317.relay.xp.hook.helper.XinyiHookHostCapabilities
import io.github.magisk317.relay.xp.hook.battery.RelayBatteryServiceProbeHook
import io.github.magisk317.relay.xp.hook.forward.SystemForwardWakeHook
import io.github.magisk317.relay.xp.hook.telephony.SmsProviderHook
import io.github.magisk317.relay.xp.hook.telephony.SmsConsentBypassHook
import io.github.magisk317.relay.xp.runtime.RuntimeBridgeFactory
import io.github.magisk317.relay.xpbridge.XpAppConfigFacade
import io.github.magisk317.relay.xpbridge.XpClipboard
import io.github.magisk317.relay.xpbridge.XpDispatchCoordinator
import io.github.magisk317.relay.xpbridge.XpHookDiagnostics
import io.github.magisk317.relay.xpbridge.XpNotificationBridge
import io.github.magisk317.relay.xpbridge.XpPrefs
import io.github.magisk317.relay.xpbridge.XpRecordFacade
import io.github.magisk317.relay.xpbridge.XpSmsRuntimeBridge
import io.github.magisk317.relay.xp.notification.RelayNotificationCaptureHook
import io.github.magisk317.xposed.capability.permission.PermissionGranterHook
import io.github.magisk317.xposed.capability.system.SystemInputInjectorHook
import io.github.magisk317.xposed.HookEnv
import io.github.magisk317.xposed.capability.runtime.CoreRuntime
import io.github.magisk317.xposed.capability.runtime.CoreRuntimeAccess
import io.github.magisk317.xposed.logging.XLog
import io.github.magisk317.xposed.BaseHook
import io.github.magisk317.xposed.BaseLibXposedEntry
import io.github.magisk317.xposed.logging.MagiskLogPolicy
import io.github.magisk317.xposed.logging.MagiskOtel
import io.github.magisk317.xposed.logging.StageEventEmitter
import io.github.magisk317.xposed.LibXposedHookApi
import io.github.magisk317.xposed.LoadParam

class LibXposedEntry : BaseLibXposedEntry {

    // libxposed instantiates this constructor reflectively, so nothing in the module ever
    // calls it -- "unused"/"UnusedParameter" silence the IDE inspection, not a compiler warning.
    @Suppress("unused", "UnusedParameter")
    constructor(xposed: XposedInterface, loadedParam: ModuleLoadedParam) : super(xposed, loadedParam)
    constructor() : super()

    override val logTag: String = BuildConfig.LOG_TAG

    override val hooks: List<BaseHook> = listOf(
        SmsHandlerHook(),
        MmsMessagesHook(),
        MiuiBugleReadStateHook(XinyiBugleReadStateHost),
        SmsForwardHook(),
        ModuleUtilsHook(),
        PermissionGranterHook(),
        SystemInputInjectorHook(),
        RelayNotificationCaptureHook(XinyiHookHostCapabilities),
        SmsProviderHook(),
        SmsConsentBypassHook(),
        SystemForwardWakeHook(),
        RelayBatteryServiceProbeHook(),
    )

    override fun installModuleRuntime(module: XposedModule, hookApi: LibXposedHookApi) {
        // The hook process is its own JVM: nothing installed in the app process reaches it,
        // so the policy has to be evaluated from these build flags before the first hook log.
        val logPolicy = MagiskLogPolicy.install(
            isDiagnosticBuild = BuildConfig.DEBUG || BuildConfig.IS_CI_BUILD || BuildConfig.BUILD_TYPE == "debug",
        )
        installCoreRuntime()
        XpHookDiagnostics.installRuntimeBridge(AndroidXpDiagnosticsBridge)
        if (logPolicy.loggingEnabled) {
            XpHookDiagnostics.configureLogClient(
                authority = "${BuildConfig.APPLICATION_ID}.xposed.log",
                source = "xinyi",
            )
            XpHookDiagnostics.installXposedRuntimeLogSink()
        }
        XpAppConfigFacade.installRuntimeBridge(RuntimeXpAppConfigBridge)
        XpRecordFacade.installRuntimeBridge(RuntimeXpRecordBridge)
        XpDispatchCoordinator.installRuntimeBridge(RuntimeXpSmsDispatchBridge)
        XpClipboard.installPlatformBridge(AndroidClipboardPlatformBridge)
        XpNotificationBridge.installPlatformBridge(AndroidNotificationPlatformBridge)
        XpSmsRuntimeBridge.installPlatformBridge(AndroidSmsRuntimeBridge)
        XpPrefs.installPlatformBridge(AndroidXpPrefsBridge)
        HookEnv.init(hookApi)
        XpPrefs.installRuntimeBridge(RuntimeBridgeFactory.create(module))
        try {
            XLog.setLogLevel(BuildConfig.LOG_LEVEL)
        } catch (t: Throwable) {
            XLog.e("", t)
        }
        StageEventEmitter.emit(
            name = "hook.load",
            result = "ok",
            stage = "module_runtime",
            reason = "installed",
            source = "xinyi-relay",
        )
    }

    override fun postDispatch(loadParam: LoadParam) {
        HookTargetDiagnostics.logPackageReadyProbeIfVerbose(loadParam)
        HookTargetDiagnostics.logInboundSmsClassProbeAtInfo(loadParam)
        if (isCriticalHookTarget(loadParam.packageName)) {
            XLog.w(
                message = "LibXposedEntry package ready: pkg=%s process=%s",
                loadParam.packageName,
                loadParam.processName,
            )
        }
        reportHookProcessOnlineOnce(loadParam)
    }

    /**
     * Reports the process this module actually got injected into. The settings UI compares
     * the report against the boot time, which is how a user learns that a module installed
     * after boot still needs a reboot before the system-server hooks exist.
     */
    private fun reportHookProcessOnlineOnce(loadParam: LoadParam) {
        if (!processOnlineReported.compareAndSet(false, true)) return
        val context = HookTargetDiagnostics.resolveProcessContext() ?: return
        val processName = loadParam.processName.ifBlank { loadParam.packageName }
        runCatching {
            XpHookDiagnostics.recordSmsHookHeartbeat(
                context = context,
                packageName = loadParam.packageName,
                processName = processName,
                source = "process_online",
                verboseLogging = false,
                moduleVersion = BuildConfig.MODULE_VERSION,
            )
        }.onFailure { error ->
            XLog.w(
                message = "LibXposedEntry process online heartbeat failed pkg=%s err=%s",
                loadParam.packageName,
                error.message ?: error.javaClass.simpleName,
            )
        }
    }

    private val processOnlineReported = java.util.concurrent.atomic.AtomicBoolean(false)

    private fun isCriticalHookTarget(packageName: String): Boolean {
        return packageName == "android" ||
            packageName == "system" ||
            packageName == "com.android.phone" ||
            packageName == "com.xiaomi.phone" ||
            packageName == "com.android.providers.telephony"
    }

    private fun installCoreRuntime() {
        CoreRuntime.install(object : CoreRuntimeAccess {
            override val logTag: String = BuildConfig.LOG_TAG
            override val logLevel: Int = BuildConfig.LOG_LEVEL
            override val logToXposed: Boolean = BuildConfig.LOG_TO_XPOSED
            override val debug: Boolean = BuildConfig.DEBUG
            override val applicationId: String = BuildConfig.APPLICATION_ID
            override val actionNamespace: String = "io.github.magisk317.relay"
        })
    }
}
