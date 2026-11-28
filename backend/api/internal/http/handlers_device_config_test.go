package http

import (
	"bytes"
	"context"
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
	"time"

	"github.com/magisk317/xinyi-relay/backend/api/internal/realtime"
	"github.com/magisk317/xinyi-relay/backend/api/internal/store"
)

type deviceConfigFakeStore struct {
	panicStore
	state          store.DeviceConfigState
	stateErr       error
	command        store.DeviceConfigCommand
	commandErr     error
	ackCommand     store.DeviceConfigCommand
	ackErr         error
	logs           []store.DeviceConfigAuditLog
	logsErr        error
	pendingActions []store.DeviceAction
	actionsErr     error
}

func TestHandleDeviceConfigCommandsMapsMissingScheduledTaskCapability(t *testing.T) {
	s := &Server{
		store: deviceConfigFakeStore{commandErr: store.ErrDeviceCapabilityMissing},
		hub:   realtime.NewHub(),
	}
	requestBody := `{"baseRevision":4,"summary":"scheduled_tasks:update","mutation":{"operations":[{"type":"replace_scheduled_tasks","tasks":[]}]}}`
	req := httptest.NewRequest(http.MethodPost, "/api/v1/devices/7/config/commands", bytes.NewBufferString(requestBody))
	req.Header.Set("X-CSRF-Token", "expected")
	rec := httptest.NewRecorder()

	s.handleDeviceConfigCommands(rec, req, authContext{
		Kind:    authKindSession,
		User:    store.User{ID: 9},
		Session: store.Session{CSRFToken: "expected"},
	}, 7)

	if rec.Code != http.StatusConflict || !bytes.Contains(rec.Body.Bytes(), []byte("device_capability_required")) {
		t.Fatalf("expected device_capability_required conflict, got %d: %s", rec.Code, rec.Body.String())
	}
}

func TestScheduledTaskMutationValidatesCronBoundsAndSimSlotRange(t *testing.T) {
	validTask := `{"syncId":"550e8400-e29b-41d4-a716-446655440000","taskType":"sms","cronExpression":"*/5 0-23 * * 0,7","simSlot":2,"mobiles":"10086","content":"hello","status":1}`
	if !isValidScheduledTaskMutation(json.RawMessage("[" + validTask + "]")) {
		t.Fatal("expected a valid five-field cron expression and sim slot 2 to pass")
	}
	invalidCron := []string{
		"60 * * * *",
		"0 24 * * *",
		"0 0 0 * *",
		"0 0 * 13 *",
		"0 0 * * 8",
		"0 0 10-2 * *",
		"0 0 */0 * *",
	}
	for _, cron := range invalidCron {
		task := strings.Replace(validTask, "*/5 0-23 * * 0,7", cron, 1)
		if isValidScheduledTaskMutation(json.RawMessage("[" + task + "]")) {
			t.Errorf("expected invalid cron %q to be rejected", cron)
		}
	}
}

func TestHandleDeviceConfigCommandsMapsOfflineScheduledTaskTarget(t *testing.T) {
	s := &Server{
		store: deviceConfigFakeStore{commandErr: store.ErrDeviceOffline},
		hub:   realtime.NewHub(),
	}
	requestBody := `{"baseRevision":4,"summary":"scheduled_tasks:update","mutation":{"operations":[{"type":"replace_scheduled_tasks","tasks":[]}]}}`
	req := httptest.NewRequest(http.MethodPost, "/api/v1/devices/7/config/commands", bytes.NewBufferString(requestBody))
	req.Header.Set("X-CSRF-Token", "expected")
	rec := httptest.NewRecorder()

	s.handleDeviceConfigCommands(rec, req, authContext{
		Kind:    authKindSession,
		User:    store.User{ID: 9},
		Session: store.Session{CSRFToken: "expected"},
	}, 7)

	if rec.Code != http.StatusConflict || !bytes.Contains(rec.Body.Bytes(), []byte("device_offline")) {
		t.Fatalf("expected device_offline conflict, got %d: %s", rec.Code, rec.Body.String())
	}
}

func TestHandleAgentHeartbeatAcceptsIanaTimeZone(t *testing.T) {
	fake := &heartbeatFakeStore{}
	s := &Server{store: fake, hub: realtime.NewHub()}
	req := httptest.NewRequest(
		http.MethodPost,
		"/api/v1/agent/heartbeat",
		bytes.NewBufferString(`{"appVersion":"1.0","localAddresses":[],"capabilities":{},"timeZone":"Asia/Shanghai"}`),
	)
	rec := httptest.NewRecorder()

	s.handleAgentHeartbeat(rec, req, authContext{
		Kind:   authKindDevice,
		Device: store.Device{ID: 7, UserID: 9},
	})

	if rec.Code != http.StatusOK {
		t.Fatalf("expected 200 for IANA timezone heartbeat, got %d: %s", rec.Code, rec.Body.String())
	}
	if fake.timeZone != "Asia/Shanghai" {
		t.Fatalf("stored heartbeat timezone = %q, want Asia/Shanghai", fake.timeZone)
	}
}

func TestHandleAgentHeartbeatRejectsNonIanaTimeZone(t *testing.T) {
	s := &Server{store: &heartbeatFakeStore{}, hub: realtime.NewHub()}
	req := httptest.NewRequest(
		http.MethodPost,
		"/api/v1/agent/heartbeat",
		bytes.NewBufferString(`{"appVersion":"1.0","localAddresses":[],"capabilities":{},"timeZone":"GMT+08:00"}`),
	)
	rec := httptest.NewRecorder()

	s.handleAgentHeartbeat(rec, req, authContext{
		Kind:   authKindDevice,
		Device: store.Device{ID: 7, UserID: 9},
	})

	if rec.Code != http.StatusBadRequest || !bytes.Contains(rec.Body.Bytes(), []byte("invalid_time_zone")) {
		t.Fatalf("expected invalid_time_zone, got %d: %s", rec.Code, rec.Body.String())
	}
}

type heartbeatFakeStore struct {
	panicStore
	timeZone string
}

func (f *heartbeatFakeStore) UpdateDeviceHeartbeat(_ context.Context, _ int64, _ string, _, _ json.RawMessage, timeZone string) error {
	f.timeZone = timeZone
	return nil
}

func TestHandleDeviceConfigCommandsPostQueuesScheduledTasks(t *testing.T) {
	s := &Server{
		store: deviceConfigFakeStore{
			command: store.DeviceConfigCommand{
				ID:             12,
				BaseRevision:   4,
				TargetRevision: 5,
				Mutation:       json.RawMessage(`{"operations":[{"type":"replace_scheduled_tasks","tasks":[]}]}`),
				Status:         store.DeviceConfigCommandStatusPending,
				CreatedAt:      time.Unix(1_700_000_100, 0).UTC(),
				UpdatedAt:      time.Unix(1_700_000_100, 0).UTC(),
			},
		},
		hub: realtime.NewHub(),
	}
	requestBody := `{"baseRevision":4,"summary":"scheduled_tasks:update","mutation":{"operations":[{"type":"replace_scheduled_tasks","tasks":[]}]}}`
	req := httptest.NewRequest(http.MethodPost, "/api/v1/devices/7/config/commands", bytes.NewBufferString(requestBody))
	req.Header.Set("X-CSRF-Token", "expected")
	rec := httptest.NewRecorder()

	s.handleDeviceConfigCommands(rec, req, authContext{
		Kind:    authKindSession,
		User:    store.User{ID: 9},
		Session: store.Session{CSRFToken: "expected"},
	}, 7)

	if rec.Code != http.StatusCreated {
		t.Fatalf("expected 201 for scheduled task command, got %d: %s", rec.Code, rec.Body.String())
	}
}

func (f deviceConfigFakeStore) GetDeviceConfigState(context.Context, int64, int64) (store.DeviceConfigState, error) {
	return f.state, f.stateErr
}

func (f deviceConfigFakeStore) CreateDeviceConfigCommand(context.Context, int64, int64, int64, json.RawMessage, string, string, int64) (store.DeviceConfigCommand, error) {
	return f.command, f.commandErr
}

func (f deviceConfigFakeStore) ListDeviceConfigAuditLogs(context.Context, int64, int64, int32, int32) ([]store.DeviceConfigAuditLog, error) {
	return f.logs, f.logsErr
}

func (f deviceConfigFakeStore) AckDeviceConfigCommand(context.Context, int64, int64, int64, int64, string, string, json.RawMessage, string, int64) (store.DeviceConfigCommand, error) {
	return f.ackCommand, f.ackErr
}

func (f deviceConfigFakeStore) ListPendingDeviceActions(context.Context, int64, int64) ([]store.DeviceAction, error) {
	return f.pendingActions, f.actionsErr
}

func TestHandleDeviceConfigGet(t *testing.T) {
	s := &Server{
		store: deviceConfigFakeStore{
			state: store.DeviceConfigState{
				DeviceID:  7,
				Revision:  4,
				Snapshot:  json.RawMessage(`{"senders":[]}`),
				UpdatedAt: time.Unix(1_700_000_000, 0).UTC(),
			},
		},
	}

	req := httptest.NewRequest(http.MethodGet, "/api/v1/devices/7/config", nil)
	rec := httptest.NewRecorder()
	s.handleDeviceConfig(rec, req, authContext{User: store.User{ID: 9}}, 7)

	if rec.Code != http.StatusOK {
		t.Fatalf("expected 200, got %d", rec.Code)
	}
	var resp deviceConfigStateResponse
	if err := json.Unmarshal(rec.Body.Bytes(), &resp); err != nil {
		t.Fatalf("decode response: %v", err)
	}
	if resp.DeviceID != 7 || resp.Revision != 4 {
		t.Fatalf("unexpected response: %+v", resp)
	}
}

func TestHandleDeviceConfigCommandsPostRequiresCSRF(t *testing.T) {
	s := &Server{store: deviceConfigFakeStore{}, hub: realtime.NewHub()}
	req := httptest.NewRequest(
		http.MethodPost,
		"/api/v1/devices/7/config/commands",
		bytes.NewBufferString(`{"baseRevision":4,"summary":"apps:update","mutation":{"operations":[]}}`),
	)
	rec := httptest.NewRecorder()

	s.handleDeviceConfigCommands(
		rec,
		req,
		authContext{
			Kind:    authKindSession,
			User:    store.User{ID: 9},
			Session: store.Session{CSRFToken: "expected"},
		},
		7,
	)

	if rec.Code != http.StatusForbidden {
		t.Fatalf("expected 403, got %d", rec.Code)
	}
}

func TestHandleDeviceConfigCommandsPostQueuesCommand(t *testing.T) {
	s := &Server{
		store: deviceConfigFakeStore{
			command: store.DeviceConfigCommand{
				ID:             11,
				BaseRevision:   4,
				TargetRevision: 5,
				Mutation:       json.RawMessage(`{"operations":[{"type":"replace_senders","senders":[]}]}`),
				Summary:        "apps:update",
				ActorType:      "web_session",
				ActorID:        9,
				Status:         store.DeviceConfigCommandStatusPending,
				CreatedAt:      time.Unix(1_700_000_100, 0).UTC(),
				UpdatedAt:      time.Unix(1_700_000_100, 0).UTC(),
			},
		},
		hub: realtime.NewHub(),
	}

	req := httptest.NewRequest(
		http.MethodPost,
		"/api/v1/devices/7/config/commands",
		bytes.NewBufferString(`{"baseRevision":4,"summary":"apps:update","mutation":{"operations":[{"type":"replace_senders","senders":[]}]}}`),
	)
	req.Header.Set("X-CSRF-Token", "expected")
	rec := httptest.NewRecorder()

	s.handleDeviceConfigCommands(
		rec,
		req,
		authContext{
			Kind:    authKindSession,
			User:    store.User{ID: 9},
			Session: store.Session{CSRFToken: "expected"},
		},
		7,
	)

	if rec.Code != http.StatusCreated {
		t.Fatalf("expected 201, got %d", rec.Code)
	}
	var resp deviceConfigCommandItem
	if err := json.Unmarshal(rec.Body.Bytes(), &resp); err != nil {
		t.Fatalf("decode response: %v", err)
	}
	if resp.ID != 11 || resp.TargetRevision != 5 || resp.Status != store.DeviceConfigCommandStatusPending {
		t.Fatalf("unexpected response: %+v", resp)
	}
}

func TestHandleDeviceConfigCommandsPostRejectsLegacyReplaceRoot(t *testing.T) {
	s := &Server{store: deviceConfigFakeStore{}, hub: realtime.NewHub()}
	req := httptest.NewRequest(
		http.MethodPost,
		"/api/v1/devices/7/config/commands",
		bytes.NewBufferString(`{"baseRevision":4,"summary":"legacy","mutation":{"operations":[{"type":"replace_root","snapshot":{"senders":[]}}]}}`),
	)
	req.Header.Set("X-CSRF-Token", "expected")
	rec := httptest.NewRecorder()

	s.handleDeviceConfigCommands(
		rec,
		req,
		authContext{
			Kind:    authKindSession,
			User:    store.User{ID: 9},
			Session: store.Session{CSRFToken: "expected"},
		},
		7,
	)

	if rec.Code != http.StatusBadRequest {
		t.Fatalf("expected 400, got %d", rec.Code)
	}
	if !bytes.Contains(rec.Body.Bytes(), []byte("unsupported_config_mutation")) {
		t.Fatalf("expected unsupported_config_mutation error, got %s", rec.Body.String())
	}
}

func TestControlPlaneMutationRequiresCompleteVersionTwoSnapshot(t *testing.T) {
	validMutation := json.RawMessage(`{"operations":[{"type":"replace_control_plane","controlPlane":{"schemaVersion":2,"moduleEnabled":true,"verificationFeaturesEnabled":true,"externalDeliveryEnabled":false,"categories":{"smsCode":"OFF","smsPlain":"LOCAL_ONLY","appNotify":"FORWARD","callStart":"OFF","callFinal":"LOCAL_ONLY"}}}]}`)
	if !isSupportedDeviceConfigMutation(validMutation) {
		t.Fatal("expected a complete v2 control-plane replacement to be supported")
	}

	invalidMutations := []struct {
		name string
		json string
	}{
		{
			name: "wrong schema version",
			json: strings.Replace(string(validMutation), `"schemaVersion":2`, `"schemaVersion":1`, 1),
		},
		{
			name: "missing global gate",
			json: strings.Replace(string(validMutation), `,"externalDeliveryEnabled":false`, "", 1),
		},
		{
			name: "missing category",
			json: strings.Replace(string(validMutation), `,"callFinal":"LOCAL_ONLY"`, "", 1),
		},
		{
			name: "unknown category mode",
			json: strings.Replace(string(validMutation), `"smsCode":"OFF"`, `"smsCode":"ON"`, 1),
		},
		{
			name: "legacy gate field",
			json: strings.Replace(string(validMutation), `"moduleEnabled":true`, `"moduleEnabled":true,"messageTypeGates":{}`, 1),
		},
	}
	for _, testCase := range invalidMutations {
		t.Run(testCase.name, func(t *testing.T) {
			if isSupportedDeviceConfigMutation(json.RawMessage(testCase.json)) {
				t.Fatalf("expected malformed control-plane mutation to be rejected: %s", testCase.json)
			}
		})
	}
}

func TestSenderAndDeviceAppMutationsValidateRequiredFieldsAndEnums(t *testing.T) {
	validSender := `{"id":1,"type":4,"name":"Webhook","jsonSetting":"{}","status":1,"subscriptions":["sms_code","sms_plain","app_notify","call_notify"]}`
	validApp := `{"packageName":"com.example.app","blocked":false,"sourceMode":"ENABLED","notifyTemplate":""}`
	validMutations := []string{
		`{"operations":[{"type":"replace_senders","senders":[` + validSender + `]}]}`,
		`{"operations":[{"type":"replace_device_apps","deviceId":7,"apps":[` + validApp + `]}]}`,
		`{"operations":[{"type":"replace_senders","senders":[]}]}`,
		`{"operations":[{"type":"replace_device_apps","deviceId":7,"apps":[]}]}`,
	}
	for _, mutation := range validMutations {
		if !isSupportedDeviceConfigMutation(json.RawMessage(mutation)) {
			t.Errorf("expected valid mutation to be supported: %s", mutation)
		}
	}

	invalidMutations := []struct {
		name     string
		mutation string
	}{
		{
			name:     "sender missing subscriptions",
			mutation: `{"operations":[{"type":"replace_senders","senders":[{"id":1,"type":4,"name":"Webhook","jsonSetting":"{}","status":1}]}]}`,
		},
		{
			name:     "sender invalid subscription",
			mutation: `{"operations":[{"type":"replace_senders","senders":[{"id":1,"type":4,"name":"Webhook","jsonSetting":"{}","status":1,"subscriptions":["sms","legacy"]}]}]}`,
		},
		{
			name:     "sender invalid status type",
			mutation: `{"operations":[{"type":"replace_senders","senders":[{"id":1,"type":4,"name":"Webhook","jsonSetting":"{}","status":"1","subscriptions":[]}]}]}`,
		},
		{
			name:     "device app missing source mode",
			mutation: `{"operations":[{"type":"replace_device_apps","deviceId":7,"apps":[{"packageName":"com.example.app","blocked":false,"notifyTemplate":""}]}]}`,
		},
		{
			name:     "device app invalid source mode",
			mutation: `{"operations":[{"type":"replace_device_apps","deviceId":7,"apps":[{"packageName":"com.example.app","blocked":false,"sourceMode":"FORWARD","notifyTemplate":""}]}]}`,
		},
		{
			name:     "device app invalid package name type",
			mutation: `{"operations":[{"type":"replace_device_apps","deviceId":7,"apps":[{"packageName":7,"blocked":false,"sourceMode":"ENABLED","notifyTemplate":""}]}]}`,
		},
		{
			name:     "device id must be positive integer",
			mutation: `{"operations":[{"type":"replace_device_apps","deviceId":0,"apps":[]}]}`,
		},
	}
	for _, testCase := range invalidMutations {
		t.Run(testCase.name, func(t *testing.T) {
			if isSupportedDeviceConfigMutation(json.RawMessage(testCase.mutation)) {
				t.Fatalf("expected invalid mutation to be rejected: %s", testCase.mutation)
			}
		})
	}
}

func TestHandleAgentConfigCommandsAckRejectsUnsupportedStatus(t *testing.T) {
	s := &Server{
		store: deviceConfigFakeStore{
			ackErr: store.ErrUnsupportedCommandStatus,
		},
		hub: realtime.NewHub(),
	}
	req := httptest.NewRequest(
		http.MethodPost,
		"/api/v1/agent/config/commands:ack",
		bytes.NewBufferString(`{"commandId":11,"status":"ignored","appliedRevision":4,"mirrorContent":{}}`),
	)
	rec := httptest.NewRecorder()

	s.handleAgentConfigCommandsAck(
		rec,
		req,
		authContext{
			Kind:   authKindDevice,
			Device: store.Device{ID: 7, UserID: 9},
		},
	)

	if rec.Code != http.StatusBadRequest {
		t.Fatalf("expected 400, got %d", rec.Code)
	}
	if !bytes.Contains(rec.Body.Bytes(), []byte("unsupported command status")) {
		t.Fatalf("expected unsupported command status error, got %s", rec.Body.String())
	}
}

func TestHandleAgentConfigCommandsPullIncludesPendingActions(t *testing.T) {
	s := &Server{
		store: deviceConfigFakeStore{
			state: store.DeviceConfigState{
				DeviceID:  7,
				Revision:  4,
				Snapshot:  json.RawMessage(`{"senders":[]}`),
				UpdatedAt: time.Unix(1_700_000_000, 0).UTC(),
			},
			pendingActions: []store.DeviceAction{
				{
					ID:        21,
					UserID:    9,
					DeviceID:  7,
					Action:    store.DeviceActionSetRingerMode,
					Params:    json.RawMessage(`{"mode":"silent"}`),
					ActorType: "web_session",
					ActorID:   9,
					Status:    store.DeviceActionStatusPending,
					CreatedAt: time.Unix(1_700_000_200, 0).UTC(),
					UpdatedAt: time.Unix(1_700_000_200, 0).UTC(),
				},
			},
		},
	}

	req := httptest.NewRequest(
		http.MethodPost,
		"/api/v1/agent/config/commands:pull",
		bytes.NewBufferString(`{"localRevision":4}`),
	)
	rec := httptest.NewRecorder()

	s.handleAgentConfigCommandsPull(
		rec,
		req,
		authContext{Kind: authKindDevice, Device: store.Device{ID: 7, UserID: 9}},
	)

	if rec.Code != http.StatusOK {
		t.Fatalf("expected 200, got %d", rec.Code)
	}
	var resp agentConfigCommandsPullResponse
	if err := json.Unmarshal(rec.Body.Bytes(), &resp); err != nil {
		t.Fatalf("decode response: %v", err)
	}
	if len(resp.PendingActions) != 1 {
		t.Fatalf("expected 1 pending action, got %+v", resp)
	}
	if resp.PendingActions[0].ID != 21 || resp.PendingActions[0].Action != store.DeviceActionSetRingerMode {
		t.Fatalf("unexpected pending action: %+v", resp.PendingActions[0])
	}
}
