import { describe, expect, it } from 'bun:test'
import {
  effectiveCategoryMode,
  summarizeSources,
  summarizeSubscriptions,
  supportsDeviceConfigV2,
} from '../../../shared/controlPlane'

const snapshot = {
  schemaVersion: 2 as const,
  moduleEnabled: true,
  verificationFeaturesEnabled: true,
  externalDeliveryEnabled: true,
  categories: {
    smsCode: 'FORWARD' as const,
    smsPlain: 'LOCAL_ONLY' as const,
    appNotify: 'OFF' as const,
    callStart: 'FORWARD' as const,
    callFinal: 'LOCAL_ONLY' as const,
  },
}

describe('effective control-plane modes', () => {
  it('requires the selected device to advertise the v2 config protocol', () => {
    expect(supportsDeviceConfigV2({ deviceConfigV2: true })).toBe(true)
    expect(supportsDeviceConfigV2({ deviceConfigV2: false })).toBe(false)
    expect(supportsDeviceConfigV2({ deviceConfigV2: 'true' })).toBe(false)
    expect(supportsDeviceConfigV2({})).toBe(false)
    expect(supportsDeviceConfigV2(null)).toBe(false)
  })

  it('turns every category off when the module is disabled', () => {
    const disabled = { ...snapshot, moduleEnabled: false }

    for (const category of Object.keys(snapshot.categories) as Array<
      keyof typeof snapshot.categories
    >) {
      expect(effectiveCategoryMode(disabled, category)).toBe('OFF')
    }
  })

  it('turns code processing off when verification features are disabled', () => {
    const disabled = { ...snapshot, verificationFeaturesEnabled: false }

    expect(effectiveCategoryMode(disabled, 'smsCode')).toBe('OFF')
    expect(effectiveCategoryMode(disabled, 'smsPlain')).toBe('LOCAL_ONLY')
  })

  it('downgrades forwarding to local-only when external delivery is disabled', () => {
    const disabled = { ...snapshot, externalDeliveryEnabled: false }

    expect(effectiveCategoryMode(disabled, 'smsCode')).toBe('LOCAL_ONLY')
    expect(effectiveCategoryMode(disabled, 'smsPlain')).toBe('LOCAL_ONLY')
    expect(effectiveCategoryMode(disabled, 'appNotify')).toBe('OFF')
  })

  it('returns configured modes when no global gate overrides them', () => {
    expect(effectiveCategoryMode(snapshot, 'smsCode')).toBe('FORWARD')
    expect(effectiveCategoryMode(snapshot, 'callFinal')).toBe('LOCAL_ONLY')
  })

  it('summarizes source states and enabled sender subscriptions', () => {
    expect(
      summarizeSources([
        {
          packageName: 'a',
          blocked: false,
          sourceMode: 'ENABLED',
          notifyTemplate: '',
        },
        {
          packageName: 'b',
          blocked: false,
          sourceMode: 'DISABLED',
          notifyTemplate: '',
        },
        {
          packageName: 'c',
          blocked: false,
          sourceMode: 'UNCONFIGURED',
          notifyTemplate: '',
        },
      ]),
    ).toEqual({ ENABLED: 1, DISABLED: 1, UNCONFIGURED: 1 })

    expect(
      summarizeSubscriptions([
        {
          id: 1,
          type: 4,
          name: 'One',
          jsonSetting: '{}',
          status: 1,
          subscriptions: ['sms_code', 'call_notify'],
        },
        {
          id: 2,
          type: 4,
          name: 'Two',
          jsonSetting: '{}',
          status: 1,
          subscriptions: ['app_notify'],
        },
        {
          id: 3,
          type: 4,
          name: 'Three',
          jsonSetting: '{}',
          status: 0,
          subscriptions: ['sms_code', 'sms_plain'],
        },
      ]),
    ).toEqual({ sms_code: 1, sms_plain: 0, app_notify: 1, call_notify: 1 })
  })
})
