package com.backlog.sync

import dev.whyoleg.cryptography.CryptographyProvider
import dev.whyoleg.cryptography.DelicateCryptographyApi
import dev.whyoleg.cryptography.algorithms.AES
import dev.whyoleg.cryptography.random.CryptographyRandom

/**
 * Seals every synced value with AES-256-GCM (D18), so the Worker and the
 * Syncthing folder never hold a plaintext value.
 *
 * The envelope is `e1.` + base64url(nonce ‖ ciphertext ‖ tag), without
 * padding: a random 96-bit nonce and a 128-bit tag. The associated data is
 * `tbl/row_id/field` in UTF-8, so a sealed value opens only in the field it
 * was sealed for; moved to another field or row, it fails. The rest of a
 * change (`hlc`, `device_id`, `base_hlc`) stays in plaintext for the Worker.
 *
 * [decode] fails closed: anything but an intact envelope sealed with this key
 * for this field throws [SyncFailure.Codec], which the engine reports as a
 * sync error without applying anything from that page. Its messages name the
 * field and never quote the value.
 *
 * @param nonces the source of nonces; tests pin it for known answers.
 */
@OptIn(DelicateCryptographyApi::class)
internal class SealedValueCodec(
    dataKey: ByteArray,
    private val nonces: () -> ByteArray = { CryptographyRandom.nextBytes(NONCE_BYTES) },
) : ValueCodec {
    private val cipher = CryptographyProvider.Default.get(AES.GCM)
        .keyDecoder()
        .decodeFromByteArrayBlocking(AES.Key.Format.RAW, dataKey.also { require(it.size == KEY_BYTES) { "the data key must be $KEY_BYTES bytes" } })
        .cipher()

    override fun encode(tbl: String, rowId: String, field: String, value: String): String {
        val nonce = nonces()
        check(nonce.size == NONCE_BYTES) { "a nonce must be $NONCE_BYTES bytes" }
        val sealed = cipher.encryptWithIvBlocking(nonce, value.encodeToByteArray(), associatedData(tbl, rowId, field))
        return PREFIX + SyncSecret.BASE64URL.encode(nonce + sealed)
    }

    override fun decode(tbl: String, rowId: String, field: String, value: String): String {
        val where = "$tbl/$rowId/$field"
        if (!value.startsWith(PREFIX)) {
            val version = value.substringBefore('.', missingDelimiterValue = "")
            throw SyncFailure.Codec(
                if (version.matches(VERSION)) "$where is sealed as $version, which this version of BackLog can't open; update it"
                else "$where isn't sealed: the server holds a value that isn't encrypted",
            )
        }
        val bytes = try {
            SyncSecret.BASE64URL.decode(value, startIndex = PREFIX.length)
        } catch (e: IllegalArgumentException) {
            throw SyncFailure.Codec("$where has a damaged envelope (not base64url)", e)
        }
        if (bytes.size < NONCE_BYTES + TAG_BYTES) throw SyncFailure.Codec("$where has a damaged envelope (${bytes.size} bytes)")
        val plain = try {
            cipher.decryptWithIvBlocking(
                bytes.copyOfRange(0, NONCE_BYTES),
                bytes.copyOfRange(NONCE_BYTES, bytes.size),
                associatedData(tbl, rowId, field),
            )
        } catch (e: Exception) {
            // A wrong key, a changed byte or another field's value: GCM can't tell which.
            throw SyncFailure.Codec("$where doesn't decrypt: it was changed, moved from another field, or sealed with another key", e)
        }
        return try {
            plain.decodeToString(throwOnInvalidSequence = true)
        } catch (e: CharacterCodingException) {
            throw SyncFailure.Codec("$where decrypts to text that isn't UTF-8", e)
        }
    }

    private fun associatedData(tbl: String, rowId: String, field: String) = "$tbl/$rowId/$field".encodeToByteArray()

    internal companion object {
        const val PREFIX = "e1."
        const val KEY_BYTES = 32
        const val NONCE_BYTES = 12
        const val TAG_BYTES = 16

        /** What an envelope version looks like, so a newer one gets its own message. */
        private val VERSION = Regex("e[0-9]+")
    }
}
