import { useMemo, useState } from 'react'
import { buildReplaceDeviceAppsMutation } from '../../../shared/configMutations'
import { supportsDeviceConfigV2 } from '../../../shared/controlPlane'
import { useDeviceConfig } from '../deviceConfig'
import { useRealtimeFeed } from '../realtime'
import { trackEvent } from '../analytics'
import { useI18n } from '../i18n'
import {
  ActionButton,
  EmptyCard,
  ErrorBanner,
  LoadingCard,
  MetricCard,
  PageShell,
  RelayBadge,
  SurfaceCard,
  RelaySelect,
  ToggleRow,
} from '../template'
import type {
  SnapshotAppInfo,
  SnapshotForwardFilterRule,
  SnapshotNotifyRouteRule,
  SnapshotSmsCodeRule,
} from '../types'
import type { AppSourceMode } from '../../../shared/contracts/configRoot.generated'

const EMPTY_APP_INFOS: SnapshotAppInfo[] = []
const EMPTY_NOTIFY_ROUTES: SnapshotNotifyRouteRule[] = []
const EMPTY_SMS_CODE_RULES: SnapshotSmsCodeRule[] = []
const EMPTY_FORWARD_FILTERS: SnapshotForwardFilterRule[] = []

export function AppsPage() {
  const { t } = useI18n()
  const { connected } = useRealtimeFeed()
  const {
    config,
    devices,
    root,
    loading,
    saving,
    error,
    setError,
    selectedDeviceId,
    setSelectedDeviceId,
    refreshConfig,
    queueMutation,
  } = useDeviceConfig()
  const [search, setSearch] = useState('')
  const [draftPackageName, setDraftPackageName] = useState('')
  const [draftLabel, setDraftLabel] = useState('')

  const appInfos = useMemo(() => {
    if (!root || !selectedDeviceId) return EMPTY_APP_INFOS
    return root.deviceAppInfos?.[String(selectedDeviceId)] ?? EMPTY_APP_INFOS
  }, [root, selectedDeviceId])
  const selectedDevice = devices.find(
    (device) => device.id === selectedDeviceId,
  )
  const deviceConfigV2 = supportsDeviceConfigV2(selectedDevice?.capabilities)
  const notifyRoutes = useMemo(
    () => root?.notifyRoutes ?? EMPTY_NOTIFY_ROUTES,
    [root?.notifyRoutes],
  )
  const smsCodeRules = useMemo(
    () => root?.smsCodeRules ?? EMPTY_SMS_CODE_RULES,
    [root?.smsCodeRules],
  )
  const forwardFilters = useMemo(
    () => root?.forwardFilters ?? EMPTY_FORWARD_FILTERS,
    [root?.forwardFilters],
  )

  const filteredItems = useMemo(() => {
    const keyword = search.trim().toLowerCase()
    if (!keyword) return appInfos
    return appInfos.filter((item) => {
      const label = item.label?.toLowerCase() ?? ''
      return (
        item.packageName.toLowerCase().includes(keyword) ||
        label.includes(keyword)
      )
    })
  }, [appInfos, search])

  const actions = (
    <div className="flex flex-wrap items-center gap-3">
      <RelayBadge tone={connected ? 'success' : 'warning'}>
        {connected ? t('common.liveConnected') : t('common.liveReconnecting')}
      </RelayBadge>
      <ActionButton
        onClick={() => {
          trackEvent('refresh', { page: 'apps' })
          void refreshConfig().catch(() => {})
        }}
      >
        {t('apps.refresh')}
      </ActionButton>
    </div>
  )

  async function persistApps(nextApps: SnapshotAppInfo[]) {
    if (!selectedDeviceId) return
    try {
      await queueMutation(
        buildReplaceDeviceAppsMutation(selectedDeviceId, nextApps),
        'apps:update',
      )
    } catch {
      // queueMutation updates error state itself.
    }
  }

  if (loading && !root && !error) {
    return (
      <PageShell
        title={t('apps.title')}
        description={t('apps.description')}
        badge={t('apps.title')}
        actions={actions}
      >
        <LoadingCard
          title={t('apps.loadingTitle')}
          message={t('apps.loadingMessage')}
        />
      </PageShell>
    )
  }

  return (
    <PageShell
      title={t('apps.title')}
      description={t('apps.remoteDescription')}
      badge={t('apps.title')}
      actions={actions}
    >
      <ErrorBanner message={error} />
      {!deviceConfigV2 && (
        <div className="rounded-[18px] border border-[#e4d8ae] bg-[#fffaf0] px-4 py-3 text-sm leading-6 text-[#7a6540]">
          {t('settings.deviceConfigUpgradeRequired')}
        </div>
      )}

      {devices.length > 0 && (
        <div className="mb-4">
          <select
            className="relay-input"
            value={selectedDeviceId ?? ''}
            onChange={(e) => setSelectedDeviceId(Number(e.target.value))}
          >
            {devices.map((device) => (
              <option key={device.id} value={String(device.id)}>
                {device.deviceName} {device.deviceModel} (ID: {device.id})
              </option>
            ))}
          </select>
        </div>
      )}

      <div className="grid gap-4 md:grid-cols-4">
        <MetricCard
          title={t('apps.metric.tracked')}
          value={appInfos.length}
          helper={t('apps.metric.trackedHelper')}
        />
        <MetricCard
          title={t('apps.metric.blocked')}
          value={appInfos.filter((item) => item.blocked).length}
          tone="warning"
          helper={t('apps.metric.blockedHelper')}
        />
        <MetricCard
          title={t('apps.metric.enabledSources')}
          value={
            appInfos.filter((item) => item.sourceMode === 'ENABLED').length
          }
          tone="success"
          helper={t('apps.metric.enabledSourcesHelper')}
        />
        <MetricCard
          title={t('apps.metric.routingAssets')}
          value={
            notifyRoutes.length + smsCodeRules.length + forwardFilters.length
          }
          tone="info"
          helper={t('apps.metric.routingAssetsHelper')}
        />
      </div>

      <SurfaceCard title={t('apps.addTitle')} subtitle={t('apps.addSubtitle')}>
        <div className="grid gap-3 md:grid-cols-[1.4fr_1fr_auto]">
          <input
            className="relay-input"
            placeholder={t('apps.packagePlaceholder')}
            value={draftPackageName}
            onChange={(event) => setDraftPackageName(event.target.value)}
          />
          <input
            className="relay-input"
            placeholder={t('apps.labelPlaceholder')}
            value={draftLabel}
            onChange={(event) => setDraftLabel(event.target.value)}
          />
          <ActionButton
            tone="primary"
            disabled={saving || !deviceConfigV2}
            onClick={() => {
              const packageName = draftPackageName.trim()
              if (!packageName) {
                setError(t('apps.packageRequired'))
                return
              }
              const nextApp: SnapshotAppInfo = {
                packageName,
                label: draftLabel.trim() || packageName,
                blocked: false,
                sourceMode: 'UNCONFIGURED',
                notifyTemplate: '',
              }
              void persistApps([
                nextApp,
                ...appInfos.filter((item) => item.packageName !== packageName),
              ]).then(() => {
                setDraftPackageName('')
                setDraftLabel('')
              })
            }}
          >
            {saving ? t('common.saving') : t('apps.addAction')}
          </ActionButton>
        </div>
      </SurfaceCard>

      <SurfaceCard
        title={t('apps.listTitle')}
        subtitle={t('apps.filteredSubtitle', {
          filtered: filteredItems.length,
          total: appInfos.length,
        })}
      >
        <div className="mb-4">
          <input
            className="relay-input"
            placeholder={t('apps.searchPlaceholder')}
            value={search}
            onChange={(event) => setSearch(event.target.value)}
          />
        </div>

        {!filteredItems.length ? (
          <EmptyCard
            title={
              appInfos.length
                ? t('apps.emptyFilteredTitle')
                : t('apps.emptyTitle')
            }
            message={
              appInfos.length
                ? t('apps.emptyFilteredMessage')
                : t('apps.emptyMessage')
            }
          />
        ) : (
          <div className="space-y-4">
            {filteredItems.map((item) => {
              const routeCount = notifyRoutes.filter(
                (route) => route.packageName === item.packageName,
              ).length
              const filterCount = forwardFilters.filter(
                (rule) =>
                  rule.scopeKey === item.packageName ||
                  rule.scopeKey.startsWith(`${item.packageName}:`),
              ).length
              return (
                <SurfaceCard
                  key={`${item.packageName}-${config?.revision ?? 0}`}
                  className="bg-white/96"
                >
                  <div className="mb-4 flex items-start justify-between gap-3">
                    <div>
                      <div className="font-medium text-[#243115]">
                        {item.label || item.packageName}
                      </div>
                      <div className="mt-1 text-sm text-[#6c785d]">
                        {item.packageName}
                      </div>
                      <div className="mt-2 flex flex-wrap gap-2">
                        <RelayBadge tone={item.blocked ? 'warning' : 'muted'}>
                          {item.blocked
                            ? t('apps.badge.blocked')
                            : t('apps.badge.allowed')}
                        </RelayBadge>
                        <RelayBadge
                          tone={
                            item.sourceMode === 'ENABLED'
                              ? 'success'
                              : item.sourceMode === 'DISABLED'
                                ? 'warning'
                                : 'muted'
                          }
                        >
                          {t(`apps.sourceMode.${item.sourceMode}`)}
                        </RelayBadge>
                        <RelayBadge>
                          {t('apps.badge.routes', { count: routeCount })}
                        </RelayBadge>
                        <RelayBadge>
                          {t('apps.badge.filters', { count: filterCount })}
                        </RelayBadge>
                      </div>
                    </div>
                    <ActionButton
                      tone="danger"
                      className="px-3 py-2 text-xs"
                      disabled={!deviceConfigV2 || saving}
                      onClick={() => {
                        if (!window.confirm(t('apps.deleteConfirm'))) return
                        void persistApps(
                          appInfos.filter(
                            (app) => app.packageName !== item.packageName,
                          ),
                        )
                      }}
                    >
                      {t('common.delete')}
                    </ActionButton>
                  </div>

                  <fieldset
                    disabled={!deviceConfigV2 || saving}
                    className="min-w-0 border-0 p-0"
                  >
                    <div className="grid gap-3 md:grid-cols-2">
                      <input
                        className="relay-input"
                        defaultValue={item.label ?? ''}
                        onBlur={(event) => {
                          const value = event.target.value
                          if (value === (item.label ?? '')) return
                          void persistApps(
                            appInfos.map((app) =>
                              app.packageName === item.packageName
                                ? { ...app, label: value }
                                : app,
                            ),
                          )
                        }}
                      />
                      <div>
                        <div className="mb-1 text-xs font-medium text-[var(--relay-muted)]">
                          {t('apps.table.sourceMode')}
                        </div>
                        <RelaySelect
                          value={item.sourceMode}
                          options={(
                            ['UNCONFIGURED', 'ENABLED', 'DISABLED'] as const
                          ).map((mode) => ({
                            value: mode,
                            label: t(`apps.sourceMode.${mode}`),
                          }))}
                          onChange={(value) => {
                            const sourceMode = value as AppSourceMode
                            void persistApps(
                              appInfos.map((app) =>
                                app.packageName === item.packageName
                                  ? { ...app, sourceMode }
                                  : app,
                              ),
                            )
                          }}
                          className="w-full"
                          disabled={saving || !deviceConfigV2}
                        />
                      </div>
                    </div>

                    <div className="mt-4 grid gap-3 md:grid-cols-2">
                      <ToggleRow
                        label={t('apps.table.blocked')}
                        checked={item.blocked}
                        disabled={!deviceConfigV2 || saving}
                        onChange={(value) => {
                          void persistApps(
                            appInfos.map((app) =>
                              app.packageName === item.packageName
                                ? { ...app, blocked: value }
                                : app,
                            ),
                          )
                        }}
                      />
                    </div>

                    <textarea
                      className="relay-input mt-4 min-h-[8rem]"
                      placeholder={t('apps.table.template')}
                      defaultValue={item.notifyTemplate}
                      onBlur={(event) => {
                        const value = event.target.value
                        if (value === item.notifyTemplate) return
                        void persistApps(
                          appInfos.map((app) =>
                            app.packageName === item.packageName
                              ? { ...app, notifyTemplate: value }
                              : app,
                          ),
                        )
                      }}
                    />
                  </fieldset>
                </SurfaceCard>
              )
            })}
          </div>
        )}
      </SurfaceCard>
    </PageShell>
  )
}
