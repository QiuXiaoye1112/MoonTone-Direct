import AppKit
import Foundation
import SwiftUI

private enum Theme {
    static let background = Color(red: 15/255, green: 12/255, blue: 22/255)
    static let surface = Color(red: 24/255, green: 20/255, blue: 36/255)
    static let surfaceHigh = Color(red: 35/255, green: 29/255, blue: 52/255)
    static let border = Color(red: 43/255, green: 36/255, blue: 64/255)
    static let text = Color(red: 242/255, green: 238/255, blue: 250/255)
    static let muted = Color(red: 156/255, green: 147/255, blue: 180/255)
    static let accent = Color(red: 114/255, green: 184/255, blue: 255/255)
    static let onAccent = Color(red: 10/255, green: 20/255, blue: 36/255)
    static let violet = Color(red: 197/255, green: 188/255, blue: 255/255)
    static let danger = Color(red: 255/255, green: 107/255, blue: 122/255)
}

private enum SessionState: Equatable {
    case idle
    case connecting
    case connected
    case stopping
}

private final class GroupModel: ObservableObject {
    @Published var rooms: [DiscoveredRoom] = []
    @Published var selectedHost: String?
    @Published var source: CaptureSource = .muteLocal
    @Published var state: SessionState = .idle
    @Published var initialSearch = true
    @Published var errorMessage: String?

    var selectedRoom: DiscoveredRoom? {
        rooms.first(where: { $0.host == selectedHost }) ?? rooms.first
    }

    var duplicateNames: Set<String> {
        let grouped = Dictionary(grouping: rooms, by: \.name)
        return Set(grouped.filter { $0.value.count > 1 }.keys)
    }

    var onToggle: (() -> Void)?
}

private struct GroupContentView: View {
    @ObservedObject var model: GroupModel

    private var statusText: String {
        switch model.state {
        case .idle: return "未连接"
        case .connecting: return "连接中"
        case .connected: return "已连接"
        case .stopping: return "断开中"
        }
    }

    private var statusColor: Color {
        switch model.state {
        case .idle: return Theme.muted
        case .connecting, .stopping: return Theme.violet
        case .connected: return Theme.accent
        }
    }

    private var buttonTitle: String {
        switch model.state {
        case .idle: return "加入音频组"
        case .connecting: return "取消"
        case .connected: return "退出音频组"
        case .stopping: return "正在退出…"
        }
    }

    private var isBusy: Bool {
        model.state != .idle
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 14) {
            HStack(alignment: .center) {
                VStack(alignment: .leading, spacing: 2) {
                    Text("MOONTONE DIRECT")
                        .font(.system(size: 10, weight: .bold))
                        .tracking(1.1)
                        .foregroundStyle(Theme.violet)
                    Text("音频组")
                        .font(.system(size: 22, weight: .bold))
                        .foregroundStyle(Theme.text)
                }
                Spacer()
                HStack(spacing: 6) {
                    Circle()
                        .fill(statusColor)
                        .frame(width: 7, height: 7)
                    Text(statusText)
                        .font(.system(size: 12, weight: .semibold))
                        .foregroundStyle(statusColor)
                }
                .padding(.horizontal, 10)
                .padding(.vertical, 5)
                .background(statusColor.opacity(0.14), in: Capsule())
            }
            .padding(.top, 10)

            VStack(spacing: 6) {
                if model.rooms.isEmpty {
                    HStack(spacing: 8) {
                        if model.initialSearch {
                            ProgressView()
                                .controlSize(.small)
                                .tint(Theme.muted)
                        } else {
                            Image(systemName: "wave.3.right")
                                .font(.system(size: 13))
                                .foregroundStyle(Theme.muted)
                        }
                        Text(model.initialSearch ? "搜索中…" : "未发现音频组")
                            .font(.system(size: 13))
                            .foregroundStyle(Theme.muted)
                    }
                    .frame(maxWidth: .infinity, minHeight: 72)
                } else {
                    let duplicates = model.duplicateNames
                    ScrollView {
                        VStack(spacing: 6) {
                            ForEach(model.rooms, id: \.host) { room in
                                let selected = model.selectedRoom?.host == room.host
                                Button {
                                    if !isBusy { model.selectedHost = room.host }
                                } label: {
                                    HStack(spacing: 10) {
                                        Image(systemName: "iphone")
                                            .font(.system(size: 14, weight: .medium))
                                            .foregroundStyle(selected ? Theme.accent : Theme.muted)
                                            .frame(width: 24, height: 24)
                                            .background(
                                                (selected ? Theme.accent : Theme.muted).opacity(0.14),
                                                in: RoundedRectangle(cornerRadius: 7, style: .continuous)
                                            )
                                        VStack(alignment: .leading, spacing: 1) {
                                            Text(room.name)
                                                .font(.system(size: 13.5, weight: .semibold))
                                                .foregroundStyle(Theme.text)
                                                .lineLimit(1)
                                            if duplicates.contains(room.name) {
                                                Text(room.host)
                                                    .font(.system(size: 11))
                                                    .foregroundStyle(Theme.muted)
                                            }
                                        }
                                        Spacer()
                                        if selected {
                                            Image(systemName: "checkmark.circle.fill")
                                                .font(.system(size: 15))
                                                .foregroundStyle(Theme.accent)
                                        }
                                    }
                                    .padding(.horizontal, 12)
                                    .padding(.vertical, 9)
                                    .background(
                                        selected ? Theme.accent.opacity(0.12) : Theme.surfaceHigh.opacity(0.65),
                                        in: RoundedRectangle(cornerRadius: 11, style: .continuous)
                                    )
                                    .overlay(
                                        RoundedRectangle(cornerRadius: 11, style: .continuous)
                                            .stroke(selected ? Theme.accent.opacity(0.45) : Color.clear, lineWidth: 1)
                                    )
                                }
                                .buttonStyle(.plain)
                                .disabled(isBusy)
                            }
                        }
                    }
                    .frame(maxHeight: 112)
                }
            }
            .padding(10)
            .background(Theme.surface, in: RoundedRectangle(cornerRadius: 16, style: .continuous))
            .overlay(
                RoundedRectangle(cornerRadius: 16, style: .continuous)
                    .stroke(Theme.border, lineWidth: 1)
            )

            HStack(spacing: 6) {
                modeChip(title: "仅手机播放", icon: "iphone", value: .muteLocal)
                modeChip(title: "同时外放", icon: "speaker.wave.2", value: .keepLocal)
            }
            .padding(4)
            .background(Theme.surface, in: RoundedRectangle(cornerRadius: 12, style: .continuous))
            .overlay(
                RoundedRectangle(cornerRadius: 12, style: .continuous)
                    .stroke(Theme.border, lineWidth: 1)
            )

            if let error = model.errorMessage, !error.isEmpty {
                Text(error)
                    .font(.system(size: 12))
                    .foregroundStyle(Theme.danger)
                    .lineLimit(2)
                    .padding(.horizontal, 12)
                    .padding(.vertical, 8)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .background(Theme.danger.opacity(0.14), in: RoundedRectangle(cornerRadius: 10, style: .continuous))
            }

            Spacer(minLength: 0)

            Button {
                model.onToggle?()
            } label: {
                Text(buttonTitle)
                    .font(.system(size: 14, weight: .semibold))
                    .foregroundStyle(actionForeground)
                    .frame(maxWidth: .infinity, minHeight: 40)
                    .background(actionBackground, in: RoundedRectangle(cornerRadius: 12, style: .continuous))
                    .overlay(
                        RoundedRectangle(cornerRadius: 12, style: .continuous)
                            .stroke(actionBorder, lineWidth: 1)
                    )
            }
            .buttonStyle(.plain)
            .keyboardShortcut(.defaultAction)
            .disabled(model.state == .stopping || (model.state == .idle && model.selectedRoom == nil))
            .opacity((model.state == .stopping || (model.state == .idle && model.selectedRoom == nil)) ? 0.45 : 1)
        }
        .padding(.horizontal, 20)
        .padding(.top, 22)
        .padding(.bottom, 20)
        .frame(width: 348, height: 320)
        .background(Theme.background)
    }

    private var actionForeground: Color {
        switch model.state {
        case .idle: return Theme.onAccent
        case .connecting, .stopping: return Theme.text
        case .connected: return Theme.danger
        }
    }

    private var actionBackground: Color {
        switch model.state {
        case .idle: return Theme.accent
        case .connecting, .stopping: return Theme.surfaceHigh
        case .connected: return Theme.danger.opacity(0.15)
        }
    }

    private var actionBorder: Color {
        switch model.state {
        case .connected: return Theme.danger.opacity(0.35)
        default: return Color.clear
        }
    }

    private func modeChip(title: String, icon: String, value: CaptureSource) -> some View {
        let active = model.source == value
        return Button {
            if !isBusy { model.source = value }
        } label: {
            HStack(spacing: 5) {
                Image(systemName: icon)
                    .font(.system(size: 11.5, weight: .medium))
                Text(title)
                    .font(.system(size: 12, weight: .semibold))
                    .lineLimit(1)
            }
            .foregroundStyle(active ? Theme.text : Theme.muted)
            .frame(maxWidth: .infinity, minHeight: 30)
            .background(
                active ? Theme.surfaceHigh : Color.clear,
                in: RoundedRectangle(cornerRadius: 9, style: .continuous)
            )
        }
        .buttonStyle(.plain)
        .disabled(isBusy)
    }
}

final class GroupWindow: NSObject, NSApplicationDelegate, NSWindowDelegate {
    private let model = GroupModel()
    private let window = NSWindow(
        contentRect: NSRect(x: 0, y: 0, width: 348, height: 320),
        styleMask: [.titled, .closable, .miniaturizable, .fullSizeContentView],
        backing: .buffered,
        defer: false
    )
    private var discoveryTimer: Timer?
    private var discovering = false
    private var workerStop: DispatchSemaphore?
    private var closeAfterExit = false
    private var quitAfterExit = false

    func applicationDidFinishLaunching(_ notification: Notification) {
        model.onToggle = { [weak self] in self?.toggle() }
        window.title = "MoonTone Direct"
        window.titleVisibility = .hidden
        window.titlebarAppearsTransparent = true
        window.isMovableByWindowBackground = true
        window.appearance = NSAppearance(named: .darkAqua)
        window.backgroundColor = NSColor(srgbRed: 15/255, green: 12/255, blue: 22/255, alpha: 1)
        window.delegate = self
        window.isReleasedWhenClosed = false
        window.contentView = NSHostingView(rootView: GroupContentView(model: model))
        window.center()
        window.makeKeyAndOrderFront(nil)
        NSApp.activate(ignoringOtherApps: true)
        refreshRooms()
        discoveryTimer = Timer.scheduledTimer(withTimeInterval: 3, repeats: true) { [weak self] _ in
            self?.refreshRooms()
        }
    }

    private func refreshRooms() {
        guard workerStop == nil, !discovering else { return }
        discovering = true
        DispatchQueue.global(qos: .userInitiated).async {
            let result = Result { try DiscoveredRoom.find() }
            DispatchQueue.main.async {
                self.discovering = false
                self.model.initialSearch = false
                guard self.workerStop == nil else { return }
                switch result {
                case .success(let found):
                    self.model.errorMessage = nil
                    self.model.rooms = found
                    if let current = self.model.selectedHost, found.contains(where: { $0.host == current }) {
                        // Keep existing selection.
                    } else {
                        self.model.selectedHost = found.first?.host
                    }
                case .failure(let error):
                    self.model.rooms = []
                    self.model.selectedHost = nil
                    self.model.errorMessage = error.localizedDescription
                }
            }
        }
    }

    private func stopSending() {
        guard let workerStop else { return }
        model.state = .stopping
        workerStop.signal()
    }

    private func toggle() {
        if workerStop != nil {
            stopSending()
            return
        }
        guard let room = model.selectedRoom else { return }
        let source = model.source
        let stop = DispatchSemaphore(value: 0)
        workerStop = stop
        model.errorMessage = nil
        model.state = .connecting
        DispatchQueue.global(qos: .userInitiated).async {
            let failure: String?
            do {
                try runSender(host: room.host, key: room.key, source: source, stop: stop, onReady: { _ in
                    DispatchQueue.main.async {
                        guard self.model.state == .connecting else { return }
                        self.model.state = .connected
                    }
                }, onFirstFrame: {})
                failure = nil
            } catch {
                failure = error.localizedDescription
            }
            DispatchQueue.main.async {
                self.workerStop = nil
                self.model.state = .idle
                self.model.errorMessage = failure
                if self.quitAfterExit { NSApp.reply(toApplicationShouldTerminate: true) }
                else if self.closeAfterExit { self.window.performClose(nil) }
                else { self.refreshRooms() }
            }
        }
    }

    func windowShouldClose(_ sender: NSWindow) -> Bool {
        guard workerStop != nil else { return true }
        closeAfterExit = true
        stopSending()
        return false
    }

    func applicationShouldTerminate(_ sender: NSApplication) -> NSApplication.TerminateReply {
        discoveryTimer?.invalidate()
        guard workerStop != nil else { return .terminateNow }
        quitAfterExit = true
        stopSending()
        return .terminateLater
    }

    func applicationShouldTerminateAfterLastWindowClosed(_ sender: NSApplication) -> Bool { true }
}
