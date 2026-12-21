// SPDX-License-Identifier: GPL-3.0-or-later

// Xinyi Companion for iOS: the iPhone's collection endpoint of xinyi-relay.
//
// Two ingest paths feed the inbox:
//   1. Shortcuts automation / tweak deep link:
//        xinyi-relay://ingest?sender=…&content=…&receivedAt=<epoch-ms>
//   2. Spool file written by the notify tweak inside our own container
//      (see Spool.swift), drained on launch - which is what lets a SUSPENDED
//      (zero-foreground) launch from the tweak still capture and upload.
// Both persist via Inbox (see Ingest.swift) then upload as an agent device
// (see Backend.swift).

import SwiftUI

final class LaunchDelegate: NSObject, UIApplicationDelegate {
  func application(_ application: UIApplication,
                   didFinishLaunchingWithOptions launchOptions:
                     [UIApplication.LaunchOptionsKey: Any]? = nil) -> Bool {
    // Runs on EVERY process start, including suspended launches where no
    // scene ever activates: drain the spool first, upload next.
    SpoolWatcher.shared.attach(inbox: Inbox.shared, sync: SyncController.shared)
    SpoolWatcher.shared.startDraining()
    // Insurance for devices bound before 0.5.2 (which never wrote the file):
    // every launch re-establishes the route B handoff if we are bound.
    DaemonHandoff.update()
    return true
  }
}

@main
struct XinyiCompanionApp: App {
  @UIApplicationDelegateAdaptor(LaunchDelegate.self) private var launchDelegate
  @StateObject private var inbox = Inbox.shared
  @StateObject private var settings = ServerSettings.shared
  @StateObject private var sync = SyncController.shared

  init() {
    // Runs before the first scene renders; covers the case where the
    // delegate callback ordering differs, startDraining is idempotent.
    SpoolWatcher.shared.attach(inbox: Inbox.shared, sync: SyncController.shared)
    SpoolWatcher.shared.startDraining()
  }

  var body: some Scene {
    WindowGroup {
      ContentView()
        .environmentObject(inbox)
        .environmentObject(settings)
        .environmentObject(sync)
        .onOpenURL { url in
          if url.scheme == "xinyi-relay", url.host == "bind" {
            settings.offerBind(from: url)
          } else {
            inbox.ingest(url)
          }
        }
    }
  }
}
