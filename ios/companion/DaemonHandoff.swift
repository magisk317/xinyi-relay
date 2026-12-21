// SPDX-License-Identifier: GPL-3.0-or-later

// Route B handoff: the root daemon (tweak package >= 0.5.0,
// /var/jb/Library/LaunchDaemons/io.github.magisk317.xinyiosnotifyd) uploads
// our spool directly when a suspended launch never landed. It needs exactly
// what we keep in the keychain + UserDefaults - the server base and the
// device token - so we mirror them into Documents/xinyi-daemon.json (0600)
// on bind and address edits, and remove the file on unbind.
//
// Trust boundary: the file lives inside OUR container and the daemon is
// root; anyone who can read it already owns the device. The tweak itself
// still never sees credentials (see Spool.swift's header).

import Foundation

@MainActor
enum DaemonHandoff {
  private static var fileURL: URL {
    FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0]
      .appendingPathComponent("xinyi-daemon.json")
  }

  /// (Re)write the handoff for the current settings; unbind state removes it.
  static func update() {
    let settings = ServerSettings.shared
    guard let base = settings.normalizedBaseURL, let token = settings.token else {
      remove()
      return
    }
    let payload: [String: Any] = [
      "schema": 1,
      "serverBase": base.absoluteString,
      "deviceToken": token,
      "writtenAt": Date().timeIntervalSince1970,
    ]
    guard let data = try? JSONSerialization.data(withJSONObject: payload) else { return }
    remove()  // .atomic-style rewrite without leaving the old token readable
    try? data.write(to: fileURL)
    try? FileManager.default.setAttributes([.posixPermissions: 0o600],
                                           ofItemAtPath: fileURL.path)
  }

  static func remove() {
    try? FileManager.default.removeItem(at: fileURL)
  }
}
