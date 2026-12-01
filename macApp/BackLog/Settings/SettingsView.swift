import BackLogCore
import SwiftUI

/// The Settings window. 2.5 adds hotkeys, 2.6 launch at login and data, 3.5 sync.
struct SettingsView: View {
    @Environment(AppModel.self) private var app

    var body: some View {
        TabView {
            GeneralSettings(settings: app.settings, lists: app.ready?.lists.lists ?? [])
                .tabItem { Label("General", systemImage: "gearshape") }
        }
        .frame(width: 440)
    }
}

private struct GeneralSettings: View {
    @Bindable var settings: AppSettings
    let lists: [TaskList]

    var body: some View {
        Form {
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
        }
        .formStyle(.grouped)
        .scrollDisabled(true)
        .fixedSize(horizontal: false, vertical: true)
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
