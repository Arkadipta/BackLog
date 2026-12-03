import Foundation
import Observation
import ServiceManagement

/// Settings › General › Open at login (spec, Mac plumbing), through
/// `SMAppService`. macOS keeps the setting, and the user can change it in
/// System Settings › General › Login Items too, so it's read from there.
@MainActor @Observable
final class LaunchAtLogin {
    private(set) var status: SMAppService.Status = SMAppService.mainApp.status
    private(set) var errorMessage: String?

    var isEnabled: Bool { status == .enabled }
    /// Registered, but switched off in System Settings.
    var needsApproval: Bool { status == .requiresApproval }

    /// System Settings may have changed it since.
    func refresh() {
        status = SMAppService.mainApp.status
    }

    func setEnabled(_ enabled: Bool) {
        errorMessage = nil
        do {
            if enabled {
                try SMAppService.mainApp.register()
            } else {
                try SMAppService.mainApp.unregister()
            }
        } catch {
            errorMessage = error.localizedDescription
        }
        refresh()
    }

    func openSystemSettings() {
        SMAppService.openSystemSettingsLoginItems()
    }
}
