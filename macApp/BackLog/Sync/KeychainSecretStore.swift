import BackLogCore
import Foundation
import Security

/// The sync secret's home on the Mac (spec, Mac app: "sync secret in the
/// Keychain"). Generic passwords under one service in the login keychain,
/// whose access list trusts only the app that created them. It trusts the
/// app by its designated requirement (bundle id and signing certificate), so
/// Debug and Release builds signed by the same team read it without asking.
///
/// Not the data-protection keychain: that needs a `keychain-access-groups`
/// entitlement, so a provisioning profile, which the Personal Team build
/// doesn't have (it fails with -34018, errSecMissingEntitlement).
final class KeychainSecretStore: NSObject, SecretStore, Sendable {
    /// A scratch profile's own service, so it never touches the real secret.
    let service: String

    init(service: String) {
        self.service = service
    }

    /// Empty when there's none (`SecretStore.read`).
    func read(key: String) throws -> String {
        var query = base(key)
        query[kSecReturnData as String] = true
        query[kSecMatchLimit as String] = kSecMatchLimitOne
        var result: CFTypeRef?
        let status = SecItemCopyMatching(query as CFDictionary, &result)
        if status == errSecItemNotFound { return "" }
        guard status == errSecSuccess, let data = result as? Data else { throw KeychainError(status: status) }
        return String(decoding: data, as: UTF8.self)
    }

    func write(key: String, value: String) throws {
        let data = Data(value.utf8)
        let status = SecItemUpdate(base(key) as CFDictionary, [kSecValueData as String: data] as CFDictionary)
        if status == errSecSuccess { return }
        guard status == errSecItemNotFound else { throw KeychainError(status: status) }
        var item = base(key)
        item[kSecValueData as String] = data
        item[kSecAttrLabel as String] = "BackLog sync secret"
        let added = SecItemAdd(item as CFDictionary, nil)
        guard added == errSecSuccess else { throw KeychainError(status: added) }
    }

    func delete(key: String) throws {
        let status = SecItemDelete(base(key) as CFDictionary)
        guard status == errSecSuccess || status == errSecItemNotFound else { throw KeychainError(status: status) }
    }

    private func base(_ key: String) -> [String: Any] {
        [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: key,
        ]
    }
}

struct KeychainError: LocalizedError {
    let status: OSStatus

    var errorDescription: String? {
        let text = SecCopyErrorMessageString(status, nil) as String? ?? "unknown error"
        return "The Keychain refused (\(status)): \(text)"
    }
}
