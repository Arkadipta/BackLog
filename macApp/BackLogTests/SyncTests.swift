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

    @Test func aPairingLinkNeedsAWellFormedSecretAndAUsableAddressIfAny() {
        let secret = SyncSecret.companion.generate().encoded
        #expect(PairingLink(parsing: "backlog://pair?u=https://a.workers.dev&k=\(secret)") != nil)
        #expect(PairingLink(parsing: "backlog://pair?u=https://a.workers.dev&k=short") == nil)
        #expect(PairingLink(parsing: "backlog://pair?u=backlog&k=\(secret)") == nil)
        #expect(PairingLink(parsing: "https://pair?u=https://a.workers.dev&k=\(secret)") == nil)
        #expect(PairingLink(parsing: "hello") == nil)
    }

    /// For a Mac that syncs only through Syncthing (6.3, D19).
    @Test func aPairingLinkWithoutAWorkerCarriesTheSecretAlone() throws {
        let secret = SyncSecret.companion.generate()
        let link = PairingLink(workerUrl: nil, secret: secret.encoded)
        #expect(link.text == "backlog://pair?k=\(secret.encoded)")
        let parsed = try #require(PairingLink(parsing: link.text))
        #expect(parsed.workerUrl == nil)
        #expect(SyncModel.pairingSecret(link: link.text) == secret)
        // A link with a Worker is the Worker's setup, not a folder's.
        #expect(SyncModel.pairingSecret(link: PairingLink(workerUrl: "https://a.workers.dev", secret: secret.encoded).text) == nil)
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

    // Syncthing (6.3) ---------------------------------------------------------------

    /// A folder in the test host's container, as the open panel would grant one.
    private func syncFolder() throws -> URL {
        let url = URL.temporaryDirectory.appending(path: "BackLogSyncFolder-\(UUID().uuidString)", directoryHint: .isDirectory)
        try FileManager.default.createDirectory(at: url, withIntermediateDirectories: true)
        return url
    }

    @Test func aFolderSetsUpSyncthingAndConvergesWithAnotherDevice() async throws {
        let (sync, settings, secrets) = try await model()
        let folder = try syncFolder()
        defer { try? FileManager.default.removeItem(at: folder) }
        let secret = SyncSecret.companion.generate()
        #expect(await sync.useSyncthing(folder: folder, secret: secret))

        #expect(sync.isPaired)
        #expect(sync.transport == .syncthing)
        #expect(sync.folder?.standardizedFileURL == folder.standardizedFileURL)
        #expect(settings.syncFolderBookmark != nil)
        #expect(settings.syncTransport == "syncthing")
        #expect(settings.syncWorkerUrl == nil)
        #expect(try SyncSecret.companion.load(store: secrets) == secret)
        #expect(sync.pairingLink?.text == "backlog://pair?k=\(secret.encoded)")

        // Another device on the same folder and secret: the phone.
        let phone = try await TestDatabase().open()
        try await phone.selectSyncTransport(kind: .syncthing)
        let phoneSync = phone.syncthingSync(
            folder: FolderFileStore(rootPath: folder.path(percentEncoded: false)), secret: secret, maxBackoffMillis: 1000
        )

        let data = sync.data
        let list = try await data.lists.create(name: "Errands", color: .sky, icon: nil).id
        let context = settings.quickAddContext(lists: [])
        let task = try await data.tasks.createFromQuickAdd(
            result: QuickAddParser.shared.parse(text: "Milk", ctx: context), fallbackListId: list, fallbackDueDate: nil
        ).id
        await sync.cycle(force: true)
        try await eventually { sync.status.map { if case .idle(let idle) = onEnum(of: $0) { idle.lastSuccessAt != nil } else { false } } == true }
        #expect(try await phoneSync.sync(force: true).status is SyncStatusIdle)
        #expect(try await title(of: task, in: phone) == "Milk")

        _ = try await phone.tasks.setTitle(taskId: task, title: "Oat milk")
        #expect(try await phoneSync.sync(force: true).status is SyncStatusIdle)
        await sync.cycle(force: true)
        #expect(try await title(of: task, in: data) == "Oat milk")
        #expect(try await data.dump() == phone.dump())
        #expect(FileManager.default.fileExists(atPath: folder.appending(path: "backlog-sync/\(data.deviceId)").path(percentEncoded: false)))
    }

    private func title(of task: String, in data: LocalData) async throws -> String? {
        for await detail in data.tasks.detail(taskId: task) { return detail?.task.title }
        return nil
    }

    @Test func aRelaunchOpensTheFolderFromItsBookmark() async throws {
        let (first, settings, secrets) = try await model()
        let folder = try syncFolder()
        defer { try? FileManager.default.removeItem(at: folder) }
        #expect(await first.useSyncthing(folder: folder, secret: SyncSecret.companion.generate()))
        first.stop()

        let relaunched = SyncModel(data: try await TestDatabase().open(), settings: settings, secrets: secrets, timing: nil)
        relaunched.start()
        #expect(relaunched.transport == .syncthing)
        #expect(relaunched.folder?.standardizedFileURL == folder.standardizedFileURL)
        #expect(relaunched.status != nil)
        #expect(relaunched.errorMessage == nil)
    }

    @Test func switchingToTheWorkerWithoutOneBeginsItsSetupWithThisMacsSecret() async throws {
        let (sync, settings, _) = try await model()
        let folder = try syncFolder()
        defer { try? FileManager.default.removeItem(at: folder) }
        let secret = SyncSecret.companion.generate()
        #expect(await sync.useSyncthing(folder: folder, secret: secret))

        await sync.useCloudflare()
        let setup = try #require(sync.setup)
        #expect(setup.secret == secret)
        #expect(setup.isNewSecret, "the Worker needs this secret's token")
        #expect(sync.transport == .syncthing, "still on the folder until the Worker is set up")

        // Set up the Worker: Cloudflare is chosen, and the folder stays remembered.
        setup.address = "https://a.workers.dev"
        setup.check = .connected("https://a.workers.dev")
        await sync.finishSetup()
        #expect(sync.transport == .cloudflare)
        #expect(sync.folder == nil)
        #expect(settings.syncTransport == "cloudflare")
        #expect(settings.syncFolderBookmark != nil)
        #expect(sync.pairingLink?.workerUrl == "https://a.workers.dev")
        let data = sync.data
        #expect(try await data.selectedSyncTransport() == .cloudflare)

        // And back to the folder, then unpairing forgets both places.
        #expect(await sync.useSyncthing(folder: folder))
        #expect(sync.transport == .syncthing)
        #expect(sync.workerUrl == "https://a.workers.dev")
        #expect(try await data.selectedSyncTransport() == .syncthing)
        await sync.unpair()
        #expect(!sync.isPaired)
        #expect(settings.syncFolderBookmark == nil)
        #expect(settings.syncWorkerUrl == nil)
        #expect(settings.syncTransport == nil)
        #expect(try await data.selectedSyncTransport() == nil)
    }

    @Test func aMacSetUpBeforeSyncthingKeepsTheWorker() async throws {
        let (_, settings, secrets) = try await model()
        try SyncSecret.companion.generate().save(store: secrets)
        settings.syncWorkerUrl = "https://a.workers.dev"
        let sync = SyncModel(data: try await TestDatabase().open(), settings: settings, secrets: secrets, timing: nil)
        sync.start()
        #expect(sync.transport == .cloudflare)
        #expect(sync.workerUrl == "https://a.workers.dev")
    }

    @Test func onlyAnotherDevicesFilesWakeTheSync() {
        let own = "/backlog-sync/019a-own/"
        #expect(SyncModel.isPeerFile("/Users/a/Sync/backlog-sync/019a-peer/2026-12-18-1.ndjson", ownFiles: own))
        #expect(!SyncModel.isPeerFile("/Users/a/Sync/backlog-sync/019a-own/2026-12-18-1.ndjson", ownFiles: own))
        #expect(!SyncModel.isPeerFile("/Users/a/Sync/backlog-sync/019a-peer/.syncthing.2026-12-18-1.ndjson.tmp", ownFiles: own))
        #expect(!SyncModel.isPeerFile("/Users/a/Sync/backlog-sync/019a-peer/~syncthing~2026-12-18-1.ndjson.tmp", ownFiles: own))
        #expect(!SyncModel.isPeerFile("/Users/a/Sync/photos/cat.jpg", ownFiles: own))
        #expect(!SyncModel.isPeerFile("/Users/a/Sync/backlog-sync", ownFiles: own))
    }

    /// FSEvents, on a folder in the test host's container.
    @Test func theWatcherHearsAnotherDevicesFile() async throws {
        let folder = try syncFolder().resolvingSymlinksInPath()
        defer { try? FileManager.default.removeItem(at: folder) }
        final class Heard { var paths: [String] = [] }
        let heard = Heard()
        let watcher = FolderWatcher(path: folder.path(percentEncoded: false)) { heard.paths += $0 }
        #expect(watcher.start(latency: 0.05))
        defer { watcher.stop() }
        try await Task.sleep(for: .milliseconds(300))

        let peer = folder.appending(path: "backlog-sync/019a-peer", directoryHint: .isDirectory)
        try FileManager.default.createDirectory(at: peer, withIntermediateDirectories: true)
        try Data("{}\n".utf8).write(to: peer.appending(path: "2026-12-18-1.ndjson"))
        try await eventually { heard.paths.contains { SyncModel.isPeerFile($0, ownFiles: "/backlog-sync/019a-own/") } }
    }

    @Test func aFolderChangeSyncsOnceTheFilesSettle() async throws {
        let runs = Runs()
        let triggers = SyncTriggers(timing: .init(interval: .seconds(3600), afterWake: .zero, folderSettle: .milliseconds(80))) { force in
            runs.forced.append(force)
            return nil
        }
        triggers.start()
        try await eventually { runs.forced.count == 1 }
        for _ in 0..<5 {
            triggers.folderChanged()
            try await Task.sleep(for: .milliseconds(20))
        }
        try await eventually { runs.forced.count == 2 }
        try await Task.sleep(for: .milliseconds(200))
        #expect(runs.forced == [false, false])
        triggers.stop()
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
