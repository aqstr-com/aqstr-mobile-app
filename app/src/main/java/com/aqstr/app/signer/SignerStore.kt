package com.aqstr.app.signer

import android.content.Context
import java.security.KeyStore

/**
 * The NIP-55 signer app (such as Amber) the user picked, persisted across launches.
 * AQSTR never holds a private key: it only remembers the public key and the signer's package.
 */
data class SignerConfig(val publicKey: String, val packageName: String)

class SignerStore(context: Context) {
    private val prefs = context.getSharedPreferences("aqstr_signer", Context.MODE_PRIVATE)

    init {
        purgeLegacyLocalKey()
    }

    fun load(): SignerConfig? {
        if (prefs.getString(KEY_TYPE, null) != TYPE_EXTERNAL) return null
        val pub = prefs.getString(KEY_PUBKEY, null) ?: return null
        val pkg = prefs.getString(KEY_PACKAGE, null) ?: return null
        return SignerConfig(pub, pkg)
    }

    fun save(pubkey: String, packageName: String): SignerConfig {
        prefs.edit()
            .putString(KEY_TYPE, TYPE_EXTERNAL)
            .putString(KEY_PUBKEY, pubkey)
            .putString(KEY_PACKAGE, packageName)
            .apply()
        return SignerConfig(pubkey, packageName)
    }

    fun clear() {
        prefs.edit().remove(KEY_TYPE).remove(KEY_PUBKEY).remove(KEY_PACKAGE).apply()
    }

    /**
     * Early 2.0.0 test builds could store an encrypted nsec. Delete it, its Keystore key and the
     * related settings so no private key is left on the device; the user picks a signer app again.
     */
    private fun purgeLegacyLocalKey() {
        val hadLocal = prefs.getString(KEY_TYPE, null) == LEGACY_TYPE_LOCAL
        if (!hadLocal && !prefs.contains(LEGACY_KEY_SECRET) && !prefs.contains(LEGACY_KEY_ASK)) return
        prefs.edit().apply {
            remove(LEGACY_KEY_SECRET)
            remove(LEGACY_KEY_ASK)
            if (hadLocal) remove(KEY_TYPE).remove(KEY_PUBKEY).remove(KEY_PACKAGE)
        }.commit()
        runCatching { KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry(LEGACY_KEYSTORE_ALIAS) }
    }

    private companion object {
        const val KEY_TYPE = "type"
        const val KEY_PUBKEY = "pubkey"
        const val KEY_PACKAGE = "package"
        const val TYPE_EXTERNAL = "external"
        const val LEGACY_TYPE_LOCAL = "local"
        const val LEGACY_KEY_SECRET = "secret"
        const val LEGACY_KEY_ASK = "ask_before_signing"
        const val LEGACY_KEYSTORE_ALIAS = "aqstr_signer_key"
    }
}
