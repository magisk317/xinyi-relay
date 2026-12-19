import { useState } from 'react'
import { useAuth } from '../auth'
import { apiClient } from '../api/client'
import { useDeviceConfig } from '../deviceConfig'
import { useRealtimeFeed } from '../realtime'
import { trackEvent } from '../analytics'
import { useI18n } from '../i18n'
import { useAppearance } from '../appearance'
import {
  ActionButton,
  ErrorBanner,
  LoadingCard,
  PageShell,
  RelayBadge,
  RelaySelect,
  SurfaceCard,
  ToggleRow,
} from '../template'
import { buildReplaceControlPlaneMutation } from '../../../shared/configMutations'
import {
  controlPlaneSummary,
  summarizeSources,
  summarizeSubscriptions,
  supportsDeviceConfigV2,
} from '../../../shared/controlPlane'
import type {
  ControlPlaneConfigSnapshot,
  HandlingMode,
} from '../../../shared/contracts/configRoot.generated'

type ControlPlaneCategory = keyof ControlPlaneConfigSnapshot['categories']

const CONTROL_CATEGORIES: Array<{
  key: ControlPlaneCategory
  labelKey: string
}> = [
  { key: 'smsCode', labelKey: 'settings.category.smsCode' },
  { key: 'smsPlain', labelKey: 'settings.category.smsPlain' },
  { key: 'appNotify', labelKey: 'settings.category.appNotify' },
  { key: 'callStart', labelKey: 'settings.category.callStart' },
  { key: 'callFinal', labelKey: 'settings.category.callFinal' },
]

const HANDLING_MODES: HandlingMode[] = ['OFF', 'LOCAL_ONLY', 'FORWARD']

export function SettingsPage() {
  const { t } = useI18n()
  const { appearance, setAppearance } = useAppearance()
  const { username } = useAuth()
  const [currentPassword, setCurrentPassword] = useState('')
  const [newPassword, setNewPassword] = useState('')
  const [notice, setNotice] = useState('')
  const { connected } = useRealtimeFeed()
  const {
    config,
    devices,
    root,
    loading,
    saving,
    error,
    setError,
    refreshConfig,
    selectedDeviceId,
    queueMutation,
  } = useDeviceConfig()
  const selectedDevice = devices.find(
    (device) => device.id === selectedDeviceId,
  )
  const deviceConfigV2 = supportsDeviceConfigV2(selectedDevice?.capabilities)
  const controlPlane = root?.controlPlane
  const sourceApps =
    selectedDeviceId == null
      ? []
      : (root?.deviceAppInfos?.[String(selectedDeviceId)] ?? [])
  const sourceSummary = summarizeSources(sourceApps)
  const senderSummary = summarizeSubscriptions(root?.senders ?? [])
  const effectiveModes = controlPlane ? controlPlaneSummary(controlPlane) : null

  function persistControlPlane(next: ControlPlaneConfigSnapshot) {
    void queueMutation(
      buildReplaceControlPlaneMutation(next),
      'control_plane:update',
    ).catch(() => {})
  }

  const actions = (
    <div className="flex flex-wrap items-center gap-3">
      <RelayBadge tone={connected ? 'success' : 'warning'}>
        {connected ? t('common.liveConnected') : t('common.liveReconnecting')}
      </RelayBadge>
      <ActionButton
        onClick={() => {
          trackEvent('refresh', { page: 'settings' })
          void refreshConfig()
        }}
      >
        {t('settings.refresh')}
      </ActionButton>
    </div>
  )

  if (loading && !config && !error) {
    return (
      <PageShell
        title={t('settings.title')}
        description={t('settings.description')}
        badge={t('settings.title')}
        actions={actions}
      >
        <LoadingCard
          title={t('settings.loadingTitle')}
          message={t('settings.loadingMessage')}
        />
      </PageShell>
    )
  }

  return (
    <PageShell
      title={t('settings.title')}
      description={t('settings.remoteDescription')}
      badge={t('settings.title')}
      actions={actions}
    >
      <ErrorBanner message={error} />
      {notice ? (
        <SurfaceCard className="border-[#d7e6a6] bg-[#f9fce9]">
          <div className="text-sm text-[#5f6f47]">{notice}</div>
        </SurfaceCard>
      ) : null}

      <SurfaceCard
        title={t('settings.controlPlaneTitle')}
        subtitle={t('settings.controlPlaneSubtitle')}
      >
        {!deviceConfigV2 ? (
          <p className="text-sm leading-6 text-[var(--relay-muted)]">
            {t('settings.deviceConfigUpgradeRequired')}
          </p>
        ) : null}
        {controlPlane ? (
          <div className="grid gap-3 md:grid-cols-3">
            <ToggleRow
              label={t('settings.moduleEnabled')}
              checked={controlPlane.moduleEnabled}
              disabled={saving || !deviceConfigV2}
              onChange={(value) =>
                persistControlPlane({ ...controlPlane, moduleEnabled: value })
              }
            />
            <ToggleRow
              label={t('settings.verificationEnabled')}
              checked={controlPlane.verificationFeaturesEnabled}
              disabled={saving || !deviceConfigV2}
              onChange={(value) =>
                persistControlPlane({
                  ...controlPlane,
                  verificationFeaturesEnabled: value,
                })
              }
            />
            <ToggleRow
              label={t('settings.externalDeliveryEnabled')}
              checked={controlPlane.externalDeliveryEnabled}
              disabled={saving || !deviceConfigV2}
              onChange={(value) =>
                persistControlPlane({
                  ...controlPlane,
                  externalDeliveryEnabled: value,
                })
              }
            />
          </div>
        ) : (
          <p className="text-sm leading-6 text-[var(--relay-muted)]">
            {t('settings.controlPlaneUnavailableMessage')}
          </p>
        )}
      </SurfaceCard>

      {controlPlane && effectiveModes ? (
        <SurfaceCard
          title={t('settings.categoriesTitle')}
          subtitle={t('settings.categoriesSubtitle')}
        >
          <div className="divide-y divide-[var(--relay-border)]">
            {CONTROL_CATEGORIES.map(({ key, labelKey }) => (
              <div
                key={key}
                className="grid gap-3 py-3 first:pt-0 last:pb-0 sm:grid-cols-[minmax(0,1fr)_minmax(0,1fr)_180px] sm:items-center"
              >
                <div className="font-medium text-[var(--relay-text)]">
                  {t(labelKey)}
                </div>
                <div className="flex items-center gap-2 text-sm text-[var(--relay-muted)]">
                  <span>{t('settings.effectiveMode')}</span>
                  <RelayBadge
                    tone={
                      effectiveModes[key] === 'FORWARD'
                        ? 'success'
                        : effectiveModes[key] === 'LOCAL_ONLY'
                          ? 'accent'
                          : 'muted'
                    }
                  >
                    {t(`settings.mode.${effectiveModes[key]}`)}
                  </RelayBadge>
                </div>
                <RelaySelect
                  value={controlPlane.categories[key]}
                  options={HANDLING_MODES.map((mode) => ({
                    value: mode,
                    label: t(`settings.mode.${mode}`),
                  }))}
                  onChange={(value) => {
                    const mode = value as HandlingMode
                    persistControlPlane({
                      ...controlPlane,
                      categories: { ...controlPlane.categories, [key]: mode },
                    })
                  }}
                  className="w-full"
                  disabled={saving || !deviceConfigV2}
                />
              </div>
            ))}
          </div>
        </SurfaceCard>
      ) : null}

      <SurfaceCard
        title={t('settings.summaryTitle')}
        subtitle={t('settings.summarySubtitle')}
      >
        <div className="grid gap-6 md:grid-cols-2">
          <div>
            <h3 className="mb-3 text-sm font-semibold text-[var(--relay-text)]">
              {t('settings.sourceSummary')}
            </h3>
            <dl className="grid grid-cols-3 gap-3 text-sm">
              {(['ENABLED', 'DISABLED', 'UNCONFIGURED'] as const).map(
                (mode) => (
                  <div key={mode}>
                    <dt className="text-[var(--relay-muted)]">
                      {t(`apps.sourceMode.${mode}`)}
                    </dt>
                    <dd className="mt-1 font-semibold text-[var(--relay-text)]">
                      {sourceSummary[mode]}
                    </dd>
                  </div>
                ),
              )}
            </dl>
          </div>
          <div>
            <h3 className="mb-3 text-sm font-semibold text-[var(--relay-text)]">
              {t('settings.senderSummary')}
            </h3>
            <dl className="grid grid-cols-2 gap-3 text-sm">
              {(
                [
                  ['sms_code', 'senders.subscription.smsCode'],
                  ['sms_plain', 'senders.subscription.smsPlain'],
                  ['app_notify', 'senders.subscription.appNotify'],
                  ['call_notify', 'senders.subscription.callNotify'],
                ] as const
              ).map(([subscription, labelKey]) => (
                <div key={subscription}>
                  <dt className="text-[var(--relay-muted)]">{t(labelKey)}</dt>
                  <dd className="mt-1 font-semibold text-[var(--relay-text)]">
                    {senderSummary[subscription]}
                  </dd>
                </div>
              ))}
            </dl>
          </div>
        </div>
      </SurfaceCard>

      <SurfaceCard
        title={t('settings.cloudTitle')}
        subtitle={t('settings.cloudSubtitle', {
          revision: config?.revision ?? 0,
        })}
      >
        <div className="space-y-3 text-sm text-[#4f6038]">
          <div>
            {selectedDeviceId
              ? `${t('records.deviceBadge', { deviceId: selectedDeviceId })} · ${devices.find((device) => device.id === selectedDeviceId)?.deviceName ?? t('common.unknown')}`
              : t('common.none')}
          </div>
          <div>
            {config
              ? `pending commands: ${config.pendingCommands.length}`
              : t('common.none')}
          </div>
          <div>
            {config
              ? `updated: ${new Date(config.updatedAt).toLocaleString()}`
              : t('common.none')}
          </div>
          <div>{t('settings.remoteDescription')}</div>
        </div>
      </SurfaceCard>

      <SurfaceCard
        title={t('appearance.title')}
        subtitle={t('appearance.description')}
      >
        <div
          className="relay-segmented"
          role="group"
          aria-label={t('appearance.title')}
        >
          {(['system', 'light', 'dark'] as const).map((choice) => (
            <button
              key={choice}
              type="button"
              aria-pressed={appearance === choice}
              className={
                appearance === choice
                  ? 'relay-segment relay-segment-active'
                  : 'relay-segment'
              }
              onClick={() => setAppearance(choice)}
            >
              {t(`appearance.${choice}`)}
            </button>
          ))}
        </div>
      </SurfaceCard>

      <SurfaceCard
        title={t('settings.accountTitle')}
        subtitle={`${t('settings.accountSubtitle')} (${username})`}
      >
        <div className="grid gap-3 md:grid-cols-2">
          <input
            className="relay-input"
            type="password"
            placeholder={t('settings.accountCurrentPassword')}
            value={currentPassword}
            onChange={(event) => setCurrentPassword(event.target.value)}
          />
          <input
            className="relay-input"
            type="password"
            placeholder={t('settings.accountNewPassword')}
            value={newPassword}
            onChange={(event) => setNewPassword(event.target.value)}
          />
        </div>
        <div className="mt-4">
          <ActionButton
            tone="primary"
            disabled={saving || !currentPassword || !newPassword}
            onClick={() => {
              setNotice('')
              void apiClient
                .changePassword(currentPassword, newPassword)
                .then(() => {
                  setCurrentPassword('')
                  setNewPassword('')
                  setNotice(t('settings.accountPasswordUpdated'))
                })
                .catch((err) => {
                  setError(
                    err instanceof Error ? err.message : t('common.saveFailed'),
                  )
                })
            }}
          >
            {t('settings.accountSavePassword')}
          </ActionButton>
        </div>
      </SurfaceCard>
    </PageShell>
  )
}
