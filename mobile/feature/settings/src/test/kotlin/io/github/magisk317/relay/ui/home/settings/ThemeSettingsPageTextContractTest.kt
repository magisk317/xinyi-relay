package io.github.magisk317.relay.ui.home.settings

import java.io.File
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Fix 2/3 static contract: sort dropdown + three sheets lost their titles, and the theme
 * page keeps wiring the three floating-bar switches into the kit's shared
 * ThemeDetailPage composition. Covers 4 files + MANIFEST, mirroring
 * StringFormatTest in io/github/magisk317/smscode/core.
 */
class ThemeSettingsPageTextContractTest {

    private fun settingsRoot(): File {
        val override = System.getProperty("xinyi.settingsSourceRoot")
            ?: System.getenv("XINYI_SETTINGS_SOURCE_ROOT")
        return if (override.isNullOrBlank()) {
            File("src/main/kotlin/io/github/magisk317/relay/ui/home/settings").absoluteFile
        } else {
            File(override).absoluteFile
        }
    }

    private fun appConfigRoot(): File {
        val override = System.getProperty("xinyi.appConfigSourceRoot")
            ?: System.getenv("XINYI_APP_CONFIG_SOURCE_ROOT")
        return if (override.isNullOrBlank()) {
            File("../appconfig/src/main/kotlin/io/github/magisk317/relay/ui/home/appconfig").absoluteFile
        } else {
            File(override).absoluteFile
        }
    }

    private fun recordRoot(): File {
        val override = System.getProperty("xinyi.recordSourceRoot")
            ?: System.getenv("XINYI_RECORD_SOURCE_ROOT")
        return if (override.isNullOrBlank()) {
            File("../record/src/main/kotlin/io/github/magisk317/relay/ui/record").absoluteFile
        } else {
            File(override).absoluteFile
        }
    }

    private fun moduleRoot(): File {
        val override = System.getProperty("xinyi.moduleRoot")
            ?: System.getenv("XINYI_MODULE_ROOT")
        return if (override.isNullOrBlank()) {
            File("../../../mobile/core/src").absoluteFile
        } else {
            File(override).absoluteFile
        }
    }

    private fun read(root: File, name: String): String = File(root, name).readText()

    @Test
    fun themeSettingsPage_wiresFloatingBarSwitchesThroughTheKitSpec() {
        // The switch composition itself is pinned by the kit's ThemeDetailPageContractTest;
        // this host guard pins that the adapter keeps feeding the kit spec with live state
        // and the persisted setters.
        val source = read(settingsRoot(), "ThemeSettingsPage.kt")
        assertTrue(source.contains("ThemeDetailNavigation("), "kit navigation spec missing")
        assertTrue(source.contains("floatingBottomBar = themeState.floatingBottomBar"), "floating bar state missing")
        assertTrue(source.contains("bottomBarBlur = themeState.bottomBarBlur"), "blur state missing")
        assertTrue(source.contains("bottomBarBackdrop = themeState.bottomBarBackdrop"), "backdrop state missing")
        assertTrue(source.contains("setFloatingBottomBarEnabled"), "setter missing")
        assertTrue(source.contains("setBottomBarBlurEnabled"), "blur setter missing")
        assertTrue(source.contains("setBottomBarBackdropEnabled"), "backdrop setter missing")
    }

    @Test
    fun appConfigScreen_sortMenuIsDualTrack() {
        val source = read(appConfigRoot(), "AppConfigScreen.kt")
        assertTrue(
            source.contains("settingsMenu = { dismiss ->") && source.contains("GlassPopupItem("),
            "Miuix anchored popup sort menu missing",
        )
        assertTrue(source.contains("AppDropdownMenu"), "Expressive sort dropdown missing")
        assertTrue(
            !source.contains("app_config_sort_label") && !source.contains("app_config_sort_usage"),
            "legacy sort radio items must be removed",
        )
    }

    @Test
    fun recordScreens_settingsMenuIsDualTrack() {
        val chrome = read(recordRoot(), "CodeRecordScreenMiuix.kt")
        val screen = read(recordRoot(), "CodeRecordScreen.kt")
        assertTrue(
            chrome.contains("GlassAnchorMenuButton") && chrome.contains("GlassAnchorMenuPopup"),
            "record Miuix chrome must host the anchored settings popup",
        )
        assertTrue(
            screen.contains("settingsMenu = { dismiss ->") && screen.contains("GlassPopupItem("),
            "record anchored menu items missing",
        )
        assertTrue(
            screen.contains("RecordSettingsSheet("),
            "Expressive record settings sheet must remain",
        )
    }

    @Test
    fun recordScreens_droppedSheetTitles() {
        val record = read(recordRoot(), "CodeRecordScreen.kt")
        val blacklist = read(recordRoot(), "BlacklistHitListScreen.kt")
        assertTrue(
            !record.contains("SectionHeader"),
            "CodeRecordScreen must not keep the SectionHeader sheet title",
        )
        assertTrue(
            !blacklist.contains("SectionHeader"),
            "BlacklistHitListScreen must not keep the SectionHeader sheet title",
        )
    }

    @Test
    fun strings_declareAppOwnedKeys_andKitOwnsTheThemeDetailsCopy() {
        // App-owned strings still live in the core module. The theme-details copy moved
        // into magisk-ui-kit (the shared page renders the kit's resources); since Wave 2
        // that copy ships in the uikit artifact.
        val valuesDir = File(moduleRoot(), "main/res/values")
        val zhDir = File(moduleRoot(), "main/res/values-zh-rCN")
        val twDir = File(moduleRoot(), "main/res/values-zh-rTW")
        for (key in listOf("app_config_sort_mode")) {
            assertTrue(read(valuesDir, "strings.xml").contains("name=\"$key\""), "default missing $key")
            assertTrue(read(zhDir, "strings.xml").contains("name=\"$key\""), "zh-rCN missing $key")
            assertTrue(read(twDir, "strings.xml").contains("name=\"$key\""), "zh-rTW missing $key")
        }

        val kitKeys = listOf(
            "pref_theme_group_navigation",
            "pref_floating_bottom_bar_title",
            "pref_floating_bottom_bar_summary",
            "pref_floating_bottom_bar_summary_miuix",
            "pref_bottom_bar_blur_title",
            "pref_bottom_bar_blur_summary",
            "pref_bottom_bar_backdrop_title",
            "pref_bottom_bar_backdrop_summary",
        )
        // Wave 2 turned the kit into a Maven artifact, so the positive ownership
        // half (the tables really carry these keys) is pinned by the kit's own
        // contract tests in shared/magisk-ui-kit. Against a -PuiKitSource clone
        // (or an explicit root override) it is re-checked here; the host-side
        // regression this test still owns is the shadow-string direction: the
        // app tables must never redeclare kit-owned keys.
        for (key in kitKeys) {
            for ((dir, label) in listOf(valuesDir to "default", zhDir to "zh-rCN", twDir to "zh-rTW")) {
                assertTrue(
                    !read(dir, "strings.xml").contains("name=\"$key\""),
                    "$label must not shadow kit-owned key $key",
                )
            }
        }
        val kitEn = File(kitResRoot(), "values/strings.xml")
        val kitZh = File(kitResRoot(), "values-zh/strings.xml")
        if (kitEn.exists() && kitZh.exists()) {
            for (key in kitKeys) {
                assertTrue(kitEn.readText().contains("name=\"$key\""), "kit default missing $key")
                assertTrue(kitZh.readText().contains("name=\"$key\""), "kit zh missing $key")
            }
        }
    }

    private fun kitResRoot(): File {
        val override = System.getProperty("xinyi.kitResRoot") ?: System.getenv("XINYI_KIT_RES_ROOT")
        return if (override.isNullOrBlank()) {
            File("../../../magisk-ui-kit/src/androidMain/res").absoluteFile
        } else {
            File(override).absoluteFile
        }
    }
    @Test
    fun themeSettingsPage_glassSwitchesWarnBeforePersistingOnOlderApis() {
        // #310 follow-up: on API < 33 the glass switches must tell the user the effect
        // degrades (Snackbar) while still persisting -- inform-only, never block.
        val source = read(settingsRoot(), "ThemeSettingsPage.kt")
        for (hook in listOf(
            "onFloatingBottomBarChange",
            "onBottomBarBlurChange",
            "onBottomBarBackdropChange",
        )) {
            val hookIndex = source.indexOf(hook)
            assertTrue(hookIndex >= 0, "$hook disappeared from the theme page")
            val block = source.substring(hookIndex).take(240)
            val warnedAt = block.indexOf("notifyGlassApiUnsupported(enabled)")
            val persistedAt = block.indexOf("settingsViewModel.set")
            assertTrue(
                warnedAt in 0 until persistedAt,
                "$hook must notify the API 33 warning before persisting",
            )
        }
        assertTrue(
            source.contains("Build.VERSION_CODES.TIRAMISU"),
            "theme page lost the API 33 probe behind the warning",
        )
        assertTrue(source.contains("showLatestSnackbar"), "theme page lost the snackbar notice")
    }

    @Test
    fun strings_glassApi33WarningShipsInEveryCoreLocale() {
        val resRoot = File(moduleRoot(), "main/res")
        for (dir in listOf("values", "values-zh-rCN", "values-zh-rTW", "values-ru")) {
            assertTrue(
                read(File(resRoot, dir), "strings.xml").contains("name=\"theme_glass_api_unsupported\""),
                "$dir lacks theme_glass_api_unsupported",
            )
        }
    }
}
