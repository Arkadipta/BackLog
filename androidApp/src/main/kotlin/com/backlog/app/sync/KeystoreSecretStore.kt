package com.backlog.app.sync

import android.annotation.SuppressLint
import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import com.backlog.sync.SecretStore
import java.security.KeyStore
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * The sync secret's home on Android (spec, Sync: "the Android Keystore on the
 * phone"). The Keystore holds keys, not text, so the secret is in
 * SharedPreferences, sealed with an AES-GCM key that never leaves the Keystore.
 *
 * The key needs no unlocked screen, because the background sync runs while the
 * phone is locked.
 */
@SuppressLint("UseKtx") // Its edit() doesn't say whether the commit worked.
class KeystoreSecretStore(
    context: Context,
    name: String = "sync-secret",
    private val alias: String = "backlog.sync",
) : SecretStore {
    private val prefs = context.getSharedPreferences(name, Context.MODE_PRIVATE)
    private val keystore get() = KeyStore.getInstance(KEYSTORE).apply { load(null) }

    /** Empty when there's none ([SecretStore.read]). */
    override fun read(key: String): String {
        val sealed = Base64.getDecoder().decode(prefs.getString(key, null) ?: return "")
        val secretKey = keystore.getKey(alias, null) as SecretKey? ?: error("the phone no longer has the key to it")
        val cipher = Cipher.getInstance(CIPHER)
        cipher.init(Cipher.DECRYPT_MODE, secretKey, GCMParameterSpec(TAG_BITS, sealed, 0, NONCE_BYTES))
        cipher.updateAAD(key.toByteArray())
        return String(cipher.doFinal(sealed, NONCE_BYTES, sealed.size - NONCE_BYTES), Charsets.UTF_8)
    }

    override fun write(key: String, value: String) {
        // A new key each time, so one the phone has broken is replaced by pairing again.
        val cipher = Cipher.getInstance(CIPHER)
        cipher.init(Cipher.ENCRYPT_MODE, newKey())
        cipher.updateAAD(key.toByteArray())
        val sealed = cipher.iv + cipher.doFinal(value.toByteArray())
        check(prefs.edit().putString(key, Base64.getEncoder().encodeToString(sealed)).commit()) { "the phone couldn’t save it" }
    }

    override fun delete(key: String) {
        check(prefs.edit().remove(key).commit()) { "the phone couldn’t delete it" }
        keystore.deleteEntry(alias)
    }

    /** Replaces any key there. One store holds one value, so nothing else was sealed with it. */
    private fun newKey(): SecretKey = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE).run {
        init(
            KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        generateKey()
    }

    private companion object {
        const val KEYSTORE = "AndroidKeyStore"
        const val CIPHER = "AES/GCM/NoPadding"
        const val NONCE_BYTES = 12
        const val TAG_BITS = 128
    }
}
