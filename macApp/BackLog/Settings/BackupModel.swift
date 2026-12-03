import BackLogCore
import Foundation
import Observation

/// Settings › Data: export everything as one JSON file and import it back
/// (spec, Data ownership; D20).
@MainActor @Observable
final class BackupModel {
    /// What the last export or import did, or why it couldn't.
    enum Outcome: Equatable {
        case exported(fileName: String)
        case imported(applied: Int, skipped: Int)
        case failed(String)
    }

    private(set) var outcome: Outcome?
    private(set) var isWorking = false

    private let repository: BackupRepository

    init(repository: BackupRepository) {
        self.repository = repository
    }

    /// The export's file name, dated with today here: `BackLog 2026-12-03.json`.
    /// (`.iso8601` alone formats in UTC, which is yesterday after midnight in Kolkata.)
    static func fileName(on date: Date = .now, in zone: TimeZone = .current) -> String {
        "BackLog \(date.formatted(Date.ISO8601FormatStyle(timeZone: zone).year().month().day())).json"
    }

    /// Every list and task, deleted ones included, as UTF-8 JSON. Nil if it
    /// couldn't be read; `outcome` then says why.
    func exportData() async -> Data? {
        isWorking = true
        defer { isWorking = false }
        do {
            return Data(try await repository.exportJson().utf8)
        } catch {
            outcome = .failed("Couldn’t read your tasks: \(error.localizedDescription)")
            return nil
        }
    }

    /// The save panel wrote the file, or failed to.
    func exportFinished(_ result: Result<URL, Error>) {
        switch result {
        case .success(let url): outcome = .exported(fileName: url.lastPathComponent)
        case .failure(let error): outcome = .failed("Couldn’t save the file: \(error.localizedDescription)")
        }
    }

    /// Merges a file the open panel picked, field by field, as a sync does:
    /// a newer edit is never overwritten, and importing twice changes nothing.
    func importFile(at url: URL) async {
        let scoped = url.startAccessingSecurityScopedResource()
        defer { if scoped { url.stopAccessingSecurityScopedResource() } }
        let data: Data
        do {
            data = try Data(contentsOf: url)
        } catch {
            outcome = .failed("Couldn’t read “\(url.lastPathComponent)”: \(error.localizedDescription)")
            return
        }
        await importData(data)
    }

    func importData(_ data: Data) async {
        // A byte order mark is fine; the shared core skips it.
        guard let text = String(data: data, encoding: .utf8) else {
            outcome = .failed(Self.message(for: .notABackup))
            return
        }
        isWorking = true
        defer { isWorking = false }
        do {
            switch onEnum(of: try await repository.importJson(text: text)) {
            case .imported(let imported):
                outcome = .imported(applied: Int(imported.applied), skipped: Int(imported.skipped))
            case .refused(let refused):
                outcome = .failed(Self.message(for: refused.reason))
            }
        } catch {
            outcome = .failed("Couldn’t import it: \(error.localizedDescription)")
        }
    }

    static func message(for refusal: ImportRefusal) -> String {
        switch refusal {
        case .notABackup: "That file isn’t a BackLog export. Nothing was imported."
        case .newerVersion: "That file comes from a newer version of BackLog. Update BackLog, then import it again."
        case .damaged: "That export is damaged: something in it is missing or malformed. Nothing was imported."
        }
    }
}
