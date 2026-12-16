import BackLogCore
import SwiftUI

/// A list's sort (5.20, D46): the toolbar's Sort button, beside Filter, and
/// its menu. The rules are shared (`TaskSort`, `ListContents.sorted`), so the
/// Mac and Android order a list alike and use the same words.
extension TaskSort {
    /// "Sort: Title, A–Z"; nil for Manual, which is the list's own order.
    var summary: String? {
        guard !isManual, let direction = directionLabel else { return nil }
        return "Sort: \(by.label), \(direction)"
    }
}

/// The toolbar's Sort button: on a list's screen only, filled with the
/// accent colour while a sort other than Manual is on, as Filter is.
struct SortButton: View {
    let models: ReadyModels

    var body: some View {
        let sort = models.taskList.sort
        Menu {
            SortMenu(sort: sort) { models.taskList.setSort($0) }
        } label: {
            if sort.isManual {
                Label("Sort", systemImage: Self.symbol)
            } else {
                Image(systemName: Self.symbol)
                    .foregroundStyle(.white)
                    .frame(width: 30, height: 24)
                    .background(Color.accentColor, in: .capsule)
            }
        }
        .menuIndicator(.hidden)
        .modifier(SortButtonLook(isOn: !sort.isManual))
        .help(sort.summary.map { "\($0). Rows don’t drag while a list is sorted." } ?? "Sort")
        .accessibilityLabel("Sort")
        .accessibilityValue(sort.summary.map { String($0.dropFirst("Sort: ".count)) } ?? "Manual")
    }

    static let symbol = "arrow.up.arrow.down"
}

/// With a sort on, the label is drawn as it is, like `FilterButtonStyle`'s disc.
private struct SortButtonLook: ViewModifier {
    let isOn: Bool

    func body(content: Content) -> some View {
        if isOn {
            content.menuStyle(.button).buttonStyle(.plain)
        } else {
            content
        }
    }
}

/// The six sorts, with a tick on the one that's on, then the two directions
/// of a sort other than Manual, its default first (D46).
struct SortMenu: View {
    let sort: TaskSort
    let choose: (TaskSort) -> Void

    var body: some View {
        Picker("Sort By", selection: byBinding) {
            ForEach(SortBy.allCases, id: \.self) { by in
                Text(by.label).tag(by)
            }
        }
        .pickerStyle(.inline)
        if !sort.isManual {
            let first = TaskSort.companion.of(by: sort.by)
            let directions = [first, first.reversed()]
            Picker("Direction", selection: directionBinding) {
                ForEach(directions, id: \.ascending) { option in
                    Text(option.directionLabel ?? "").tag(option.ascending)
                }
            }
            .pickerStyle(.inline)
        }
    }

    /// A new sort starts in its default direction; the one that's on stays as it is.
    private var byBinding: Binding<SortBy> {
        Binding(
            get: { sort.by },
            set: { by in if by != sort.by { choose(TaskSort.companion.of(by: by)) } }
        )
    }

    private var directionBinding: Binding<Bool> {
        Binding(
            get: { sort.ascending },
            set: { ascending in if ascending != sort.ascending { choose(sort.reversed()) } }
        )
    }
}
