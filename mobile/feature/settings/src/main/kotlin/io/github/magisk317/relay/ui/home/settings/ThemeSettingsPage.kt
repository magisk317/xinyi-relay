package io.github.magisk317.relay.ui.home.settings

import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import androidx.core.os.LocaleListCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.magisk317.relay.mobilefeature.settings.BuildConfig
import io.github.magisk317.uikit.R as UiKitR
import io.github.magisk317.uikit.preference.ThemeDetailAppearance
import io.github.magisk317.uikit.preference.ThemeDetailColor
import io.github.magisk317.uikit.preference.ThemeDetailLanguage
import io.github.magisk317.uikit.preference.ThemeDetailNavigation
import io.github.magisk317.uikit.preference.ThemeDetailPage
import io.github.magisk317.uikit.theme.MagiskThemeMode
import io.github.magisk317.uikit.theme.UiKitColorSpec
import io.github.magisk317.uikit.theme.UiKitLayoutScale
import io.github.magisk317.uikit.theme.UiKitPaletteStyle
import io.github.magisk317.uikit.theme.UiKitStyle

/**
 * Theme-details screen: the shared [ThemeDetailPage] composition (group order,
 * copy and chrome live in magisk-ui-kit, identical to MiPush and XSC) with
 * this app's persisted settings adapted into the specs. Two host hooks keep
 * their behavior: the UI-kit style row stays behind the flavor BuildConfig
 * gate (null spec value = row hidden), and the Material theme row reports the
 * tapped position so MainActivity can run the reveal animation from the click
 * point (the Miuix preview control carries no coordinates and falls back
 * through persistThemeMode's no-coordinate overload).
 */
@Composable
fun ThemeSettingsPage(onBack: () -> Unit) {
    val settingsViewModel = rememberSharedSettingsViewModel()
    val themeState by settingsViewModel.themeState.collectAsStateWithLifecycle()
    val languageState by settingsViewModel.languageState.collectAsStateWithLifecycle()

    // Same tag set the manifest localeConfig and the app's values-* tables ship.
    val languageTags = listOf("", "en", "ru", "zh-CN", "zh-TW")
    val selectedLanguageIndex = languageTags.indexOfFirst { tag ->
        if (tag.isEmpty()) languageState.languageTag.isBlank() else languageState.languageTag.startsWith(tag)
    }.coerceAtLeast(0)

    ThemeDetailPage(
        onBack = onBack,
        appearance = ThemeDetailAppearance(
            themeMode = MagiskThemeMode.fromValue(themeState.mode),
            onThemeModeChange = { index -> settingsViewModel.persistThemeMode(index) },
            themeModeSelectWithPosition = { index, x, y -> settingsViewModel.persistThemeMode(index, x, y) },
            uiKitStyle = if (BuildConfig.ENABLE_UI_KIT_STYLE_SWITCH) {
                UiKitStyle.fromValue(themeState.uiKitStyle)
            } else {
                null
            },
            onUiKitStyleChange = settingsViewModel::persistUiKitStyle,
            layoutScale = UiKitLayoutScale.fromValue(themeState.layoutScale),
            onLayoutScaleChange = settingsViewModel::setLayoutScale,
        ),
        language = ThemeDetailLanguage(
            options = listOf(
                stringResource(id = UiKitR.string.uikit_language_follow_system),
                stringResource(id = UiKitR.string.uikit_language_en),
                stringResource(id = UiKitR.string.uikit_language_ru),
                stringResource(id = UiKitR.string.uikit_language_zh_cn),
                stringResource(id = UiKitR.string.uikit_language_zh_tw),
            ),
            selectedIndex = selectedLanguageIndex,
            onSelect = { index ->
                val tag = languageTags[index]
                // persistLanguageTag keeps the app-side state (languageState, MainActivity's
                // localizedContext) in sync; AppCompatDelegate owns the per-app locale storage
                // below 33 and delegates to the system per-app locale API on 33+.
                settingsViewModel.persistLanguageTag(tag)
                AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags(tag))
            },
        ),
        color = ThemeDetailColor(
            monetEnabled = themeState.monetEnabled,
            onMonetEnabledChange = settingsViewModel::setMonetEnabled,
            paletteStyle = UiKitPaletteStyle.fromValue(themeState.paletteStyle),
            onPaletteStyleChange = settingsViewModel::setPaletteStyle,
            colorSpec = UiKitColorSpec.fromValue(themeState.colorSpec),
            onColorSpecChange = settingsViewModel::setColorSpec,
            surfaceBlur = themeState.surfaceBlur,
            onSurfaceBlurChange = settingsViewModel::setSurfaceBlurEnabled,
            dynamicColor = themeState.dynamicColor,
            onDynamicColorChange = settingsViewModel::setDynamicColorEnabled,
            accentColorArgb = themeState.accentColor,
            onAccentColorChange = settingsViewModel::setAccentColor,
        ),
        navigation = ThemeDetailNavigation(
            floatingBottomBar = themeState.floatingBottomBar,
            onFloatingBottomBarChange = settingsViewModel::setFloatingBottomBarEnabled,
            bottomBarBlur = themeState.bottomBarBlur,
            onBottomBarBlurChange = settingsViewModel::setBottomBarBlurEnabled,
            bottomBarBackdrop = themeState.bottomBarBackdrop,
            onBottomBarBackdropChange = settingsViewModel::setBottomBarBackdropEnabled,
        ),
    )
}
