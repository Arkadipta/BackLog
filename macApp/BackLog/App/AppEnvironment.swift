import Foundation

/// Where the app keeps its data. Normally that's its own container. Hosted
/// unit tests don't open a database at all, and a debug build run with
/// `BACKLOG_PROFILE=<name>` uses a separate database and settings, so UI
/// checks never touch real tasks.
struct AppEnvironment {
    var defaults = UserDefaults.standard
    /// Nil for the shared core's default, `Application Support/BackLog`. Created if missing.
    var databaseDirectory: URL?
    var opensDatabaseAtLaunch = true

    static var current: AppEnvironment {
        var result = AppEnvironment()
        #if DEBUG
        let env = ProcessInfo.processInfo.environment
        if let profile = env["BACKLOG_PROFILE"], !profile.isEmpty {
            result.defaults = UserDefaults(suiteName: "com.backlog.app.\(profile)") ?? .standard
            result.databaseDirectory = .applicationSupportDirectory.appending(path: "BackLog-\(profile)")
        }
        result.opensDatabaseAtLaunch = env["XCTestConfigurationFilePath"] == nil
        #endif
        return result
    }
}
