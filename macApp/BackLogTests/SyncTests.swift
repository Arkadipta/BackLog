import AppKit
import BackLogCore
import Foundation
import Testing
@testable import BackLog

/// Settings › Sync (3.5): the Keychain, the pairing link, the setup flow and
/// the triggers. The real Worker is checked by hand (3.5's Notes).
@MainActor
struct SyncTests {
    // Keychain ------------------------------------------------------------------

    /// In the sandboxed host app, so it runs with the app's own entitlements.
    @Test func theKeychainSavesLoadsAndForgetsTheSecret() throws {
        let store = KeychainSecretStore(service: "com.backlog.app.sync.tests")
        try SyncSecret.companion.forget(store: store)
        #expect(try SyncSecret.companion.load(store: store) == nil)

        let secret = SyncSecret.companion.generate()
        try secret.save(store: store)
        #expect(try SyncSecret.companion.load(store: store) == secret)
        let other = SyncSecret.companion.generate()
        try other.save(store: store)
        #expect(try SyncSecret.companion.load(store: store) == other)

        try SyncSecret.companion.forget(store: store)
        #expect(try store.read(key: "sync.secret.v1") == "")
        try SyncSecret.companion.forget(store: store)
    }

    // Pairing link and address -----------------------------------------------------

    @Test func aPairingLinkReadsBack() throws {
        let secret = SyncSecret.companion.generate().encoded
        let link = PairingLink(workerUrl: "https://backlog-sync.you.workers.dev", secret: secret)
        #expect(link.text == "backlog://pair?u=https%3A%2F%2Fbacklog-sync.you.workers.dev&k=\(secret)")
        #expect(PairingLink(parsing: "  \(link.text)\n") == link)
        #expect(link.qrCode() != nil)
    }

    @Test func aPairingLinkNeedsAnAddressAndAWellFormedSecret() {
        let secret = SyncSecret.companion.generate().encoded
        #expect(PairingLink(parsing: "backlog://pair?u=https://a.workers.dev&k=\(secret)") != nil)
        #expect(PairingLink(parsing: "backlog://pair?u=https://a.workers.dev&k=short") == nil)
        #expect(PairingLink(parsing: "backlog://pair?k=\(secret)") == nil)
        #expect(PairingLink(parsing: "https://pair?u=https://a.workers.dev&k=\(secret)") == nil)
        #expect(PairingLink(parsing: "hello") == nil)
    }

    @Test func workerAddressesAreNormalised() {
        #expect(WorkerAddress.normalize(" backlog-sync.you.workers.dev ") == "https://backlog-sync.you.workers.dev")
        #expect(WorkerAddress.normalize("https://Backlog-Sync.you.workers.dev/") == "https://backlog-sync.you.workers.dev")
        #expect(WorkerAddress.normalize("http://localhost:8787") == "http://localhost:8787")
        #expect(WorkerAddress.normalize("http://backlog-sync.you.workers.dev") == nil)
        #expect(WorkerAddress.normalize("https://backlog-sync.you.workers.dev/v1/ping") == nil)
        #expect(WorkerAddress.normalize("https://backlog-sync.you.workers.dev?x=1") == nil)
        #expect(WorkerAddress.normalize("backlog") == nil)
        #expect(WorkerAddress.normalize("") == nil)
    }

    // Setup -----------------------------------------------------------------------

    private func model(_ test: String = #function) async throws -> (SyncModel, AppSettings, InMemorySecretStore) {
        let data = try await TestDatabase().open()
        let settings = AppSettings(defaults: scratchDefaults(test))
        let secrets = InMemorySecretStore()
        return (SyncModel(data: data, settings: settings, secrets: secrets, timing: nil), settings, secrets)
    }

    @Test func aNewSetupShowsTheDerivedTokenAndNeedsATest() async throws {
        let (sync, _, _) = try await model()
        sync.beginSetup()
        let setup = try #require(sync.setup)
        #expect(setup.isNewSecret)
        #expect(setup.token == setup.secret.authToken)
        #expect(setup.token != setup.secret.encoded)
        #expect(!setup.canSave)

        await sync.testSetup()
        guard case .failed = setup.check else { Issue.record("an empty address can't be tested"); return }
    }

    /// Nothing listens on port 9, so the connection is refused at once.
    @Test func anUnreachableWorkerFailsTheTest() async throws {
        let (sync, _, _) = try await model()
        sync.beginSetup()
        let setup = try #require(sync.setup)
        setup.address = "http://127.0.0.1:9"
        await sync.testSetup()
        guard case .failed(let message) = setup.check else { Issue.record("expected a failure, got \(setup.check)"); return }
        #expect(message.hasPrefix("Can’t reach the Worker."))
        #expect(!setup.canSave)
        await sync.finishSetup()
        #expect(!sync.isPaired)
    }

    @Test func savingPairsAndUnpairingForgets() async throws {
        let (sync, settings, secrets) = try await model()
        let secret = SyncSecret.companion.generate()
        let text = PairingLink(workerUrl: "https://a.workers.dev", secret: secret.encoded).text
        #expect(sync.beginSetup(link: text))
        let setup = try #require(sync.setup)
        #expect(!setup.isNewSecret)
        #expect(setup.address == "https://a.workers.dev")

        // As a passed test leaves it.
        setup.check = .connected("https://a.workers.dev")
        setup.address = "https://b.workers.dev"
        #expect(!setup.canSave, "the address changed since the test")
        setup.address = "https://a.workers.dev/"
        #expect(setup.canSave)
        await sync.finishSetup()

        #expect(sync.setup == nil)
        #expect(sync.isPaired)
        #expect(sync.workerUrl == "https://a.workers.dev")
        #expect(settings.syncWorkerUrl == "https://a.workers.dev")
        #expect(try SyncSecret.companion.load(store: secrets) == secret)
        #expect(sync.pairingLink?.text == text)
        #expect(sync.status != nil)

        await sync.unpair()
        #expect(!sync.isPaired)
        #expect(sync.status == nil)
        #expect(settings.syncWorkerUrl == nil)
        #expect(try SyncSecret.companion.load(store: secrets) == nil)
        #expect(sync.pairingLink == nil)
    }

    @Test func aSavedPairingIsPickedUpAtLaunch() async throws {
        let (first, settings, secrets) = try await model()
        let secret = SyncSecret.companion.generate()
        #expect(first.beginSetup(link: PairingLink(workerUrl: "https://a.workers.dev", secret: secret.encoded).text))
        first.setup?.check = .connected("https://a.workers.dev")
        await first.finishSetup()

        let data = try await TestDatabase().open()
        let relaunched = SyncModel(data: data, settings: settings, secrets: secrets, timing: nil)
        relaunched.start()
        #expect(relaunched.workerUrl == "https://a.workers.dev")

        // The Keychain lost the secret: nothing to sync with.
        try SyncSecret.companion.forget(store: secrets)
        let orphaned = SyncModel(data: data, settings: settings, secrets: secrets, timing: nil)
        orphaned.start()
        #expect(!orphaned.isPaired)
        #expect(settings.syncWorkerUrl == nil)
    }

    // Triggers ----------------------------------------------------------------------

    private final class Runs {
        var forced: [Bool] = []
        var retryAt: Date?
    }

    @Test func triggersSyncAtStartAndOnceAfterABurstOfChanges() async throws {
        let runs = Runs()
        let triggers = SyncTriggers(timing: .init(debounce: .milliseconds(80), interval: .seconds(3600), afterWake: .zero)) { force in
            runs.forced.append(force)
            return nil
        }
        triggers.localChange()
        try await Task.sleep(for: .milliseconds(150))
        #expect(runs.forced.isEmpty, "nothing runs before start")

        triggers.start()
        try await eventually { runs.forced.count == 1 }
        for _ in 0..<5 {
            triggers.localChange()
            try await Task.sleep(for: .milliseconds(20))
        }
        try await eventually { runs.forced.count == 2 }
        try await Task.sleep(for: .milliseconds(200))
        #expect(runs.forced == [false, false])

        triggers.syncNow()
        try await eventually { runs.forced.count == 3 }
        #expect(runs.forced.last == true)

        triggers.stop()
        triggers.localChange()
        triggers.syncNow()
        try await Task.sleep(for: .milliseconds(200))
        #expect(runs.forced.count == 3)
    }

    /// The notifications are posted by hand: a test host can't choose to be in front.
    @Test func itSyncsAgainAndAgainWhileTheAppIsInFront() async throws {
        let runs = Runs()
        let triggers = SyncTriggers(timing: .init(interval: .seconds(3600), whileActive: .milliseconds(50))) { force in
            runs.forced.append(force)
            return nil
        }
        triggers.start()
        NotificationCenter.default.post(name: NSApplication.didBecomeActiveNotification, object: nil)
        try await eventually { runs.forced.count >= 5 }
        #expect(!runs.forced.contains(true))

        NotificationCenter.default.post(name: NSApplication.didResignActiveNotification, object: nil)
        try await Task.sleep(for: .milliseconds(100))
        let left = runs.forced.count
        try await Task.sleep(for: .milliseconds(300))
        #expect(runs.forced.count == left, "nothing once it's behind another app")
        triggers.stop()
    }

    @Test func aFailedCycleIsRetriedWhenItsBackoffEnds() async throws {
        let runs = Runs()
        let triggers = SyncTriggers(timing: .init(debounce: .seconds(60), interval: .seconds(3600), afterWake: .zero)) { force in
            runs.forced.append(force)
            defer { runs.retryAt = nil }
            return runs.retryAt
        }
        runs.retryAt = Date().addingTimeInterval(0.1)
        triggers.start()
        try await eventually { runs.forced.count == 2 }
        try await Task.sleep(for: .milliseconds(600))
        #expect(runs.forced.count == 2, "no retry once a cycle succeeds")
        triggers.stop()
    }
}
