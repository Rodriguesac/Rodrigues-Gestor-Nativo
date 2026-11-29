package com.rodrigues.gestor

import android.Manifest
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import androidx.webkit.WebViewAssetLoader
import android.widget.EditText
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import com.google.firebase.messaging.FirebaseMessaging
import com.rodrigues.gestor.data.GestorCredentials
import com.rodrigues.gestor.notifications.DeviceRegistrar
import com.rodrigues.gestor.notifications.GestorConnectionService
import com.rodrigues.gestor.notifications.NotificationHelper
import com.rodrigues.gestor.voice.VoiceAssistantService

class MainActivity : ComponentActivity() {
    private var requestedOrderId: String? = null
    private var appStarted = false
    private var webView: WebView? = null

    private val audioPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) VoiceAssistantService.start(this)
        }

    private val notificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) {
            if (GestorCredentials.session.isNotBlank()) enableOrderMonitoring()
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestedOrderId = intent?.getStringExtra(EXTRA_ORDER_ID)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                val view = webView
                if (view != null) view.evaluateJavascript("window.dispatchEvent(new Event('native:back'))", null) else finish()
            }
        })

        GestorCredentials.load(this)
        startGestor()
    }

    private fun requestOperatorPin() {
        val input = EditText(this).apply {
            hint = "PIN de 6 dígitos"
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
            maxLines = 1
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle("Rodrigues Gestor")
            .setMessage("Digite o PIN de operador.")
            .setView(input)
            .setCancelable(false)
            .setPositiveButton("Entrar", null)
            .create()

        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val pin = input.text?.toString().orEmpty().filter(Char::isDigit)
                if (pin.length != 6) {
                    input.error = "Digite os 6 números do PIN"
                    return@setOnClickListener
                }
                GestorCredentials.save(this, pin)
                dialog.dismiss()
                startGestor()
            }
        }
        dialog.show()
    }

    private fun startGestor() {
        if (appStarted) return
        appStarted = true

        NotificationHelper.createChannels(this)
        requestNotificationsIfNeeded()
        if (GestorCredentials.session.isNotBlank()) enableOrderMonitoring()

        val view = WebView(this)
        webView = view
        WebView.setWebContentsDebuggingEnabled(BuildConfig.DEBUG)
        view.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            setSupportZoom(false)
            builtInZoomControls = false
            displayZoomControls = false
            mediaPlaybackRequiresUserGesture = false
        }
        val assetLoader = WebViewAssetLoader.Builder()
            .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(this))
            .build()

        view.addJavascriptInterface(HybridBridge(this), "AndroidGestor")
        view.webChromeClient = WebChromeClient()
        view.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest): Boolean {
                val uri = request.url
                if (uri.scheme == "https" && uri.host == "appassets.androidplatform.net" && uri.path?.startsWith("/assets/web/") == true) return false
                if (request.isForMainFrame && uri.scheme in setOf("https", "tel", "geo", "mailto")) {
                    runCatching { startActivity(Intent(Intent.ACTION_VIEW, uri)) }
                }
                return true
            }
            override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest): WebResourceResponse? {
                return assetLoader.shouldInterceptRequest(request.url)
            }
            @Suppress("DEPRECATION")
            override fun shouldInterceptRequest(view: WebView?, url: String?): WebResourceResponse? {
                return url?.let { assetLoader.shouldInterceptRequest(android.net.Uri.parse(it)) }
            }
            override fun onPageFinished(view: WebView, url: String?) {
                deliverRequestedOrder()
            }
        }
        setContentView(view)
        view.loadUrl(HYBRID_URL)
    }

    fun enableOrderMonitoring() {
        if (GestorCredentials.session.isBlank()) return
        FirebaseMessaging.getInstance().token.addOnSuccessListener(DeviceRegistrar::register)
        GestorConnectionService.start(this)
    }

    fun disableOrderMonitoring() {
        stopService(Intent(this, GestorConnectionService::class.java))
        VoiceAssistantService.stop(this)
        com.rodrigues.gestor.notifications.OrderRingService.stop(this)
        FirebaseMessaging.getInstance().unsubscribeFromTopic("gestor-pedidos")
        FirebaseMessaging.getInstance().deleteToken()
    }

    private fun deliverRequestedOrder() {
        val id = requestedOrderId?.trim().orEmpty()
        if (id.isBlank()) return
        requestedOrderId = null
        val safe = org.json.JSONObject.quote(id)
        webView?.evaluateJavascript(
            "window.__requestedOrderId=$safe;window.dispatchEvent(new CustomEvent('native:open-order',{detail:{id:$safe}}));",
            null,
        )
    }


    fun onDirectPrintResult(detail: org.json.JSONObject) {
        webView?.evaluateJavascript(
            "window.dispatchEvent(new CustomEvent('gestor:print-result',{detail:" + detail.toString() + "}));",
            null
        )
    }

    override fun onResume() {
        super.onResume()
        if (appStarted) {
            if (GestorCredentials.session.isNotBlank()) GestorConnectionService.start(this)
            webView?.onResume()
        }
    }

    override fun onPause() {
        webView?.onPause()
        super.onPause()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        requestedOrderId = intent.getStringExtra(EXTRA_ORDER_ID)
        deliverRequestedOrder()
    }

    override fun onDestroy() {
        webView?.apply {
            removeJavascriptInterface("AndroidGestor")
            stopLoading()
            destroy()
        }
        webView = null
        super.onDestroy()
    }

    private fun requestNotificationsIfNeeded() {
        if (
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            if (GestorCredentials.session.isNotBlank()) enableOrderMonitoring()
        }
    }

    fun ensureVoiceAssistant() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            VoiceAssistantService.start(this)
        } else {
            audioPermission.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    companion object {
        const val EXTRA_ORDER_ID = "open_order_id"
        private const val HYBRID_URL = "https://appassets.androidplatform.net/assets/web/index.html"
    }
}
