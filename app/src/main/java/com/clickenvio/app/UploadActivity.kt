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

        batch = PhotoStore(this).batchSize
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

    private fun toggleDesktop() {
        desktopMode = !desktopMode
        web.settings.userAgentString = if (desktopMode) {
            mobileUa.replace(Regex("\\(Linux; Android[^)]*\\)"), "(X11; Linux x86_64)").replace(" Mobile", "")
        } else mobileUa
        btnDesktop.text = if (desktopMode) "Modo celular" else "Modo PC"
        web.reload()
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
