import AppKit
import BackLogCore
import SwiftUI

/// What a key does in the quick-add field (spec, Quick-add panel keys).
enum QuickAddKey: Equatable {
    case submit(QuickAddModel.Submit)
    /// Shift+Return: a new line, for sub-tasks (` - `) or notes.
    case newLine
    /// Escape or Cmd+W: close without saving.
    case cancel
    /// Cmd+L: take the "Create list" offer.
    case createList

    private static let returnKey: UInt16 = 36
    private static let enterKey: UInt16 = 76
    private static let escapeKey: UInt16 = 53

    /// Nil for a key the text view handles itself. In a task add field
    /// (`inRow`), Cmd+W closes the window, as it does everywhere else in it.
    static func action(
        keyCode: UInt16, modifiers: NSEvent.ModifierFlags, characters: String?, inRow: Bool = false
    ) -> QuickAddKey? {
        let modifiers = modifiers.intersection([.shift, .control, .option, .command])
        switch keyCode {
        case returnKey, enterKey:
            if modifiers == .shift { return .newLine }
            if modifiers == .command { return .submit(.show) }
            if modifiers == .option { return .submit(.keepOpen) }
            return modifiers.isEmpty ? .submit(.close) : nil
        case escapeKey:
            return modifiers.isEmpty ? .cancel : nil
        default:
            guard modifiers == .command else { return nil }
            switch characters?.lowercased() {
            case "w": return inRow ? nil : .cancel
            case "l": return .createList
            default: return nil
            }
        }
    }
}

/// The field, with each recognised token coloured in place. SwiftUI's
/// `TextField` can't colour a range or see Backspace at a particular spot,
/// so this wraps an `NSTextView`. The panel's and the menu bar's take several
/// lines; a task add field's (`Metrics.row`) takes one, which wraps.
struct QuickAddField: NSViewRepresentable {
    /// The type size, and how far the field grows before it scrolls.
    struct Metrics {
        let font: NSFont
        let lineHeight: CGFloat
        let maxLines: CGFloat
        /// A task add field in a list (2.8): one line of text, no Shift+Return
        /// lines, and the window's own Cmd+W.
        let inRow: Bool
        /// The chips' size under the field.
        let chips: QuickAddChipStyle

        @MainActor init(
            size: CGFloat, weight: NSFont.Weight = .regular, maxLines: CGFloat, inRow: Bool = false, chips: QuickAddChipStyle
        ) {
            font = .systemFont(ofSize: size, weight: weight)
            lineHeight = NSLayoutManager().defaultLineHeight(for: font).rounded(.up)
            self.maxLines = maxLines
            self.inRow = inRow
            self.chips = chips
        }

        /// The quick-add panel's: 22 pt medium, as the handoff draws it (5.14).
        @MainActor static let panel = Metrics(size: 22, weight: .medium, maxLines: 8, chips: .panel)
        /// The menu bar window's.
        @MainActor static let menuBar = Metrics(size: 15, maxLines: 5, chips: .menuBar)
        /// The task add fields', at the rows' size. Long text wraps up to five
        /// lines, then scrolls, so the caret stays in view (dogfood.md item 5).
        @MainActor static let row = Metrics(size: NSFont.systemFontSize, maxLines: 5, inRow: true, chips: .row)
    }

    var metrics: Metrics = .panel
    let text: String
    let chips: [QuickAddChip]
    /// The height the text needs, up to a limit; then it scrolls.
    @Binding var height: CGFloat
    let onChange: (String, (range: TextSpan, length: Int)?) -> Void
    let onKey: (QuickAddKey) -> Void
    /// Backspace at this UTF-16 offset; true if a chip took it.
    let onBackspace: (Int) -> Bool
    /// The field lost the keyboard to another view in its window.
    var onBlur: () -> Void = {}
    /// The context the `@word` at the caret could be, shown after the caret
    /// in grey; Tab or Return takes it (2.9).
    var suggestion: ContextSuggestion?
    /// The caret's UTF-16 offset, or nil while text is selected.
    var onCaret: (Int?) -> Void = { _ in }
    /// Escape while a suggestion shows.
    var onDismissSuggestion: () -> Void = {}

    func makeCoordinator() -> Coordinator { Coordinator(self) }

    func makeNSView(context: NSViewRepresentableContext<Self>) -> NSScrollView {
        // TextKit 1, for the layout manager's temporary attributes, which
        // colour text without touching the text, its undo or typing attributes.
        let textView = QuickAddTextView(usingTextLayoutManager: false)
        textView.delegate = context.coordinator
        textView.coordinator = context.coordinator
        textView.font = metrics.font
        textView.textColor = .labelColor
        textView.insertionPointColor = .controlAccentColor
        textView.drawsBackground = false
        textView.isRichText = false
        textView.importsGraphics = false
        textView.allowsUndo = true
        textView.usesFindBar = false
        // Quick-add syntax must reach the parser as typed: smart quotes would
        // break `+"Home admin"`, and a dash or a correction would change words.
        textView.isAutomaticQuoteSubstitutionEnabled = false
        textView.isAutomaticDashSubstitutionEnabled = false
        textView.isAutomaticTextReplacementEnabled = false
        textView.isAutomaticSpellingCorrectionEnabled = false
        textView.isAutomaticTextCompletionEnabled = false
        textView.isAutomaticLinkDetectionEnabled = false
        textView.isAutomaticDataDetectionEnabled = false
        textView.isContinuousSpellCheckingEnabled = false
        textView.isGrammarCheckingEnabled = false
        textView.smartInsertDeleteEnabled = false
        textView.inlinePredictionType = .no
        textView.writingToolsBehavior = .none
        textView.textContainerInset = .zero
        textView.textContainer?.lineFragmentPadding = 0
        textView.textContainer?.widthTracksTextView = true
        textView.isVerticallyResizable = true
        textView.isHorizontallyResizable = false
        textView.autoresizingMask = [.width]
        textView.minSize = .zero
        textView.maxSize = NSSize(width: CGFloat.greatestFiniteMagnitude, height: .greatestFiniteMagnitude)
        textView.inRow = metrics.inRow
        textView.setAccessibilityLabel("New task")
        textView.string = text

        let scrollView = NSScrollView()
        scrollView.documentView = textView
        scrollView.drawsBackground = false
        scrollView.borderType = .noBorder
        // Only past `maxLines`; `fitHeight` turns it on.
        scrollView.hasVerticalScroller = false
        scrollView.autohidesScrollers = true
        scrollView.verticalScrollElasticity = .none
        context.coordinator.textView = textView
        return scrollView
    }

    func updateNSView(_ scrollView: NSScrollView, context: NSViewRepresentableContext<Self>) {
        context.coordinator.field = self
        guard let textView = context.coordinator.textView else { return }
        // Text set from outside: cleared after a save, or after a minute.
        if textView.string != text, !textView.hasMarkedText() {
            context.coordinator.isApplyingUpdate = true
            textView.string = text
            textView.setSelectedRange(NSRange(location: (text as NSString).length, length: 0))
            context.coordinator.isApplyingUpdate = false
        }
        textView.ghost = suggestion.map { QuickAddTextView.Ghost(offset: $0.end, text: $0.ghost) }
        context.coordinator.paint()
        context.coordinator.fitHeight()
    }

    @MainActor
    final class Coordinator: NSObject, NSTextViewDelegate {
        var field: QuickAddField
        /// Set by `makeNSView`, or by a test that hosts the text view itself.
        weak var textView: QuickAddTextView?
        /// The edit `shouldChangeTextIn` announced, for `textDidChange`.
        private var pendingEdit: (range: TextSpan, length: Int)?
        /// SwiftUI is setting the text; the selection it moves isn't news.
        fileprivate var isApplyingUpdate = false

        init(_ field: QuickAddField) { self.field = field }

        func textView(_ textView: NSTextView, shouldChangeTextIn range: NSRange, replacementString: String?) -> Bool {
            // One line in a row: a pasted line break becomes a space.
            if field.metrics.inRow, let replacementString, replacementString.contains(where: \.isNewline) {
                let flat = replacementString.split(whereSeparator: \.isNewline).joined(separator: " ")
                textView.insertText(flat, replacementRange: range)
                return false
            }
            pendingEdit = (
                TextSpan(start: Int32(range.location), end: Int32(NSMaxRange(range))),
                (replacementString as NSString?)?.length ?? 0
            )
            return true
        }

        func textDidChange(_ notification: Notification) {
            guard let textView else { return }
            let edit = pendingEdit
            pendingEdit = nil
            field.onChange(textView.string, edit)
        }

        func textViewDidChangeSelection(_ notification: Notification) {
            guard !isApplyingUpdate, let textView else { return }
            let range = textView.selectedRange()
            field.onCaret(range.length == 0 ? range.location : nil)
        }

        func key(_ key: QuickAddKey) { field.onKey(key) }

        var suggestion: ContextSuggestion? { field.suggestion }

        func dismissSuggestion() { field.onDismissSuggestion() }

        func backspace(at offset: Int) -> Bool { field.onBackspace(offset) }

        func blurred() { field.onBlur() }

        /// Colours each chip's text in the chip's colour; the text alone, as
        /// the handoff draws it (5.14), with no fill behind it.
        func paint() {
            guard let textView, let layoutManager = textView.layoutManager else { return }
            let length = (textView.string as NSString).length
            let all = NSRange(location: 0, length: length)
            layoutManager.removeTemporaryAttribute(.foregroundColor, forCharacterRange: all)
            // During IME composition the ranges are about to change.
            guard !textView.hasMarkedText() else { return }
            for chip in field.chips {
                let start = Int(chip.range.start), end = min(Int(chip.range.end), length)
                guard start < end else { continue }
                // A warning has its colour, tint and chip, and no underline:
                // TextKit 1 draws a dotted underline per glyph run, so its
                // dots don't line up (dogfood.md item 2).
                layoutManager.addTemporaryAttributes(
                    [.foregroundColor: NSColor(chip.tint.color)], forCharacterRange: NSRange(location: start, length: end - start)
                )
            }
        }

        /// One line when empty, growing to `maxLines`, then scrolling.
        func fitHeight() {
            guard let textView, let layoutManager = textView.layoutManager, let container = textView.textContainer else { return }
            layoutManager.ensureLayout(for: container)
            let line = field.metrics.lineHeight
            var used = layoutManager.usedRect(for: container).height
            // A trailing newline's empty line isn't in the used rect.
            if textView.string.hasSuffix("\n") { used += line }
            let limit = line * field.metrics.maxLines
            let scrolls = used > limit + 0.5
            if let scrollView = textView.enclosingScrollView, scrollView.hasVerticalScroller != scrolls {
                scrollView.hasVerticalScroller = scrolls
                scrollView.verticalScrollElasticity = scrolls ? .automatic : .none
            }
            let height = min(max(used, line), limit).rounded(.up)
            guard abs(height - field.height) > 0.5 else { return }
            let binding = field.$height
            DispatchQueue.main.async { binding.wrappedValue = height }
        }
    }
}

/// Return, Escape and Backspace mean what the quick-add keys say, except
/// while an input method is composing, when they're the input method's.
final class QuickAddTextView: NSTextView {
    weak var coordinator: QuickAddField.Coordinator?
    /// See `QuickAddField.Metrics.inRow`.
    var inRow = false

    /// Grey text drawn just after a character offset: the rest of a
    /// suggested context's name. It isn't part of the text.
    struct Ghost: Equatable {
        let offset: Int
        let text: String
    }

    var ghost: Ghost? {
        didSet { if ghost != oldValue { needsDisplay = true } }
    }

    private static let tabKey: UInt16 = 48

    override func keyDown(with event: NSEvent) {
        if handleSuggestion(event) || handle(event) { return }
        super.keyDown(with: event)
    }

    /// Tab or Return takes a suggested context, and Escape hides it. Other
    /// keys type on, which ignores it.
    private func handleSuggestion(_ event: NSEvent) -> Bool {
        guard !hasMarkedText(), let coordinator, let suggestion = coordinator.suggestion,
              selectedRange() == NSRange(location: suggestion.end, length: 0),
              event.modifierFlags.intersection([.shift, .control, .option, .command]).isEmpty
        else { return false }
        switch event.keyCode {
        case Self.tabKey, 36, 76:
            // A space after it, unless one follows already, so typing goes on.
            let atEnd = suggestion.end == (string as NSString).length
            let range = NSRange(location: suggestion.start, length: suggestion.end - suggestion.start)
            insertText(suggestion.replacement + (atEnd ? " " : ""), replacementRange: range)
            return true
        case 53:
            coordinator.dismissSuggestion()
            return true
        default:
            return false
        }
    }

    override func draw(_ dirtyRect: NSRect) {
        super.draw(dirtyRect)
        drawGhost()
    }

    private func drawGhost() {
        guard let ghost, !ghost.text.isEmpty, !hasMarkedText(), let layoutManager, let textContainer, let font,
              ghost.offset > 0, ghost.offset <= (string as NSString).length
        else { return }
        let glyphs = layoutManager.glyphRange(forCharacterRange: NSRange(location: ghost.offset - 1, length: 1), actualCharacterRange: nil)
        guard glyphs.length > 0 else { return }
        let glyph = layoutManager.boundingRect(forGlyphRange: glyphs, in: textContainer)
        let line = layoutManager.lineFragmentRect(forGlyphAt: glyphs.location, effectiveRange: nil)
        let origin = NSPoint(x: glyph.maxX + textContainerOrigin.x, y: line.minY + textContainerOrigin.y)
        (ghost.text as NSString).draw(at: origin, withAttributes: [.font: font, .foregroundColor: NSColor.tertiaryLabelColor])
    }

    /// Cmd+Return, Cmd+L and Cmd+W arrive as key equivalents.
    override func performKeyEquivalent(with event: NSEvent) -> Bool {
        if window?.firstResponder === self, handle(event) { return true }
        return super.performKeyEquivalent(with: event)
    }

    private func handle(_ event: NSEvent) -> Bool {
        guard !hasMarkedText(), let coordinator,
              let key = QuickAddKey.action(
                  keyCode: event.keyCode, modifiers: event.modifierFlags, characters: event.charactersIgnoringModifiers,
                  inRow: inRow
              )
        else { return false }
        if key == .newLine, !inRow {
            insertNewline(nil)
        } else {
            coordinator.key(key)
        }
        return true
    }

    override func deleteBackward(_ sender: Any?) {
        let selection = selectedRange()
        if selection.length == 0, !hasMarkedText(), coordinator?.backspace(at: selection.location) == true { return }
        super.deleteBackward(sender)
    }

    override func viewDidMoveToWindow() {
        super.viewDidMoveToWindow()
        guard let window else { return }
        // A row's field is one of many views in the main window; it takes
        // the keyboard as it opens, but it isn't the window's first stop.
        if !inRow { window.initialFirstResponder = self }
        window.makeFirstResponder(self)
    }

    override func resignFirstResponder() -> Bool {
        let resigned = super.resignFirstResponder()
        if resigned, inRow {
            // After the change of responder, so the handler sees where the keyboard went.
            DispatchQueue.main.async { [weak self] in self?.coordinator?.blurred() }
        }
        return resigned
    }
}

extension QuickAddChip.Tint {
    var color: Color {
        switch self {
        case .list(let color): color.color
        // The handoff's: dates in the accent, priority in orange (5.14).
        case .date: .accentColor
        case .priority: .orange
        // Not purple, which is the contexts' (D43).
        case .repeats: .cyan
        case .reminder: .pink
        case .notes: .secondary
        case .subtask: .teal
        case .warning: .orange
        case .context: Color.context
        case .field: .brown
        }
    }
}
