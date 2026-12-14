import AppKit
import BackLogCore
import SwiftUI

extension ListColor {
    /// The system colour for the synced name (D43), so a list has the same
    /// hue here as on Android, and follows light and dark. Sync stores the
    /// name only. Violet takes indigo because contexts are purple.
    var color: Color {
        switch self {
        case .sky: .blue
        case .mint: .green
        case .amber: .yellow
        case .coral: .orange
        case .violet: .indigo
        case .slate: .gray
        case .rose: .pink
        case .teal: .teal
        }
    }

    /// A tinted fill in the list's colour, for a tile or a chip (D43: 0.2–0.28).
    static let fillOpacity = 0.22

    /// For tooltips and VoiceOver.
    var label: String { token.capitalized }
}

extension TaskList {
    /// The list's symbol. An icon this Mac doesn't have (Android stores
    /// Material names) shows as the default.
    var symbolName: String {
        if let icon, ListIcons.exists(icon) { icon } else { isInbox ? ListIcons.inbox : ListIcons.fallback }
    }
}

/// The symbols a list can have. 4.1 maps the same names to Material icons, so
/// add to this table freely but don't rename an entry.
enum ListIcons {
    static let inbox = "tray"
    static let fallback = "list.bullet"

    static let all = [
        "list.bullet", "tray", "star", "heart", "flag", "bookmark", "tag", "pin",
        "house", "building.2", "briefcase", "graduationcap", "book", "pencil", "doc.text", "folder",
        "cart", "bag", "creditcard", "banknote", "gift", "fork.knife", "cup.and.saucer", "leaf",
        "airplane", "car", "bicycle", "map", "figure.run", "dumbbell", "cross.case", "pawprint",
        "person", "person.2", "phone", "envelope", "bubble.left", "lightbulb", "wrench.and.screwdriver", "hammer",
        "laptopcomputer", "gamecontroller", "music.note", "film", "camera", "paintbrush", "sparkles", "moon",
    ]

    static func exists(_ name: String) -> Bool {
        NSImage(systemSymbolName: name, accessibilityDescription: nil) != nil
    }

    /// "cup.and.saucer" as VoiceOver and tooltips should read it.
    static func label(_ name: String) -> String {
        name.replacingOccurrences(of: ".", with: " ").capitalized
    }
}
