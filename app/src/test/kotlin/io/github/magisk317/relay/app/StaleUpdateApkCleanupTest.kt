package io.github.magisk317.relay.app

import java.io.File
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class StaleUpdateApkCleanupTest {

    @Test
    fun `current version pair is kept`() {
        assertFalse(isStaleUpdateApk("update-0.4.3-54.apk", "0.4.3", 54))
    }

    @Test
    fun `older version name or code is stale`() {
        assertTrue(isStaleUpdateApk("update-0.4.2-53.apk", "0.4.3", 54))
        assertTrue(isStaleUpdateApk("update-0.4.3-53.apk", "0.4.3", 54))
        assertTrue(isStaleUpdateApk("update-0.4.3-55.apk", "0.4.3", 54))
    }

    @Test
    fun `dashed version names keep their pairing`() {
        assertFalse(isStaleUpdateApk("update-1.0-rc1-56.apk", "1.0-rc1", 56))
        assertTrue(isStaleUpdateApk("update-1.0-rc1-55.apk", "1.0-rc2", 56))
    }

    @Test
    fun `foreign names are never touched`() {
        assertFalse(isStaleUpdateApk("readme.txt", "0.4.3", 54))
        assertFalse(isStaleUpdateApk("update-0.4.3-54.apk.part", "0.4.3", 54))
        assertFalse(isStaleUpdateApk("update-0.4.3.apk", "0.4.3", 54))
        assertFalse(isStaleUpdateApk("app-ci.apk", "0.4.3", 54))
    }

    @Test
    fun `cleanup deletes only stale installers and counts them`(@TempDir dir: File) {
        val staleOld = File(dir, "update-0.4.2-53.apk").apply { writeText("old") }
        val staleSameNameOldCode = File(dir, "update-0.4.3-53.apk").apply { writeText("old-code") }
        val current = File(dir, "update-0.4.3-54.apk").apply { writeText("current") }
        val scratch = File(dir, "update-0.5.0-55.apk.part").apply { writeText("part") }
        val notes = File(dir, "notes.txt").apply { writeText("notes") }

        val removed = cleanupStaleUpdateApks(dir, "0.4.3", 54)

        assertEquals(2, removed)
        assertFalse(staleOld.exists())
        assertFalse(staleSameNameOldCode.exists())
        assertTrue(current.exists())
        assertTrue(scratch.exists())
        assertTrue(notes.exists())
    }

    @Test
    fun `missing directory is a silent no-op`(@TempDir dir: File) {
        val removed = cleanupStaleUpdateApks(File(dir, "updates"), "0.4.3", 54)
        assertEquals(0, removed)
    }
}
