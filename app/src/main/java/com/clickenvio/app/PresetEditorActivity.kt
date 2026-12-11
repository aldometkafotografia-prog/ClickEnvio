package com.clickenvio.app

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.view.MotionEvent
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import kotlin.math.roundToInt

class PresetEditorActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_PRESET = "preset"
        const val EXTRA_SAMPLE = "sample"
    }

    private class Param(
        val label: String,
        val min: Float,
        val max: Float,
        val step: Float,
        val get: (Preset) -> Float,
        val set: (Preset, Float) -> Preset,
        val section: String? = null,
    )

    private val params = listOf(
        Param("Exposição (EV)", -2f, 2f, 0.05f, { it.exposure }, { p, v -> p.copy(exposure = v) }, section = "Luz"),
        Param("Contraste", -100f, 100f, 1f, { it.contrast }, { p, v -> p.copy(contrast = v) }),
        Param("Realces", -100f, 100f, 1f, { it.highlights }, { p, v -> p.copy(highlights = v) }),
        Param("Sombras", -100f, 100f, 1f, { it.shadows }, { p, v -> p.copy(shadows = v) }),
        Param("Textura", -100f, 100f, 1f, { it.texture }, { p, v -> p.copy(texture = v) }, section = "Presença"),
        Param("Desembaçar", -100f, 100f, 1f, { it.dehaze }, { p, v -> p.copy(dehaze = v) }),
        Param("Vibração", -100f, 100f, 1f, { it.vibrance }, { p, v -> p.copy(vibrance = v) }),
        Param("Saturação", -100f, 100f, 1f, { it.saturation }, { p, v -> p.copy(saturation = v) }),
        Param("Temperatura", -100f, 100f, 1f, { it.temperature }, { p, v -> p.copy(temperature = v) }, section = "Cor e acabamento"),
        Param("Matiz (tint)", -100f, 100f, 1f, { it.tint }, { p, v -> p.copy(tint = v) }),
        Param("Pretos lavados (fade)", 0f, 100f, 1f, { it.fade }, { p, v -> p.copy(fade = v) }),
        Param("Vinheta", 0f, 100f, 1f, { it.vignette }, { p, v -> p.copy(vignette = v) }),
        Param("Vermelho primário · Matiz", -100f, 100f, 1f, { it.redHue }, { p, v -> p.copy(redHue = v) }, section = "Calibração"),
        Param("Vermelho primário · Saturação", -100f, 100f, 1f, { it.redSat }, { p, v -> p.copy(redSat = v) }),
        Param("Verde primário · Matiz", -100f, 100f, 1f, { it.greenHue }, { p, v -> p.copy(greenHue = v) }),
        Param("Verde primário · Saturação", -100f, 100f, 1f, { it.greenSat }, { p, v -> p.copy(greenSat = v) }),
        Param("Azul primário · Matiz", -100f, 100f, 1f, { it.blueHue }, { p, v -> p.copy(blueHue = v) }),
        Param("Azul primário · Saturação", -100f, 100f, 1f, { it.blueSat }, { p, v -> p.copy(blueSat = v) }),
    )

    private lateinit var repo: PresetRepository
    private lateinit var preview: ImageView
    private lateinit var edtName: EditText
    private lateinit var slidersBox: LinearLayout

    private var originalName: String? = null
    private var current = Preset("Novo preset")
    private var sample: Bitmap? = null
    private var rendered: Bitmap? = null
    private var renderJob: Job? = null
    private var sampleFile: File? = null
    private val handler = Handler(Looper.getMainLooper())
    private var holding = false
    private val showOriginal = Runnable {
        holding = true
        sample?.let { preview.setImageBitmap(it) }
    }

    private val pickLightroom = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) importLightroom(uri)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_preset_editor)
        title = "Editor de preset"

        repo = PresetRepository(this)
        preview = findViewById(R.id.preview)
        edtName = findViewById(R.id.edtName)
        slidersBox = findViewById(R.id.sliders)

        val wanted = intent.getStringExtra(EXTRA_PRESET)
        val found = repo.all().firstOrNull { it.name == wanted }
        if (found != null) {
            current = found
            originalName = found.name
        }
        edtName.setText(current.name)
        buildSliders()

        // Toque rápido: tela cheia · segurar: mostra o original (antes/depois)
        preview.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> {
                    holding = false
                    handler.postDelayed(showOriginal, 250)
                }
                MotionEvent.ACTION_UP -> {
                    handler.removeCallbacks(showOriginal)
                    if (holding) rendered?.let { preview.setImageBitmap(it) } else openFullscreen()
                    holding = false
                }
                MotionEvent.ACTION_CANCEL -> {
                    handler.removeCallbacks(showOriginal)
                    if (holding) rendered?.let { preview.setImageBitmap(it) }
                    holding = false
                }
            }
            true
        }
        findViewById<Button>(R.id.btnFullscreen).setOnClickListener { openFullscreen() }

        findViewById<Button>(R.id.btnSave).setOnClickListener { save() }
        findViewById<Button>(R.id.btnDelete).setOnClickListener { delete() }
        findViewById<Button>(R.id.btnImportXmp).setOnClickListener {
            pickLightroom.launch(arrayOf("*/*"))
        }

        val samplePath = intent.getStringExtra(EXTRA_SAMPLE)
        lifecycleScope.launch {
            sample = withContext(Dispatchers.IO) {
                val file = samplePath?.let { File(it) } ?: PhotoStore(this@PresetEditorActivity).originals().lastOrNull()
                sampleFile = file?.takeIf { it.exists() }
                file?.let { ImageUtils.decodeOriented(it, 1200) } ?: syntheticSample()
            }
            schedulePreview(0)
        }
    }

    private fun format(p: Param, v: Float) =
        if (p.step < 1f) String.format(Locale.US, "%+.2f", v) else String.format(Locale.US, "%+d", v.roundToInt())

    private fun buildSliders() {
        slidersBox.removeAllViews()
        for (p in params) {
            p.section?.let { title ->
                slidersBox.addView(TextView(this).apply {
                    text = title.uppercase()
                    textSize = 12f
                    setTypeface(typeface, android.graphics.Typeface.BOLD)
                    setTextColor(androidx.core.content.ContextCompat.getColor(this@PresetEditorActivity, R.color.amarelo_escuro))
                    setPadding(0, 36, 0, 4)
                })
            }
            val label = TextView(this).apply {
                text = "${p.label}: ${format(p, p.get(current))}"
                setPadding(0, 18, 0, 0)
            }
            val seek = SeekBar(this).apply {
                max = ((p.max - p.min) / p.step).roundToInt()
                progress = ((p.get(current) - p.min) / p.step).roundToInt()
            }
            seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar, progress: Int, fromUser: Boolean) {
                    val v = p.min + progress * p.step
                    current = p.set(current, v)
                    label.text = "${p.label}: ${format(p, v)}"
                    schedulePreview()
                }
                override fun onStartTrackingTouch(sb: SeekBar) {}
                override fun onStopTrackingTouch(sb: SeekBar) {}
            })
            // toque no nome zera o ajuste
            label.setOnClickListener { seek.progress = ((0f - p.min) / p.step).roundToInt() }
            slidersBox.addView(label)
            slidersBox.addView(seek)
        }
        val bw = CheckBox(this).apply {
            text = "Preto e branco"
            isChecked = current.bw
            setOnCheckedChangeListener { _, checked ->
                current = current.copy(bw = checked)
                schedulePreview()
            }
        }
        slidersBox.addView(bw)
    }

    private fun schedulePreview(debounceMs: Long = 70) {
        val s = sample ?: return
        renderJob?.cancel()
        renderJob = lifecycleScope.launch {
            delay(debounceMs)
            val p = current
            val bmp = withContext(Dispatchers.Default) { PresetRenderer.render(s, p) }
            rendered = bmp
            preview.setImageBitmap(bmp)
        }
    }

    /**
     * Renderiza a foto de exemplo em alta resolução com o preset atual e abre em tela cheia,
     * com o botão "Ver original" para comparar.
     */
    private fun openFullscreen() {
        val s = sample ?: return
        val preset = current
        val file = sampleFile
        Toast.makeText(this, "Preparando tela cheia…", Toast.LENGTH_SHORT).show()
        lifecycleScope.launch {
            val result = withContext(Dispatchers.Default) {
                try {
                    val base = file?.let { ImageUtils.decodeOriented(it, 2400) } ?: s
                    val out = PresetRenderer.render(base, preset)
                    val editedFile = File(cacheDir, "tela_cheia_editada.jpg")
                    FileOutputStream(editedFile).use { out.compress(Bitmap.CompressFormat.JPEG, 92, it) }
                    out.recycle()
                    val originalPath = if (file != null) {
                        if (base !== s) base.recycle()
                        file.path
                    } else {
                        val f = File(cacheDir, "tela_cheia_original.jpg")
                        FileOutputStream(f).use { s.compress(Bitmap.CompressFormat.JPEG, 92, it) }
                        f.path
                    }
                    editedFile.path to originalPath
                } catch (e: Throwable) {
                    null
                }
            }
            if (result == null) {
                Toast.makeText(this@PresetEditorActivity, "Não consegui abrir em tela cheia", Toast.LENGTH_SHORT).show()
            } else {
                FullscreenActivity.open(this@PresetEditorActivity, listOf(result.first), listOf(result.second), 0)
            }
        }
    }

    private fun save() {
        val name = edtName.text.toString().trim()
        if (name.isEmpty()) {
            Toast.makeText(this, "Dê um nome ao preset", Toast.LENGTH_SHORT).show()
            return
        }
        current = current.copy(name = name)
        repo.upsert(current, originalName)
        repo.selected = name
        Toast.makeText(this, "Preset “$name” salvo", Toast.LENGTH_SHORT).show()
        finish()
    }

    private fun delete() {
        val name = originalName
        if (name == null) {
            finish()
            return
        }
        AlertDialog.Builder(this)
            .setTitle("Excluir “$name”?")
            .setPositiveButton("Excluir") { _, _ ->
                repo.delete(name)
                if (repo.selected == name) repo.selected = null
                finish()
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun importLightroom(uri: Uri) {
        try {
            val text = contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() } ?: return
            var display = "Preset Lightroom"
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) display = c.getString(0).substringBeforeLast('.')
            }
            current = LightroomImport.parse(text, display)
            originalName = null // é um preset novo
            edtName.setText(current.name)
            buildSliders()
            schedulePreview(0)
            Toast.makeText(this, "Preset importado (aproximação). Confira e salve.", Toast.LENGTH_LONG).show()
        } catch (e: Exception) {
            Toast.makeText(this, "Não consegui ler esse arquivo: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    /** Imagem de teste quando ainda não há fotos importadas. */
    private fun syntheticSample(): Bitmap {
        val w = 900
        val h = 600
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val sky = Paint().apply {
            shader = LinearGradient(0f, 0f, 0f, h * 0.6f, 0xFF4A90D9.toInt(), 0xFFF2E3C6.toInt(), Shader.TileMode.CLAMP)
        }
        c.drawRect(0f, 0f, w.toFloat(), h * 0.6f, sky)
        val ground = Paint().apply {
            shader = LinearGradient(0f, h * 0.6f, 0f, h.toFloat(), 0xFF6B8E23.toInt(), 0xFF2F3B14.toInt(), Shader.TileMode.CLAMP)
        }
        c.drawRect(0f, h * 0.6f, w.toFloat(), h.toFloat(), ground)
        val skin = Paint().apply { color = 0xFFD9A07A.toInt() }
        c.drawCircle(w * 0.5f, h * 0.42f, 45f, skin)
        val shirt = Paint().apply { color = 0xFFE53935.toInt() }
        c.drawRect(w * 0.45f, h * 0.5f, w * 0.55f, h * 0.78f, shirt)
        return bmp
    }
}
