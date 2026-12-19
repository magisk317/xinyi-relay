import type {
  AppSourceMode,
  ControlPlaneConfigSnapshot,
  HandlingMode,
  SnapshotAppInfo,
  SnapshotSender,
} from './contracts/configRoot.generated'

export type ControlPlaneCategory =
  keyof ControlPlaneConfigSnapshot['categories']

export function supportsDeviceConfigV2(
  capabilities: Record<string, unknown> | null | undefined,
): boolean {
  return capabilities?.deviceConfigV2 === true
}

export function effectiveCategoryMode(
  snapshot: ControlPlaneConfigSnapshot,
  category: ControlPlaneCategory,
): HandlingMode {
  if (!snapshot.moduleEnabled) return 'OFF'
  if (category === 'smsCode' && !snapshot.verificationFeaturesEnabled)
    return 'OFF'
  const configured = snapshot.categories[category]
  if (configured === 'FORWARD' && !snapshot.externalDeliveryEnabled)
    return 'LOCAL_ONLY'
  return configured
}

export function summarizeSources(
  apps: SnapshotAppInfo[],
): Record<AppSourceMode, number> {
  const counts: Record<AppSourceMode, number> = {
    UNCONFIGURED: 0,
    ENABLED: 0,
    DISABLED: 0,
  }
  for (const app of apps) counts[app.sourceMode] += 1
  return counts
}

export function summarizeSubscriptions(
  senders: SnapshotSender[],
): Record<'sms_code' | 'sms_plain' | 'app_notify' | 'call_notify', number> {
  const counts = { sms_code: 0, sms_plain: 0, app_notify: 0, call_notify: 0 }
  for (const sender of senders) {
    if (sender.status !== 1) continue
    for (const subscription of new Set(sender.subscriptions)) {
      if (subscription in counts)
        counts[subscription as keyof typeof counts] += 1
    }
  }
  return counts
}

export function controlPlaneSummary(
  snapshot: ControlPlaneConfigSnapshot,
): Record<ControlPlaneCategory, HandlingMode> {
  return {
    smsCode: effectiveCategoryMode(snapshot, 'smsCode'),
    smsPlain: effectiveCategoryMode(snapshot, 'smsPlain'),
    appNotify: effectiveCategoryMode(snapshot, 'appNotify'),
    callStart: effectiveCategoryMode(snapshot, 'callStart'),
    callFinal: effectiveCategoryMode(snapshot, 'callFinal'),
  }
}
