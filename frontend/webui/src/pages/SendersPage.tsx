import { useEffect, useMemo, useState } from 'react'
import { SenderFieldEditor } from '../SenderFieldEditor'
import { SenderActiveScheduleEditor } from '../SenderActiveScheduleEditor'
import { buildReplaceSendersMutation } from '../../../shared/configMutations'
import { useDeviceConfig } from '../deviceConfig'
import { useRealtimeFeed } from '../realtime'
import { trackEvent } from '../analytics'
import { translateSenderType, useI18n } from '../i18n'
import {
  buildSenderDraftJson,
  nextSenderId,
  normalizeSnapshotSender,
  resolveSenderJsonForTypeChange,
} from '../senderDefaults'
import { buildDefaultSenderActiveSchedule } from '../../../shared/senderActiveSchedule'
import { supportsDeviceConfigV2 } from '../../../shared/controlPlane'
import {
  ActionButton,
  EmptyCard,
  ErrorBanner,
  LoadingCard,
  MetricCard,
  PageShell,
  RelayBadge,
  RelaySelect,
  SurfaceCard,
  ToggleRow,
} from '../template'
import type { SnapshotSender } from '../types'

const SENDER_TYPE_OPTIONS = [
  3, 4, 5, 9, 13, 7, 16, 18, 19, 20, 21, 22, 23, 11, 10, 0, 12, 1, 2, 6, 8, 14,
  15,
]
const SENDER_SUBSCRIPTIONS = [
  { id: 'sms_code', labelKey: 'senders.subscription.smsCode' },
  { id: 'sms_plain', labelKey: 'senders.subscription.smsPlain' },
  { id: 'app_notify', labelKey: 'senders.subscription.appNotify' },
  { id: 'call_notify', labelKey: 'senders.subscription.callNotify' },
] as const

export function SendersPage() {
  const { t, locale } = useI18n()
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
  const [draft, setDraft] = useState(() => ({
    name: '',
    type: 4,
    jsonSetting: buildSenderDraftJson(4),
    activeSchedule: buildDefaultSenderActiveSchedule(),
  }))

  useEffect(() => {
    queueMicrotask(() => {
      void refreshConfig().catch(() => {})
    })
  }, [refreshConfig])

  const senderTypeOptions = useMemo(
    () =>
      SENDER_TYPE_OPTIONS.map((value) => ({
        value,
        label: translateSenderType(value, t),
      })),
    [t],
  )

  const senders = root?.senders ?? []
  const rules = root?.rules ?? []
  const selectedDevice = devices.find(
    (device) => device.id === selectedDeviceId,
  )
  const deviceConfigV2 = supportsDeviceConfigV2(selectedDevice?.capabilities)
  const enabledCount = senders.filter((item) => item.status === 1).length
  const appNotifyCount = senders.filter(
    (item) => item.status === 1 && item.subscriptions.includes('app_notify'),
  ).length

  const actions = (
    <div className="flex flex-wrap items-center gap-3">
      <RelayBadge tone={connected ? 'success' : 'warning'}>
        {connected ? t('common.liveConnected') : t('common.liveReconnecting')}
      </RelayBadge>
      <ActionButton
        onClick={() => {
          trackEvent('refresh', { page: 'senders' })
          void refreshConfig().catch(() => {})
        }}
      >
        {t('senders.refresh')}
      </ActionButton>
    </div>
  )

  async function persistSenders(
    nextSenders: SnapshotSender[],
    removedSenderId?: number,
  ) {
    if (!root) return
    try {
      await queueMutation(
        buildReplaceSendersMutation(
          nextSenders.map(normalizeSnapshotSender),
          removedSenderId != null ? [removedSenderId] : [],
        ),
        'senders:update',
      )
    } catch {
      // queueMutation already updates UI state and error.
    }
  }

  if (loading && !root && !error) {
    return (
      <PageShell
        title={t('senders.title')}
        description={t('senders.description')}
        badge={t('senders.title')}
        actions={actions}
      >
        <LoadingCard
          title={t('senders.loadingTitle')}
          message={t('senders.loadingMessage')}
        />
      </PageShell>
    )
  }

  return (
    <PageShell
      title={t('senders.title')}
      description={t('senders.remoteDescription')}
      badge={t('senders.title')}
      actions={actions}
    >
      <ErrorBanner message={error} />

      <div className="grid gap-4 md:grid-cols-3">
        <MetricCard
          title={t('senders.metric.total')}
          value={senders.length}
          helper={t('senders.metric.totalHelper')}
        />
        <MetricCard
          title={t('senders.metric.enabled')}
          value={enabledCount}
          tone="success"
          helper={t('senders.metric.enabledHelper')}
        />
        <MetricCard
          title={t('senders.metric.appNotify')}
          value={appNotifyCount}
          tone="info"
          helper={t('senders.metric.appNotifyHelper')}
        />
      </div>

      <fieldset
        disabled={!deviceConfigV2 || saving}
        className="min-w-0 border-0 p-0"
      >
        <SurfaceCard
          title={t('senders.newTitle')}
          subtitle={t('senders.newSubtitle')}
        >
          <div className="grid gap-3 md:grid-cols-2">
            <input
              className="relay-input"
              placeholder={t('senders.namePlaceholder')}
              value={draft.name}
              onChange={(event) =>
                setDraft((prev) => ({ ...prev, name: event.target.value }))
              }
            />
            <RelaySelect
              value={String(draft.type)}
              options={senderTypeOptions.map((option) => ({
                value: String(option.value),
                label: option.label,
              }))}
              onChange={(event) => {
                const nextType = Number(event)
                setDraft((prev) => {
                  return {
                    ...prev,
                    type: nextType,
                    jsonSetting: resolveSenderJsonForTypeChange(
                      prev.type,
                      nextType,
                      prev.jsonSetting,
                    ),
                  }
                })
              }}
            />
            <div className="md:col-span-2">
              <SenderFieldEditor
                type={draft.type}
                jsonSetting={draft.jsonSetting}
                locale={locale}
                onLiveChange={(jsonSetting) =>
                  setDraft((prev) => ({ ...prev, jsonSetting }))
                }
              />
            </div>
            <div className="md:col-span-2">
              <SenderActiveScheduleEditor
                schedule={draft.activeSchedule}
                locale={locale}
                onChange={(activeSchedule) =>
                  setDraft((prev) => ({ ...prev, activeSchedule }))
                }
              />
            </div>
          </div>
          <div className="mt-4">
            <ActionButton
              tone="primary"
              disabled={saving || !deviceConfigV2}
              onClick={() => {
                if (!root) return
                if (!draft.name.trim()) {
                  setError(t('common.nameRequired'))
                  return
                }
                const nextSender: SnapshotSender = {
                  id: nextSenderId(senders),
                  type: draft.type,
                  name: draft.name.trim(),
                  jsonSetting: draft.jsonSetting,
                  activeSchedule: draft.activeSchedule,
                  status: 1,
                  subscriptions: ['sms_code', 'sms_plain', 'app_notify'],
                }
                void persistSenders([nextSender, ...senders]).then(() => {
                  setDraft({
                    name: '',
                    type: draft.type,
                    jsonSetting: buildSenderDraftJson(draft.type),
                    activeSchedule: buildDefaultSenderActiveSchedule(),
                  })
                })
              }}
            >
              {saving ? t('common.saving') : t('senders.create')}
            </ActionButton>
          </div>
        </SurfaceCard>
      </fieldset>

      {!senders.length ? (
        <EmptyCard
          title={t('senders.emptyTitle')}
          message={t('senders.emptyMessage')}
        />
      ) : (
        <div className="space-y-4">
          {senders.map((item) => {
            const relatedRuleCount = rules.filter(
              (rule) => rule.senderId === item.id,
            ).length
            return (
              <SurfaceCard
                key={`${item.id}-${config?.revision ?? 0}`}
                className="bg-white/96"
              >
                <div className="mb-4 flex items-start justify-between gap-3">
                  <div>
                    <div className="font-medium text-[#243115]">
                      {item.name}
                    </div>
                    <div className="mt-1 flex flex-wrap gap-2">
                      <RelayBadge tone="accent">
                        {translateSenderType(item.type, t)}
                      </RelayBadge>
                      <RelayBadge
                        tone={item.status === 1 ? 'success' : 'warning'}
                      >
                        {item.status === 1
                          ? t('common.enabled')
                          : t('common.disabled')}
                      </RelayBadge>
                      <RelayBadge>
                        {t('senders.linkedRules', { count: relatedRuleCount })}
                      </RelayBadge>
                    </div>
                  </div>
                  <ActionButton
                    tone="danger"
                    className="px-3 py-2 text-xs"
                    disabled={!deviceConfigV2 || saving}
                    onClick={() => {
                      if (!window.confirm(t('common.confirmDeleteSender')))
                        return
                      void persistSenders(
                        senders.filter((sender) => sender.id !== item.id),
                        item.id,
                      )
                    }}
                  >
                    {t('common.delete')}
                  </ActionButton>
                </div>

                {item.type === 20 ? (
                  <fieldset
                    disabled={!deviceConfigV2 || saving}
                    className="min-w-0 border-0 p-0"
                  >
                    <ToggleRow
                      label={t('common.enabled')}
                      checked={item.status === 1}
                      disabled={saving}
                      onChange={(value) => {
                        void persistSenders(
                          senders.map((sender) =>
                            sender.id === item.id
                              ? { ...sender, status: value ? 1 : 0 }
                              : sender,
                          ),
                        )
                      }}
                    />
                  </fieldset>
                ) : (
                  <fieldset
                    disabled={!deviceConfigV2 || saving}
                    className="min-w-0 border-0 p-0"
                  >
                    <div className="grid gap-3 md:grid-cols-2">
                      <input
                        className="relay-input"
                        defaultValue={item.name}
                        onBlur={(event) => {
                          const value = event.target.value.trim()
                          if (value === item.name || !value) return
                          void persistSenders(
                            senders.map((sender) =>
                              sender.id === item.id
                                ? { ...sender, name: value }
                                : sender,
                            ),
                          )
                        }}
                      />
                      <RelaySelect
                        value={String(item.type)}
                        options={senderTypeOptions.map((option) => ({
                          value: String(option.value),
                          label: option.label,
                        }))}
                        onChange={(event) => {
                          const value = Number(event)
                          void persistSenders(
                            senders.map((sender) =>
                              sender.id === item.id
                                ? {
                                    ...sender,
                                    type: value,
                                    jsonSetting: resolveSenderJsonForTypeChange(
                                      sender.type,
                                      value,
                                      sender.jsonSetting,
                                    ),
                                  }
                                : sender,
                            ),
                          )
                        }}
                      />
                    </div>

                    <div className="mt-4 grid gap-3 md:grid-cols-2 xl:grid-cols-5">
                      <ToggleRow
                        label={t('common.enabled')}
                        checked={item.status === 1}
                        disabled={saving}
                        onChange={(value) => {
                          void persistSenders(
                            senders.map((sender) =>
                              sender.id === item.id
                                ? { ...sender, status: value ? 1 : 0 }
                                : sender,
                            ),
                          )
                        }}
                      />
                      {SENDER_SUBSCRIPTIONS.map(({ id, labelKey }) => (
                        <ToggleRow
                          key={id}
                          label={t(labelKey)}
                          checked={item.subscriptions.includes(id)}
                          disabled={saving}
                          onChange={(value) => {
                            const subscriptions = value
                              ? [...item.subscriptions, id]
                              : item.subscriptions.filter(
                                  (subscription) => subscription !== id,
                                )
                            void persistSenders(
                              senders.map((sender) =>
                                sender.id === item.id
                                  ? { ...sender, subscriptions }
                                  : sender,
                              ),
                            )
                          }}
                        />
                      ))}
                    </div>

                    <div className="mt-4">
                      <SenderActiveScheduleEditor
                        schedule={item.activeSchedule}
                        locale={locale}
                        onChange={(activeSchedule) => {
                          void persistSenders(
                            senders.map((sender) =>
                              sender.id === item.id
                                ? { ...sender, activeSchedule }
                                : sender,
                            ),
                          )
                        }}
                      />
                    </div>

                    <div className="mt-4">
                      <SenderFieldEditor
                        type={item.type}
                        jsonSetting={item.jsonSetting}
                        locale={locale}
                        onCommit={(jsonSetting) => {
                          if (jsonSetting === item.jsonSetting) return
                          void persistSenders(
                            senders.map((sender) =>
                              sender.id === item.id
                                ? { ...sender, jsonSetting }
                                : sender,
                            ),
                          )
                        }}
                      />
                    </div>
                  </fieldset>
                )}
              </SurfaceCard>
            )
          })}
        </div>
      )}
    </PageShell>
  )
}
