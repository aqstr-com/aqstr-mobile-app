package com.aqstr.app

import android.widget.Toast
import androidx.activity.result.ActivityResult
import androidx.appcompat.app.AppCompatActivity
import com.aqstr.app.nostr.Nip19
import com.aqstr.app.nostr.NostrEvent
import com.aqstr.app.signer.ExternalSigner
import com.aqstr.app.signer.SignerConfig
import com.aqstr.app.signer.SignerStore
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.coroutines.resume

class UserCancelledException(message: String = "Cancelled") : Exception(message)

/**
 * Chooses, remembers and uses the user's NIP-55 signer app (Amber and compatible), showing native
 * dialogs when needed. AQSTR never sees or stores a private key; the signer app decides what to sign
 * and when to ask the user. One request at a time so dialogs and signer round trips never overlap.
 */
class SignerManager(
    private val activity: AppCompatActivity,
    private val appHost: String,
    launch: suspend (android.content.Intent) -> ActivityResult,
) {
    private val store = SignerStore(activity)
    private val external = ExternalSigner(activity, launch)
    private val mutex = Mutex()

    fun status(): Map<String, Any?> {
        val config = store.load()
        return mapOf(
            "configured" to (config != null),
            "type" to config?.let { "external" },
            "npub" to config?.let { Nip19.npub(it.publicKey) },
        )
    }

    suspend fun getPublicKey(): String = mutex.withLock { ensureConfigured().publicKey }

    suspend fun signEvent(template: NostrEvent): NostrEvent = mutex.withLock {
        if (template.kind == 22242) {
            val domain = template.tags.firstOrNull { it.size > 1 && it[0] == "domain" }?.get(1)
            require(domain == appHost) { "Refusing to sign a login for another site" }
        }
        val config = ensureConfigured()
        if (!external.isInstalled(config.packageName)) {
            throw IllegalStateException("Your signer app is no longer installed. Choose a signer in the app menu.")
        }
        external.sign(template, config)
    }

    /** The settings sheet: current signer app, switch, disconnect */
    suspend fun openSettings() = mutex.withLock {
        val config = store.load()
        if (config == null) {
            runCatching { chooseSigner() }
            return@withLock
        }
        val who = Nip19.npub(config.publicKey).let { "${it.take(12)}…${it.takeLast(6)}" }
        val app = activity.packageManager.runCatching {
            getApplicationLabel(getApplicationInfo(config.packageName, 0)).toString()
        }.getOrDefault(config.packageName)
        val items = listOf(activity.getString(R.string.settings_switch), activity.getString(R.string.settings_remove))
        when (choose(activity.getString(R.string.settings_title, app, who), items) ?: return@withLock) {
            0 -> runCatching { chooseSigner() }
            1 -> if (confirm(activity.getString(R.string.remove_title), activity.getString(R.string.remove_message))) {
                store.clear()
                toast(R.string.removed)
            }
        }
    }

    private suspend fun ensureConfigured(): SignerConfig = store.load() ?: chooseSigner()

    private suspend fun chooseSigner(): SignerConfig {
        val signers = ExternalSigner.installedSigners(activity)
        if (signers.isEmpty()) {
            if (confirm(activity.getString(R.string.need_signer_title), activity.getString(R.string.need_signer_message), activity.getString(R.string.get_amber))) {
                openUrl("https://github.com/greenart7c3/Amber/releases")
            }
            throw UserCancelledException("Install a Nostr signer app such as Amber, then try again")
        }
        val options = signers.map { activity.getString(R.string.choose_external, it.second) }
        val idx = choose(activity.getString(R.string.choose_title), options) ?: throw UserCancelledException("No signer selected")
        val (pubkey, pkg) = external.connect(signers[idx].first)
        return store.save(pubkey, pkg)
    }

    private suspend fun choose(title: String, items: List<String>): Int? = suspendCancellableCoroutine { cont ->
        val dialog = MaterialAlertDialogBuilder(activity)
            .setTitle(title)
            .setItems(items.toTypedArray()) { _, which -> if (cont.isActive) cont.resume(which) }
            .setNegativeButton(android.R.string.cancel) { _, _ -> if (cont.isActive) cont.resume(null) }
            .setOnCancelListener { if (cont.isActive) cont.resume(null) }
            .show()
        cont.invokeOnCancellation { dialog.dismiss() }
    }

    private suspend fun confirm(title: String, message: String, positive: String = activity.getString(android.R.string.ok)): Boolean =
        suspendCancellableCoroutine { cont ->
            val dialog = MaterialAlertDialogBuilder(activity)
                .setTitle(title)
                .setMessage(message)
                .setPositiveButton(positive) { _, _ -> if (cont.isActive) cont.resume(true) }
                .setNegativeButton(android.R.string.cancel) { _, _ -> if (cont.isActive) cont.resume(false) }
                .setOnCancelListener { if (cont.isActive) cont.resume(false) }
                .show()
            cont.invokeOnCancellation { dialog.dismiss() }
        }

    private fun openUrl(url: String) {
        runCatching { activity.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url))) }
    }

    private fun toast(res: Int) = Toast.makeText(activity, res, Toast.LENGTH_SHORT).show()
}
