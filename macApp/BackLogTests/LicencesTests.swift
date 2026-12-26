import AppKit
import SwiftUI
import Testing
@testable import BackLog

/// Settings › General › Open-source licences (8.6).
@MainActor
struct LicencesTests {
    @Test func theAppListsItsLibrariesWithTheirLicences() throws {
        let licences = try Licences.load()
        let names = Set(licences.libraries.map(\.name))
        #expect(names.count == licences.libraries.count)
        // One of each kind: a Swift package, its dependency, Kotlin's runtime and a library of the shared core's.
        for name in ["MarkdownUI", "swift-cmark", "KeyboardShortcuts", "SKIE", "org.jetbrains.kotlin:kotlin-stdlib", "io.ktor:ktor-client-darwin"] {
            #expect(names.contains(name), "\(name)")
        }
        for library in licences.libraries {
            #expect(!library.licences.isEmpty, "\(library.name)")
            for id in library.licences {
                #expect(licences.licences[id]?.text.isEmpty == false, "\(library.name): \(id)")
            }
        }
        let cmark = try #require(licences.libraries.first { $0.name == "swift-cmark" })
        #expect(licences.licences(of: cmark).first?.text.contains("John MacFarlane") == true)
    }

    /// Drawn in a window in light and dark, and saved with `BACKLOG_PREVIEWS`, as the main window's are.
    @Test(arguments: [false, true])
    func theSheetDraws(dark: Bool) async throws {
        let size = CGSize(width: 860, height: 520)
        let window = NSWindow(contentRect: CGRect(origin: .zero, size: size), styleMask: [.titled], backing: .buffered, defer: false)
        window.appearance = NSAppearance(named: dark ? .darkAqua : .aqua)
        window.isReleasedWhenClosed = false
        window.contentView = NSHostingView(rootView: LicencesView())
        window.setContentSize(size)
        window.orderFront(nil)
        defer { window.close() }
        try await Task.sleep(for: .seconds(1))

        let view = try #require(window.contentView)
        let rep = try #require(view.bitmapImageRepForCachingDisplay(in: view.bounds))
        view.cacheDisplay(in: view.bounds, to: rep)
        #expect(view.bounds.size == size)
        if ProcessInfo.processInfo.environment["BACKLOG_PREVIEWS"] != nil {
            let folder = URL.temporaryDirectory.appending(path: "BackLogPreviews", directoryHint: .isDirectory)
            try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
            let png = try #require(rep.representation(using: .png, properties: [:]))
            try png.write(to: folder.appending(path: "Licences-\(dark ? "dark" : "light").png"))
        }
    }
}
