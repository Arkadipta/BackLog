import AppKit
import BackLogCore
import CoreImage.CIFilterBuiltins
import Foundation

/// D19's pairing link, `backlog://pair?u=<worker url>&k=<secret>`: what the QR
/// code holds, and what pairs another device. It carries the secret itself,
/// so whoever has it can read and change every task. A Mac that syncs only
/// through Syncthing has no Worker to name, so `u` is left out (6.3).
struct PairingLink: Equatable {
    let workerUrl: String?
    let secret: String

    var text: String {
        var components = URLComponents()
        components.scheme = "backlog"
        components.host = "pair"
        components.queryItems = (workerUrl.map { [URLQueryItem(name: "u", value: $0)] } ?? []) + [URLQueryItem(name: "k", value: secret)]
        // URLComponents leaves `:` and `/` alone in a query; encode them, so
        // the link reads the same to any parser.
        components.percentEncodedQuery = components.queryItems?
            .map { "\($0.name)=\($0.value?.addingPercentEncoding(withAllowedCharacters: .pairingValue) ?? "")" }
            .joined(separator: "&")
        return components.string ?? ""
    }

    /// A link pasted or scanned; nil unless it's a pairing link with a
    /// well-formed secret, and a usable address if it has one.
    init?(parsing text: String) {
        guard let components = URLComponents(string: text.trimmingCharacters(in: .whitespacesAndNewlines)),
              components.scheme == "backlog", components.host == "pair",
              let items = components.queryItems,
              let secret = items.first(where: { $0.name == "k" })?.value,
              (try? SyncSecret.companion.parse(encoded: secret)) != nil
        else { return nil }
        var url: String?
        if let given = items.first(where: { $0.name == "u" })?.value {
            guard let normalized = WorkerAddress.normalize(given) else { return nil }
            url = normalized
        }
        self.init(workerUrl: url, secret: secret)
    }

    init(workerUrl: String?, secret: String) {
        self.workerUrl = workerUrl
        self.secret = secret
    }

    /// The link as a QR code, `scale` device pixels to a module.
    func qrCode(scale: CGFloat = 8) -> NSImage? {
        let filter = CIFilter.qrCodeGenerator()
        filter.message = Data(text.utf8)
        filter.correctionLevel = "M"
        guard let output = filter.outputImage?.transformed(by: CGAffineTransform(scaleX: scale, y: scale)),
              let image = CIContext().createCGImage(output, from: output.extent)
        else { return nil }
        return NSImage(cgImage: image, size: NSSize(width: output.extent.width / 2, height: output.extent.height / 2))
    }
}

private extension CharacterSet {
    /// Unreserved characters only (RFC 3986), so base64url passes through as is.
    static let pairingValue = CharacterSet(charactersIn: "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-._~")
}

/// The Worker's address as the setup screen takes it.
enum WorkerAddress {
    /// `https://host[:port]`, with no path: what was typed, trimmed, with
    /// `https://` added if there was no scheme. Nil if it isn't an address.
    /// Plain `http` only for this Mac, for a `wrangler dev` Worker.
    static func normalize(_ text: String) -> String? {
        var text = text.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !text.isEmpty else { return nil }
        if !text.contains("://") { text = "https://" + text }
        guard let components = URLComponents(string: text),
              let scheme = components.scheme?.lowercased(),
              let host = components.host?.lowercased(), !host.isEmpty,
              components.query == nil, components.fragment == nil, components.user == nil,
              components.path.isEmpty || components.path == "/"
        else { return nil }
        let local = host == "localhost" || host == "127.0.0.1"
        guard scheme == "https" || (scheme == "http" && local) else { return nil }
        guard host.contains(".") || local else { return nil }
        return "\(scheme)://\(host)" + (components.port.map { ":\($0)" } ?? "")
    }
}
