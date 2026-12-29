package io.github.magisk317.relay.xp.hook.code

import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File

class SmsHandlerHookContractTest {

    @Test
    fun `dispatch intent recovers runtime before parking or consuming intent`() {
        val source = resolveProjectFile(
            "modules/hook/entry/src/main/kotlin/io/github/magisk317/relay/xp/hook/code/SmsHandlerHook.kt",
        ).readText()
        val method = source.substringAfter("private fun beforeDispatchIntentHandler")
            .substringBefore("private fun replayPendingSms")

        val recovery = method.indexOf("ensureRuntimeForDispatch(param, receiverIndex)")
        val contextGuard = method.indexOf("if (pluginContext == null || phoneContext == null)")
        val replay = method.indexOf("replayPendingSms(pluginContext, phoneContext)")
        val markHandled = method.indexOf("markDispatchHandled(intent, action, DISPATCH_HANDLER_KEY)")

        assertTrue(recovery >= 0, "dispatch must attempt host-side runtime recovery")
        assertTrue(contextGuard >= 0, "dispatch must retain a missing-context guard")
        assertTrue(replay >= 0, "dispatch must drain parked SMS after recovery")
        assertTrue(markHandled >= 0, "dispatch must retain intent deduplication")
        assertTrue(recovery < contextGuard, "recovery must run before parking a dispatch")
        assertTrue(contextGuard < markHandled, "missing contexts must not consume intent deduplication")
        assertTrue(replay < markHandled, "parked replay must run before consuming intent deduplication")
    }

    @Test
    fun `runtime recovery prefers handler then receiver then args and logs each stage`() {
        val source = resolveProjectFile(
            "modules/hook/entry/src/main/kotlin/io/github/magisk317/relay/xp/hook/code/SmsHandlerHook.kt",
        ).readText()
        val recovery = source.substringAfter("private fun ensureRuntimeForDispatch")
            .substringBefore("private fun resolveDispatchPhoneContext")
        val context = source.substringAfter("private fun resolveDispatchPhoneContext")
            .substringBefore("private fun shouldSkipDispatchBySharedDedup")

        assertTrue(recovery.contains("constructorInitializer.handle(recoveredPhoneContext)"))
        assertTrue(recovery.contains("runtimeSession.currentOrResolve()"))
        assertTrue(recovery.contains("dispatch runtime missing, attempt recovery"))
        assertTrue(recovery.contains("dispatch runtime recovery skipped: no phone context"))
        assertTrue(recovery.contains("dispatch runtime recovery context: source=%s"))
        assertTrue(recovery.contains("dispatch runtime recovered: source=%s"))

        val handler = context.indexOf("param.thisObject to \"handler\"")
        val receiver = context.indexOf("param.args.getOrNull(receiverIndex) to \"receiver\"")
        val args = context.indexOf("param.args.forEachIndexed")
        assertTrue(handler >= 0, "recovery must inspect the InboundSmsHandler instance")
        assertTrue(receiver >= 0, "recovery must inspect the receiver argument")
        assertTrue(args >= 0, "recovery must scan remaining arguments")
        assertTrue(handler < receiver, "handler must be preferred to receiver")
        assertTrue(receiver < args, "receiver must be preferred to generic arguments")
    }

    private fun resolveProjectFile(relativePath: String): File {
        val candidates = sequenceOf(
            File(relativePath),
            File("../$relativePath"),
            File("../../$relativePath"),
            File("../../../$relativePath"),
        )
        return candidates.firstOrNull(File::isFile)
            ?: error("Cannot resolve file: $relativePath")
    }
}
