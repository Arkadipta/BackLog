import AppKit
import SwiftUI

/// The quick-add panel (spec, Mac app › Three surfaces (3)): a floating panel
/// that takes typing without activating BackLog, so the Space doesn't change
/// and the main window stays where it is. It shows on every Space and over
/// full-screen apps.
final class QuickAddPanel: NSPanel {
    init() {
        // `.nonactivatingPanel` only works when it's in the style mask from the start.
        super.init(contentRect: .zero, styleMask: [.nonactivatingPanel], backing: .buffered, defer: false)
        isFloatingPanel = true
        level = .floating
        collectionBehavior = [.canJoinAllSpaces, .fullScreenAuxiliary, .ignoresCycle]
        hidesOnDeactivate = false
        isOpaque = false
        backgroundColor = .clear
        // The window's shadow follows the glass card's rounded shape (5.14);
        // `QuickAddPanelController` refreshes it as the card changes height.
        hasShadow = true
        isReleasedWhenClosed = false
        animationBehavior = .none
        title = "Quick Add"
    }

    // A borderless panel can't become key unless it says so, and it must, to take typing.
    override var canBecomeKey: Bool { true }
    override var canBecomeMain: Bool { false }

    /// The main menu's commands act on the main window, so they don't run from
    /// here. Text editing keys still reach the field, and Cmd+Q still quits.
    override func performKeyEquivalent(with event: NSEvent) -> Bool {
        if super.performKeyEquivalent(with: event) { return true }
        let modifiers = event.modifierFlags.intersection([.shift, .control, .option, .command])
        guard modifiers.contains(.command) else { return false }
        let key = event.charactersIgnoringModifiers?.lowercased() ?? ""
        if modifiers == .command, key == "q" { return false }
        if let action = Self.editingAction(key: key, modifiers: modifiers) {
            if !(firstResponder?.tryToPerform(action, with: self) ?? false) { NSSound.beep() }
            return true
        }
        // Cmd+arrows and Cmd+Backspace are the text view's own key bindings.
        if event.specialKey != nil, let field = firstResponder as? NSTextView {
            field.interpretKeyEvents([event])
            return true
        }
        NSSound.beep()
        return true
    }

    private static func editingAction(key: String, modifiers: NSEvent.ModifierFlags) -> Selector? {
        switch (key, modifiers) {
        case ("x", .command): #selector(NSText.cut(_:))
        case ("c", .command): #selector(NSText.copy(_:))
        case ("v", .command): #selector(NSText.paste(_:))
        case ("a", .command): #selector(NSText.selectAll(_:))
        case ("z", .command): Selector(("undo:"))
        case ("z", [.command, .shift]): Selector(("redo:"))
        default: nil
        }
    }
}

/// Shows, places and hides the panel, and acts on its keys.
@MainActor
final class QuickAddPanelController: NSObject, NSWindowDelegate {
    private let model: QuickAddModel
    /// Cmd+Return: the main window shows the saved task.
    private let showTask: (QuickAddModel.Saved) -> Void
    private var panel: QuickAddPanel?
    /// The panel's top edge, which stays put as the content grows.
    private var top: CGFloat = 0
    private var isHiding = false

    init(model: QuickAddModel, showTask: @escaping (QuickAddModel.Saved) -> Void) {
        self.model = model
        self.showTask = showTask
    }

    var isShown: Bool { panel?.isVisible == true }

    /// The hotkey: opens the panel, or closes it if it's open and has the keyboard.
    func toggle() {
        if let panel, panel.isVisible, panel.isKeyWindow { dismiss() } else { show() }
    }

    /// Opens the panel centred on the screen that holds the pointer, with the
    /// keyboard in its field.
    func show() {
        let panel = self.panel ?? makePanel()
        model.willShow()
        let opening = !panel.isVisible
        if opening {
            // The size it had last; `fit(height:)` corrects it once the content
            // is laid out. Asking the hosting view for its fitting size here,
            // before it's on screen, left its first open drawn but invisible.
            let size = panel.frame.height > 0
                ? panel.frame.size
                : NSSize(width: QuickAddView.width, height: 150)
            let screen = NSScreen.screens.first { NSMouseInRect(NSEvent.mouseLocation, $0.frame, false) } ?? NSScreen.main
            let visible = screen?.visibleFrame ?? NSRect(x: 0, y: 0, width: 1440, height: 900)
            top = (visible.midY + size.height / 2).rounded()
            panel.setFrame(NSRect(x: (visible.midX - size.width / 2).rounded(), y: top - size.height, width: size.width, height: size.height), display: true)
        }
        if opening { panel.alphaValue = 0 }
        panel.makeKeyAndOrderFront(nil)
        if let field = panel.initialFirstResponder { panel.makeFirstResponder(field) }
        if opening { animateOpen(panel) }
        panel.invalidateShadow()
    }

    /// Scale 0.96 to 1 with a fade, 120 ms (spec, Animated moments); only the
    /// fade with Reduce Motion. Done in AppKit: a SwiftUI animation started as
    /// a new panel first shows never ran, which left the panel invisible.
    private func animateOpen(_ panel: NSPanel) {
        let timing = CAMediaTimingFunction(name: .easeOut)
        // With Reduce Motion, the fade alone, as long as every crossfade (D42).
        let reduced = Motion.isReduced
        NSAnimationContext.runAnimationGroup { context in
            context.duration = reduced ? Motion.crossfadeSeconds : Motion.panelSeconds
            context.timingFunction = timing
            panel.animator().alphaValue = 1
        }
        guard !reduced, let layer = panel.contentView?.layer else { return }
        // Scale about the centre, whatever the layer's anchor point.
        let bounds = layer.bounds
        let pivot = CGPoint(
            x: bounds.midX - layer.anchorPoint.x * bounds.width, y: bounds.midY - layer.anchorPoint.y * bounds.height
        )
        var from = CATransform3DMakeTranslation(pivot.x, pivot.y, 0)
        from = CATransform3DScale(from, Motion.panelScale, Motion.panelScale, 1)
        from = CATransform3DTranslate(from, -pivot.x, -pivot.y, 0)
        let animation = CABasicAnimation(keyPath: "transform")
        animation.fromValue = NSValue(caTransform3D: from)
        animation.toValue = NSValue(caTransform3D: CATransform3DIdentity)
        animation.duration = Motion.panelSeconds
        animation.timingFunction = timing
        layer.add(animation, forKey: "open")
    }

    /// Escape or a click elsewhere: closes, keeping the text for a minute.
    func dismiss() {
        model.dismiss()
        hide()
    }

    private func hide() {
        guard let panel, panel.isVisible else { return }
        isHiding = true
        panel.orderOut(nil)
        isHiding = false
    }

    func handle(_ key: QuickAddKey) {
        switch key {
        case .cancel:
            dismiss()
        case .newLine:
            break
        case .createList:
            Task { await model.createList() }
        case .submit(let how):
            Task {
                switch await model.submit(how) {
                case .stay: break
                case .close: hide()
                case .show(let saved):
                    // Activate while the panel still has the keyboard: once it
                    // closes, the app before it gets the keyboard back, and
                    // macOS may then refuse BackLog's request to activate.
                    showTask(saved)
                    hide()
                }
            }
        }
    }

    // MARK: - NSWindowDelegate

    /// A click in another window or app closes the panel, as Escape does.
    func windowDidResignKey(_ notification: Notification) {
        guard !isHiding, panel?.isVisible == true else { return }
        dismiss()
    }

    // MARK: - Building

    private func makePanel() -> QuickAddPanel {
        let panel = QuickAddPanel()
        panel.delegate = self
        let root = QuickAddView(model: model) { [weak self] key in self?.handle(key) }
            .followsReduceMotion()
            .onGeometryChange(for: CGFloat.self) { $0.size.height } action: { [weak self] height in
                self?.fit(height: height)
            }
        let hosting = NSHostingView(rootView: root)
        hosting.sizingOptions = []
        hosting.wantsLayer = true
        panel.contentView = hosting
        self.panel = panel
        return panel
    }

    /// Keeps the top edge where it was as the content grows or shrinks.
    private func fit(height: CGFloat) {
        guard let panel, height > 0 else { return }
        var frame = panel.frame
        guard abs(frame.height - height) > 0.5 else { return }
        if !panel.isVisible { top = frame.maxY }
        frame.origin.y = top - height
        frame.size.height = height
        panel.setFrame(frame, display: true)
        panel.invalidateShadow()
    }
}
