import AppKit
import BackLogCore
import SwiftUI
import Testing
@testable import BackLog

/// The redesign's colours and shared components (5.10): the list colour
/// mapping, the glyphs' shapes, the flow layout, the previews and their
/// fake data.
@MainActor
struct ComponentsTests {
    // MARK: - Colours (D43)

    @Test func listColoursMapToTheirSystemColours() {
        let expected: [ListColor: Color] = [
            .sky: .blue, .mint: .green, .rose: .pink, .amber: .yellow,
            .coral: .orange, .violet: .indigo, .slate: .gray, .teal: .teal,
        ]
        #expect(Set(ListColor.allCases) == Set(expected.keys))
        for color in ListColor.allCases {
            #expect(color.color == expected[color], "\(color)")
        }
        #expect(Color.context == .purple)
        // Nothing else in quick-add is purple, so a context's token stands out.
        #expect(QuickAddChip.Tint.context.color == .purple)
        #expect(QuickAddChip.Tint.repeats.color != .purple)
    }

    @Test func statusCategoriesTakeTheHandoffsColours() {
        #expect(StatusCategory.open.tint == .secondary)
        #expect(StatusCategory.active.tint == .blue)
        #expect(StatusCategory.stalled.tint == .orange)
        #expect(StatusCategory.done.tint == .green)
        #expect(StatusCategory.cancelled.tint == .red)
        for category in StatusCategory.allCases {
            #expect(NSImage(systemSymbolName: category.symbol, accessibilityDescription: nil) != nil, "\(category)")
        }
    }

    // MARK: - StatusGlyph

    /// Drawn in black on white at 10 pixels a grid unit: each category's
    /// shape is where it should be, and the tick and cross are cut out of
    /// the disc, so the background shows through them.
    @Test func eachGlyphHasItsShape() throws {
        func glyph(_ category: StatusCategory) throws -> Pixels {
            try Pixels(StatusGlyph(category: category, size: 240, tint: .black).background(.white))
        }
        let open = try glyph(.open)
        #expect(open.isDark(12, 2.2))
        #expect(!open.isDark(12, 12))
        #expect(!open.isDark(16, 12))

        let active = try glyph(.active)
        #expect(active.isDark(16, 12))
        #expect(!active.isDark(8, 12))

        let stalled = try glyph(.stalled)
        #expect(stalled.isDark(9.75, 12))
        #expect(stalled.isDark(14.25, 12))
        #expect(!stalled.isDark(12, 12))

        let done = try glyph(.done)
        #expect(done.isDark(12, 6))
        #expect(done.isDark(6, 12))
        #expect(!done.isDark(10.5, 15))

        let cancelled = try glyph(.cancelled)
        #expect(cancelled.isDark(12, 5))
        #expect(!cancelled.isDark(12, 12))
    }

    // MARK: - FlowLayout

    @Test func flowLayoutWrapsWhenALineIsFull() {
        let sizes = [CGSize(width: 40, height: 20), CGSize(width: 50, height: 24), CGSize(width: 30, height: 20)]
        let (frames, size) = FlowLayout.arrange(sizes, width: 100, spacing: 6, lineSpacing: 8)
        #expect(frames[0] == CGRect(x: 0, y: 2, width: 40, height: 20))  // centred on the 24 pt line
        #expect(frames[1] == CGRect(x: 46, y: 0, width: 50, height: 24))
        #expect(frames[2] == CGRect(x: 0, y: 32, width: 30, height: 20))  // 24 + 8
        #expect(size == CGSize(width: 96, height: 52))
    }

    @Test func flowLayoutGivesAWideItemALineOfItsOwn() {
        let sizes = [CGSize(width: 30, height: 20), CGSize(width: 300, height: 20), CGSize(width: 30, height: 20)]
        let (frames, size) = FlowLayout.arrange(sizes, width: 100, spacing: 6, lineSpacing: 6)
        #expect(frames.map(\.minY) == [0, 26, 52])
        #expect(frames[1].width == 100)
        #expect(size.width == 100)
    }

    @Test func flowLayoutWithoutAWidthIsOneLine() {
        let sizes = Array(repeating: CGSize(width: 50, height: 20), count: 20)
        let (frames, size) = FlowLayout.arrange(sizes, width: .infinity, spacing: 6, lineSpacing: 6)
        #expect(Set(frames.map(\.minY)) == [0])
        #expect(size == CGSize(width: 20 * 50 + 19 * 6, height: 20))
        #expect(FlowLayout.arrange([], width: 100, spacing: 6, lineSpacing: 6).size == .zero)
    }

    // MARK: - Previews

    /// Each component's preview draws, in light on the left and dark on the
    /// right. With `BACKLOG_PREVIEWS` set (`TEST_RUNNER_BACKLOG_PREVIEWS=1`
    /// for xcodebuild), they're saved as PNGs in the sandbox's temporary
    /// directory, under `BackLogPreviews`.
    @Test(arguments: ["StatusGlyph", "MetaChip", "ListIcon", "FlowLayout", "PropertyTile"])
    func previewsDrawInBothAppearances(_ name: String) throws {
        let gallery: AnyView = switch name {
        case "StatusGlyph": AnyView(StatusGlyphGallery())
        case "MetaChip": AnyView(MetaChipGallery())
        case "ListIcon": AnyView(ListIconGallery())
        case "FlowLayout": AnyView(FlowLayoutGallery())
        default: AnyView(PropertyTileGallery())
        }
        let renderer = ImageRenderer(content: gallery)
        renderer.scale = 2
        let image = try #require(renderer.cgImage)
        #expect(image.width > 200 && image.height > 40)

        let pixels = Pixels(image)
        // The corners are the two appearances' window backgrounds.
        #expect(pixels.luminance(x: 2, y: 2) > 0.8)
        #expect(pixels.luminance(x: image.width - 3, y: 2) < 0.3)

        if ProcessInfo.processInfo.environment["BACKLOG_PREVIEWS"] != nil {
            let folder = URL.temporaryDirectory.appending(path: "BackLogPreviews", directoryHint: .isDirectory)
            try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
            let url = folder.appending(path: "\(name).png")
            let png = try #require(NSBitmapImageRep(cgImage: image).representation(using: .png, properties: [:]))
            try png.write(to: url)
        }
    }

    @Test func previewDataHasWhatLaterPreviewsNeed() {
        #expect(Set(PreviewData.lists.map(\.color)) == Set(ListColor.allCases))
        #expect(PreviewData.lists.filter(\.isInbox).count == 1)
        #expect(PreviewData.twoStatuses.map(\.name) == ["TODO", "DONE"])
        #expect(PreviewData.manyStatuses.count >= 10)
        #expect(Set(PreviewData.manyStatuses.map(\.category)) == Set(StatusCategory.allCases))
        // In category order, as Settings keeps them.
        let order = StatusCategory.allCases
        let ranks = PreviewData.manyStatuses.map { order.firstIndex(of: $0.category)! }
        #expect(ranks == ranks.sorted())
        #expect(PreviewData.contexts.count >= 10)
    }

    /// The seeded database behind screen previews (5.11 onwards).
    @Test func previewModelsSeedARealDatabase() async throws {
        let models = try await PreviewModels.make()
        try await eventually {
            models.lists.lists.count == PreviewData.lists.count
                && models.contexts.summaries.count == PreviewData.contexts.count
                && models.taskList.contents?.open.count == PreviewData.inboxRows.filter { !$0.task.isCompleted }.count
        }
        let work = try #require(models.lists.lists.first { $0.name == "Work" })
        let personal = try #require(models.lists.lists.first { $0.name == "Personal" })
        #expect(models.statuses.set(ofList: work.id).count == PreviewData.manyStatuses.count)
        #expect(models.statuses.set(ofList: personal.id).count == 2)
        #expect(!models.statuses.usesStatuses(personal.id))

        let contents = try #require(models.taskList.contents)
        #expect(contents.list.isInbox)
        #expect(contents.completed.count == 2)
        let ongoing = try #require(contents.open.first { $0.task.title == "Hello Test Task." })
        #expect(ongoing.status.name == "ONGOING")
        #expect(ongoing.fields.map(\.key) == ["ticket"])
        let laundry = try #require(contents.open.first { $0.task.title == "Do laundry" })
        #expect(laundry.contexts.map(\.name) == ["home"])
        #expect(laundry.progress?.total == 1)
        #expect(contents.completed.contains { $0.status.category == .cancelled })
    }
}

/// A rendered image's pixels, to check what was drawn.
private struct Pixels {
    let width: Int
    let height: Int
    private let bytes: [UInt8]

    @MainActor
    init(_ view: some View) throws {
        let renderer = ImageRenderer(content: view)
        renderer.scale = 1
        self.init(try #require(renderer.cgImage))
    }

    init(_ image: CGImage) {
        width = image.width
        height = image.height
        var bytes = [UInt8](repeating: 0, count: width * height * 4)
        let context = CGContext(
            data: &bytes, width: width, height: height, bitsPerComponent: 8, bytesPerRow: width * 4,
            space: CGColorSpace(name: CGColorSpace.sRGB)!, bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue
        )!
        context.draw(image, in: CGRect(x: 0, y: 0, width: width, height: height))
        self.bytes = bytes
    }

    /// 0 for black, 1 for white, at a pixel counted from the top left.
    func luminance(x: Int, y: Int) -> Double {
        let i = (y * width + x) * 4
        return (0.2126 * Double(bytes[i]) + 0.7152 * Double(bytes[i + 1]) + 0.0722 * Double(bytes[i + 2])) / 255
    }

    /// At a point of a glyph's 24-unit grid.
    func isDark(_ x: CGFloat, _ y: CGFloat) -> Bool {
        let scale = CGFloat(width) / 24
        return luminance(x: Int(x * scale), y: Int(y * scale)) < 0.5
    }
}
