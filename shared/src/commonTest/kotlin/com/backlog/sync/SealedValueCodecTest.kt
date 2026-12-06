package com.backlog.sync

import com.backlog.sync.SyncSecretTest.Companion.FIXED
import com.backlog.sync.SyncSecretTest.Companion.FIXED_DATA_KEY
import com.backlog.sync.SyncSecretTest.Companion.hex
import com.backlog.sync.SyncSecretTest.Companion.range
import dev.whyoleg.cryptography.CryptographyProvider
import dev.whyoleg.cryptography.DelicateCryptographyApi
import dev.whyoleg.cryptography.algorithms.AES
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class SealedValueCodecTest {
    private val row = "0193a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5b"
    private val codec = SyncSecret.parse(FIXED).codec()

    /**
     * The envelope for a pinned key, nonce, field and value, worked out
     * independently with Node's `aes-256-gcm`. It fixes the wire format
     * (D18): every platform must seal to exactly this, and open it.
     */
    @Test
    fun theEnvelopeMatchesAnIndependentImplementation() {
        val pinned = SealedValueCodec(hex(FIXED_DATA_KEY)) { range(0xa0, 0xab) }
        val expected = "e1.oKGio6SlpqeoqaqriEVWk7dBE7AwUbkJfhjCog3zuJquOPX8CAA"
        assertEquals(expected, pinned.encode("task", row, "title", "\"Buy milk\""))
        assertEquals("\"Buy milk\"", codec.decode("task", row, "title", expected))
    }

    @Test
    fun valuesRoundTrip() {
        val values = listOf(
            "null", "\"\"", "0", "3", "true", "-1", "1796457052000",
            "\"Buy milk\"", "\"2026-12-07\"", "\"FREQ=WEEKLY;BYDAY=MO,WE\"",
            "\"Grüße, 東京, 🥛 and \\\"quotes\\\"\"",
            "\"" + "line\\n".repeat(20_000) + "\"", // a 120 KB note
        )
        for (v in values) {
            val sealed = codec.encode("task", row, "notes_md", v)
            assertTrue(sealed.startsWith("e1."), sealed.take(10))
            assertEquals(v, codec.decode("task", row, "notes_md", sealed))
        }
    }

    @Test
    fun theEnvelopeIsNonceCiphertextAndTag() {
        val v = "\"Buy milk\""
        val bytes = SyncSecret.BASE64URL.decode(codec.encode("task", row, "title", v).removePrefix("e1."))
        assertEquals(12 + v.encodeToByteArray().size + 16, bytes.size)
    }

    @Test
    fun theSameValueSealsDifferentlyEachTime() {
        val seen = (1..100).map { codec.encode("task", row, "title", "\"Buy milk\"") }.toSet()
        assertEquals(100, seen.size)
        val nonces = seen.map { SyncSecret.BASE64URL.decode(it.removePrefix("e1.")).copyOfRange(0, 12).toList() }.toSet()
        assertEquals(100, nonces.size)
    }

    @Test
    fun aValueNeverShowsInItsEnvelope() {
        val sealed = codec.encode("task", row, "title", "\"Buy milk\"")
        assertFalse("milk" in sealed)
        assertFalse("Buy" in sealed)
    }

    // Failing closed ----------------------------------------------------------

    @Test
    fun anyFlippedByteFailsClosed() {
        val sealed = codec.encode("task", row, "title", "\"Buy milk\"")
        val bytes = SyncSecret.BASE64URL.decode(sealed.removePrefix("e1."))
        // Every byte: nonce, ciphertext and tag, one bit and all bits.
        for (i in bytes.indices) for (mask in listOf(0x01, 0x80, 0xff)) {
            val damaged = bytes.copyOf().also { it[i] = (it[i].toInt() xor mask).toByte() }
            assertCodecFailure("byte $i ^ $mask") { codec.decode("task", row, "title", "e1." + SyncSecret.BASE64URL.encode(damaged)) }
        }
    }

    @Test
    fun theWrongFieldRowOrTableFailsClosed() {
        val sealed = codec.encode("task", row, "title", "\"Buy milk\"")
        // A value moved into another field, another row or another table.
        assertCodecFailure("field") { codec.decode("task", row, "notes_md", sealed) }
        assertCodecFailure("row") { codec.decode("task", "0193a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5c", "title", sealed) }
        assertCodecFailure("table") { codec.decode("list", row, "title", sealed) }
        // A separator can't be shifted between the parts without changing the bytes either.
        assertCodecFailure("shifted") { codec.decode("task/$row", "title", "", sealed) }
    }

    @Test
    fun anotherKeyFailsClosed() {
        val sealed = codec.encode("task", row, "title", "\"Buy milk\"")
        val other = SyncSecret.generate().codec()
        assertCodecFailure("other key") { other.decode("task", row, "title", sealed) }
    }

    @Test
    fun aDamagedOrForeignEnvelopeFailsClosed() {
        val sealed = codec.encode("task", row, "title", "\"Buy milk\"")
        val body = sealed.removePrefix("e1.")
        val bad = mapOf(
            "plain JSON" to "\"Buy milk\"",
            "null" to "null",
            "empty" to "",
            "prefix only" to "e1.",
            "newer version" to "e2.$body",
            "no version" to body,
            "upper case" to "E1.$body",
            "truncated" to sealed.dropLast(4),
            "tag only" to "e1." + SyncSecret.BASE64URL.encode(ByteArray(27)),
            "padded" to "$sealed=",
            "not base64url" to "e1.${body.dropLast(1)}+",
            "extra byte" to sealed + "AA",
        )
        for ((what, v) in bad) assertCodecFailure(what) { codec.decode("task", row, "title", v) }
    }

    /** Sealed correctly, but not UTF-8 inside: still refused, never mangled into text. */
    @OptIn(DelicateCryptographyApi::class)
    @Test
    fun aSealedValueThatIsNotUtf8FailsClosed() {
        val cipher = CryptographyProvider.Default.get(AES.GCM).keyDecoder()
            .decodeFromByteArrayBlocking(AES.Key.Format.RAW, hex(FIXED_DATA_KEY)).cipher()
        val nonce = range(0, 11)
        val sealed = cipher.encryptWithIvBlocking(nonce, byteArrayOf(0x22, 0xc3.toByte(), 0x28, 0x22), "task/$row/title".encodeToByteArray())
        val envelope = "e1." + SyncSecret.BASE64URL.encode(nonce + sealed)
        assertCodecFailure("invalid UTF-8") { codec.decode("task", row, "title", envelope) }
    }

    @Test
    fun failuresNameTheFieldButNeverTheValue() {
        val sealed = codec.encode("task", row, "title", "\"Buy milk\"")
        val e = assertFailsWith<SyncFailure.Codec> { codec.decode("task", row, "notes_md", sealed) }
        val message = e.message!!
        assertTrue("task/$row/notes_md" in message, message)
        assertFalse(sealed in message)
        assertFalse("milk" in message)
        val plain = assertFailsWith<SyncFailure.Codec> { codec.decode("task", row, "title", "\"Buy milk\"") }
        assertFalse("milk" in plain.message!!)
        assertTrue("isn't sealed" in plain.message!!, plain.message)
        val newer = assertFailsWith<SyncFailure.Codec> { codec.decode("task", row, "title", "e2.AAAA") }
        assertTrue("update" in newer.message!!, newer.message)
    }

    @Test
    fun aDataKeyMustBe256Bits() {
        assertFailsWith<IllegalArgumentException> { SealedValueCodec(ByteArray(16)) }
        assertNotEquals(0, SealedValueCodec(ByteArray(32)).encode("t", "r", "f", "1").length)
    }

    private fun assertCodecFailure(what: String, block: () -> Unit) {
        val e = assertFailsWith<SyncFailure.Codec>(what) { block() }
        assertEquals(SyncErrorKind.CODEC, e.kind, what)
    }
}
