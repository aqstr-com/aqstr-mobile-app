package com.aqstr.app.signer

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.result.ActivityResult
import com.aqstr.app.nostr.NostrEvent
import com.aqstr.app.nostr.Nip19
import org.json.JSONArray
import org.json.JSONObject

class SignerRejectedException(message: String = "Request rejected in your signer app") : Exception(message)

/**
 * NIP-55 Android signer (Amber and compatible apps).
 *
 * Signing first tries the signer's content provider, which answers silently when the user has
 * "remembered" the permission; otherwise it falls back to an intent that opens the signer app.
 */
class ExternalSigner(
    private val context: Context,
    /** Starts an activity for result and suspends until it returns */
    private val launch: suspend (Intent) -> ActivityResult,
) {
    companion object {
        /** Kinds AQSTR asks for: login, notes/replies/quotes, contact list, repost, reaction */
        private val PERMISSIONS = JSONArray().apply {
            listOf(22242, 1, 3, 6, 7, 16).forEach { kind -> put(JSONObject().put("type", "sign_event").put("kind", kind)) }
        }.toString()

        fun signerIntent(data: String = "") = Intent(Intent.ACTION_VIEW, Uri.parse("nostrsigner:$data"))

        /** Installed NIP-55 signer apps (package name to label) */
        fun installedSigners(context: Context): List<Pair<String, String>> {
            val pm = context.packageManager
            val flags = PackageManager.MATCH_DEFAULT_ONLY
            @Suppress("DEPRECATION")
            return pm.queryIntentActivities(signerIntent(), flags).map { it.activityInfo.packageName to it.loadLabel(pm).toString() }.distinctBy { it.first }
        }
    }

    /** Asks the signer app for the user's public key; returns (hex pubkey, signer package) */
    suspend fun connect(preferredPackage: String? = null): Pair<String, String> {
        val intent = signerIntent().apply {
            putExtra("type", "get_public_key")
            putExtra("permissions", PERMISSIONS)
            preferredPackage?.let { setPackage(it) }
        }
        val data = launch(intent).data ?: throw SignerRejectedException()
        val result = data.getStringExtra("result") ?: data.getStringExtra("signature") ?: throw SignerRejectedException()
        // The package the user picked wins over whatever the result claims
        val pkg = preferredPackage ?: data.getStringExtra("package")?.takeIf { isInstalled(it) }
            ?: throw IllegalStateException("Signer app didn't identify itself")
        return Nip19.parsePublicKey(result) to pkg
    }

    suspend fun sign(event: NostrEvent, config: SignerConfig): NostrEvent {
        val template = event.copy(pubkey = config.publicKey).let { it.copy(id = it.computeId()) }
        val json = template.toJson().toString()

        signViaContentProvider(json, config)?.let { return verified(it, template) }

        val intent = signerIntent(Uri.encode(json)).apply {
            setPackage(config.packageName)
            putExtra("type", "sign_event")
            putExtra("id", template.id)
            putExtra("current_user", config.publicKey)
            addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        val data = launch(intent).data ?: throw SignerRejectedException()
        val signedJson = data.getStringExtra("event")
        if (!signedJson.isNullOrBlank()) return verified(NostrEvent.fromJson(JSONObject(signedJson), keepSigned = true), template)
        val sig = data.getStringExtra("result") ?: data.getStringExtra("signature") ?: throw SignerRejectedException()
        return verified(template.copy(sig = sig), template)
    }

    private fun signViaContentProvider(json: String, config: SignerConfig): NostrEvent? = runCatching {
        val authority = "${config.packageName}.SIGN_EVENT"
        // Only talk to the provider if it really belongs to the chosen signer app
        @Suppress("DEPRECATION")
        val owner = context.packageManager.resolveContentProvider(authority, 0)?.packageName
        if (owner != config.packageName) return@runCatching null
        val uri = Uri.parse("content://$authority")
        context.contentResolver.query(uri, arrayOf(json, "", config.publicKey), null, null, null)?.use { c ->
            if (c.getColumnIndex("rejected") >= 0) throw SignerRejectedException()
            if (!c.moveToFirst()) return@use null
            val eventIdx = c.getColumnIndex("event")
            val signed = if (eventIdx >= 0) c.getString(eventIdx) else null
            if (!signed.isNullOrBlank()) return@use NostrEvent.fromJson(JSONObject(signed), keepSigned = true)
            val resultIdx = c.getColumnIndex("result").takeIf { it >= 0 } ?: c.getColumnIndex("signature")
            val sig = if (resultIdx >= 0) c.getString(resultIdx) else null
            sig?.let { NostrEvent.fromJson(JSONObject(json), keepSigned = true).copy(sig = it) }
        }
    }.getOrElse { if (it is SignerRejectedException) throw it else null }

    /** The signer must not change what we asked it to sign */
    private fun verified(signed: NostrEvent, template: NostrEvent): NostrEvent {
        val result = template.copy(sig = signed.sig)
        require(signed.id.isEmpty() || signed.id == template.id) { "Signer returned a different event" }
        require(com.aqstr.app.nostr.Schnorr.verify(result)) { "Signer returned an invalid signature" }
        return result
    }

    fun isInstalled(packageName: String) = runCatching {
        context.packageManager.getPackageInfo(packageName, 0); true
    }.getOrDefault(false)

}
