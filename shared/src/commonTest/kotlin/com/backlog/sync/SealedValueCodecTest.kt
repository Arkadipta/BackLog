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
    private val dev = "0193a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5c"
    private val stamp = Hlc.decode("1796457052000-0000-$dev")
    private val base = Hlc.decode("1796457051000-0002-$dev")
    private val codec = SyncSecret.parse(FIXED).codec()

    /** A change as the engine hands it over: [value] is plain JSON text. */
    private fun change(value: String, field: String = "title", hlc: Hlc = stamp, baseHlc: Hlc? = null, tbl: String = "task", rowId: String = row) =
        Change(tbl, rowId, field, value, hlc, baseHlc)

    private fun seal(c: Change) = c.copy(value = codec.encode(c))

    /**
     * Envelopes for a pinned key, nonce and change, worked out independently
     * with Node's `aes-256-gcm` over `tbl/row_id/field/hlc/base_hlc`. They fix
     * the wire format (D18): every platform must seal to exactly these, and
     * open them.
     */
    @Test
    fun theEnvelopeMatchesAnIndependentImplementation() {
        // A nonce per vector: the JDK refuses to reuse one with the same key,
        // even across codecs, since it pools its ciphers.
        fun pinned(from: Int) = SealedValueCodec(hex(FIXED_DATA_KEY)) { range(from, from + 11) }
        val title = change("\"Buy milk\"")
        val titleSealed = "e1.oKGio6SlpqeoqaqriEVWk7dBE7AwUeE-iU8cOe6Lqf7D_gqa7LM"
        assertEquals(titleSealed, pinned(0xa0).encode(title))
        assertEquals("\"Buy milk\"", codec.decode(title.copy(value = titleSealed)))

        val notes = change("\"flights\\nhotel\"", field = "notes_md", baseHlc = base)
        val notesSealed = "e1.sLGys7S1tre4ubq7IxPTmXuV2TGiVjSVKc2gJufEi72MLEdIGWpGqQzd5t4"
        assertEquals(notesSealed, pinned(0xb0).encode(notes))
        assertEquals("\"flights\\nhotel\"", codec.decode(notes.copy(value = notesSealed)))
    }

    @Test
    fun valuesRoundTrip() {
        val values = listOf(
            "null", "\"\"", "0", "3", "true", "-1", "1796457052000",
            "\"Buy milk\"", "\"2026-12-07\"", "\"FREQ=WEEKLY;BYDAY=MO,WE\"",
            "\"Grüße, 東京, 🥛 and \\\"quotes\\\"\"",
            "\"" + "line\\n".repeat(20_000) + "\"", // a 120 KB note
        )
        for (v in values) for (b in listOf(null, base)) {
            val sealed = seal(change(v, field = "notes_md", baseHlc = b))
            assertTrue(sealed.value.startsWith("e1."), sealed.value.take(10))
            assertEquals(v, codec.decode(sealed))
        }
    }

    @Test
    fun theEnvelopeIsNonceCiphertextAndTag() {
        val v = "\"Buy milk\""
        val bytes = SyncSecret.BASE64URL.decode(codec.encode(change(v)).removePrefix("e1."))
        assertEquals(12 + v.encodeToByteArray().size + 16, bytes.size)
    }

    @Test
    fun theSameValueSealsDifferentlyEachTime() {
        val seen = (1..100).map { codec.encode(change("\"Buy milk\"")) }.toSet()
        assertEquals(100, seen.size)
        val nonces = seen.map { SyncSecret.BASE64URL.decode(it.removePrefix("e1.")).copyOfRange(0, 12).toList() }.toSet()
        assertEquals(100, nonces.size)
    }

    @Test
    fun aValueNeverShowsInItsEnvelope() {
        val sealed = codec.encode(change("\"Buy milk\""))
        assertFalse("milk" in sealed)
        assertFalse("Buy" in sealed)
    }

    // Failing closed ----------------------------------------------------------

    @Test
    fun anyFlippedByteFailsClosed() {
        val sealed = seal(change("\"Buy milk\""))
        val bytes = SyncSecret.BASE64URL.decode(sealed.value.removePrefix("e1."))
        // Every byte: nonce, ciphertext and tag, one bit and all bits.
        for (i in bytes.indices) for (mask in listOf(0x01, 0x80, 0xff)) {
            val damaged = bytes.copyOf().also { it[i] = (it[i].toInt() xor mask).toByte() }
            assertCodecFailure("byte $i ^ $mask") { codec.decode(sealed.copy(value = "e1." + SyncSecret.BASE64URL.encode(damaged))) }
        }
    }

    @Test
    fun theWrongFieldRowOrTableFailsClosed() {
        val sealed = seal(change("\"Buy milk\""))
        // A value moved into another field, another row or another table.
        assertCodecFailure("field") { codec.decode(sealed.copy(field = "notes_md")) }
        assertCodecFailure("row") { codec.decode(sealed.copy(rowId = "0193a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5c")) }
        assertCodecFailure("table") { codec.decode(sealed.copy(tbl = "list")) }
        // A separator can't be shifted between the parts without changing the bytes either.
        assertCodecFailure("shifted") { codec.decode(sealed.copy(tbl = "task/$row", rowId = "title", field = "")) }
    }

    /**
     * D18 refined in 3.3: an old value sent again under a newer stamp, to beat
     * a later edit, doesn't open. Nor does any other change to the stamps.
     */
    @Test
    fun aValueUnderOtherStampsFailsClosed() {
        val sealed = seal(change("\"Buy milk\""))
        val later = Hlc(stamp.wallMillis + 3_600_000, 0, stamp.deviceId)
        assertCodecFailure("newer hlc") { codec.decode(sealed.copy(hlc = later)) }
        assertCodecFailure("counter") { codec.decode(sealed.copy(hlc = stamp.copy(counter = 1))) }
        assertCodecFailure("other device") { codec.decode(sealed.copy(hlc = stamp.copy(deviceId = "devB"))) }
        assertCodecFailure("older hlc") { codec.decode(sealed.copy(hlc = base)) }
    }

    /** A changed base would fake or hide a D13 notes conflict. */
    @Test
    fun aValueUnderAnotherBaseFailsClosed() {
        val withBase = seal(change("\"flights\"", field = "notes_md", baseHlc = base))
        assertCodecFailure("base dropped") { codec.decode(withBase.copy(baseHlc = null)) }
        assertCodecFailure("base moved") { codec.decode(withBase.copy(baseHlc = base.copy(counter = 3))) }
        val noBase = seal(change("\"flights\"", field = "notes_md"))
        assertCodecFailure("base added") { codec.decode(noBase.copy(baseHlc = base)) }
    }

    @Test
    fun anotherKeyFailsClosed() {
        val sealed = seal(change("\"Buy milk\""))
        val other = SyncSecret.generate().codec()
        assertCodecFailure("other key") { other.decode(sealed) }
    }

    @Test
    fun aDamagedOrForeignEnvelopeFailsClosed() {
        val sealed = codec.encode(change("\"Buy milk\""))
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
        for ((what, v) in bad) assertCodecFailure(what) { codec.decode(change(v)) }
    }

    /** Sealed correctly, but not UTF-8 inside: still refused, never mangled into text. */
    @OptIn(DelicateCryptographyApi::class)
    @Test
    fun aSealedValueThatIsNotUtf8FailsClosed() {
        val cipher = CryptographyProvider.Default.get(AES.GCM).keyDecoder()
            .decodeFromByteArrayBlocking(AES.Key.Format.RAW, hex(FIXED_DATA_KEY)).cipher()
        val nonce = range(0, 11)
        val target = change("")
        val sealed = cipher.encryptWithIvBlocking(nonce, byteArrayOf(0x22, 0xc3.toByte(), 0x28, 0x22), SealedValueCodec.associatedData(target))
        val envelope = "e1." + SyncSecret.BASE64URL.encode(nonce + sealed)
        assertCodecFailure("invalid UTF-8") { codec.decode(target.copy(value = envelope)) }
    }

    @Test
    fun failuresNameTheFieldButNeverTheValue() {
        val sealed = seal(change("\"Buy milk\""))
        val e = assertFailsWith<SyncFailure.Codec> { codec.decode(sealed.copy(field = "notes_md")) }
        val message = e.message!!
        assertTrue("task/$row/notes_md" in message, message)
        assertFalse(sealed.value in message)
        assertFalse("milk" in message)
        val plain = assertFailsWith<SyncFailure.Codec> { codec.decode(change("\"Buy milk\"")) }
        assertFalse("milk" in plain.message!!)
        assertTrue("isn't sealed" in plain.message!!, plain.message)
        val newer = assertFailsWith<SyncFailure.Codec> { codec.decode(change("e2.AAAA")) }
        assertTrue("update" in newer.message!!, newer.message)
    }

    @Test
    fun aDataKeyMustBe256Bits() {
        assertFailsWith<IllegalArgumentException> { SealedValueCodec(ByteArray(16)) }
        assertNotEquals(0, SealedValueCodec(ByteArray(32)).encode(change("1")).length)
    }

    private fun assertCodecFailure(what: String, block: () -> Unit) {
        val e = assertFailsWith<SyncFailure.Codec>(what) { block() }
        assertEquals(SyncErrorKind.CODEC, e.kind, what)
    }
}
