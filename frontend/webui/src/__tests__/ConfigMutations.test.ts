import { describe, expect, it } from 'bun:test'
import { normalizeConfigRoot } from '../../../shared/configRoot'
import {
  applyMutationBatchToConfigRoot,
  buildReplaceControlPlaneMutation,
  buildReplaceDeviceAppsMutation,
  buildReplaceSendersMutation,
} from '../../../shared/configMutations'

describe('shared config mutations', () => {
  it('normalizes legacy sender and app source fields from old mirrors', () => {
    const root = normalizeConfigRoot({
      senders: [
        {
          id: 1,
          type: 4,
          name: 'Legacy',
          jsonSetting: '{}',
          status: 1,
          receiveCode: 1,
          receiveNonCode: 1,
          receiveAppNotify: 0,
          receiveCallNotify: 0,
        },
      ],
      rules: [],
      smsCodeRules: [],
      notifyRoutes: [],
      forwardFilters: [],
      deviceAppInfos: {
        '1': [
          {
            packageName: 'com.enabled',
            blocked: false,
            forwarding: true,
            forwardingConfigured: true,
          },
          {
            packageName: 'com.disabled',
            blocked: false,
            forwarding: false,
            forwardingConfigured: true,
          },
          {
            packageName: 'com.unconfigured',
            blocked: false,
            forwarding: false,
            forwardingConfigured: false,
          },
        ],
      },
    })

    expect(root.senders[0]?.subscriptions).toEqual(['sms_code', 'sms_plain'])
    expect(root.senders[0]).not.toHaveProperty('receiveCode')
    expect(root.deviceAppInfos?.['1']?.map((app) => app.sourceMode)).toEqual([
      'ENABLED',
      'DISABLED',
      'UNCONFIGURED',
    ])
    expect(root.deviceAppInfos?.['1']?.[0]).not.toHaveProperty('forwarding')
    expect(root).not.toHaveProperty('controlPlane')
  })

  it('replace_senders prunes sender-scoped relations', () => {
    const next = applyMutationBatchToConfigRoot(
      {
        senders: [
          {
            id: 1,
            type: 4,
            name: 'Old',
            jsonSetting: '{}',
            status: 1,
            subscriptions: ['sms_code'],
          },
          {
            id: 2,
            type: 4,
            name: 'Keep',
            jsonSetting: '{}',
            status: 1,
            subscriptions: ['sms_plain'],
          },
        ],
        rules: [
          {
            id: 1,
            type: 'sms',
            filed: 'f',
            check: 'is',
            value: 'v',
            senderId: 1,
            title: 'r1',
          },
          {
            id: 2,
            type: 'sms',
            filed: 'f',
            check: 'is',
            value: 'v',
            senderId: 2,
            title: 'r2',
          },
        ],
        notifyRoutes: [
          { id: 1, scope: 1, packageName: 'a', senderId: 1, updateTime: 1 },
          { id: 2, scope: 1, packageName: 'b', senderId: 2, updateTime: 1 },
        ],
        forwardFilters: [
          {
            id: 1,
            msgType: 'sms',
            scopeType: 'package',
            scopeKey: 'a',
            senderId: 1,
            policy: 'allow',
            matchMode: 'contains',
            pattern: 'x',
            enabled: 1,
            updateTime: 1,
          },
          {
            id: 2,
            msgType: 'sms',
            scopeType: 'package',
            scopeKey: 'b',
            senderId: 2,
            policy: 'allow',
            matchMode: 'contains',
            pattern: 'y',
            enabled: 1,
            updateTime: 1,
          },
        ],
        smsCodeRules: [],
        deviceAppInfos: {},
      },
      buildReplaceSendersMutation(
        [
          {
            id: 2,
            type: 4,
            name: 'Keep',
            jsonSetting: '{}',
            status: 1,
            subscriptions: ['sms_plain'],
          },
        ],
        [1],
      ),
    )

    expect(next.senders).toHaveLength(1)
    expect(next.senders[0]?.id).toBe(2)
    expect(next.rules).toHaveLength(1)
    expect(next.rules[0]?.senderId).toBe(2)
    expect(next.notifyRoutes).toHaveLength(1)
    expect(next.notifyRoutes[0]?.senderId).toBe(2)
    expect(next.forwardFilters).toHaveLength(1)
    expect(next.forwardFilters[0]?.senderId).toBe(2)
  })

  it('replace_control_plane atomically replaces the canonical snapshot and preserves other config', () => {
    const previousControlPlane = {
      schemaVersion: 2 as const,
      moduleEnabled: true,
      verificationFeaturesEnabled: true,
      externalDeliveryEnabled: true,
      categories: {
        smsCode: 'FORWARD' as const,
        smsPlain: 'LOCAL_ONLY' as const,
        appNotify: 'OFF' as const,
        callStart: 'OFF' as const,
        callFinal: 'OFF' as const,
      },
    }
    const nextControlPlane = {
      ...previousControlPlane,
      externalDeliveryEnabled: false,
      categories: {
        ...previousControlPlane.categories,
        smsCode: 'LOCAL_ONLY' as const,
      },
    }
    const next = applyMutationBatchToConfigRoot(
      {
        controlPlane: previousControlPlane,
        senders: [],
        rules: [],
        notifyRoutes: [],
        forwardFilters: [],
        smsCodeRules: [],
      },
      buildReplaceControlPlaneMutation(nextControlPlane),
    )

    expect(next.controlPlane).toEqual(nextControlPlane)
    expect(next.senders).toEqual([])
    expect(buildReplaceControlPlaneMutation(nextControlPlane)).toEqual({
      operations: [
        { type: 'replace_control_plane', controlPlane: nextControlPlane },
      ],
    })
  })

  it('replace_device_apps updates only the targeted device app catalog', () => {
    const next = applyMutationBatchToConfigRoot(
      {
        senders: [],
        rules: [],
        notifyRoutes: [],
        forwardFilters: [],
        smsCodeRules: [],
        deviceAppInfos: {
          '1': [
            {
              packageName: 'com.keep',
              blocked: false,
              sourceMode: 'ENABLED',
              notifyTemplate: '',
            },
          ],
          '2': [
            {
              packageName: 'com.old',
              blocked: false,
              sourceMode: 'UNCONFIGURED',
              notifyTemplate: '',
            },
          ],
        },
      },
      buildReplaceDeviceAppsMutation(2, [
        {
          packageName: 'com.new',
          blocked: false,
          sourceMode: 'DISABLED',
          notifyTemplate: '',
        },
      ]),
    )

    const deviceAppInfos = next.deviceAppInfos ?? {}
    expect(deviceAppInfos['1']).toEqual([
      {
        packageName: 'com.keep',
        blocked: false,
        sourceMode: 'ENABLED',
        notifyTemplate: '',
      },
    ])
    expect(deviceAppInfos['2']).toEqual([
      {
        packageName: 'com.new',
        blocked: false,
        sourceMode: 'DISABLED',
        notifyTemplate: '',
      },
    ])
  })

  it('rejects legacy whole-root replacement in typed mutation previews', () => {
    expect(() =>
      applyMutationBatchToConfigRoot(
        {
          senders: [],
          rules: [],
          notifyRoutes: [],
          forwardFilters: [],
          smsCodeRules: [],
          deviceAppInfos: {},
        },
        {
          operations: [
            {
              type: 'replace_root',
              snapshot: { senders: [] },
            },
          ],
        } as never,
      ),
    ).toThrow(/Unsupported config mutation operation/)
  })
})
