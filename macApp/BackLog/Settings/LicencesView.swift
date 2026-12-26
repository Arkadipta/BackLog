import SwiftUI

/// The third-party code in the app and its licences, from Licences.json,
/// which scripts/licences.py writes (8.6, D55).
struct Licences: Decodable {
    struct Library: Decodable, Identifiable, Hashable {
        let name: String
        let version: String?
        let website: URL?
        let licences: [String]
        var id: String { name }
    }

    struct Licence: Decodable {
        let name: String
        let url: URL?
        let text: String
    }

    let libraries: [Library]
    let licences: [String: Licence]

    static func load(from bundle: Bundle = .main) throws -> Licences {
        guard let url = bundle.url(forResource: "Licences", withExtension: "json") else {
            throw CocoaError(.fileNoSuchFile)
        }
        return try JSONDecoder().decode(Licences.self, from: Data(contentsOf: url))
    }

    func licences(of library: Library) -> [Licence] { library.licences.compactMap { licences[$0] } }
}

/// Settings › General › Open-source licences: the libraries, and the chosen
/// one's licences in full.
struct LicencesView: View {
    @Environment(\.dismiss) private var dismiss
    @State private var selection: Licences.Library.ID?
    private let licences: Licences?

    init(licences: Licences? = try? .load()) {
        self.licences = licences
        _selection = State(initialValue: licences?.libraries.first?.id)
    }

    var body: some View {
        VStack(spacing: 0) {
            if let licences {
                HStack(spacing: 0) {
                    List(licences.libraries, selection: $selection) { library in
                        VStack(alignment: .leading, spacing: 1) {
                            Text(library.name).lineLimit(1).truncationMode(.middle).help(library.name)
                            Text(caption(of: library, in: licences)).font(.caption).foregroundStyle(.secondary).lineLimit(1)
                        }
                    }
                    .frame(width: 260)
                    Divider()
                    text(licences)
                }
            } else {
                Text("The licences couldn’t be read. They’re also in THIRD_PARTY_NOTICES.md, with the source.")
                    .foregroundStyle(.secondary)
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
            }
            Divider()
            HStack {
                Spacer()
                Button("Done") { dismiss() }.keyboardShortcut(.defaultAction)
            }
            .padding(12)
        }
        .frame(width: 860, height: 520)
    }

    @ViewBuilder
    private func text(_ licences: Licences) -> some View {
        if let library = licences.libraries.first(where: { $0.id == selection }) {
            ScrollView {
                VStack(alignment: .leading, spacing: 12) {
                    Text(library.name).font(.headline)
                    if let website = library.website { Link(website.absoluteString, destination: website) }
                    ForEach(licences.licences(of: library), id: \.name) { licence in
                        Text(licence.name).font(.subheadline.bold())
                        // The texts are laid out for 80 columns.
                        Text(licence.text).font(.system(size: 11, design: .monospaced))
                    }
                }
                .textSelection(.enabled)
                .frame(maxWidth: .infinity, alignment: .leading)
                .padding(16)
            }
            .id(library.id) // Another library starts at its top.
        } else {
            Text("Choose a library.").foregroundStyle(.secondary).frame(maxWidth: .infinity, maxHeight: .infinity)
        }
    }

    private func caption(of library: Licences.Library, in licences: Licences) -> String {
        ([library.version].compactMap { $0 } + licences.licences(of: library).map(\.name)).joined(separator: " · ")
    }
}

#if DEBUG
#Preview("Open-source licences") { LicencesView() }
#endif
