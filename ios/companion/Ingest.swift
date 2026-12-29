// SPDX-License-Identifier: GPL-3.0-or-later

// The ingest pipeline: parse xinyi-relay://ingest deep links into structured
// SMS records, dedup them, and keep them in the app's data container.
//
// The links come from the notify tweak (SMS-shaped captures, iOS 13+) or
// from the Shortcuts automation "When I receive a message" (iOS 17+, runs
// unattended). Both hand raw text into a URL query sloppily and may drop
// raw UTF-8, so parsing is lenient on purpose.

import Foundation
import CryptoKit

struct IngestedSms: Identifiable, Codable, Equatable {
  let id: String
  let sender: String
  let content: String
  var receivedAt: Date?
  let ingestedAt: Date
  var duplicateCount: Int
  /// "deeplink" (deep-link launch: tweak or Shortcuts), "spool" (the
  /// tweak file drained by route A) or "debug" (the canned buttons).
  var source: String?
  /// Set once the backend has accepted this row (records:batch upserts on it).
  var uploadedAt: Date?
  /// "sms" (default) or "app": kind=app deep links (the tweak's non-SMS
  /// capture) upload as recordType app_notify, like the Android listener.
  var kind: String?
  /// Bundle id of the notifying app for kind=app rows (wire packageName).
  var bundle: String?

  var isAppNotification: Bool { kind == "app" }
  /// Row header: SMS shows the sender; app rows show the app, falling back
  /// to the notification title when the tweak had neither.
  var displaySender: String {
    guard isAppNotification else { return sender }
    if !sender.isEmpty { return sender }
    return bundle?.split(separator: ".").last.map(String.init) ?? bundle ?? "应用"
  }
}

enum SmsIngest {
  /// Builds the structured row shared by every ingest path (deep link, spool,
  /// debug button). The dedup id is a function of (sender, content, minute
  /// bucket, kind, bundle) ONLY, so the same notification arriving over both
  /// the spool and a fallback deep link collapses into one row.
  static func message(sender: String, content: String, receivedAt: Date?,
                      isApp: Bool, bundle: String, source: String) -> IngestedSms {
    let now = Date()
    // The dedup key buckets by minute: one SMS delivered twice by flaky
    // automations lands in the same bucket, two different codes never collide.
    let bucket = receivedAt.map { Int($0.timeIntervalSince1970 / 60) }
      ?? Int(now.timeIntervalSince1970 / 60)
    var material = "\(sender)\u{1F}\(content)\u{1F}\(bucket)"
    if isApp { material = "app\u{1F}\(bundle)\u{1F}" + material }
    let digest = SHA256.hash(data: Data(material.utf8))
    let id = digest.compactMap { String(format: "%02x", $0) }.prefix(16).joined()
    return IngestedSms(id: id, sender: sender, content: content,
                       receivedAt: receivedAt, ingestedAt: now, duplicateCount: 0,
                       source: source,
                       kind: isApp ? "app" : nil,
                       bundle: isApp && !bundle.isEmpty ? bundle : nil)
  }

  /// Accepts `xinyi-relay://ingest?sender=…&content=…&receivedAt=<epoch-ms>`,
  /// plus `kind=app&bundle=<id>` for app-notification captures from the notify
  /// tweak (absent kind = SMS). `body`/`message` are accepted as aliases of
  /// `content`; unknown keys are ignored.
  static func message(from url: URL, source: String) -> IngestedSms? {
    guard url.scheme == "xinyi-relay", url.host == "ingest" else { return nil }
    var sender = ""
    var content = ""
    var receivedAt: Date?
    var kind = ""
    var bundle = ""
    for (key, value) in lenientQuery(url) {
      switch key {
      case "sender": sender = value
      case "content", "body", "message": content = value
      case "receivedAt", "time":
        if let ms = Double(value) { receivedAt = Date(timeIntervalSince1970: ms / 1000) }
      case "kind": kind = value.lowercased()
      case "bundle", "packageName": bundle = value
      default: break
      }
    }
    guard !content.isEmpty else { return nil }
    return message(sender: sender, content: content, receivedAt: receivedAt,
                   isApp: kind == "app", bundle: bundle, source: source)
  }

  static func lenientQuery(_ url: URL) -> [(String, String)] {
    if let components = URLComponents(url: url, resolvingAgainstBaseURL: false),
       let items = components.queryItems {
      return items.map { ($0.name, $0.value ?? "") }
    }
    // URLComponents gives up on raw non-ASCII: split by hand.
    guard let query = url.absoluteString.split(separator: "?", maxSplits: 1)
      .dropFirst().first else { return [] }
    return query.split(separator: "&").compactMap { pair in
      let kv = pair.split(separator: "=", maxSplits: 1, omittingEmptySubsequences: false)
        .map(String.init)
      guard kv.count == 2 else { return nil }
      return (kv[0], kv[1].removingPercentEncoding ?? kv[1])
    }
  }
}

/// The inbox the UI renders: a JSON file under Application Support, so a
/// process death never loses what the automation already delivered.
@MainActor
final class Inbox: ObservableObject {
  static let shared = Inbox()

  @Published private(set) var messages: [IngestedSms] = []
  private let fileURL: URL

  init() {
    let dir = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
    try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
    fileURL = dir.appendingPathComponent("inbox.json")
    load()
  }

  @discardableResult
  func ingest(_ url: URL, source: String = "deeplink") -> Bool {
    guard let fresh = SmsIngest.message(from: url, source: source) else { return false }
    return ingest(fresh)
  }

  /// Shared dedup path for every source (deep link, spool, debug button).
  /// Returns true only when a new row was added; a same-id capture that only
  /// bumps duplicateCount returns false, so spool drain logs count real adds
  /// and a duplicate does not trigger a pointless sync round.
  @discardableResult
  func ingest(_ fresh: IngestedSms) -> Bool {
    if let seen = messages.firstIndex(where: { $0.id == fresh.id }) {
      messages[seen].duplicateCount += 1
      save()
      return false
    }
    messages.append(fresh)
    if messages.count > 2000 { messages.removeFirst(messages.count - 2000) }
    save()
    return true
  }

  var pendingUploads: [IngestedSms] { messages.filter { $0.uploadedAt == nil } }

  func markUploaded(ids: Set<String>) {
    let now = Date()
    for index in messages.indices where ids.contains(messages[index].id) {
      messages[index].uploadedAt = now
    }
    save()
  }

  func delete(_ message: IngestedSms) {
    messages.removeAll { $0.id == message.id }
    save()
  }

  func clear() {
    messages.removeAll()
    save()
  }

  private func load() {
    guard let data = try? Data(contentsOf: fileURL),
          let stored = try? JSONDecoder().decode([IngestedSms].self, from: data) else { return }
    messages = stored
  }

  private func save() {
    guard let data = try? JSONEncoder().encode(messages) else { return }
    try? data.write(to: fileURL, options: .atomic)
  }
}
