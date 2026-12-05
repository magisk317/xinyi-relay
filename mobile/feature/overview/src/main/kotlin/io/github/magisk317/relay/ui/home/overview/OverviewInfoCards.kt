package io.github.magisk317.relay.ui.home.overview

import io.github.magisk317.relay.feature.mode.StatusCardState
import io.github.magisk317.uikit.common.showLatestSnackbar
import io.github.magisk317.uikit.surface.AppIcon
import io.github.magisk317.uikit.surface.AppSurface
import io.github.magisk317.uikit.surface.MiuixStatusCheckCard
import io.github.magisk317.uikit.surface.StatusHeroCard
import io.github.magisk317.uikit.text.AppText
import io.github.magisk317.uikit.text.AppTextRole
import io.github.magisk317.uikit.surface.rememberStatusCardClickHandler
import io.github.magisk317.uikit.theme.AppColorRole
import io.github.magisk317.uikit.theme.UiKitStyle
import io.github.magisk317.uikit.theme.appColor
import io.github.magisk317.uikit.theme.currentUiKitStyle

import android.os.Build
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AccountBox
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Phone
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.Star
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.magisk317.relay.contract.constant.RelayAppConst as Const
import io.github.magisk317.relay.mobile.core.R

@Composable
fun StatusCard(
    statusCard: StatusCardState,
    onOpenDiagnostics: (() -> Unit)? = null,
) {
    val isWorking = statusCard !is StatusCardState.Inactive
    val isAllOk = isWorking
    // Title always carries both state lines: framework activation here, service entitlement
    // as the secondary line. The framework identity itself lives in the app-info card rows.
    val moduleStatusText = stringResource(
        if (isWorking) R.string.status_framework_active else R.string.status_framework_inactive,
    )
    // Single tap keeps its activation role while the entitlement is missing; once entitled
    // the historical 5-tap gesture now opens the runtime diagnostics page. The inline
    // diagnostics block itself stays removed.
    val resolvedOnClick = rememberStatusCardClickHandler(
        isEntitled = true,
        onActivateClick = null,
        onDiagnosticsToggle = onOpenDiagnostics,
    )

    // Runtime identity is the primary status in both styles; entitlement remains secondary.
    if (currentUiKitStyle() == UiKitStyle.Miuix) {
        MiuixStatusCheckCard(
            passed = isAllOk,
            title = moduleStatusText,
            summary = when {
                !isWorking -> stringResource(id = R.string.status_activate_hint)
                else -> null
            },
            onClick = { resolvedOnClick?.invoke() },
        )
        return
    }

    StatusHeroCard(
        title = moduleStatusText,
        summary = if (!isWorking) stringResource(id = R.string.status_activate_hint) else null,
        icon = if (isAllOk) Icons.Default.CheckCircle else Icons.Default.Warning,
        highlighted = isAllOk,
        onDiagnosticsToggle = onOpenDiagnostics,
    )
}

@Composable
fun InfoItem(icon: ImageVector, label: String, value: String, onClick: (() -> Unit)? = null) {
    AppSurface(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        color = Color.Transparent,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AppIcon(
                imageVector = icon,
                contentDescription = null,
                tint = appColor(AppColorRole.Primary),
            )
            AppText(
                text = label,
                role = AppTextRole.Body,
                color = appColor(AppColorRole.Outline),
                modifier = Modifier.weight(1f),
            )
            AppText(
                text = value,
                role = AppTextRole.Body,
                modifier = Modifier.weight(1f),
            )
        }
    }
}


/** App-info card framework rows; 未知 placeholders when no runtime is in use. */
@Composable
internal fun frameworkInfoRows(statusCard: StatusCardState): Pair<String, String> = when (statusCard) {
    is StatusCardState.Framework -> {
        val unknown = stringResource(R.string.overview_framework_unknown)
        (statusCard.identity.name ?: unknown) to (statusCard.identity.version ?: unknown)
    }
    is StatusCardState.Shizuku -> stringResource(R.string.overview_shizuku) to
        (statusCard.version ?: stringResource(R.string.overview_framework_unknown))
    StatusCardState.Inactive -> stringResource(R.string.overview_framework_unknown) to
        stringResource(R.string.overview_framework_unknown)
}
