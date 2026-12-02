import KeyboardShortcuts

/// The global hotkeys (spec, Mac app › Global hotkeys), re-recordable in
/// Settings. KeyboardShortcuts keeps them in the standard UserDefaults.
extension KeyboardShortcuts.Name {
    /// Option+Shift+Space. Option+Space is often taken by Raycast or Alfred.
    static let quickAdd = Self("quickAdd", initial: .init(.space, modifiers: [.option, .shift]))
    static let showMainWindow = Self("showMainWindow", initial: .init(.t, modifiers: [.option, .shift]))
}
