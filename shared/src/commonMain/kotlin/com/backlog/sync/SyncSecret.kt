package com.backlog.sync

import dev.whyoleg.cryptography.BinarySize.Companion.bytes
import dev.whyoleg.cryptography.CryptographyProvider
import dev.whyoleg.cryptography.algorithms.HKDF
import dev.whyoleg.cryptography.algorithms.SHA256
import dev.whyoleg.cryptography.random.CryptographyRandom
import kotlin.io.encoding.Base64

/**
 * The secret that pairs a user's devices (D18). Pairing shares it, as the `k`
 * in the D19 QR code, and it never leaves the devices. Two keys are derived
 * from it with HKDF-SHA256:
 * - [authToken] (info `backlog/auth/v1`): the Worker's bearer token, the only
 *   thing that goes into `wrangler secret put AUTH_TOKEN`;
 * - the data key (info `backlog/data/v1`): AES-256-GCM over every synced
 *   value ([SealedValueCodec]).
 *
 * Neither key reveals the other, so whoever can read the Worker's secret still
 * can't read a value.
 *
 * Keep it in a [SecretStore] ([save], [load]). [toString] never shows it.
 */
class SyncSecret private constructor(private val bytes: ByteArray) {
    /** The secret as base64url without padding (43 characters): the QR code's `k`, and what [save] stores. */
    val encoded: String get() = BASE64URL.encode(bytes)

    /** The Worker's bearer token (D18), base64url without padding (43 characters). */
    val authToken: String by lazy { BASE64URL.encode(hkdfSha256(bytes, info = AUTH_INFO, length = KEY_BYTES)) }

    /** The AES-256-GCM key for values. Internal: only the codec sees it. */
    internal val dataKey: ByteArray by lazy { hkdfSha256(bytes, info = DATA_INFO, length = KEY_BYTES) }

    /** Seals and opens values with this secret's data key. */
    internal fun codec(): ValueCodec = SealedValueCodec(dataKey)

    /** Writes the secret to [store], replacing any there. */
    @Throws(Exception::class)
    fun save(store: SecretStore) = store.write(STORE_KEY, encoded)

    override fun equals(other: Any?) = other is SyncSecret && bytes.contentEquals(other.bytes)

    override fun hashCode() = bytes.contentHashCode()

    override fun toString() = "SyncSecret(…)"

    companion object {
        /** 256 bits (D18). */
        const val SIZE_BYTES = 32

        /** A new random secret, for the first device's setup (D19 step 1). */
        fun generate(): SyncSecret = SyncSecret(CryptographyRandom.nextBytes(SIZE_BYTES))

        /**
         * The secret from its [encoded] form, as a QR code or [SecretStore] holds it.
         *
         * @throws IllegalArgumentException if [encoded] isn't base64url without
         *   padding, or doesn't hold exactly [SIZE_BYTES] bytes.
         */
        @Throws(IllegalArgumentException::class)
        fun parse(encoded: String): SyncSecret {
            val bytes = try {
                BASE64URL.decode(encoded)
            } catch (e: IllegalArgumentException) {
                throw IllegalArgumentException("a sync secret must be base64url without padding", e)
            }
            require(bytes.size == SIZE_BYTES) { "a sync secret must be $SIZE_BYTES bytes, not ${bytes.size}" }
            return SyncSecret(bytes)
        }

        /**
         * The secret saved in [store], or null if there's none.
         *
         * @throws IllegalArgumentException if what's saved isn't a secret ([parse]).
         */
        @Throws(Exception::class)
        fun load(store: SecretStore): SyncSecret? = store.read(STORE_KEY).takeIf { it.isNotEmpty() }?.let(::parse)

        /** Removes the saved secret from [store], when unpairing. */
        @Throws(Exception::class)
        fun forget(store: SecretStore) = store.delete(STORE_KEY)

        /** The [SecretStore] key. A new secret format would get a new key. */
        internal const val STORE_KEY = "sync.secret.v1"

        internal const val KEY_BYTES = 32
        internal val AUTH_INFO = "backlog/auth/v1".encodeToByteArray()
        internal val DATA_INFO = "backlog/data/v1".encodeToByteArray()

        /** RFC 4648 §5 without padding. Decoding refuses padding, `+` and `/`. */
        internal val BASE64URL = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT)
    }
}

/**
 * Where a device keeps its [SyncSecret]: the Keychain on the Mac (3.5), a
 * Keystore-backed store on Android (4.5), [InMemorySecretStore] in tests.
 * Values are short, non-empty strings. A failure throws; on the Mac a Swift
 * implementation's `throws` arrives in Kotlin as an exception.
 */
interface SecretStore {
    /**
     * The value saved under [key], or an empty string if there's none. Not
     * null: Swift can't implement a throwing Objective-C method that returns
     * an optional, because to Objective-C a nil there means an error.
     */
    @Throws(Exception::class)
    fun read(key: String): String

    /** Saves [value] under [key], replacing any value there. */
    @Throws(Exception::class)
    fun write(key: String, value: String)

    /** Removes [key]'s value; nothing happens if there's none. */
    @Throws(Exception::class)
    fun delete(key: String)
}

/** A [SecretStore] that forgets everything when it's dropped: for tests and tools, never an app. */
class InMemorySecretStore : SecretStore {
    private val values = mutableMapOf<String, String>()

    override fun read(key: String): String = values[key] ?: ""

    override fun write(key: String, value: String) {
        values[key] = value
    }

    override fun delete(key: String) {
        values.remove(key)
    }
}

/**
 * HKDF-SHA256 (RFC 5869): [length] bytes from [ikm]. An empty [salt] stands
 * for HashLen zero bytes, as the RFC says; the two give the same key, because
 * HMAC pads its key with zeros.
 */
internal fun hkdfSha256(ikm: ByteArray, salt: ByteArray = ByteArray(0), info: ByteArray = ByteArray(0), length: Int): ByteArray =
    CryptographyProvider.Default.get(HKDF)
        .secretDerivation(SHA256, length.bytes, if (salt.isEmpty()) ByteArray(SHA256_BYTES) else salt, info)
        .deriveSecretToByteArrayBlocking(ikm)

private const val SHA256_BYTES = 32
