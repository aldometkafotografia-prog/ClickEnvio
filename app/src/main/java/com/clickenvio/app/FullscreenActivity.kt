package com.clickenvio.app

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import com.google.android.material.button.MaterialButton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Mostra fotos em tela cheia. Pinça ou toque duplo para ampliar, deslizar para trocar de foto,
 * toque simples para mostrar/esconder os botões. Se a foto tiver versão original,
 * o botão "Ver original" alterna entre editada e original.
 */
class FullscreenActivity : AppCompatActivity() {

    companion object {
        private const val EXTRA_PATHS = "paths"
        private const val EXTRA_ORIGINALS = "originals"
        private const val EXTRA_INDEX = "index"
        private const val MAX_EDGE = 2560

        /**
         * [paths]: fotos a mostrar (editadas, se houver). [originals]: original de cada uma,
         * ou "" quando não há versão editada.
         */
        fun open(context: Context, paths: List<String>, originals: List<String>, index: Int) {
            context.startActivity(Intent(context, FullscreenActivity::class.java).apply {
                putStringArrayListExtra(EXTRA_PATHS, ArrayList(paths))
                putStringArrayListExtra(EXTRA_ORIGINALS, ArrayList(originals))
                putExtra(EXTRA_INDEX, index)
            })
        }
    }

    private lateinit var image: ZoomImageView
    private lateinit var info: TextView
    private lateinit var btnOriginal: MaterialButton
    private lateinit var topBar: LinearLayout
    private lateinit var spinner: ProgressBar

    private var paths: List<String> = emptyList()
    private var originals: List<String> = emptyList()
    private var index = 0
    private var showingOriginal = false
    private var loadJob: Job? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        paths = intent.getStringArrayListExtra(EXTRA_PATHS).orEmpty()
        originals = intent.getStringArrayListExtra(EXTRA_ORIGINALS).orEmpty()
        index = (savedInstanceState?.getInt(EXTRA_INDEX) ?: intent.getIntExtra(EXTRA_INDEX, 0))
            .coerceIn(0, maxOf(paths.size - 1, 0))
        if (paths.isEmpty()) {
            finish()
            return
        }

        val dp = resources.displayMetrics.density
        val root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }

        image = ZoomImageView(this).apply {
            onSwipe = { step -> go(index + step) }
            onTap = { toggleBars() }
        }
        root.addView(image, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        spinner = ProgressBar(this)
        root.addView(spinner, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER
        ))

        topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(0x99000000.toInt())
            val p = (8 * dp).toInt()
            setPadding(p * 2, p * 3, p, p)
        }
        info = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 13f
        }
        topBar.addView(info, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        btnOriginal = MaterialButton(this).apply {
            text = "Ver original"
            setOnClickListener {
                showingOriginal = !showingOriginal
                load()
            }
        }
        topBar.addView(btnOriginal)
        val btnClose = MaterialButton(this).apply {
            text = "Fechar"
            setOnClickListener { finish() }
        }
        topBar.addView(btnClose, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { marginStart = (6 * dp).toInt() })
        root.addView(topBar, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP
        ))

        setContentView(root)
        hideSystemBars()
        load()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(EXTRA_INDEX, index)
    }

    private fun hideSystemBars() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }

    private fun toggleBars() {
        topBar.visibility = if (topBar.visibility == View.VISIBLE) View.GONE else View.VISIBLE
    }

    private fun go(newIndex: Int) {
        if (newIndex !in paths.indices || newIndex == index) return
        index = newIndex
        showingOriginal = false
        load()
    }

    private fun originalOf(i: Int) = originals.getOrNull(i).orEmpty()

    private fun load() {
        val hasOriginal = originalOf(index).isNotEmpty()
        val path = if (showingOriginal && hasOriginal) originalOf(index) else paths[index]
        val file = File(path)

        btnOriginal.visibility = if (hasOriginal) View.VISIBLE else View.GONE
        btnOriginal.text = if (showingOriginal) "Ver editada" else "Ver original"
        val estado = when {
            !hasOriginal -> ""
            showingOriginal -> " · ORIGINAL"
            else -> " · EDITADA"
        }
        val contador = if (paths.size > 1) "${index + 1}/${paths.size} · " else ""
        info.text = contador + file.name + estado

        spinner.visibility = View.VISIBLE
        loadJob?.cancel()
        loadJob = lifecycleScope.launch {
            val bmp = withContext(Dispatchers.IO) {
                try {
                    ImageUtils.decodeOriented(file, MAX_EDGE)
                } catch (e: Throwable) {
                    null
                }
            }
            spinner.visibility = View.GONE
            if (bmp != null) image.setImageBitmap(bmp)
            else info.text = "Não consegui abrir ${file.name}"
        }
    }
}
