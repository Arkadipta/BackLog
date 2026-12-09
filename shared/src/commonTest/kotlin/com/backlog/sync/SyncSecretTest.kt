package com.backlog.sync

import dev.whyoleg.cryptography.CryptographyProvider
import dev.whyoleg.cryptography.algorithms.AES
import dev.whyoleg.cryptography.algorithms.HKDF
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SyncSecretTest {
    // HKDF --------------------------------------------------------------------

    /** RFC 5869, appendix A, test case 1: basic SHA-256. */
    @Test
    fun hkdfMatchesRfc5869Case1() = assertContentEquals(
        hex("3cb25f25faacd57a90434f64d0362f2a2d2d0a90cf1a5a4c5db02d56ecc4c5bf34007208d5b887185865"),
        hkdfSha256(ikm = ByteArray(22) { 0x0b }, salt = range(0x00, 0x0c), info = range(0xf0, 0xf9), length = 42),
    )

    /** Test case 2: longer inputs and outputs, so the expand step runs three blocks. */
    @Test
    fun hkdfMatchesRfc5869Case2() = assertContentEquals(
        hex(
            "b11e398dc80327a1c8e7f78c596a49344f012eda2d4efad8a050cc4c19afa97c" +
                "59045a99cac7827271cb41c65e590e09da3275600c2f09b8367793a9aca3db71" +
                "cc30c58179ec3e87c14c01d5c1f3434f1d87",
        ),
        hkdfSha256(ikm = range(0x00, 0x4f), salt = range(0x60, 0xaf), info = range(0xb0, 0xff), length = 82),
    )

    /** Test case 3: no salt and no info, as BackLog's derivations have no salt. */
    @Test
    fun hkdfMatchesRfc5869Case3() = assertContentEquals(
        hex("8da4e775a563c18f715f802a063c5a31b8a11f5c5ee1879ec3454e5f3c738d2d9d201395faa4b61a96c8"),
        hkdfSha256(ikm = ByteArray(22) { 0x0b }, length = 42),
    )

    /** RFC 5869 §2.2: a missing salt is HashLen zeros. */
    @Test
    fun anEmptySaltIsHashLenZeros() = assertContentEquals(
        hkdfSha256(ikm = ByteArray(22) { 0x0b }, salt = ByteArray(32), length = 42),
        hkdfSha256(ikm = ByteArray(22) { 0x0b }, length = 42),
    )

    // Derivation --------------------------------------------------------------

    /**
     * The D18 keys for the secret 00 01 … 1f, worked out independently with
     * Node's `crypto.hkdfSync("sha256", master, "", info, 32)`, the Worker's
     * runtime family. Every platform must give these.
     */
    @Test
    fun derivedKeysMatchAnIndependentImplementation() {
        val secret = SyncSecret.parse(FIXED)
        assertEquals(TOKEN, secret.authToken)
        assertContentEquals(hex(FIXED_DATA_KEY), secret.dataKey)
    }

    @Test
    fun theTokenAndTheDataKeyDifferFromEachOtherAndFromTheSecret() {
        val secret = SyncSecret.generate()
        val token = SyncSecret.BASE64URL.decode(secret.authToken)
        val raw = SyncSecret.BASE64URL.decode(secret.encoded)
        assertEquals(32, token.size)
        assertEquals(32, secret.dataKey.size)
        assertFalse(token.contentEquals(secret.dataKey))
        assertFalse(token.contentEquals(raw))
        assertFalse(secret.dataKey.contentEquals(raw))
    }

    @Test
    fun theTokenIsSafeForAHeaderAndForWranglerSecretPut() {
        repeat(50) {
            val token = SyncSecret.generate().authToken
            assertEquals(43, token.length)
            assertTrue(token.all { it.isLetterOrDigit() || it == '-' || it == '_' }, token)
        }
    }

    // Encoding ----------------------------------------------------------------

    @Test
    fun aGeneratedSecretIs256RandomBits() {
        val a = SyncSecret.generate()
        val b = SyncSecret.generate()
        assertEquals(32, SyncSecret.BASE64URL.decode(a.encoded).size)
        assertNotEquals(a, b)
        assertNotEquals(a.authToken, b.authToken)
    }

    @Test
    fun aSecretSurvivesItsEncodedForm() {
        val a = SyncSecret.generate()
        assertEquals(43, a.encoded.length)
        val b = SyncSecret.parse(a.encoded)
        assertEquals(a, b)
        assertEquals(a.hashCode(), b.hashCode())
        assertEquals(a.authToken, b.authToken)
        assertContentEquals(a.dataKey, b.dataKey)
        assertEquals(FIXED, SyncSecret.parse(FIXED).encoded)
    }

    @Test
    fun parseRefusesAnythingButExactly32BytesOfUnpaddedBase64url() {
        val bad = listOf(
            "",
            FIXED.dropLast(1), // 31 bytes and change
            FIXED + "A", // not a whole number of bytes
            FIXED.dropLast(2), // 31 bytes
            SyncSecret.BASE64URL.encode(ByteArray(33)), // 33 bytes
            "$FIXED=", // padded
            TOKEN.replace('-', '+'), // base64, not base64url
            TOKEN.replace('-', '/'),
            " $FIXED",
            "$FIXED\n",
            FIXED.replace('8', '.'),
        )
        for (s in bad) assertFailsWith<IllegalArgumentException>("parse(\"$s\")") { SyncSecret.parse(s) }
    }

    @Test
    fun toStringNeverShowsTheSecret() {
        val s = SyncSecret.parse(FIXED)
        assertEquals("SyncSecret(…)", s.toString())
        assertFalse(FIXED in "$s")
    }

    // SecretStore -------------------------------------------------------------

    @Test
    fun aSecretIsSavedLoadedAndForgotten() {
        val store = InMemorySecretStore()
        assertNull(SyncSecret.load(store))
        val secret = SyncSecret.generate()
        secret.save(store)
        assertEquals(secret.encoded, store.read(SyncSecret.STORE_KEY))
        assertEquals(secret, SyncSecret.load(store))
        // Saving again replaces it, as re-pairing does.
        val other = SyncSecret.generate()
        other.save(store)
        assertEquals(other, SyncSecret.load(store))
        SyncSecret.forget(store)
        assertEquals("", store.read(SyncSecret.STORE_KEY), "none reads as empty, for Swift (SecretStore.read)")
        assertNull(SyncSecret.load(store))
        SyncSecret.forget(store) // nothing there: no error
    }

    @Test
    fun aDamagedStoredSecretIsAnErrorNotAnotherSecret() {
        val store = InMemorySecretStore()
        store.write(SyncSecret.STORE_KEY, "not a secret")
        assertFailsWith<IllegalArgumentException> { SyncSecret.load(store) }
    }

    // Providers ---------------------------------------------------------------

    /**
     * Which cryptography-kotlin provider does the work (3.3's Notes): the JDK
     * provider on the JVM and Android, CryptoKit on macOS. A change of
     * provider should be a decision, so it fails here first.
     */
    @Test
    fun theExpectedProvidersImplementAesGcmAndHkdf() {
        val gcm = CryptographyProvider.Default.get(AES.GCM)::class.simpleName
        val hkdf = CryptographyProvider.Default.get(HKDF)::class.simpleName
        println("cryptography provider: ${CryptographyProvider.Default.name}; AES-GCM $gcm; HKDF $hkdf")
        assertTrue(gcm == "JdkAesGcm" || gcm == "CryptoKitAesGcm", "AES-GCM from $gcm")
        assertTrue(hkdf == "JdkHkdf" || hkdf == "CryptoKitHkdf", "HKDF from $hkdf")
    }

    companion object {
        /** The secret 00 01 … 1f. */
        const val FIXED = "AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8"

        /** Its auth token, from Node (see [derivedKeysMatchAnIndependentImplementation]). It has a `-`. */
        const val TOKEN = "eQoLPrIsQJMBgbR9FJNa5LGVZcW4cslnwNB-1CJLNiA"

        /** Its data key, from Node (see [derivedKeysMatchAnIndependentImplementation]). */
        const val FIXED_DATA_KEY = "d11e7b862f5925d35b94400de0eab1ce748370b9bf6a770762b48b925a039da2"

        fun hex(s: String): ByteArray = ByteArray(s.length / 2) { s.substring(2 * it, 2 * it + 2).toInt(16).toByte() }

        fun range(from: Int, to: Int): ByteArray = ByteArray(to - from + 1) { (from + it).toByte() }
    }
}
