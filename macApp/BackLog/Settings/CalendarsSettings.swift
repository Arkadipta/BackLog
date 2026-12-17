import BackLogCore
import SwiftUI

/// Settings › Calendars (5.26, D51): show this Mac's calendar events beside
/// the tasks, read-only. Kept on this Mac and never synced.
struct CalendarsSettings: View {
    let events: EventsModel

    var body: some View {
        let settings = events.settings
        let on = settings.showsEvents
        Form {
            Section {
                Toggle("Show calendar events", isOn: Binding(
                    get: { on },
                    set: { value in Task { await events.setShowsEvents(value) } }
                ))
                .disabled(events.isRequesting)
                Toggle("Hide events that have ended", isOn: Binding(
                    get: { settings.hidesEndedEvents }, set: { events.setHidesEnded($0) }
                ))
                .disabled(!on)
                Toggle("Hide declined invitations", isOn: Binding(
                    get: { settings.hidesDeclinedEvents }, set: { events.setHidesDeclined($0) }
                ))
                .disabled(!on)
            } footer: {
                footer(on: on)
            }
            if on, events.access == .granted {
                ForEach(events.calendarsByAccount, id: \.account) { group in
                    Section(group.account.isEmpty ? "Other" : group.account) {
                        ForEach(group.calendars, id: \.id) { calendar in
                            Toggle(isOn: Binding(
                                get: { !events.isHidden(calendar.id) },
                                set: { events.setHidden(calendar.id, !$0) }
                            )) {
                                HStack(spacing: 6) {
                                    Circle().fill(EventColor.color(calendar.color)).frame(width: 9, height: 9)
                                    Text(calendar.title)
                                }
                            }
                            .toggleStyle(.checkbox)
                        }
                    }
                }
            }
        }
        .formStyle(.grouped)
        .frame(height: on && events.access == .granted && !events.calendars.isEmpty ? 480 : nil)
        .fixedSize(horizontal: false, vertical: !(on && events.access == .granted && !events.calendars.isEmpty))
    }

    @ViewBuilder
    private func footer(on: Bool) -> some View {
        switch (on, events.access) {
        case (true, .refused):
            HStack(alignment: .firstTextBaseline) {
                Text("BackLog can’t see your calendars. Allow it in Privacy & Security › Calendars.")
                    .foregroundStyle(.orange)
                Button("Open System Settings") { events.openSystemSettings() }.controlSize(.small)
            }
        case (true, .notAsked):
            Text("Waiting for your answer in the system’s prompt.")
        default:
            Text("Events from the calendars on this Mac show in the calendar and in Today. BackLog only reads them, and never changes them. They don’t sync.")
        }
    }
}
