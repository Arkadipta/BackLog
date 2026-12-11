import Foundation

/// An existing context that `@` and the start of its name could mean (2.9).
/// It's only a suggestion: Tab or Return takes it, and typing on ignores it,
/// because contexts match exactly (D31), so `@work` never becomes "workout"
/// unless asked.
struct ContextSuggestion: Equatable {
    /// UTF-16 range of the typed `@start` in the text, which accepting replaces.
    let start: Int
    let end: Int
    /// The context's name, as stored.
    let name: String

    /// What accepting writes: `@name`, quoted when the name needs it (1.11:
    /// an unquoted name is letters, digits, `_` and `-`, starting with a
    /// letter or a digit).
    var replacement: String {
        Self.isPlain(name) ? "@" + name : "@\"" + name + "\""
    }

    /// What the field shows after the caret: the rest of the name.
    let ghost: String

    /// The suggestion for the word that ends at `caret` (UTF-16), if it's an
    /// unquoted `@` and the start of a context's name, and the name isn't
    /// already typed in full. `names` are in the order to prefer, the
    /// sidebar's, so a shorter name comes before a longer one it starts.
    static func find(in text: String, caret: Int, names: [String]) -> ContextSuggestion? {
        let units = Array(text.utf16)
        guard caret > 0, caret <= units.count else { return nil }
        // Only at the end of a word: typing in the middle of one isn't asking.
        if caret < units.count, !isSpace(units[caret]) { return nil }
        var at = caret - 1
        while at >= 0, units[at] != 0x40 /* @ */ {
            if isSpace(units[at]) || units[at] == 0x22 /* " */ { return nil }
            at -= 1
        }
        // A sigil starts a word (D30), and a backslash before it escapes it.
        guard at >= 0, at == 0 || isSpace(units[at - 1]) else { return nil }
        let typed = String(decoding: units[(at + 1)..<caret], as: UTF16.self)
        guard !typed.isEmpty, isPlain(typed) else { return nil }
        let key = typed.lowercased()
        // The name typed in full is the context itself; nothing to suggest.
        if names.contains(where: { $0.lowercased() == key }) { return nil }
        guard let name = names.first(where: { $0.lowercased().hasPrefix(key) }) else { return nil }
        return ContextSuggestion(start: at, end: caret, name: name, ghost: String(name.dropFirst(typed.count)))
    }

    /// Names that start with `typed`, ignoring case and spaces around it, in
    /// `names`' order, leaving out `excluding`: the inspector's suggestions.
    static func names(startingWith typed: String, in names: [String], excluding: Set<String> = []) -> [String] {
        let key = typed.trimmed.lowercased()
        guard !key.isEmpty else { return [] }
        let skip = Set(excluding.map { $0.lowercased() })
        return names.filter { $0.lowercased().hasPrefix(key) && !skip.contains($0.lowercased()) }
    }

    /// Whether `name` can follow `@` without quotes.
    static func isPlain(_ name: String) -> Bool {
        guard let first = name.first, first.isLetter || first.isNumber else { return false }
        return name.allSatisfy { $0.isLetter || $0.isNumber || $0 == "_" || $0 == "-" }
    }

    private static func isSpace(_ unit: UInt16) -> Bool {
        unit == 0x20 || unit == 0x09 || unit == 0x0A || unit == 0x0D
    }
}
