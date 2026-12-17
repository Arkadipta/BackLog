import BackLogCore
import Foundation
import Observation
import os

/// Cloudflare sync on the Mac (3.5): pairing (D19), the engine, its triggers
/// and its status for the sync dot. The Worker's address lives in
/// UserDefaults and the secret in the Keychain; when both are there, the Mac
/// is paired.
@MainActor @Observable
final class SyncModel {
    /// The Worker this Mac syncs with; nil when it isn't paired.
    private(set) var workerUrl: String?
    /// What the engine is doing; nil when not paired.
    private(set) var status: SyncStatus?
    /// The setup in progress, if any. It lives here, not in the Settings
    /// window, so closing the window midway doesn't lose the secret whose
    /// token is already on the Worker.
    var setup: SyncSetup?
    /// A Keychain or database failure, for Settings › Sync.
    var errorMessage: String?

    var isPaired: Bool { workerUrl != nil }

    /// What pairs another device; it holds the secret.
    var pairingLink: PairingLink? {
        guard let workerUrl, let secret else { return nil }
        return PairingLink(workerUrl: workerUrl, secret: secret.encoded)
    }

    @ObservationIgnored private var secret: SyncSecret?
    @ObservationIgnored private var engine: SyncEngine?
    @ObservationIgnored private var triggers: SyncTriggers?
    @ObservationIgnored private var observations: [Task<Void, Never>] = []
    @ObservationIgnored private var lastLocalChange: Int64?
    /// Runs after each cycle that ran, failed or not: the old completed
    /// tasks' sweep (5.22), since a pull can bring a list's setting or an
    /// old completion.
    @ObservationIgnored var onCycle: (@MainActor () async -> Void)?

    private let data: LocalData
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

    /// Picks up the pairing saved earlier, if there is one.
    func start() {
        guard engine == nil, let url = settings.syncWorkerUrl else { return }
        do {
            guard let secret = try SyncSecret.companion.load(store: secrets) else {
                // The Keychain lost it: there's nothing to sync with.
                settings.syncWorkerUrl = nil
                return
            }
            connect(url: url, secret: secret)
        } catch {
            errorMessage = "Couldn’t read the sync secret. \(error.localizedDescription)"
            log.error("Loading the sync secret failed: \(error.localizedDescription, privacy: .public)")
        }
    }

    func stop() {
        triggers?.stop()
        triggers = nil
        observations.forEach { $0.cancel() }
        observations = []
    }

    // Setup (D19) -------------------------------------------------------------

    /// D19 step 1: a new secret, whose token goes onto the Worker.
    func beginSetup() {
        setup = SyncSetup(secret: SyncSecret.companion.generate(), isNewSecret: true, address: "")
    }

    /// Pairs with a Worker that already has a secret, from its pairing link.
    /// False if the text isn't one.
    func beginSetup(link text: String) -> Bool {
        guard let link = PairingLink(parsing: text),
              let secret = try? SyncSecret.companion.parse(encoded: link.secret)
        else { return false }
        setup = SyncSetup(secret: secret, isNewSecret: false, address: link.workerUrl)
        return true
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

    /// D19 step 4: keeps the secret in the Keychain and starts syncing.
    func finishSetup() async {
        guard let setup, case .connected(let url) = setup.check, url == setup.normalizedAddress else { return }
        do {
            try setup.secret.save(store: secrets)
        } catch {
            setup.check = .failed("Couldn’t save the secret in the Keychain. \(error.localizedDescription)")
            return
        }
        // A pairing from before an unpair is gone, but make sure: this Mac
        // starts with this Worker as a new device.
        do {
            try await data.resetCloudflareSync()
        } catch {
            log.error("Resetting sync state failed: \(error.localizedDescription, privacy: .public)")
        }
        settings.syncWorkerUrl = url
        self.setup = nil
        errorMessage = nil
        connect(url: url, secret: setup.secret)
    }

    // Paired --------------------------------------------------------------------

    /// "Sync Now": ignores a backoff and a refused token, though not the
    /// daily limit's pause.
    func syncNow() {
        if let triggers {
            triggers.syncNow()
        } else {
            Task { _ = await cycle(force: true) }
        }
    }

    /// Stops syncing and forgets the secret. Tasks stay on this Mac and on the
    /// Worker; pairing again sends everything again, which changes nothing.
    func unpair() async {
        stop()
        engine = nil
        secret = nil
        workerUrl = nil
        status = nil
        lastLocalChange = nil
        settings.syncWorkerUrl = nil
        do {
            try SyncSecret.companion.forget(store: secrets)
            // A cycle still running finds no sync state and fails quietly.
            try await data.resetCloudflareSync()
            errorMessage = nil
        } catch {
            errorMessage = "Couldn’t finish unpairing. \(error.localizedDescription)"
        }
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

    private func connect(url: String, secret: SyncSecret) {
        let engine = data.cloudflareSync(workerUrl: url, secret: secret, maxBackoffMillis: Self.interval)
        self.engine = engine
        self.secret = secret
        workerUrl = url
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
        triggers.start()
    }

    /// One cycle; when a failed one may be tried again, if it says.
    @discardableResult
    func cycle(force: Bool) async -> Date? {
        guard let engine else { return nil }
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
