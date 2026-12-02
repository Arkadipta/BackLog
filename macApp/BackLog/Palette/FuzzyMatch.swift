import Foundation

/// Fuzzy matching for the command palette: the query's letters must appear
/// in the text in order, ignoring case, diacritics and spaces in the query.
/// Matches at the start of words and in runs score higher, gaps lower, so
/// `gr` ranks "Groceries" above "Get the car repaired".
enum FuzzyMatch {
    /// Nil if the text doesn't match. Higher is better.
    static func score(_ query: String, in text: String) -> Int? {
        let query = Array(fold(query).filter { !$0.isWhitespace })
        guard !query.isEmpty else { return 0 }
        let text = Array(fold(text))
        guard query.count <= text.count else { return nil }
        // Try each place the first letter appears, keep the best alignment.
        var best: Int?
        for start in text.indices where text[start] == query[0] {
            guard let score = align(query, text, from: start) else { break }
            best = max(best ?? .min, score)
        }
        return best
    }

    /// Greedy from `start`: each next letter at its first place after the last.
    private static func align(_ query: [Character], _ text: [Character], from start: Int) -> Int? {
        var score = 0
        var previous: Int?
        var position = start
        for letter in query {
            guard let found = text[position...].firstIndex(of: letter) else { return nil }
            score += 1
            if isWordStart(text, found) { score += 8 }
            if let previous {
                if found == previous + 1 { score += 6 } else { score -= min(found - previous - 1, 5) }
            } else {
                // Later first letters cost a little, so earlier matches win ties.
                score -= min(found, 10) / 2
            }
            previous = found
            position = found + 1
        }
        // A whole-word or whole-text match reads as exact.
        if query.count == text.count { score += 10 }
        return score
    }

    private static func isWordStart(_ text: [Character], _ index: Int) -> Bool {
        guard index > 0 else { return true }
        let before = text[index - 1]
        return !before.isLetter && !before.isNumber
    }

    private static func fold(_ text: String) -> String {
        text.folding(options: [.caseInsensitive, .diacriticInsensitive, .widthInsensitive], locale: nil)
    }
}
