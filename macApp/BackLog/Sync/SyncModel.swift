import BackLogCore
import Foundation
import Observation
import os

/// Sync on the Mac: pairing (D19), the engine for the chosen transport, its
/// triggers and its status for the sync dot. One secret serves both
/// transports (D18): the Cloudflare Worker (3.5), whose address lives in
/// UserDefaults, and a Syncthing folder (6.3), kept as a security-scoped
/// bookmark. The secret is in the Keychain. Both places are remembered, so
/// switching back needs no setup; one syncs at a time.
@MainActor @Observable
final class SyncModel {
    /// The Worker this Mac has been set up with, synced through or not.
    private(set) var workerUrl: String?
    /// The Syncthing folder, while it's open: only when Syncthing is chosen.
    private(set) var folder: URL?
    /// The transport this Mac syncs through; nil when it isn't set up.
    private(set) var transport: SyncTransportKind?
    /// What the engine is doing; nil when nothing syncs.
    private(set) var status: SyncStatus?
    /// The setup in progress, if any. It lives here, not in the Settings
    /// window, so closing the window midway doesn't lose the secret whose
    /// token is already on the Worker.
    var setup: SyncSetup?
    /// A Keychain, folder or database failure, for Settings › Sync.
    var errorMessage: String?

    var isPaired: Bool { transport != nil }
    var isSyncthing: Bool { transport == .syncthing }

    /// What pairs another device; it holds the secret. With Syncthing and no
    /// Worker, it carries the secret alone (D19).
    var pairingLink: PairingLink? {
        guard isPaired, let secret else { return nil }
        return PairingLink(workerUrl: workerUrl, secret: secret.encoded)
    }

    @ObservationIgnored private var secret: SyncSecret?
    @ObservationIgnored private var engine: SyncEngine?
    @ObservationIgnored private var triggers: SyncTriggers?
    @ObservationIgnored private var watcher: FolderWatcher?
    @ObservationIgnored private var observations: [Task<Void, Never>] = []
    @ObservationIgnored private var lastLocalChange: Int64?
    /// Whether the database has been told the transport this session (`cycle`).
    @ObservationIgnored private var selectionChecked = false
    /// Runs after each cycle that ran, failed or not: the old completed
    /// tasks' sweep (5.22), since a pull can bring a list's setting or an
    /// old completion.
    @ObservationIgnored var onCycle: (@MainActor () async -> Void)?

    let data: LocalData
    private let settings: AppSettings
    private let secrets: SecretStore
    private let timing: SyncTriggers.Timing?
    private let log = Logger(subsystem: "com.backlog.app", category: "sync")

    /// The Mac's sync interval, which caps the engine's backoff (D17).
    static let interval: Int64 = 5 * 60 * 1000

    /// With `timing` nil, nothing syncs by itself: the hosted tests call `syncNow()`.
    init(data: LocalData, settings: AppSettings, secrets: SecretStore, timing: SyncTriggers.Timing? = SyncTriggers.Timing()) {
        self.data = data
        self.settings = settings
        self.secrets = secrets
        self.timing = timing
    }

    /// Picks up the setup saved earlier, if there is one.
    func start() {
        guard engine == nil else { return }
        workerUrl = settings.syncWorkerUrl
        let kind = Self.kind(settings.syncTransport) ?? (workerUrl != nil ? .cloudflare : nil)
        guard let kind else { return }
        do {
            guard let secret = try SyncSecret.companion.load(store: secrets) else {
                // The Keychain lost it: there's nothing to sync with.
                forgetSetup()
                return
            }
            self.secret = secret
            transport = kind
            connect()
        } catch {
            errorMessage = "Couldn’t read the sync secret. \(error.localizedDescription)"
            log.error("Loading the sync secret failed: \(error.localizedDescription, privacy: .public)")
        }
    }

    func stop() {
        triggers?.stop()
        triggers = nil
        watcher?.stop()
        watcher = nil
        observations.forEach { $0.cancel() }
        observations = []
    }

    // Setup (D19) -------------------------------------------------------------

    /// D19 step 1: the token goes onto the Worker. A new secret, unless this
    /// Mac already has one (it syncs through Syncthing), whose token is then
    /// what the Worker needs.
    func beginSetup() {
        setup = SyncSetup(secret: secret ?? SyncSecret.companion.generate(), isNewSecret: true, address: "")
    }

    /// Pairs from another device's link: with its Worker, if it names one.
    /// False if the text isn't a pairing link, or names no Worker (then it's
    /// for a Syncthing folder: `pairingSecret(link:)`).
    func beginSetup(link text: String) -> Bool {
        guard let link = PairingLink(parsing: text), let url = link.workerUrl,
              let secret = try? SyncSecret.companion.parse(encoded: link.secret)
        else { return false }
        setup = SyncSetup(secret: secret, isNewSecret: false, address: url)
        return true
    }

    /// The secret in a pairing link that names no Worker, for `useSyncthing`.
    static func pairingSecret(link text: String) -> SyncSecret? {
        guard let link = PairingLink(parsing: text), link.workerUrl == nil else { return nil }
        return try? SyncSecret.companion.parse(encoded: link.secret)
    }

    func cancelSetup() {
        setup = nil
    }

    /// D19 step 3: "Test" calls `/v1/ping` with the setup's token.
    func testSetup() async {
        guard let setup else { return }
        guard let url = setup.normalizedAddress else {
            setup.check = .failed("Enter the Worker’s address, such as https://backlog-sync.you.workers.dev.")
            return
        }
        setup.check = .testing
        let result: ConnectionTest
        do {
            result = try await data.testCloudflare(workerUrl: url, secret: setup.secret)
        } catch {
            setup.check = .failed(error.localizedDescription)
            return
        }
        switch onEnum(of: result) {
        case .connected:
            setup.check = .connected(url)
        case .refused(let refused):
            setup.check = .failed(Self.describe(refused.kind, refused.message, newSecret: setup.isNewSecret))
        }
    }

    /// D19 step 4: keeps the secret in the Keychain and syncs through the Worker.
    func finishSetup() async {
        guard let setup, case .connected(let url) = setup.check, url == setup.normalizedAddress else { return }
        do {
            try setup.secret.save(store: secrets)
        } catch {
            setup.check = .failed("Couldn’t save the secret in the Keychain. \(error.localizedDescription)")
            return
        }
        disconnect()
        // This Mac starts with this Worker as a new device.
        do {
            try await data.restartSyncTransport(kind: .cloudflare)
        } catch {
            log.error("Resetting sync state failed: \(error.localizedDescription, privacy: .public)")
        }
        settings.syncWorkerUrl = url
        settings.syncTransport = SyncTransportKind.cloudflare.settingsName
        workerUrl = url
        secret = setup.secret
        transport = .cloudflare
        self.setup = nil
        errorMessage = nil
        connect()
    }

    // Choosing a transport (6.3) ------------------------------------------------

    /// Syncs through `folder`, which the open panel has just granted: a
    /// folder Syncthing shares with the other devices. Starts afresh there,
    /// pulling every other device's files and writing all of this Mac's.
    /// `secret` sets up sync with it first, for a Mac that isn't set up yet:
    /// a new one, or one from another device's link. False if it failed; the
    /// reason is in `errorMessage`.
    @discardableResult
    func useSyncthing(folder url: URL, secret newSecret: SyncSecret? = nil) async -> Bool {
        let bookmark: Data
        do {
            bookmark = try SyncFolder.bookmark(for: url)
        } catch {
            errorMessage = "Couldn’t keep access to that folder. \(error.localizedDescription)"
            return false
        }
        if let newSecret {
            do {
                try newSecret.save(store: secrets)
            } catch {
                errorMessage = "Couldn’t save the secret in the Keychain. \(error.localizedDescription)"
                return false
            }
            secret = newSecret
        }
        guard secret != nil else { return false }
        disconnect()
        do {
            // Another folder holds other files: no cursor into the last one counts.
            try await data.restartSyncTransport(kind: .syncthing)
        } catch {
            errorMessage = "Couldn’t switch to Syncthing. \(error.localizedDescription)"
            return false
        }
        settings.syncFolderBookmark = bookmark
        settings.syncTransport = SyncTransportKind.syncthing.settingsName
        transport = .syncthing
        setup = nil
        errorMessage = nil
        connect()
        return true
    }

    /// Switches back to the Worker this Mac was set up with, starting afresh
    /// there. Without one, it begins the Worker's setup with this Mac's secret.
    func useCloudflare() async {
        guard let workerUrl else {
            beginSetup()
            return
        }
        guard transport != .cloudflare else { return }
        disconnect()
        do {
            try await data.selectSyncTransport(kind: .cloudflare)
        } catch {
            errorMessage = "Couldn’t switch to the Worker. \(error.localizedDescription)"
        }
        settings.syncTransport = SyncTransportKind.cloudflare.settingsName
        self.workerUrl = workerUrl
        transport = .cloudflare
        errorMessage = nil
        connect()
    }

    // Set up --------------------------------------------------------------------

    /// "Sync Now": ignores a backoff and a refused token, though not the
    /// daily limit's pause.
    func syncNow() {
        if let triggers {
            triggers.syncNow()
        } else {
            Task { _ = await cycle(force: true) }
        }
    }

    /// Stops syncing and forgets the secret, the Worker and the folder. Tasks
    /// stay on this Mac, and on the Worker or in the folder; setting up again
    /// sends everything again, which changes nothing.
    func unpair() async {
        disconnect()
        transport = nil
        lastLocalChange = nil
        forgetSetup()
        do {
            try SyncSecret.companion.forget(store: secrets)
            // A cycle still running finds no sync state and fails quietly.
            try await data.selectSyncTransport(kind: nil)
            errorMessage = nil
        } catch {
            errorMessage = "Couldn’t finish unpairing. \(error.localizedDescription)"
        }
    }

    private func forgetSetup() {
        secret = nil
        workerUrl = nil
        settings.syncWorkerUrl = nil
        settings.syncFolderBookmark = nil
        settings.syncTransport = nil
    }

    // Devices (6.1) -----------------------------------------------------------

    /// The devices the Worker waits for before it purges old tombstones (D27),
    /// most recently seen first. A failure is in words.
    func syncedDevices() async -> Result<[SyncedDevice], DeviceListError> {
        guard let engine else { return .failure(DeviceListError(message: "This Mac isn’t paired.")) }
        let result: SyncedDevices
        do {
            result = try await engine.devices()
        } catch {
            return .failure(DeviceListError(message: error.localizedDescription))
        }
        switch onEnum(of: result) {
        case .loaded(let loaded): return .success(loaded.devices)
        case .failed(let failed): return .failure(DeviceListError(message: Self.describe(failed.kind, failed.message, newSecret: false)))
        }
    }

    /// "Forget": the Worker stops waiting for the device (D27). Nil when it
    /// worked, else what went wrong, in words.
    func forgetDevice(id: String) async -> String? {
        guard let engine else { return "This Mac isn’t paired." }
        do {
            let result = try await engine.forgetDevice(deviceId: id)
            if case .failed(let failed) = onEnum(of: result) {
                return Self.describe(failed.kind, failed.message, newSecret: false)
            }
            return nil
        } catch {
            return error.localizedDescription
        }
    }

    /// Starts the engine for `transport`, with its triggers; a Syncthing
    /// folder is opened from its bookmark and watched.
    private func connect() {
        guard let transport, let secret else { return }
        let engine: SyncEngine
        switch transport {
        case .cloudflare:
            guard let workerUrl else { return }
            engine = data.cloudflareSync(workerUrl: workerUrl, secret: secret, maxBackoffMillis: Self.interval)
        case .syncthing:
            guard let bookmark = settings.syncFolderBookmark else {
                errorMessage = "Choose the Syncthing folder again."
                return
            }
            do {
                let opened = try SyncFolder.open(bookmark)
                if let refreshed = opened.refreshed { settings.syncFolderBookmark = refreshed }
                folder = opened.url
            } catch {
                errorMessage = error.localizedDescription
                return
            }
            let path = folder!.path(percentEncoded: false)
            engine = data.syncthingSync(folder: FolderFileStore(rootPath: path), secret: secret, maxBackoffMillis: Self.interval)
        }
        self.engine = engine
        selectionChecked = false
        status = engine.status.value
        observations.append(observe(engine.status, for: self) { $0.status = $1 })

        let data = data
        let name = Host.current().localizedName ?? "Mac"
        Task { try? await data.setDeviceName(name: name) }

        guard let timing else { return }
        let triggers = SyncTriggers(timing: timing) { [weak self] force in
            await self?.cycle(force: force)
        }
        self.triggers = triggers
        observations.append(observe(data.localChanges, for: self) { model, value in
            let seq = value.int64Value
            defer { model.lastLocalChange = max(seq, model.lastLocalChange ?? seq) }
            if let last = model.lastLocalChange, seq > last { model.triggers?.localChange() }
        })
        if transport == .syncthing, let folder {
            let ownFiles = "/\(Self.folderRoot)/\(data.deviceId)/"
            let watcher = FolderWatcher(path: folder.path(percentEncoded: false)) { [weak self] paths in
                if paths.contains(where: { Self.isPeerFile($0, ownFiles: ownFiles) }) { self?.triggers?.folderChanged() }
            }
            if !watcher.start() { log.error("FSEvents wouldn’t watch the sync folder; syncing on the timer only") }
            self.watcher = watcher
        }
        triggers.start()
    }

    /// Stops the engine and lets go of the folder; what's set up stays.
    private func disconnect() {
        stop()
        engine = nil
        status = nil
        if let folder { SyncFolder.close(folder) }
        folder = nil
    }

    /// The folder inside the shared one that BackLog writes (D28).
    static let folderRoot = "backlog-sync"

    /// Whether a changed path is another device's file: inside `backlog-sync`,
    /// outside this Mac's own folder, and not one of Syncthing's temporary files.
    static func isPeerFile(_ path: String, ownFiles: String) -> Bool {
        guard path.contains("/\(folderRoot)/"), !path.contains(ownFiles), !path.hasSuffix("/\(folderRoot)") else { return false }
        let name = (path as NSString).lastPathComponent
        return !name.hasPrefix(".syncthing.") && !name.hasPrefix("~syncthing~") && !name.hasSuffix(".tmp")
    }

    private static func kind(_ name: String?) -> SyncTransportKind? {
        SyncTransportKind.allCases.first { $0.settingsName == name }
    }

    /// One cycle; when a failed one may be tried again, if it says.
    @discardableResult
    func cycle(force: Bool) async -> Date? {
        guard let engine, let transport else { return nil }
        if !selectionChecked {
            // The database agrees with Settings before the first cycle: a Mac
            // set up before 6.3 has no choice recorded, and one whose database
            // says otherwise starts the chosen transport afresh.
            do {
                try await data.selectSyncTransport(kind: transport)
                selectionChecked = true
            } catch {
                log.error("Choosing the transport failed: \(error.localizedDescription, privacy: .public)")
            }
        }
        guard self.engine === engine else { return nil }
        let report: SyncReport
        do {
            report = try await engine.sync(force: force)
        } catch {
            return nil
        }
        if report.ran { await onCycle?() }
        if report.ran, report.applied > 0 || report.accepted > 0 {
            log.info("Synced: pulled \(report.pulled), applied \(report.applied), pushed \(report.pushed), accepted \(report.accepted)")
        }
        guard case .failed(let failed) = onEnum(of: report.status), let at = failed.retryAt else { return nil }
        return Date(timeIntervalSince1970: Double(at.int64Value) / 1000)
    }

    // Words -------------------------------------------------------------------

    /// A failure, in words for the sync dot's popover and Settings.
    static func describe(_ kind: SyncErrorKind, _ message: String, newSecret: Bool = true) -> String {
        switch kind {
        case .network:
            "Can’t reach the Worker. \(message)"
        case .server:
            "The Worker had a problem. \(message)"
        case .rateLimited:
            "Cloudflare’s free daily limit is used up. Sync resumes after midnight UTC."
        case .unauthorized:
            newSecret
                ? "The Worker refused this token. Run the command again and paste the token shown here."
                : "The Worker refused this Mac’s token. The Worker may have been given another secret."
        case .notConfigured:
            newSecret
                ? "The Worker has no token yet. Run the command above, then test again."
                : "The Worker has no token. Set one up again in Settings › Sync."
        case .clockSkew:
            "This Mac’s clock is too far off. Check Date & Time in System Settings."
        case .codec:
            "A change from the Worker couldn’t be decrypted. Was it paired with another secret? \(message)"
        default:
            "Sync failed: \(message)"
        }
    }

    /// The same for the Syncthing folder (6.3), whose failures are the folder's.
    static func describeFolder(_ kind: SyncErrorKind, _ message: String) -> String {
        let reason = message.replacingOccurrences(of: "the sync folder failed: ", with: "")
        return switch kind {
        case .network:
            "Can’t use the sync folder. \(reason)"
        case .codec:
            "A change in the sync folder couldn’t be decrypted. Was another device set up with another secret? \(reason)"
        case .`protocol`:
            "The sync folder has a file BackLog can’t read. \(reason)"
        default:
            "Sync failed: \(reason)"
        }
    }

    /// `describe` or `describeFolder`, for the transport this Mac syncs through.
    func describe(_ failed: SyncStatusFailed) -> String {
        isSyncthing ? Self.describeFolder(failed.kind, failed.message) : Self.describe(failed.kind, failed.message, newSecret: false)
    }
}

extension SyncTransportKind {
    /// How `AppSettings.syncTransport` names it.
    var settingsName: String {
        switch self {
        case .cloudflare: "cloudflare"
        case .syncthing: "syncthing"
        }
    }
}

struct DeviceListError: Error, Equatable {
    let message: String
}

/// The setup in progress (D19).
@MainActor @Observable
final class SyncSetup {
    enum Check: Equatable {
        case untested
        case testing
        /// The Worker at this address accepted the token.
        case connected(String)
        case failed(String)
    }

    let secret: SyncSecret
    /// False when pairing from a link: the Worker already has its token.
    let isNewSecret: Bool
    var address: String
    var check: Check = .untested

    init(secret: SyncSecret, isNewSecret: Bool, address: String) {
        self.secret = secret
        self.isNewSecret = isNewSecret
        self.address = address
    }

    /// D19 step 2: what goes into `wrangler secret put AUTH_TOKEN`.
    var token: String { secret.authToken }

    var normalizedAddress: String? { WorkerAddress.normalize(address) }

    /// Only after a test of the address as it reads now.
    var canSave: Bool {
        if case .connected(let url) = check { url == normalizedAddress } else { false }
    }
}
