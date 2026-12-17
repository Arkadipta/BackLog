import CoreServices
import Foundation

/// The Syncthing folder (6.3): chosen once in an open panel, kept as a
/// security-scoped bookmark (spec, Mac plumbing), so the sandbox lets
/// BackLog back in after a relaunch without asking again.
enum SyncFolder {
    struct Opened {
        let url: URL
        /// A fresh bookmark to keep, when the old one was stale (the folder moved or was renamed).
        let refreshed: Data?
    }

    enum Failure: LocalizedError {
        case unresolved(String)

        var errorDescription: String? {
            switch self {
            case .unresolved(let reason): "The sync folder can’t be found. Choose it again. (\(reason))"
            }
        }
    }

    /// The bookmark to keep for `url`, which the open panel has just granted.
    static func bookmark(for url: URL) throws -> Data {
        try url.bookmarkData(options: [.withSecurityScope], includingResourceValuesForKeys: nil, relativeTo: nil)
    }

    /// Resolves a kept bookmark and starts using the folder. Balance with
    /// `close`. If macOS refuses access, the folder's first call fails and
    /// says so, as a sync failure.
    static func open(_ bookmark: Data) throws -> Opened {
        var stale = false
        let url: URL
        do {
            url = try URL(resolvingBookmarkData: bookmark, options: [.withSecurityScope], relativeTo: nil, bookmarkDataIsStale: &stale)
        } catch {
            throw Failure.unresolved(error.localizedDescription)
        }
        _ = url.startAccessingSecurityScopedResource()
        return Opened(url: url, refreshed: stale ? try? self.bookmark(for: url) : nil)
    }

    /// Harmless for a folder whose access never started.
    static func close(_ url: URL) {
        url.stopAccessingSecurityScopedResource()
    }

    /// How the folder reads in Settings: `~/Sync` rather than the whole path.
    static func displayPath(_ url: URL) -> String {
        (url.path(percentEncoded: false) as NSString).abbreviatingWithTildeInPath
    }
}

/// Watches the Syncthing folder with FSEvents, so the Mac syncs when another
/// device's files arrive (6.3). Syncthing writes files directly, without file
/// coordination, so an `NSFilePresenter` wouldn't hear of them.
///
/// Calls `onChange` on the main queue with the paths that changed, batched by
/// FSEvents' latency; the caller decides which matter.
@MainActor
final class FolderWatcher {
    /// What the C callback reaches through the stream's context.
    private final class Box: @unchecked Sendable {
        let onChange: @MainActor ([String]) -> Void
        init(_ onChange: @escaping @MainActor ([String]) -> Void) { self.onChange = onChange }
    }

    private let path: String
    private let box: Box
    private var stream: FSEventStreamRef?

    init(path: String, onChange: @escaping @MainActor ([String]) -> Void) {
        self.path = path
        box = Box(onChange)
    }

    /// False if FSEvents wouldn't watch the folder; the periodic syncs still run.
    @discardableResult
    func start(latency: TimeInterval = 0.5) -> Bool {
        guard stream == nil else { return true }
        var context = FSEventStreamContext(
            version: 0, info: Unmanaged.passUnretained(box).toOpaque(), retain: nil, release: nil, copyDescription: nil
        )
        let callback: FSEventStreamCallback = { _, info, _, paths, _, _ in
            guard let info else { return }
            let box = Unmanaged<Box>.fromOpaque(info).takeUnretainedValue()
            let changed = unsafeBitCast(paths, to: NSArray.self) as? [String] ?? []
            MainActor.assumeIsolated { box.onChange(changed) }
        }
        let flags = FSEventStreamCreateFlags(kFSEventStreamCreateFlagUseCFTypes | kFSEventStreamCreateFlagFileEvents)
        guard let created = FSEventStreamCreate(
            nil, callback, &context, [path] as CFArray, FSEventStreamEventId(kFSEventStreamEventIdSinceNow), latency, flags
        ) else { return false }
        FSEventStreamSetDispatchQueue(created, .main)
        guard FSEventStreamStart(created) else {
            FSEventStreamInvalidate(created)
            FSEventStreamRelease(created)
            return false
        }
        stream = created
        return true
    }

    func stop() {
        guard let stream else { return }
        FSEventStreamStop(stream)
        FSEventStreamInvalidate(stream)
        FSEventStreamRelease(stream)
        self.stream = nil
    }

    isolated deinit {
        stop()
    }
}
