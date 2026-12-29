// SPDX-License-Identifier: GPL-3.0-or-later

import SwiftUI
import UIKit
import UserNotifications

struct ContentView: View {
  @EnvironmentObject private var inbox: Inbox
  @EnvironmentObject private var settings: ServerSettings
  @EnvironmentObject private var sync: SyncController
  private enum Tab: Hashable { case inbox, settings }
  @State private var tab: Tab = .inbox

  var body: some View {
    TabView(selection: $tab) {
      InboxView()
        .tabItem { Label("收件箱", systemImage: "tray.full") }
        .tag(Tab.inbox)
      SettingsView()
        .tabItem { Label("设置", systemImage: "gearshape") }
        .tag(Tab.settings)
    }
    // A bind link handed to the app jumps to Settings with the form filled.
    .onChange(of: settings.pendingBindCode) { _, code in
      if !code.isEmpty { tab = .settings }
    }
    // Re-runs whenever the device binding or the pending count moves:
    // bind, a new deep link, or a successful upload all nudge it.
    .task(id: "\(settings.deviceId)-\(inbox.pendingUploads.count)") {
      sync.sync(settings: settings, inbox: inbox)
    }
  }
}

/// A canned link runs the same parser as a real automation would;
/// percent-encoded so URL(string:) accepts it.
func cannedSmsURL() -> URL? {
  let allowed = CharacterSet.alphanumerics.union(CharacterSet(charactersIn: "-._~"))
  let body = "【中国电信】测试短信：验证码 123456，5 分钟内有效。"
  guard let encoded = body.addingPercentEncoding(withAllowedCharacters: allowed) else { return nil }
  return URL(string: "xinyi-relay://ingest?sender=10086&content=\(encoded)")
}

struct InboxView: View {
  @EnvironmentObject private var inbox: Inbox
  private static let stamp: DateFormatter = {
    let f = DateFormatter()
    f.dateFormat = "MM-dd HH:mm"
    return f
  }()

  var body: some View {
    NavigationStack {
      Group {
        if inbox.messages.isEmpty {
          ContentUnavailableView {
            Label("等待第一条短信", systemImage: "tray")
          } description: {
            Text("在快捷指令中新建个人自动化：「收到短信时」→「打开 URL」\nxinyi-relay://ingest?sender=…&content=…\n也可以到「设置」页注入一条测试短信。")
          } actions: {
            Button("注入一条测试短信") { injectSample() }
              .buttonStyle(.bordered)
          }
        } else {
          List {
            ForEach(inbox.messages.reversed()) { message in row(message) }
          }
          .listStyle(.plain)
        }
      }
      .navigationTitle("信驿 Relay")
      .toolbar {
        ToolbarItem(placement: .topBarTrailing) {
          Text("\(inbox.messages.count)").monospacedDigit().foregroundStyle(.secondary)
        }
      }
    }
  }

  private func row(_ message: IngestedSms) -> some View {
    VStack(alignment: .leading, spacing: 4) {
      HStack {
        Text(message.displaySender.isEmpty ? "未知号码" : message.displaySender).font(.headline)
        if message.isAppNotification {
          Text("应用")
            .font(.caption2.weight(.medium))
            .padding(.horizontal, 6).padding(.vertical, 2)
            .background(Capsule().fill(Color.secondary.opacity(0.25)))
            .foregroundStyle(.secondary)
        }
        Spacer()
        if message.uploadedAt != nil {
          Image(systemName: "checkmark.circle.fill")
            .font(.caption)
            .foregroundStyle(.green)
        }
        Text(message.duplicateCount > 0
             ? "重复 \(message.duplicateCount) · \(Self.stamp.string(from: message.receivedAt ?? message.ingestedAt))"
             : Self.stamp.string(from: message.receivedAt ?? message.ingestedAt))
          .font(.caption)
          .foregroundStyle(.secondary)
      }
      Text(message.content)
        .font(.body)
        .textSelection(.enabled)
    }
    .padding(.vertical, 2)
    .listRowSeparator(.hidden)
    .swipeActions {
      Button(role: .destructive) { inbox.delete(message) } label: {
        Label("删除", systemImage: "trash")
      }
    }
  }

  private func injectSample() {
    if let url = cannedSmsURL() { inbox.ingest(url, source: "debug") }
  }
}

struct SettingsView: View {
  @EnvironmentObject private var inbox: Inbox
  @EnvironmentObject private var settings: ServerSettings
  @EnvironmentObject private var sync: SyncController
  @State private var bindCode = ""
  @State private var bindError: String?
  @State private var bindingIn = false
  private var version: String {
    (Bundle.main.infoDictionary?["CFBundleShortVersionString"] as? String) ?? "?"
  }

  var body: some View {
    NavigationStack {
      Form {
        Section("调试") {
          Button("注入一条测试短信") { injectSample() }
          Button("发测试通知（点后 5 秒内退回桌面）") { sendProbeNotification() }
          Button("发应用通知探针（app_notify 链路）") { sendAppProbeNotification() }
        }
        Section("数据") {
          Button("清空收件箱", role: .destructive) { inbox.clear() }
            .disabled(inbox.messages.isEmpty)
        }
        Section {
          if settings.bound {
            LabeledContent("已绑定设备", value: "#\(settings.deviceId)")
            LabeledContent("待上传", value: "\(inbox.pendingUploads.count)")
            if let lastSyncAt = sync.lastSyncAt {
              LabeledContent("上次同步", value: Self.stamp.string(from: lastSyncAt))
            }
            Button("立即上传") { sync.sync(settings: settings, inbox: inbox) }
              .disabled(sync.syncing)
            if let error = sync.lastError {
              Text("上传失败：\(error)").font(.footnote).foregroundStyle(.red)
            }
            Button("解除绑定", role: .destructive) { settings.unbind() }
          } else {
            TextField("服务器地址，如 http://192.168.1.10:8088", text: $settings.serverAddress)
              .textInputAutocapitalization(.never)
              .keyboardType(.URL)
              .autocorrectionDisabled()
            TextField("绑定码（Web 控制台 → 设备 → 生成绑定码）", text: $bindCode)
              .textInputAutocapitalization(.never)
              .autocorrectionDisabled()
            Button(bindingIn ? "绑定中…" : "绑定设备") { bind() }
              .disabled(bindingIn || bindCode.isEmpty || settings.serverAddress.isEmpty)
            if let bindError {
              Text("绑定失败：\(bindError)").font(.footnote).foregroundStyle(.red)
            }
          }
        } header: {
          Text("服务器")
        } footer: {
          Text("绑定码 10 分钟有效，一次一换；设备令牌保存在本机钥匙串。")
        }
        Section {
          Text("1. 打开「快捷指令」App → 自动化 → 新建个人自动化")
          Text("2. 触发条件选「收到信息」（任何发件人），运行方式选「立即运行」")
          Text("3. 添加动作「打开 URL」：粘贴模板，再把「发件人」「信息内容」两个变量分别拼到 sender= 和 content= 后面")
          Button("复制 URL 模板") {
            UIPasteboard.general.string = "xinyi-relay://ingest?sender=&content="
          }
        } header: {
          Text("快捷指令")
        } footer: {
          Text("短信到达 → 自动化拉起本 App → 解析入库并自动上传。信驿 Relay 版本 \(version)")
        }
      }
      .navigationTitle("设置")
      .onChange(of: settings.pendingBindCode) { _, code in
        if !code.isEmpty { bindCode = code }
      }
    }
  }

  private static let stamp: DateFormatter = {
    let f = DateFormatter()
    f.dateFormat = "MM-dd HH:mm"
    return f
  }()

  private func bind() {
    bindError = nil
    bindingIn = true
    Task {
      defer { bindingIn = false }
      do {
        try await settings.bind(code: bindCode)
        bindCode = ""
        settings.pendingBindCode = ""
        sync.sync(settings: settings, inbox: inbox)
      } catch {
        bindError = error.localizedDescription
      }
    }
  }

  private func injectSample() {
    if let url = cannedSmsURL() { inbox.ingest(url, source: "debug") }
  }

  /// Posts one local notification, delayed 5 s so the app can be left
  /// before it fires (backgrounding is cosmetic on iDroid guests, where
  /// banners never render - the tweak captures at the banner destination
  /// regardless of what is visible). The notify tweak treats the
  /// companion's own bundle as the SMS-shaped probe channel and re-enters
  /// through the deep link: end-to-end check for hook -> deep link ->
  /// ingest -> upload without a baseband. Code 654321 distinguishes it
  /// from the canned 123456 sample.
  private func sendProbeNotification() {
    let center = UNUserNotificationCenter.current()
    center.requestAuthorization(options: [.alert, .sound]) { granted, _ in
      guard granted else { return }
      let content = UNMutableNotificationContent()
      content.title = "10086"
      content.body = "【中国移动】探测通知：验证码 654321，用于校验系统通知链路。"
      let request = UNNotificationRequest(
        identifier: "xinyi-probe-\(UUID().uuidString)",
        content: content,
        trigger: UNTimeIntervalNotificationTrigger(timeInterval: 5, repeats: false))
      center.add(request)
    }
  }

  /// 应用通知探针：信驿自己发一条横幅，但自家 bundle 在 tweak 里走 smsLike
  /// 深链且 OpenIngest 按非短信语义带 kind=app&bundle= 回流（不成环：注入
  /// 后不再弹通知）。guest 上除 NotifyTest 外没有别的第三方通知源，这是
  /// app_notify 词汇面最可复现的触发器。
  private func sendAppProbeNotification() {
    let center = UNUserNotificationCenter.current()
    center.requestAuthorization(options: [.alert, .sound]) { granted, _ in
      guard granted else { return }
      let content = UNMutableNotificationContent()
      content.title = "某应用"
      content.body = "【验证码】您的应用登录验证码 147258，请勿泄露。"
      let request = UNNotificationRequest(
        identifier: "xinyi-appprobe-\(UUID().uuidString)",
        content: content,
        trigger: UNTimeIntervalNotificationTrigger(timeInterval: 5, repeats: false))
      center.add(request)
    }
  }
}
