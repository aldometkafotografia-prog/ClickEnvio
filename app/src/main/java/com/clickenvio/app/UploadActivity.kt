package com.clickenvio.app

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.webkit.CookieManager
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import java.io.File

/**
 * Abre o site da Foco Radical dentro do app (o login fica salvo).
 * Quando a página pede arquivos para upload, o app oferece as fotos editadas automaticamente.
 */
class UploadActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_FILES = "files"
        const val HOME = "https://www.focoradical.com.br/"

        /** Largura usada no Modo PC; a página é reduzida para caber inteira na tela. */
        private const val DESKTOP_WIDTH = 1280

        /** Faz a página caber na largura da tela (sem botões cortados nas laterais). */
        private fun fitJs(width: String) = """
            (function() {
              var w = $width;
              var m = document.querySelector('meta[name=viewport]');
              if (!m) { m = document.createElement('meta'); m.name = 'viewport'; (document.head || document.documentElement).appendChild(m); }
              m.setAttribute('content', 'width=' + w + ', initial-scale=' + (screen.width / w) + ', minimum-scale=0.1, maximum-scale=5, user-scalable=yes');
            })();
        """.trimIndent()
    }

    private lateinit var web: WebView
    private lateinit var txtInfo: TextView
    private lateinit var btnDesktop: Button

    private var files: List<File> = emptyList()
    private var nextIndex = 0
    private var pendingCallback: ValueCallback<Array<Uri>>? = null
    private var mobileUa: String = ""
    private var desktopMode = false
    private var batch = 50
    private lateinit var store: PhotoStore

    private val systemPicker = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        val data = res.data
        val uris: Array<Uri>? = when {
            res.resultCode != RESULT_OK || data == null -> null
            data.clipData != null -> {
                val clip = data.clipData!!
                Array(clip.itemCount) { clip.getItemAt(it).uri }
            }
            data.data != null -> arrayOf(data.data!!)
            else -> null
        }
        deliver(uris)
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_upload)
        title = "Foco Radical"

        store = PhotoStore(this)
        batch = store.batchSize
        desktopMode = store.desktopSite
        files = intent.getStringArrayListExtra(EXTRA_FILES).orEmpty().map(::File).filter { it.exists() }

        web = findViewById(R.id.web)
        txtInfo = findViewById(R.id.txtInfo)
        btnDesktop = findViewById(R.id.btnDesktop)
        val bar = findViewById<ProgressBar>(R.id.webProgress)

        web.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            loadWithOverviewMode = true
            useWideViewPort = true
            builtInZoomControls = true
            displayZoomControls = false
            allowFileAccess = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        }
        mobileUa = web.settings.userAgentString
        applyUserAgent()
        CookieManager.getInstance().apply {
            setAcceptCookie(true)
            setAcceptThirdPartyCookies(web, true)
        }

        web.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val url = request.url
                if (url.scheme == "http" || url.scheme == "https") return false
                // whatsapp:, mailto:, intent: etc. abrem fora do app
                try {
                    startActivity(Intent(Intent.ACTION_VIEW, url))
                } catch (_: ActivityNotFoundException) {
                }
                return true
            }

            override fun onPageFinished(view: WebView, url: String?) {
                if (desktopMode) view.evaluateJavascript(fitJs(DESKTOP_WIDTH.toString()), null)
            }
        }
        web.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView, newProgress: Int) {
                bar.progress = newProgress
                bar.visibility = if (newProgress >= 100) View.INVISIBLE else View.VISIBLE
            }

            override fun onShowFileChooser(
                view: WebView,
                callback: ValueCallback<Array<Uri>>,
                params: FileChooserParams,
            ): Boolean {
                pendingCallback?.onReceiveValue(null)
                pendingCallback = callback
                offerFiles(params)
                return true
            }
        }

        findViewById<Button>(R.id.btnHome).setOnClickListener { web.loadUrl(HOME) }
        btnDesktop.setOnClickListener { toggleDesktop() }
        findViewById<Button>(R.id.btnFit).setOnClickListener { fitToScreen() }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (web.canGoBack()) web.goBack() else finish()
            }
        })

        updateInfo()
        if (savedInstanceState != null) web.restoreState(savedInstanceState) else web.loadUrl(HOME)

        if (files.isNotEmpty()) {
            Toast.makeText(
                this,
                "Entre na sua conta de fotógrafo e abra a tela de envio. Ao tocar em escolher arquivos, o app anexa as fotos editadas.",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    private fun uriFor(f: File): Uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", f)

    private fun offerFiles(params: WebChromeClient.FileChooserParams) {
        val remaining = files.size - nextIndex
        if (files.isEmpty()) {
            openSystemPicker(params)
            return
        }
        val multiple = params.mode == WebChromeClient.FileChooserParams.MODE_OPEN_MULTIPLE
        val options = ArrayList<Pair<String, () -> Unit>>()

        if (multiple) {
            if (remaining > 0) {
                val end = minOf(nextIndex + batch, files.size)
                if (remaining > batch) {
                    options += "Próximo lote: fotos ${nextIndex + 1}–$end de ${files.size}" to { sendRange(nextIndex, end) }
                }
                options += "Todas as $remaining restantes" to { sendRange(nextIndex, files.size) }
            }
            options += "Todas as ${files.size} desde o início" to { sendRange(0, files.size) }
        } else {
            if (remaining > 0) options += "Próxima foto (${nextIndex + 1} de ${files.size})" to { sendRange(nextIndex, nextIndex + 1) }
            else options += "Recomeçar pela foto 1" to { sendRange(0, 1) }
        }
        options += "Escolher outro arquivo no celular" to { openSystemPicker(params) }

        AlertDialog.Builder(this)
            .setTitle("Anexar fotos editadas")
            .setItems(options.map { it.first }.toTypedArray()) { _, which -> options[which].second() }
            .setOnCancelListener { deliver(null) }
            .show()
    }

    private fun sendRange(from: Int, to: Int) {
        val slice = files.subList(from, to)
        nextIndex = to
        deliver(slice.map(::uriFor).toTypedArray())
        updateInfo()
        Toast.makeText(this, "${slice.size} foto(s) anexada(s)", Toast.LENGTH_SHORT).show()
    }

    private fun openSystemPicker(params: WebChromeClient.FileChooserParams) {
        try {
            systemPicker.launch(params.createIntent())
        } catch (e: Exception) {
            deliver(null)
        }
    }

    private fun deliver(uris: Array<Uri>?) {
        pendingCallback?.onReceiveValue(uris)
        pendingCallback = null
    }

    private fun updateInfo() {
        txtInfo.text = when {
            files.isEmpty() -> "Nenhuma foto preparada"
            nextIndex >= files.size -> "✓ ${files.size} foto(s) já anexadas"
            else -> "${files.size - nextIndex} de ${files.size} foto(s) para anexar"
        }
    }

    private fun applyUserAgent() {
        web.settings.userAgentString = if (desktopMode) {
            mobileUa.replace(Regex("\\(Linux; Android[^)]*\\)"), "(X11; Linux x86_64)").replace(" Mobile", "")
        } else mobileUa
        btnDesktop.text = if (desktopMode) "Modo celular" else "Modo PC"
    }

    private fun toggleDesktop() {
        desktopMode = !desktopMode
        store.desktopSite = desktopMode
        applyUserAgent()
        web.reload()
    }

    /** Reduz a página atual para caber inteira na largura da tela. */
    private fun fitToScreen() {
        val width = if (desktopMode) DESKTOP_WIDTH.toString()
        else "Math.max(document.documentElement.scrollWidth, document.body ? document.body.scrollWidth : 0)"
        web.evaluateJavascript(fitJs(width), null)
        var steps = 0
        while (steps < 15 && web.zoomOut()) steps++
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        web.saveState(outState)
    }

    override fun onPause() {
        super.onPause()
        CookieManager.getInstance().flush()
        web.onPause()
    }

    override fun onResume() {
        super.onResume()
        web.onResume()
    }

    override fun onDestroy() {
        pendingCallback?.onReceiveValue(null)
        web.destroy()
        super.onDestroy()
    }
}
