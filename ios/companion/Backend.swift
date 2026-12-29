// SPDX-License-Identifier: GPL-3.0-or-later

// The server half of the companion: the app binds as one more agent device of
// the Go backend (see backend/API_OVERVIEW.md) with platform "ios" and pushes
// its inbox through the same /agent/records:batch the Android agent uses.
// No new endpoint was needed: eventId is our local dedup id and the backend
// upserts on (deviceId, eventId), which makes every retry idempotent.

import Foundation
import Security
import UIKit

// The smscode-core rule engine, compiled for iOS through Kotlin Multiplatform
// (see smscode-core :rule, packaged as a static SmsCodeRules framework). The
// build script links it when the framework is present; without it the app
// still builds and uploads, just always as sms_plain.
#if canImport(SmsCodeRules)
import SmsCodeRules
#endif

enum BackendError: LocalizedError {
  case badURL
  case http(Int, String)

  var errorDescription: String? {
    switch self {
    case .badURL: return "服务器地址无法识别"
    case .http(let status, let detail): return "服务器返回 HTTP \(status) \(detail)"
    }
  }
}

enum KeychainStore {
  private static let service = "io.github.magisk317.xinyi.relay.ios.backend"

  static func read(_ account: String) -> String? {
    let query: [String: Any] = [
      kSecClass as String: kSecClassGenericPassword,
      kSecAttrService as String: service,
      kSecAttrAccount as String: account,
      kSecReturnData as String: true,
      kSecMatchLimit as String: kSecMatchLimitOne,
    ]
    var item: CFTypeRef?
    guard SecItemCopyMatching(query as CFDictionary, &item) == errSecSuccess,
          let data = item as? Data else { return nil }
    return String(data: data, encoding: .utf8)
  }

  @discardableResult
  static func write(_ value: String, _ account: String) -> Bool {
    delete(account)
    let query: [String: Any] = [
      kSecClass as String: kSecClassGenericPassword,
      kSecAttrService as String: service,
      kSecAttrAccount as String: account,
      kSecValueData as String: Data(value.utf8),
    ]
    return SecItemAdd(query as CFDictionary, nil) == errSecSuccess
  }

  static func delete(_ account: String) {
    let query: [String: Any] = [
      kSecClass as String: kSecClassGenericPassword,
      kSecAttrService as String: service,
      kSecAttrAccount as String: account,
    ]
    SecItemDelete(query as CFDictionary)
  }
}

/// Wire shapes mirroring backend/api/internal/http/types.go.
enum BackendAPI {
  struct RegisterResponse: Decodable {
    let userId: Int
    let deviceId: Int
    let deviceToken: String
  }

  struct RecordWire: Encodable {
    let eventId: String
    let recordType: String
    let sender: String
    let body: String
    let smsCode: String
    let packageName: String
    let msgType: Int
    let callType: Int
    let occurredAt: String
    let metadata: [String: String]
  }

  static let appVersion: String = {
    let info = Bundle.main.infoDictionary
    let name = info?["CFBundleShortVersionString"] as? String ?? "0"
    let build = info?["CFBundleVersion"] as? String ?? "0"
    return "\(name)+\(build)"
  }()

  static func register(base: URL, bindCode: String,
                       deviceName: String, deviceModel: String) async throws -> RegisterResponse {
    let payload: [String: String] = [
      "bindCode": bindCode,
      "deviceName": deviceName,
      "deviceModel": deviceModel,
      "platform": "ios",
      "appVersion": appVersion,
    ]
    let body = try JSONSerialization.data(withJSONObject: payload)
    let (raw, _) = try await rawPost(base.appendingPathComponent("api/v1/agent/register"),
                                     body: body, bearer: nil)
    return try JSONDecoder().decode(RegisterResponse.self, from: raw)
  }

  static func heartbeat(base: URL, token: String) async throws {
    let payload: [String: String] = [
      "appVersion": appVersion,
      "timeZone": TimeZone.current.identifier,
    ]
    let body = try JSONSerialization.data(withJSONObject: payload)
    _ = try await rawPost(base.appendingPathComponent("api/v1/agent/heartbeat"),
                          body: body, bearer: token)
  }

  static func upload(base: URL, token: String, records: [RecordWire]) async throws {
    // One Codable envelope end to end: JSONSerialization refuses the Data a
    // JSONEncoder produces ("Invalid type in JSON write"), so the batch never
    // mixes encoders.
    struct BatchPayload: Encodable {
      let records: [RecordWire]
      let replaceExisting: Bool
    }
    let body = try JSONEncoder().encode(BatchPayload(records: records, replaceExisting: false))
    _ = try await rawPost(base.appendingPathComponent("api/v1/agent/records:batch"),
                          body: body, bearer: token)
  }

  private static func rawPost(_ url: URL, body: Data, bearer: String?) async throws -> (Data, HTTPURLResponse) {
    var request = URLRequest(url: url)
    request.httpMethod = "POST"
    request.setValue("application/json", forHTTPHeaderField: "Content-Type")
    if let bearer { request.setValue("Bearer \(bearer)", forHTTPHeaderField: "Authorization") }
    request.httpBody = body
    request.timeoutInterval = 20
    let (data, response) = try await URLSession.shared.data(for: request)
    guard let http = response as? HTTPURLResponse else {
      throw BackendError.http(-1, "非 HTTP 响应")
    }
    guard (200..<300).contains(http.statusCode) else {
      let detail = String(data: data.prefix(200), encoding: .utf8) ?? ""
      throw BackendError.http(http.statusCode, detail)
    }
    return (data, http)
  }
}

/// What the user sees and edits: server address + bound-agent state. The
/// device token never touches UserDefaults; it lives in the keychain.
@MainActor
final class ServerSettings: ObservableObject {
  static let shared = ServerSettings()

  @Published var serverAddress: String {
    didSet {
      UserDefaults.standard.set(serverAddress, forKey: "server.address")
      DaemonHandoff.update()  // route B daemon follows the address live
    }
  }
  @Published private(set) var deviceId: Int = 0
  @Published private(set) var bound: Bool = false

  private static let tokenAccount = "deviceToken"

  init() {
    serverAddress = UserDefaults.standard.string(forKey: "server.address") ?? ""
    deviceId = UserDefaults.standard.integer(forKey: "server.deviceId")
    bound = KeychainStore.read(Self.tokenAccount) != nil
  }

  var token: String? { KeychainStore.read(Self.tokenAccount) }

  /// The Web console hands out `xinyi-relay://bind?code=…&base_url=…` as a
  /// QR/link; `server` is accepted as an alias. Offering only prefills the
  /// Settings form; binding still needs the user's tap, so a webpage that
  /// opens the scheme cannot enroll devices silently.
  @Published var pendingBindCode: String = ""

  func offerBind(from url: URL) {
    for (key, value) in SmsIngest.lenientQuery(url) {
      switch key {
      case "server", "base_url": serverAddress = value
      case "code", "bindCode": pendingBindCode = value
      default: break
      }
    }
  }

  var normalizedBaseURL: URL? {
    var raw = serverAddress.trimmingCharacters(in: .whitespacesAndNewlines)
    if raw.isEmpty { return nil }
    if !raw.contains("://") { raw = "https://" + raw }
    guard let url = URL(string: raw), let host = url.host, !host.isEmpty else { return nil }
    return url
  }

  func bind(code: String) async throws {
    guard let base = normalizedBaseURL else { throw BackendError.badURL }
    let response = try await BackendAPI.register(
      base: base,
      bindCode: code.trimmingCharacters(in: .whitespaces),
      deviceName: UIDevice.current.name,
      deviceModel: UIDevice.current.model
    )
    guard KeychainStore.write(response.deviceToken, Self.tokenAccount) else {
      throw BackendError.http(-1, "钥匙串写入失败，无法保存设备令牌")
    }
    deviceId = response.deviceId
    bound = true
    DaemonHandoff.update()  // the daemon may take over uploads from here on
  }

  func unbind() {
    KeychainStore.delete(Self.tokenAccount)
    UserDefaults.standard.set(0, forKey: "server.deviceId")
    deviceId = 0
    bound = false
    pendingBindCode = ""
    DaemonHandoff.remove()  // cut the daemon's transport off with the token
  }
}

/// Pushes pending inbox rows; failures are shown in Settings and retried on
/// the next trigger (new message, reopen, bind, or the manual button).
@MainActor
final class SyncController: ObservableObject {
  static let shared = SyncController()

  @Published var syncing = false
  @Published var lastError: String?
  @Published var lastSyncAt: Date?

  func sync(settings: ServerSettings, inbox: Inbox) {
    guard !syncing, settings.bound,
          let base = settings.normalizedBaseURL, let token = settings.token else { return }
    syncing = true
    Task { @MainActor in
      defer { syncing = false }
      do {
        try await BackendAPI.heartbeat(base: base, token: token)
        let pending = inbox.pendingUploads
        if !pending.isEmpty {
          let formatter = ISO8601DateFormatter()
          try await BackendAPI.upload(base: base, token: token, records: pending.map { message in
            // App notifications follow the Android NLS vocabulary: the engine
            // runs with APP_NOTIFICATION source kind, but the row stays
            // app_notify (recordType from msgType 1, RemoteAgentRepository).
            let isApp = message.isAppNotification
            #if canImport(SmsCodeRules)
            // Same shared engine as the Android agent: the notification keyword
            // vocabulary decides the code identically per platform. Ingested
            // Shortcuts captures are SMS by origin; tweak app captures carry
            // the bundle id as package and the banner title as sender.
            let source = SmsCodeParseSource(
              packageName: isApp ? (message.bundle?.isEmpty == false ? message.bundle : nil) : nil,
              sender: message.sender.isEmpty ? nil : message.sender,
              title: isApp ? (message.sender.isEmpty ? nil : message.sender) : nil,
              channelId: nil,
              sourceKind: isApp ? .appNotification : .sms
            )
            let smsCode = NotificationSmsCodeRules.shared
              .extractCode(content: message.content, source: source)
            #else
            let smsCode = ""
            #endif
            var metadata: [String: String] = ["source": message.source ?? "unknown"]
            if isApp, let bundle = message.bundle, !bundle.isEmpty {
              metadata["company"] = bundle  // desktop app badge (RecordMetadata)
            }
            return BackendAPI.RecordWire(
              eventId: message.id,
              recordType: isApp ? "app_notify" : (smsCode.isEmpty ? "sms_plain" : "sms_code"),
              sender: message.sender,
              body: message.content,
              smsCode: smsCode,
              packageName: isApp ? (message.bundle ?? "") : "",
              msgType: isApp ? 1 : 0,
              callType: 0,
              occurredAt: formatter.string(from: message.receivedAt ?? message.ingestedAt),
              metadata: metadata
            )
          })
          inbox.markUploaded(ids: Set(pending.map(\.id)))
        }
        lastSyncAt = Date()
        lastError = nil
      } catch {
        lastError = error.localizedDescription
      }
    }
  }
}
