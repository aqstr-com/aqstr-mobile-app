package com.aqstr.app

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.webkit.WebView
import androidx.lifecycle.LifecycleCoroutineScope
import androidx.webkit.JavaScriptReplyProxy
import androidx.webkit.WebMessageCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.aqstr.app.nostr.NostrEvent
import com.aqstr.app.push.Push
import kotlinx.coroutines.launch
import org.json.JSONObject

/**
 * Connects the page's `window.nostr` (assets/bridge.js) to [SignerManager].
 * The listener and the script are registered for the app's own origin only, so other sites
 * opened in the WebView can't reach the signer.
 */
class NostrBridge(
    private val context: Context,
    private val scope: LifecycleCoroutineScope,
    private val signer: SignerManager,
    private val origin: String,
    private val requestNotificationPermission: suspend () -> Unit,
) {
    /** False on very old WebView builds without document-start scripts / message listeners */
    fun install(webView: WebView): Boolean {
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER) ||
            !WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)
        ) return false

        val script = context.assets.open("bridge.js").bufferedReader().use { it.readText() }
            .replace("__APP_VERSION__", BuildConfig.VERSION_NAME)
        val origins = setOf(origin)
        WebViewCompat.addWebMessageListener(webView, "aqstrNative", origins) { _, message, sourceOrigin, isMainFrame, reply ->
            if (!isMainFrame || sourceOrigin.toString().trimEnd('/') != origin) return@addWebMessageListener
            handle(message, reply)
        }
        WebViewCompat.addDocumentStartJavaScript(webView, script, origins)
        return true
    }

    private fun handle(message: WebMessageCompat, reply: JavaScriptReplyProxy) {
        val request = runCatching { JSONObject(message.data ?: return) }.getOrNull() ?: return
        val id = request.opt("id")
        val params = request.optJSONObject("params") ?: JSONObject()
        scope.launch {
            val response = JSONObject().put("id", id)
            try {
                val result: Any? = when (request.optString("method")) {
                    "getPublicKey" -> signer.getPublicKey()
                    "signEvent" -> signer.signEvent(NostrEvent.fromJson(params.getJSONObject("event"))).toJson()
                    "signerStatus" -> JSONObject(signer.status())
                    "openSignerSettings" -> { signer.openSettings(); JSONObject(signer.status()) }
                    "pushStatus" -> Push.status(context)
                    "setPushEnabled" -> {
                        val enabled = params.getBoolean("enabled")
                        Push.setEnabled(context, enabled)
                        if (enabled) requestNotificationPermission()
                        Push.status(context)
                    }
                    "openPushSettings" -> { Push.openSettings(context); null }
                    "copy" -> { copy(params.optString("text")); null }
                    "share" -> { share(params); null }
                    else -> throw IllegalArgumentException("Unknown method")
                }
                response.put("result", result ?: JSONObject.NULL)
            } catch (e: Exception) {
                response.put("error", e.message ?: "Signer error")
            }
            runCatching { reply.postMessage(response.toString()) }
        }
    }

    private fun copy(text: String) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("AQSTR", text))
    }

    private fun share(params: JSONObject) {
        val text = listOf(params.optString("text"), params.optString("url")).filter { it.isNotBlank() }.joinToString(" ")
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
        params.optString("title").takeIf { it.isNotBlank() }?.let { send.putExtra(Intent.EXTRA_SUBJECT, it) }
        context.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

}
