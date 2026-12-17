import AppKit
import BackLogCore
import SwiftUI

/// Settings › Sync (3.5): D19's setup or a Syncthing folder (6.3), then the
/// set-up state with "Sync Now", the transport and its place, "Pair a Phone",
/// the Worker's devices with "Forget" (6.1) and "Unpair".
struct SyncSettings: View {
    let sync: SyncModel

    var body: some View {
        Group {
            if let setup = sync.setup {
                SetupForm(sync: sync, setup: setup)
            } else if sync.isPaired {
                PairedForm(sync: sync)
            } else {
                UnpairedForm(sync: sync)
            }
        }
        .formStyle(.grouped)
        .scrollDisabled(true)
        .fixedSize(horizontal: false, vertical: true)
    }
}

private struct UnpairedForm: View {
    let sync: SyncModel
    @State private var link = ""
    @State private var badLink = false

    var body: some View {
        Form {
            Section {
                LabeledContent {
                    Button("Set Up…") { sync.beginSetup() }
                } label: {
                    Text("Sync with your Cloudflare Worker")
                    Text("Your tasks are encrypted on this Mac before they’re sent. The Worker never sees them.")
                }
            }
            Section {
                LabeledContent {
                    Button("Choose Folder…") { Task { await chooseFolder(secret: SyncSecret.companion.generate()) } }
                } label: {
                    Text("Sync through a Syncthing folder")
                    Text("Pick a folder Syncthing already shares with your other devices. Your tasks are encrypted on this Mac before they’re written to it.")
                }
            }
            Section {
                TextField("Pairing link", text: $link, prompt: Text("backlog://pair?…"))
                    .onSubmit(useLink)
                    .onChange(of: link) { badLink = false }
            } header: {
                Text("Or pair with a link")
            } footer: {
                HStack {
                    if badLink {
                        Text("That isn’t a pairing link.").foregroundStyle(.red)
                    } else {
                        Text("From another device’s Settings › Sync. A link without a Worker’s address asks for the Syncthing folder.")
                    }
                    Spacer()
                    Button("Use Link", action: useLink).disabled(link.isEmpty)
                }
            }
            if let error = sync.errorMessage {
                Section { Label(error, systemImage: "exclamationmark.triangle.fill").foregroundStyle(.orange) }
            }
        }
    }

    private func useLink() {
        if sync.beginSetup(link: link) {
            link = ""
        } else if let secret = SyncModel.pairingSecret(link: link) {
            Task {
                if await chooseFolder(secret: secret) { link = "" }
            }
        } else {
            badLink = true
        }
    }

    @discardableResult
    private func chooseFolder(secret: SyncSecret) async -> Bool {
        guard let url = SyncFolderPanel.choose(startingAt: nil) else { return false }
        return await sync.useSyncthing(folder: url, secret: secret)
    }
}

/// The open panel that grants BackLog the Syncthing folder (6.3).
@MainActor
enum SyncFolderPanel {
    static func choose(startingAt folder: URL?) -> URL? {
        let panel = NSOpenPanel()
        panel.canChooseDirectories = true
        panel.canChooseFiles = false
        panel.canCreateDirectories = true
        panel.allowsMultipleSelection = false
        panel.directoryURL = folder
        panel.prompt = "Use Folder"
        panel.message = "Choose a folder Syncthing shares with your other devices, such as Sync in your home folder. BackLog keeps its files in a backlog-sync folder inside it."
        return panel.runModal() == .OK ? panel.url : nil
    }
}

private struct SetupForm: View {
    let sync: SyncModel
    @Bindable var setup: SyncSetup

    private static let command = "cd worker && npx wrangler secret put AUTH_TOKEN"

    var body: some View {
        Form {
            if setup.isNewSecret {
                Section {
                    CopyRow(title: "Token", value: setup.token)
                    CopyRow(title: "Command", value: Self.command)
                } header: {
                    Text("1. Give the Worker this token")
                } footer: {
                    Text("In Terminal, run the command from your BackLog folder and paste the token when it asks. The token only lets a device in. The key that encrypts your tasks never leaves your devices.")
                }
            }
            Section {
                TextField("Address", text: $setup.address, prompt: Text("https://backlog-sync.you.workers.dev"))
                    .onSubmit { Task { await sync.testSetup() } }
            } header: {
                Text(setup.isNewSecret ? "2. Connect to the Worker" : "Connect to the Worker")
            } footer: {
                HStack(alignment: .firstTextBaseline) {
                    CheckLine(check: setup.check)
                    Spacer()
                    Button("Test") { Task { await sync.testSetup() } }
                        .disabled(setup.address.isEmpty || setup.check == .testing)
                }
            }
            Section {
                HStack {
                    Button("Cancel", role: .cancel) { sync.cancelSetup() }
                    Spacer()
                    Button("Start Syncing") { Task { await sync.finishSetup() } }
                        .keyboardShortcut(.defaultAction)
                        .disabled(!setup.canSave)
                }
            }
        }
    }
}

private struct CheckLine: View {
    let check: SyncSetup.Check

    var body: some View {
        switch check {
        case .untested:
            Text("Test the connection before you start.")
        case .testing:
            HStack(spacing: 6) {
                ProgressView().controlSize(.small)
                Text("Testing…")
            }
        case .connected:
            Label("Connected. The Worker accepted the token.", systemImage: "checkmark.circle.fill").foregroundStyle(.green)
        case .failed(let message):
            Label(message, systemImage: "exclamationmark.triangle.fill").foregroundStyle(.orange)
        }
    }
}

private struct PairedForm: View {
    let sync: SyncModel
    @State private var showsPairing = false
    @State private var confirmsUnpair = false

    var body: some View {
        Form {
            Section {
                LabeledContent {
                    Button("Sync Now") { sync.syncNow() }
                        .disabled(sync.status.map { if case .syncing = onEnum(of: $0) { true } else { false } } ?? true)
                } label: {
                    SyncStatusLabel(status: sync.status, syncthing: sync.isSyncthing)
                }
            }
            TransportSection(sync: sync)
            Section {
                LabeledContent {
                    Button(showsPairing ? "Hide" : "Show Code") { showsPairing.toggle() }
                } label: {
                    Text("Pair a phone")
                    Text(sync.isSyncthing
                        ? "Scan the code in BackLog on your phone, then choose the folder Syncthing shares there. The code holds the key to your tasks, so show it only to your own devices."
                        : "Scan the code in BackLog on your phone. It holds the key to your tasks, so show it only to your own devices.")
                }
                if showsPairing, let link = sync.pairingLink {
                    PairingCodeView(link: link)
                }
            }
            if !sync.isSyncthing {
                DevicesSection(sync: sync)
            }
            Section {
                LabeledContent {
                    Button("Unpair…") { confirmsUnpair = true }
                } label: {
                    Text("Stop syncing")
                    Text(sync.isSyncthing
                        ? "This Mac forgets the secret. Tasks stay here and in the folder."
                        : "This Mac forgets the secret. Tasks stay here and on the Worker.")
                }
            }
            if let error = sync.errorMessage {
                Section { Label(error, systemImage: "exclamationmark.triangle.fill").foregroundStyle(.orange) }
            }
        }
        .confirmationDialog("Unpair this Mac?", isPresented: $confirmsUnpair) {
            Button("Unpair", role: .destructive) { Task { await sync.unpair() } }
        } message: {
            Text("This Mac stops syncing and forgets the secret. To sync again, set up with a pairing link from another device, or with a new token on the Worker.")
        }
    }
}

/// Which way this Mac syncs (6.3), and where to: the Worker's address, or
/// the Syncthing folder with Change….
private struct TransportSection: View {
    let sync: SyncModel

    var body: some View {
        Section {
            Picker("Sync through", selection: Binding(get: { sync.transport ?? .cloudflare }, set: choose)) {
                Text("Cloudflare Worker").tag(SyncTransportKind.cloudflare)
                Text("Syncthing folder").tag(SyncTransportKind.syncthing)
            }
            if sync.isSyncthing {
                LabeledContent {
                    Button("Change…") { choose(.syncthing) }
                } label: {
                    Text("Folder")
                    Text(sync.folder.map(SyncFolder.displayPath) ?? "Not chosen")
                        .textSelection(.enabled)
                }
            } else {
                LabeledContent("Worker", value: sync.workerUrl ?? "")
                    .textSelection(.enabled)
            }
        } footer: {
            Text(sync.isSyncthing
                ? "Your other devices sync through this folder too, so switch them as well. Android needs a community Syncthing app, since the official one was discontinued."
                : "Switching sends everything this Mac has to the other place. Your other devices need to switch too.")
        }
    }

    private func choose(_ kind: SyncTransportKind) {
        switch kind {
        case .syncthing:
            guard let url = SyncFolderPanel.choose(startingAt: sync.folder) else { return }
            Task { await sync.useSyncthing(folder: url) }
        case .cloudflare:
            Task { await sync.useCloudflare() }
        }
    }
}

/// The devices syncing with the Worker, which it waits for before clearing
/// out old deleted tasks (6.1, D27), each but this Mac with "Forget".
private struct DevicesSection: View {
    let sync: SyncModel
    @State private var devices: Result<[SyncedDevice], DeviceListError>?
    @State private var forgetting: SyncedDevice?
    @State private var forgetError: String?

    var body: some View {
        Section {
            switch devices {
            case nil:
                HStack(spacing: 6) {
                    ProgressView().controlSize(.small)
                    Text("Loading devices…").foregroundStyle(.secondary)
                }
            case .failure(let error):
                LabeledContent {
                    Button("Try Again") { Task { await load() } }
                } label: {
                    Label(error.message, systemImage: "exclamationmark.triangle.fill").foregroundStyle(.orange)
                }
            case .success(let list):
                ForEach(list, id: \.id) { device in
                    DeviceRow(device: device) { forgetting = device }
                }
            }
            if let forgetError {
                Label(forgetError, systemImage: "exclamationmark.triangle.fill").foregroundStyle(.orange)
            }
        } header: {
            Text("Devices")
        } footer: {
            Text("Tasks deleted more than 90 days ago are cleared out once every device here has synced since. Forget a device you no longer use, so it doesn’t hold that up.")
        }
        .task { await load() }
        .confirmationDialog(
            "Forget “\(forgetting.map(DeviceRow.name) ?? "")”?",
            isPresented: Binding(get: { forgetting != nil }, set: { if !$0 { forgetting = nil } }),
            presenting: forgetting
        ) { device in
            Button("Forget", role: .destructive) { Task { await forget(device) } }
        } message: { _ in
            Text("BackLog stops waiting for it before clearing out old deleted tasks. If it syncs again, it’s added back, and if old deleted tasks were cleared out meanwhile, it downloads everything again first.")
        }
    }

    private func load() async {
        devices = await sync.syncedDevices()
    }

    private func forget(_ device: SyncedDevice) async {
        forgetError = await sync.forgetDevice(id: device.id)
        await load()
    }
}

private struct DeviceRow: View {
    let device: SyncedDevice
    let forget: () -> Void

    static func name(_ device: SyncedDevice) -> String {
        device.name?.trimmingCharacters(in: .whitespaces).nilIfEmpty ?? "Unnamed device"
    }

    var body: some View {
        LabeledContent {
            if device.isThisDevice {
                Text("This Mac").foregroundStyle(.secondary)
            } else {
                Button("Forget…", action: forget)
            }
        } label: {
            Text(Self.name(device))
            Text(lastSeen)
        }
    }

    /// The Worker keeps it to the hour (API.md).
    private var lastSeen: String {
        let date = Date(timeIntervalSince1970: Double(device.lastSeenAt) / 1000)
        if Date().timeIntervalSince(date) < 3600 { return "Seen in the last hour" }
        return "Last seen \(date.formatted(.relative(presentation: .named)))"
    }
}

private extension String {
    var nilIfEmpty: String? { isEmpty ? nil : self }
}

private struct PairingCodeView: View {
    let link: PairingLink
    @State private var copied = false

    var body: some View {
        VStack(spacing: 10) {
            if let image = link.qrCode() {
                Image(nsImage: image)
                    .interpolation(.none)
                    .resizable()
                    .frame(width: 180, height: 180)
                    .padding(8)
                    .background(.white, in: .rect(cornerRadius: 6))
                    .accessibilityLabel("Pairing code")
            }
            Button(copied ? "Copied" : "Copy Pairing Link") {
                NSPasteboard.general.clearContents()
                NSPasteboard.general.setString(link.text, forType: .string)
                copied = true
            }
            .controlSize(.small)
        }
        .frame(maxWidth: .infinity)
        .padding(.vertical, 4)
    }
}

/// A value shown in full, selectable, with a Copy button.
private struct CopyRow: View {
    let title: String
    let value: String
    @State private var copied = false

    var body: some View {
        LabeledContent {
            Button(copied ? "Copied" : "Copy") {
                NSPasteboard.general.clearContents()
                NSPasteboard.general.setString(value, forType: .string)
                copied = true
            }
        } label: {
            Text(title)
            Text(value)
                .font(.body.monospaced())
                .textSelection(.enabled)
                .lineLimit(2)
        }
    }
}

/// The status in words, with the dot: Settings and the dot's popover.
struct SyncStatusLabel: View {
    let status: SyncStatus?
    /// Says a failure as the folder's (6.3), not the Worker's.
    var syncthing = false

    var body: some View {
        HStack(alignment: .firstTextBaseline, spacing: 8) {
            SyncDotShape(status: status).alignmentGuide(.firstTextBaseline) { $0[.bottom] - 1 }
            VStack(alignment: .leading, spacing: 2) {
                Text(title)
                if let detail { Text(detail).font(.callout).foregroundStyle(.secondary).fixedSize(horizontal: false, vertical: true) }
                if let last = lastSuccess {
                    Text("Last synced \(Text(last, style: .relative)) ago")
                        .font(.callout).foregroundStyle(.secondary)
                }
            }
        }
    }

    private var title: String { Self.title(of: status) }

    /// The state in words, as Settings, the sidebar (5.11) and Android say it.
    static func title(of status: SyncStatus?) -> String {
        guard let status else { return "Not set up" }
        switch onEnum(of: status) {
        case .idle(let idle): return idle.lastSuccessAt == nil ? "Waiting to sync" : "Up to date"
        case .syncing: return "Syncing…"
        case .failed: return "Sync paused"
        }
    }

    private var detail: String? {
        guard let status, case .failed(let failed) = onEnum(of: status) else { return nil }
        return syncthing ? SyncModel.describeFolder(failed.kind, failed.message) : SyncModel.describe(failed.kind, failed.message, newSecret: false)
    }

    private var lastSuccess: Date? {
        guard let at = status?.lastSuccessAt else { return nil }
        return Date(timeIntervalSince1970: Double(at.int64Value) / 1000)
    }
}
