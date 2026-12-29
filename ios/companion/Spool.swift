// SPDX-License-Identifier: GPL-3.0-or-later

// The spool: the notify tweak (xinyiosnotify >= 0.4.0) appends captured app
// notifications as JSON lines to Documents/xinyi-spool.jsonl inside THIS
// app's own container, then launches us suspended. Nothing crosses the
// sandbox boundary beyond that file: the tweak never sees tokens, we never
// grant it access to anything else.
//
// Draining rules (0.5.2, shared protocol with the route B daemon, see
// tweak/daemon/main.m):
//   - claim any work item by renaming it to
//       <name>.processing-<consumer>-<epoch>-<rand>
//     (the rename is atomic vs the tweak's O_APPEND: the next append simply
//     creates a fresh file at the original path),
//   - parse and ingest each line into the Inbox (durable inbox.json first),
//   - delete the claimed file; pending uploads survive a process death,
//   - a file we could not even read is requeued as <spool>.retry-<epoch>,
//   - abandoned work is fair game: processing-* (ours or the daemon's) older
//     than 5 min, retry-* older than 2 min, and the legacy 0.5.1 ".draining"
//     name are all re-claimable here and by the daemon.
// We claim the live spool immediately (we are route A, the primary
// consumer); the daemon defers to us for its first 60 s of youth.
// Triggers: launch (including suspended launches), a repeating timer while
// the process lives, and manual drain calls.

import Foundation

struct SpoolLine: Decodable {
  let kind: String?
  let bundle: String?
  let title: String?
  let body: String?
  let at: Double?
}

@MainActor
final class SpoolWatcher {
  static let shared = SpoolWatcher()

  private let fileURL: URL
  private var docsURL: URL { fileURL.deletingLastPathComponent() }
  private var timer: Timer?
  private weak var inboxRef: Inbox?
  private weak var syncRef: SyncController?

  private init() {
    let docs = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0]
    fileURL = docs.appendingPathComponent("xinyi-spool.jsonl")
  }

  func attach(inbox: Inbox, sync: SyncController) {
    inboxRef = inbox
    syncRef = sync
  }

  /// Idempotent: start (or restart) the keep-alive drain timer.
  func startDraining() {
    debugLog("startDraining")
    drain()
    guard timer == nil else { return }
    // 15 s is enough: captures arrive batched and uploads are idempotent
    // upserts. A suspended launch DOES run this timer (measured on the
    // iDroid guest: suspended cold starts execute code and timers fire),
    // so wake-ups are covered by both the launch-time drain and the timer.
    timer = Timer.scheduledTimer(withTimeInterval: 15, repeats: true) { _ in
      Task { @MainActor in SpoolWatcher.shared.drain() }
    }
  }

  /// Ongoing diagnostics: what the watcher actually sees, written next to
  /// the spool so a host-side adb read audits route A from outside the
  /// sandbox. Kept on purpose - on iDroid devices it is the only
  /// app-side evidence surface (the daemon keeps a sibling log).
  private func debugLog(_ msg: String) {
    let url = docsURL.appendingPathComponent("spool-debug.log")
    let line = "\(Date()) \(msg)\n"
    guard let data = line.data(using: .ascii) else { return }
    if let h = try? FileHandle(forWritingTo: url) {
      h.seekToEndOfFile()
      h.write(data)
      try? h.close()
    } else {
      try? data.write(to: url)
    }
  }

  func drain() {
    let fm = FileManager.default
    let now = Date()
    var candidates: [URL] = []
    if fm.fileExists(atPath: fileURL.path) {
      candidates.append(fileURL)
    }
    // Stranded work from either consumer (thresholds per the shared protocol).
    let spoolName = fileURL.lastPathComponent
    for name in (try? fm.contentsOfDirectory(atPath: docsURL.path)) ?? [] {
      let age: TimeInterval
      if let attrs = try? fm.attributesOfItem(atPath: docsURL.appendingPathComponent(name).path),
         let modified = attrs[.modificationDate] as? Date {
        age = now.timeIntervalSince(modified)
      } else {
        continue
      }
      let url = docsURL.appendingPathComponent(name)
      if name.hasPrefix("\(spoolName).retry-"), age >= 120 {
        candidates.append(url)
      } else if name.hasPrefix("\(spoolName).processing-"), age >= 300 {
        candidates.append(url)
      } else if name == "\(spoolName).draining", age >= 300 {  // 0.5.1 leftover
        candidates.append(url)
      }
    }
    debugLog("drain candidates=\(candidates.map(\.lastPathComponent))")
    for candidate in candidates {
      let claimed = fileURL.appendingPathExtension(
        "processing-app-\(Int(now.timeIntervalSince1970))-\(UUID().uuidString.prefix(6))")
      do {
        try fm.moveItem(at: candidate, to: claimed)
      } catch {
        continue  // the daemon (or another drain) claimed it first
      }
      process(claimed: claimed, fm: fm)
    }
  }

  /// Ingest a claimed file into the Inbox, then delete it; unreadable files
  /// are requeued as retry-* so neither consumer silently eats them.
  private func process(claimed: URL, fm: FileManager) {
    guard let data = try? Data(contentsOf: claimed) else {
      let retry = fileURL.appendingPathExtension("retry-\(Int(Date().timeIntervalSince1970))")
      try? fm.moveItem(at: claimed, to: retry)
      debugLog("read failed for \(claimed.lastPathComponent), requeued")
      return
    }
    var ingested = 0
    for raw in data.split(separator: 0x0A) {
      guard let line = try? JSONDecoder().decode(SpoolLine.self, from: Data(raw)) else {
        continue
      }
      guard let body = line.body, !body.isEmpty else { continue }
      let isApp = (line.kind ?? "app") == "app"
      let fresh = SmsIngest.message(
        sender: line.title ?? "",
        content: body,
        receivedAt: line.at.map { Date(timeIntervalSince1970: $0) },
        isApp: isApp,
        bundle: line.bundle ?? "",
        source: "spool")
      if inboxRef?.ingest(fresh) == true { ingested += 1 }
    }
    try? fm.removeItem(at: claimed)
    debugLog("processed \(claimed.lastPathComponent) ingested=\(ingested)")
    if ingested > 0, let inbox = inboxRef, let sync = syncRef {
      sync.sync(settings: ServerSettings.shared, inbox: inbox)
    }
  }
}
