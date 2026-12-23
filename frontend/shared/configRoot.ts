import type {
  RemoteConfigRoot,
  AppSourceMode,
  SnapshotAppInfo,
  SnapshotForwardFilterRule,
  SnapshotNotifyRouteRule,
  SnapshotRule,
  SnapshotSender,
  SnapshotSmsCodeRule,
} from './contracts/console'
import { normalizeSnapshotSender } from './senderDefaults'

export function cloneConfigRoot(
  snapshot: Record<string, unknown>,
): RemoteConfigRoot {
  return JSON.parse(JSON.stringify(snapshot)) as RemoteConfigRoot
}

export function normalizeConfigRoot(
  snapshot: Record<string, unknown>,
): RemoteConfigRoot {
  const root = cloneConfigRoot(snapshot)
  root.senders = normalizeArray<SnapshotSender>(root.senders).map(
    normalizeSnapshotSender,
  )
  root.rules = normalizeArray<SnapshotRule>(root.rules).map((rule) => ({
    ...rule,
    senderList: rule.senderList?.map(normalizeSnapshotSender),
  }))
  root.deviceAppInfos = normalizeDeviceAppInfos(root.deviceAppInfos)
  root.smsCodeRules = normalizeArray<SnapshotSmsCodeRule>(root.smsCodeRules)
  root.notifyRoutes = normalizeArray<SnapshotNotifyRouteRule>(root.notifyRoutes)
  root.forwardFilters = normalizeArray<SnapshotForwardFilterRule>(
    root.forwardFilters,
  )
  return root
}

function normalizeArray<T>(value: unknown): T[] {
  return Array.isArray(value) ? (value as T[]) : []
}

function normalizeDeviceAppInfos(
  value: unknown,
): Record<string, SnapshotAppInfo[]> {
  if (typeof value !== 'object' || value === null || Array.isArray(value)) {
    return {}
  }
  const result: Record<string, SnapshotAppInfo[]> = {}
  for (const [key, val] of Object.entries(value)) {
    result[key] = normalizeArray<SnapshotAppInfo>(val).map(
      normalizeSnapshotAppInfo,
    )
  }
  return result
}

function normalizeSnapshotAppInfo(app: SnapshotAppInfo): SnapshotAppInfo {
  const rawApp = app as SnapshotAppInfo & Record<string, unknown>
  const { forwarding, forwardingConfigured, ...current } = rawApp
  const sourceMode: AppSourceMode = isAppSourceMode(rawApp.sourceMode)
    ? rawApp.sourceMode
    : forwarding === true
      ? 'ENABLED'
      : forwardingConfigured === true
        ? 'DISABLED'
        : 'UNCONFIGURED'
  return { ...current, sourceMode } as SnapshotAppInfo
}

function isAppSourceMode(value: unknown): value is AppSourceMode {
  return value === 'UNCONFIGURED' || value === 'ENABLED' || value === 'DISABLED'
}
