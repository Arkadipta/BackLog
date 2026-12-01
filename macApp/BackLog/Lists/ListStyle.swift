import AppKit
import BackLogCore
import SwiftUI

extension ListColor {
    /// Light and dark values from the asset catalog. Sync stores the name only.
    var color: Color {
        switch self {
        case .sky: Color(.ListColors.sky)
        case .mint: Color(.ListColors.mint)
        case .amber: Color(.ListColors.amber)
        case .coral: Color(.ListColors.coral)
        case .violet: Color(.ListColors.violet)
        case .slate: Color(.ListColors.slate)
        case .rose: Color(.ListColors.rose)
        case .teal: Color(.ListColors.teal)
        }
    }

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
