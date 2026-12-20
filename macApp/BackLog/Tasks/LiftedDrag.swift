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
        // The table's own class: KVO's subclass, if it has one now, says it's the class it observes.
        hook(table.classForCoder)
        objc_setAssociatedObject(table, &isLiftedKey, true, .OBJC_ASSOCIATION_RETAIN_NONATOMIC)
    }

    /// Whether `table`'s drags lift. Other tables of its class, such as the
    /// sidebar's, drag as the system has them.
    @MainActor static func isInstalled(on table: NSTableView) -> Bool {
        objc_getAssociatedObject(table, &isLiftedKey) != nil
    }

    @MainActor private static var isLiftedKey: UInt8 = 0
    @MainActor private static var hooked: Set<ObjectIdentifier> = []

    /// Makes drags from tables of this class begin with the lifted image, if
    /// the table was installed. Once per class.
    ///
    /// The method goes on the class. Never give a table a class of its own
    /// instead (`object_setClass`): AppKit observes the table with KVO while
    /// it animates its height, as Completed closes, and KVO changes the
    /// table's class too. A subclass made over KVO's has none of the storage
    /// KVO keeps with its class, so the next frame crashes (8.1).
    @MainActor private static func hook(_ tableClass: AnyClass) {
        guard hooked.insert(ObjectIdentifier(tableClass)).inserted else { return }
        let selector = #selector(NSDraggingSource.draggingSession(_:willBeginAt:))
        typealias WillBegin = @convention(c) (AnyObject, Selector, NSDraggingSession, NSPoint) -> Void
        // Its own or the one it inherits; nil if it has neither.
        let original = class_getInstanceMethod(tableClass, selector).map(method_getImplementation)
        let block: @convention(block) (AnyObject, NSDraggingSession, NSPoint) -> Void = { table, session, point in
            if let original {
                unsafeBitCast(original, to: WillBegin.self)(table, selector, session, point)
            }
            MainActor.assumeIsolated {
                guard let table = table as? NSTableView, isInstalled(on: table) else { return }
                lift(session, in: table)
            }
        }
        class_replaceMethod(tableClass, selector, imp_implementationWithBlock(block), "v@:@{CGPoint=dd}")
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
