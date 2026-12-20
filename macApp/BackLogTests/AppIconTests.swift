import Foundation
import Testing

/// The app icon is in the built app (8.3, D54). Without it nothing fails: the
/// Dock and Finder just show a blank app.
struct AppIconTests {
    @Test func theBundleNamesItsIcon() {
        #expect(Bundle.main.object(forInfoDictionaryKey: "CFBundleIconName") as? String == "AppIcon")
        #expect(Bundle.main.url(forResource: "Assets", withExtension: "car") != nil)
        #expect(Bundle.main.url(forResource: "AppIcon", withExtension: "icns") != nil)
    }
}
