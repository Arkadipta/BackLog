import AppKit
import ObjectiveC

/// Drag to reorder (spec, Animated moments): the dragged row lifts, on a
/// card with a soft shadow, and its neighbours slide out of the way. A
/// SwiftUI `List` offers neither, so this works on the `NSTableView` behind
/// it, which `NoTableHighlight` finds. With Reduce Motion the neighbours
/// don't slide (an insertion line instead), and the lift is the same still
/// image (D42: changes of place happen at once).
enum LiftedDrag {
    /// Gap feedback, and the lifted image, on the list's table.
    @MainActor static func install(on table: NSTableView, reduced: Bool) {
        let style: NSTableView.DraggingDestinationFeedbackStyle = reduced ? .regular : .gap
        if table.draggingDestinationFeedbackStyle != style { table.draggingDestinationFeedbackStyle = style }
        liftDragImages(of: table)
    }

    /// Gives this table a subclass of its own class whose drags begin with
    /// the lifted image. Only this instance changes class, as KVO does.
    @MainActor private static func liftDragImages(of table: NSTableView) {
        guard let original = object_getClass(table) else { return }
        let originalName = NSStringFromClass(original)
        // Already lifted, or observed by KVO, which has its own subclass.
        guard !originalName.hasPrefix(prefix), !originalName.hasPrefix("NSKVONotifying_") else { return }
        guard let lifted = subclass(of: original, named: prefix + originalName) else { return }
        object_setClass(table, lifted)
    }

    private static let prefix = "BackLogLifted_"

    @MainActor private static func subclass(of original: AnyClass, named name: String) -> AnyClass? {
        if let existing = NSClassFromString(name) { return existing }
        guard let made = objc_allocateClassPair(original, name, 0) else { return nil }
        let selector = #selector(NSDraggingSource.draggingSession(_:willBeginAt:))
        typealias WillBegin = @convention(c) (AnyObject, Selector, NSDraggingSession, NSPoint) -> Void
        let inherited = class_getMethodImplementation(original, selector)
        let block: @convention(block) (AnyObject, NSDraggingSession, NSPoint) -> Void = { table, session, point in
            if let inherited {
                unsafeBitCast(inherited, to: WillBegin.self)(table, selector, session, point)
            }
            MainActor.assumeIsolated { lift(session, in: table as? NSView) }
        }
        let types = "v@:@{CGPoint=dd}"
        class_addMethod(made, selector, imp_implementationWithBlock(block), types)
        objc_registerClassPair(made)
        return made
    }

    /// Redraws each dragged row as a card: the row's own image on the
    /// window's background, with rounded corners and a soft shadow.
    @MainActor private static func lift(_ session: NSDraggingSession, in view: NSView?) {
        let appearance = view?.effectiveAppearance ?? NSApp.effectiveAppearance
        session.enumerateDraggingItems(
            options: [], for: view, classes: [NSPasteboardItem.self], searchOptions: [:]
        ) { item, _, _ in
            let components = item.imageComponents ?? []
            guard !components.isEmpty else { return }
            let frame = item.draggingFrame
            let image = card(of: components, size: frame.size, appearance: appearance)
            let margin = Self.margin
            item.setDraggingFrame(frame.insetBy(dx: -margin, dy: -margin), contents: image)
        }
    }

    /// Room around the card for its shadow.
    private static let margin: CGFloat = 14

    @MainActor private static func card(
        of components: [NSDraggingImageComponent], size: NSSize, appearance: NSAppearance
    ) -> NSImage {
        let margin = Self.margin
        let full = NSSize(width: size.width + 2 * margin, height: size.height + 2 * margin)
        return NSImage(size: full, flipped: false) { _ in
            appearance.performAsCurrentDrawingAppearance {
                let rect = NSRect(x: margin, y: margin, width: size.width, height: size.height)
                let shape = NSBezierPath(roundedRect: rect, xRadius: 10, yRadius: 10)
                NSGraphicsContext.saveGraphicsState()
                let shadow = NSShadow()
                shadow.shadowColor = NSColor.black.withAlphaComponent(0.28)
                shadow.shadowBlurRadius = 12
                shadow.shadowOffset = NSSize(width: 0, height: -4)
                shadow.set()
                NSColor.controlBackgroundColor.setFill()
                shape.fill()
                NSGraphicsContext.restoreGraphicsState()
                NSColor.separatorColor.setStroke()
                shape.lineWidth = 0.5
                shape.stroke()
                shape.addClip()
                for component in components {
                    guard let contents = component.contents as? NSImage else { continue }
                    contents.draw(in: component.frame.offsetBy(dx: margin, dy: margin))
                }
            }
            return true
        }
    }
}
