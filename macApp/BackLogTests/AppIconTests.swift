import AppKit
import Testing

/// The app icon is in the built app (8.3, D54). Without it nothing fails: the
/// Dock and Finder just show a blank app.
struct AppIconTests {
    @Test func theBundleNamesItsIcon() {
        #expect(Bundle.main.object(forInfoDictionaryKey: "CFBundleIconName") as? String == "AppIcon")
        #expect(Bundle.main.url(forResource: "Assets", withExtension: "car") != nil)
        #expect(Bundle.main.url(forResource: "AppIcon", withExtension: "icns") != nil)
    }

    /// The menu bar's version of the mark. A missing image would leave only the count there.
    @Test func theMenuBarGlyphIsATemplate() throws {
        let glyph = try #require(NSImage(named: "MenuBarGlyph"))
        #expect(glyph.isTemplate)
        #expect(glyph.size == NSSize(width: 18, height: 15))
    }
}
