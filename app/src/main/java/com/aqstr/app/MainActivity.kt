package com.aqstr.app

import android.Manifest
import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.webkit.CookieManager
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.OnBackPressedCallback
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.ActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.lifecycle.lifecycleScope
import com.aqstr.app.databinding.ActivityMainBinding
import com.aqstr.app.push.Push
import com.google.android.material.snackbar.Snackbar
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class MainActivity : AppCompatActivity() {
    private lateinit var binding: ActivityMainBinding
    private lateinit var signer: SignerManager

    private val baseUri: Uri = Uri.parse(BuildConfig.BASE_URL)
    private val origin = "${baseUri.scheme}://${baseUri.encodedAuthority}"

    private var pageLoaded = false
    private var mainFrameError = false

    // Signer apps are started for a result; one at a time, resumed when they return
    private var pendingResult: CompletableDeferred<ActivityResult>? = null
    private val launchMutex = Mutex()
    private val signerLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        pendingResult?.complete(result)
        pendingResult = null
    }

    private var fileCallback: ValueCallback<Array<Uri>>? = null
    private val fileLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        fileCallback?.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(result.resultCode, result.data))
        fileCallback = null
    }

    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        pendingPermission?.complete(Unit)
        pendingPermission = null
    }
    private var pendingPermission: CompletableDeferred<Unit>? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        val splash = installSplashScreen()
        super.onCreate(savedInstanceState)
        splash.setKeepOnScreenCondition { !pageLoaded }
        lifecycleScope.launch { delay(4000); pageLoaded = true } // never hold the splash forever

        enableEdgeToEdge()
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        applyInsets()

        signer = SignerManager(this, baseUri.host.orEmpty(), ::launchForResult)
        setUpWebView()
        setUpPush()

        binding.retryButton.setOnClickListener {
            binding.errorView.isVisible = false
            binding.webView.reload()
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (binding.webView.canGoBack()) binding.webView.goBack() else finish()
            }
        })

        if (savedInstanceState == null || binding.webView.restoreState(savedInstanceState) == null) {
            binding.webView.loadUrl(urlFromIntent(intent) ?: BuildConfig.BASE_URL + "/tasks")
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        urlFromIntent(intent)?.let { binding.webView.loadUrl(it) }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        binding.webView.saveState(outState)
    }

    override fun onPause() {
        super.onPause()
        CookieManager.getInstance().flush()
    }

    override fun onDestroy() {
        binding.webView.destroy()
        super.onDestroy()
    }

    /** New-task notifications: channel every launch, the Android 13+ permission prompt once. The web app registers the device. */
    private fun setUpPush() {
        if (!Push.isAvailable(this)) return
        Push.createChannel(this)
        Push.leaveLegacyTopic(this)
        if (!Push.isEnabled(this)) return
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || Push.hasPermission(this)) return
        val prefs = getSharedPreferences("aqstr", MODE_PRIVATE)
        if (prefs.getBoolean(PREF_PUSH_ASKED, false)) return
        prefs.edit().putBoolean(PREF_PUSH_ASKED, true).apply()
        notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    /** Asked for when the user switches task alerts on. Returns at once if granted or permanently denied. */
    private suspend fun requestNotificationPermission() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || Push.hasPermission(this)) return
        val deferred = pendingPermission ?: CompletableDeferred<Unit>().also {
            pendingPermission = it
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        deferred.await()
    }

    private suspend fun launchForResult(intent: Intent): ActivityResult = launchMutex.withLock {
        val deferred = CompletableDeferred<ActivityResult>()
        pendingResult = deferred
        try {
            signerLauncher.launch(intent)
        } catch (e: ActivityNotFoundException) {
            pendingResult = null
            throw IllegalStateException("Signer app not found")
        }
        deferred.await()
    }

    private fun applyInsets() {
        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            v.setPadding(bars.left, bars.top, bars.right, maxOf(bars.bottom, ime.bottom))
            WindowInsetsCompat.CONSUMED
        }
        val night = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = !night
            isAppearanceLightNavigationBars = !night
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun setUpWebView() {
        val webView = binding.webView
        WebView.setWebContentsDebuggingEnabled(BuildConfig.DEBUG)
        CookieManager.getInstance().setAcceptCookie(true)

        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            // window.open() (signer auth pages, wallet links) is routed through shouldOverrideUrlLoading
            javaScriptCanOpenWindowsAutomatically = true
            setSupportMultipleWindows(false)
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            allowFileAccess = false
            allowContentAccess = false
            userAgentString = "$userAgentString AqstrAndroid/${BuildConfig.VERSION_NAME}"
        }

        if (!NostrBridge(this, lifecycleScope, signer, origin, ::requestNotificationPermission).install(webView)) {
            Snackbar.make(binding.root, R.string.webview_outdated, Snackbar.LENGTH_LONG).show()
        }

        webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val uri = request.url
                if (isInternal(uri)) return false
                openExternal(uri)
                return true
            }

            override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
                mainFrameError = false
            }

            override fun onPageFinished(view: WebView, url: String?) {
                pageLoaded = true
                binding.swipeRefresh.isRefreshing = false
                if (!mainFrameError) binding.errorView.isVisible = false
            }

            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                if (request.isForMainFrame) {
                    mainFrameError = true
                    pageLoaded = true
                    binding.swipeRefresh.isRefreshing = false
                    binding.errorView.isVisible = true
                }
            }
        }

        webView.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView, newProgress: Int) {
                binding.progress.isVisible = newProgress < 100
                binding.progress.setProgressCompat(newProgress, true)
            }

            override fun onShowFileChooser(view: WebView, callback: ValueCallback<Array<Uri>>, params: FileChooserParams): Boolean {
                fileCallback?.onReceiveValue(null)
                fileCallback = callback
                return try {
                    fileLauncher.launch(params.createIntent())
                    true
                } catch (e: ActivityNotFoundException) {
                    fileCallback = null
                    false
                }
            }
        }

        binding.swipeRefresh.setColorSchemeResources(R.color.brand)
        binding.swipeRefresh.setOnChildScrollUpCallback { _, _ -> webView.scrollY > 0 }
        binding.swipeRefresh.setOnRefreshListener { webView.reload() }
    }

    private fun isInternal(uri: Uri) =
        (uri.scheme == "https" || uri.scheme == "http") && "${uri.scheme}://${uri.encodedAuthority}" == origin

    /** Other sites open in the browser; lightning:, nostrconnect:, nostr:, intent: go to the matching app */
    private fun openExternal(uri: Uri) {
        val intent = if (uri.scheme == "intent") {
            runCatching {
                Intent.parseUri(uri.toString(), Intent.URI_INTENT_SCHEME).apply {
                    // Same restrictions Chrome applies: no explicit targets, no URI grants, browsable only
                    addCategory(Intent.CATEGORY_BROWSABLE)
                    component = null
                    selector = null
                    flags = 0
                }
            }.getOrNull()
        } else {
            Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE)
        }
        try {
            startActivity(intent ?: return)
        } catch (e: ActivityNotFoundException) {
            val fallback = intent?.getStringExtra("browser_fallback_url")?.let(Uri::parse)
            if (fallback != null && (fallback.scheme == "https" || fallback.scheme == "http")) {
                runCatching { startActivity(Intent(Intent.ACTION_VIEW, fallback).addCategory(Intent.CATEGORY_BROWSABLE)) }
                return
            }
            val msg = when (uri.scheme) {
                "lightning" -> R.string.no_wallet
                "nostrconnect", "nostrsigner" -> R.string.no_signer_app
                else -> R.string.no_app
            }
            Snackbar.make(binding.root, msg, Snackbar.LENGTH_LONG).show()
        }
    }

    /**
     * https://aqstr.com/task/… and aqstr://task/… open inside the app. Any app or website can fire
     * these intents (the activity is exported), so only allowlisted page paths are accepted; anything
     * else (e.g. /logout, /login?redirectTo=…) falls back to the default screen.
     * A tapped push notification arrives as extras (url, taskId) and goes through the same check.
     */
    private fun urlFromIntent(intent: Intent?): String? {
        val data = intent?.data ?: pushUri(intent) ?: return null
        val path = when {
            isInternal(data) -> data.path.orEmpty()
            data.scheme == "aqstr" -> "/" + listOfNotNull(data.host, data.path?.trim('/')?.takeIf { it.isNotEmpty() }).joinToString("/")
            else -> return null
        }
        val segments = path.split('/').filter { it.isNotEmpty() }
        val safe = segments.isNotEmpty() &&
            segments.first() in DEEP_LINK_ROOTS &&
            segments.all { SAFE_SEGMENT.matches(it) && it != "." && it != ".." }
        if (!safe) return null
        return Uri.parse(BuildConfig.BASE_URL).buildUpon().path(segments.joinToString("/", prefix = "/")).build().toString()
    }

    private fun pushUri(intent: Intent?): Uri? {
        val extras = intent?.extras ?: return null
        extras.getString("url")?.let { return Uri.parse(it) }
        return extras.getString("taskId")?.let { Uri.parse("aqstr://task/" + Uri.encode(it)) }
    }

    private companion object {
        const val PREF_PUSH_ASKED = "push_permission_asked"
        val DEEP_LINK_ROOTS = setOf("task", "tasks", "earnings", "merchant", "profile")
        val SAFE_SEGMENT = Regex("^[A-Za-z0-9._~-]+$")
    }

}
