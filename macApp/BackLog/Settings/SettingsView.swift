import BackLogCore
import KeyboardShortcuts
import SwiftUI
import UniformTypeIdentifiers

/// The Settings window.
struct SettingsView: View {
    @Environment(AppModel.self) private var app

    var body: some View {
        TabView {
            GeneralSettings(settings: app.settings, lists: app.ready?.lists.lists ?? [])
                .tabItem { Label("General", systemImage: "gearshape") }
            Group {
                if let backup = app.ready?.backup {
                    DataSettings(backup: backup)
                } else {
                    Text("Your tasks aren’t open.").foregroundStyle(.secondary).padding(40)
                }
            }
            .tabItem { Label("Data", systemImage: "externaldrive") }
            Group {
                if let contexts = app.ready?.contexts {
                    ContextsSettings(contexts: contexts)
                } else {
                    Text("Your tasks aren’t open.").foregroundStyle(.secondary).padding(40)
                }
            }
            .tabItem { Label("Contexts", systemImage: "at") }
            Group {
                if let statuses = app.ready?.statuses {
                    StatusesSettings(statuses: statuses)
                } else {
                    Text("Your tasks aren’t open.").foregroundStyle(.secondary).padding(40)
                }
            }
            .tabItem { Label("Statuses", systemImage: "circle.lefthalf.filled") }
            Group {
                if let events = app.ready?.events {
                    CalendarsSettings(events: events)
                } else {
                    Text("Your tasks aren’t open.").foregroundStyle(.secondary).padding(40)
                }
            }
            .tabItem { Label("Calendars", systemImage: "calendar") }
            Group {
                if let sync = app.ready?.sync {
                    SyncSettings(sync: sync)
                } else {
                    Text("Your tasks aren’t open.").foregroundStyle(.secondary).padding(40)
                }
            }
            .tabItem { Label("Sync", systemImage: "arrow.triangle.2.circlepath") }
        }
        .frame(width: 440)
    }
}

private struct GeneralSettings: View {
    @Bindable var settings: AppSettings
    let lists: [TaskList]
    @State private var login = LaunchAtLogin()
    @State private var showsLicences = false
    @Environment(\.controlActiveState) private var activeState

    var body: some View {
        Form {
            Section {
                Toggle("Open at login", isOn: Binding(get: { login.isEnabled }, set: { login.setEnabled($0) }))
            } footer: {
                loginFooter
            }
            Section {
                Picker("Show in Dock", selection: $settings.dockIcon) {
                    Text("Always").tag(DockIcon.always)
                    Text("While a window is open").tag(DockIcon.whileWindowOpen)
                }
            } footer: {
                if settings.dockIcon == .whileWindowOpen {
                    Text("With no window open, BackLog is only in the menu bar, and not in ⌘Tab.")
                }
            }
            Section("Quick add") {
                Picker("Read 5/12 as", selection: $settings.dateOrder) {
                    Text("5 December (day/month)").tag(DateOrder.dayMonth)
                    Text("May 12 (month/day)").tag(DateOrder.monthDay)
                }
                Picker("Default list", selection: defaultList) {
                    ForEach(lists, id: \.id) { list in
                        Label(list.name, systemImage: list.symbolName).tag(String?.some(list.id))
                    }
                }
                .disabled(lists.isEmpty)
            }
            // Global, so they work in any app (spec, Mac app › Global hotkeys).
            Section("Keyboard shortcuts") {
                KeyboardShortcuts.Recorder("Quick add", name: .quickAdd)
                KeyboardShortcuts.Recorder("Show main window", name: .showMainWindow)
            }
            Section {
                LabeledContent("Open-source licences") {
                    Button("Show…") { showsLicences = true }
                }
            }
        }
        .formStyle(.grouped)
        .scrollDisabled(true)
        .fixedSize(horizontal: false, vertical: true)
        // The user may have changed it in System Settings meanwhile.
        .onChange(of: activeState, initial: true) { login.refresh() }
        .sheet(isPresented: $showsLicences) { LicencesView() }
    }

    @ViewBuilder
    private var loginFooter: some View {
        if let error = login.errorMessage {
            Text(error).foregroundStyle(.red)
        } else if login.needsApproval {
            HStack {
                Text("Allow BackLog in System Settings › General › Login Items.")
                Button("Open Login Items…") { login.openSystemSettings() }.controlSize(.small)
            }
        } else {
            Text("BackLog keeps running in the menu bar when its window is closed.")
        }
    }

    /// The Inbox is stored as nil, so it stays the default whatever its name.
    private var defaultList: Binding<String?> {
        Binding(
            get: { settings.defaultList(in: lists)?.id },
            set: { id in
                let list = lists.first { $0.id == id }
                settings.defaultListId = list?.isInbox == true ? nil : list?.id
            }
        )
    }
}

/// Export and import (D20).
private struct DataSettings: View {
    let backup: BackupModel
    @State private var exportDocument: BackupDocument?
    @State private var importing = false

    var body: some View {
        Form {
            Section {
                LabeledContent {
                    Button("Export…") { Task { await export() } }
                } label: {
                    Text("Export all tasks")
                    Text("Every list and task, completed and deleted ones too, in one JSON file. Keep it as a backup.")
                }
                LabeledContent {
                    Button("Import…") { importing = true }
                } label: {
                    Text("Import an export")
                    Text("Merges the file into your tasks, field by field. A newer edit here is never overwritten, and importing the same file twice changes nothing.")
                }
            } footer: {
                if let outcome = backup.outcome { OutcomeLine(outcome: outcome) }
            }
        }
        .formStyle(.grouped)
        .scrollDisabled(true)
        .fixedSize(horizontal: false, vertical: true)
        .disabled(backup.isWorking)
        .fileExporter(
            isPresented: Binding(get: { exportDocument != nil }, set: { if !$0 { exportDocument = nil } }),
            document: exportDocument,
            contentType: .json,
            defaultFilename: BackupModel.fileName()
        ) { result in
            backup.exportFinished(result)
        }
        .fileImporter(isPresented: $importing, allowedContentTypes: [.json]) { result in
            switch result {
            case .success(let url): Task { await backup.importFile(at: url) }
            case .failure: break
            }
        }
    }

    private func export() async {
        guard let data = await backup.exportData() else { return }
        exportDocument = BackupDocument(data: data)
    }
}

private struct OutcomeLine: View {
    let outcome: BackupModel.Outcome

    var body: some View {
        switch outcome {
        case .exported(let name):
            Label("Saved “\(name)”.", systemImage: "checkmark.circle.fill").foregroundStyle(.green)
        case .imported(let applied, let skipped):
            Label(Self.text(applied: applied, skipped: skipped), systemImage: "checkmark.circle.fill")
                .foregroundStyle(.green)
        case .failed(let message):
            Label(message, systemImage: "exclamationmark.triangle.fill").foregroundStyle(.orange)
        }
    }

    static func text(applied: Int, skipped: Int) -> String {
        var text = applied == 0
            ? "Imported. Everything in the file was already here, or older."
            : "Imported \(applied) \(applied == 1 ? "change" : "changes")."
        if skipped > 0 { text += " \(skipped) \(skipped == 1 ? "field" : "fields") this version doesn’t know were skipped." }
        return text
    }
}

/// The export, for the save panel.
struct BackupDocument: FileDocument {
    static let readableContentTypes: [UTType] = [.json]
    let data: Data

    init(data: Data) { self.data = data }

    init(configuration: ReadConfiguration) throws {
        data = configuration.file.regularFileContents ?? Data()
    }

    func fileWrapper(configuration: WriteConfiguration) throws -> FileWrapper {
        FileWrapper(regularFileWithContents: data)
    }
}
