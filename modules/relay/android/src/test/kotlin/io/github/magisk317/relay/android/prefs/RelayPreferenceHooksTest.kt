package io.github.magisk317.relay.android.prefs

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class RelayPreferenceHooksTest {
    @Test
    fun `nonblank token from committed remote prefs is attributed to libxposed`() {
        assertEquals("remote_libxposed", remoteIpcTokenSource("opaque-token"))
    }

    @Test
    fun `missing or blank token from committed remote prefs is attributed to default`() {
        assertEquals("default", remoteIpcTokenSource(null))
        assertEquals("default", remoteIpcTokenSource("  "))
    }
}
