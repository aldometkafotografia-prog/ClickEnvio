package com.clickenvio.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbManager
import android.os.Bundle
import android.text.InputType
import android.view.View
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : AppCompatActivity() {

    companion object {
        private const val ACTION_USB_PERMISSION = "com.clickenvio.app.USB_PERMISSION"
    }

    private lateinit var store: PhotoStore
    private lateinit var presets: PresetRepository
    private lateinit var importer: CameraImporter
    private lateinit var adapter: PhotoAdapter

    private lateinit var txtCamera: TextView
    private lateinit var txtStatus: TextView
    private lateinit var txtEmpty: TextView
    private lateinit var progress: ProgressBar
    private lateinit var spinner: Spinner
    private lateinit var btnImport: Button
    private lateinit var btnApply: Button
    private lateinit var btnUpload: Button
    private lateinit var btnSelectAll: Button

    private var presetList: List<Preset> = emptyList()
    private var busy = false

    private val usbReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            when (i.action) {
                ACTION_USB_PERMISSION -> {
                    if (i.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)) importNew()
                    else status("Permissão de USB negada. Toque em Importar e aceite o pedido.")
                }
                UsbManager.ACTION_USB_DEVICE_DETACHED -> updateCameraStatus()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        store = PhotoStore(this)
        presets = PresetRepository(this)
        importer = CameraImporter(this)

        txtCamera = findViewById(R.id.txtCamera)
        txtStatus = findViewById(R.id.txtStatus)
        txtEmpty = findViewById(R.id.txtEmpty)
        progress = findViewById(R.id.progress)
        spinner = findViewById(R.id.spinnerPreset)
        btnImport = findViewById(R.id.btnImport)
        btnApply = findViewById(R.id.btnApply)
        btnUpload = findViewById(R.id.btnUpload)
        btnSelectAll = findViewById(R.id.btnSelectAll)

        adapter = PhotoAdapter(
            lifecycleScope,
            onLongClick = { openPresetEditor(presetList.getOrNull(spinner.selectedItemPosition)?.name, it) },
            onSelectionChanged = { n -> updateButtons(n) },
        )
        findViewById<RecyclerView>(R.id.recycler).apply {
            layoutManager = GridLayoutManager(this@MainActivity, 3)
            adapter = this@MainActivity.adapter
        }

        btnImport.setOnClickListener { importNew() }
        btnApply.setOnClickListener { applyPreset() }
        btnSelectAll.setOnClickListener { adapter.toggleAll() }
        btnUpload.setOnClickListener { openUpload() }
        findViewById<Button>(R.id.btnPresets).setOnClickListener {
            openPresetEditor(presetList.getOrNull(spinner.selectedItemPosition)?.name, adapter.selectedItems().firstOrNull())
        }
        findViewById<Button>(R.id.btnSettings).setOnClickListener { showSettings() }

        val filter = IntentFilter().apply {
            addAction(ACTION_USB_PERMISSION)
            addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
        }
        ContextCompat.registerReceiver(this, usbReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)

        handleUsbIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleUsbIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        refreshPresets()
        refreshPhotos()
        updateCameraStatus()
    }

    override fun onDestroy() {
        unregisterReceiver(usbReceiver)
        super.onDestroy()
    }

    private fun handleUsbIntent(i: Intent?) {
        if (i?.action == UsbManager.ACTION_USB_DEVICE_ATTACHED) {
            updateCameraStatus()
            if (store.autoImport) importNew()
        }
    }

    // ---------- Câmera ----------

    private fun updateCameraStatus() {
        val cam = importer.findCamera()
        txtCamera.text = if (cam != null) "📷 Câmera: ${importer.describe(cam)}" else "Câmera: desconectada"
    }

    private fun importNew() {
        if (busy) return
        val device = importer.findCamera()
        if (device == null) {
            status("Nenhuma câmera encontrada. Ligue a câmera, conecte o cabo USB‑OTG e deixe a câmera no modo PTP/MTP.")
            return
        }
        if (!importer.usb.hasPermission(device)) {
            status("Aceite o pedido de acesso à câmera…")
            importer.requestPermission(device, ACTION_USB_PERMISSION)
            return
        }
        lifecycleScope.launch {
            setBusy(true)
            val r = withContext(Dispatchers.IO) {
                importer.importNew(device, store) { done, total, text ->
                    runOnUiThread {
                        progress.isIndeterminate = total == 0
                        progress.max = maxOf(total, 1)
                        progress.progress = done
                        status(text)
                    }
                }
            }
            setBusy(false)
            refreshPhotos()
            status(
                r.error ?: buildString {
                    append("${r.imported} foto(s) importada(s)")
                    if (r.alreadyHad > 0) append(" · ${r.alreadyHad} já estavam no celular")
                    if (r.failed > 0) append(" · ${r.failed} falharam")
                }
            )
        }
    }

    // ---------- Presets ----------

    private fun refreshPresets() {
        presetList = presets.all()
        spinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, presetList.map { it.name })
        val idx = presetList.indexOfFirst { it.name == presets.selected }
        if (idx >= 0) spinner.setSelection(idx)
    }

    private fun openPresetEditor(presetName: String?, sample: PhotoItem?) {
        startActivity(Intent(this, PresetEditorActivity::class.java).apply {
            putExtra(PresetEditorActivity.EXTRA_PRESET, presetName)
            putExtra(PresetEditorActivity.EXTRA_SAMPLE, sample?.original?.path)
        })
    }

    private fun applyPreset() {
        if (busy) return
        val preset = presetList.getOrNull(spinner.selectedItemPosition) ?: return
        presets.selected = preset.name
        val targets = adapter.selectedItems().ifEmpty { adapter.all() }
        if (targets.isEmpty()) {
            status("Nenhuma foto para editar. Importe da câmera primeiro.")
            return
        }
        val maxEdge = store.maxEdge
        val quality = store.jpegQuality
        val gallery = store.copyToGallery
        lifecycleScope.launch {
            setBusy(true)
            progress.isIndeterminate = false
            progress.max = targets.size
            var fail = 0
            targets.forEachIndexed { i, item ->
                progress.progress = i
                status("Aplicando “${preset.name}” ${i + 1}/${targets.size}…")
                val ok = withContext(Dispatchers.Default) {
                    try {
                        val dest = store.editedFor(item.original)
                        val done = ImageUtils.process(item.original, dest, preset, maxEdge, quality)
                        if (done && gallery) store.copyToGallery(dest)
                        done
                    } catch (e: Throwable) {
                        false
                    }
                }
                if (!ok) fail++
            }
            setBusy(false)
            refreshPhotos()
            status("${targets.size - fail} foto(s) editada(s) com “${preset.name}”" + if (fail > 0) " · $fail falharam" else "")
        }
    }

    // ---------- Envio ----------

    private fun openUpload() {
        val chosen = adapter.selectedItems().ifEmpty { adapter.all() }
        val edited = chosen.mapNotNull { it.edited }
        if (edited.isEmpty() && chosen.isNotEmpty()) {
            AlertDialog.Builder(this)
                .setTitle("Nenhuma foto editada")
                .setMessage("Essas fotos ainda não receberam preset. Quer enviar as originais mesmo assim?")
                .setPositiveButton("Enviar originais") { _, _ -> startUpload(chosen.map { it.original.path }) }
                .setNegativeButton("Cancelar", null)
                .show()
            return
        }
        startUpload(edited.map { it.path })
    }

    private fun startUpload(paths: List<String>) {
        startActivity(Intent(this, UploadActivity::class.java).apply {
            putStringArrayListExtra(UploadActivity.EXTRA_FILES, ArrayList(paths))
        })
    }

    // ---------- Ajustes ----------

    private fun showSettings() {
        val pad = (16 * resources.displayMetrics.density).toInt()
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad / 2, pad, 0)
        }
        fun label(t: String) = TextView(this).apply { text = t }
        val edtEdge = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            setText(store.maxEdge.toString())
        }
        val edtQuality = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            setText(store.jpegQuality.toString())
        }
        val chkGallery = CheckBox(this).apply {
            text = "Salvar cópia das editadas na galeria"
            isChecked = store.copyToGallery
        }
        val chkAuto = CheckBox(this).apply {
            text = "Importar automaticamente ao plugar a câmera"
            isChecked = store.autoImport
        }
        box.addView(label("Lado maior da foto exportada (px, 0 = original)"))
        box.addView(edtEdge)
        box.addView(label("Qualidade JPEG (50–100)"))
        box.addView(edtQuality)
        box.addView(chkGallery)
        box.addView(chkAuto)

        AlertDialog.Builder(this)
            .setTitle("Ajustes")
            .setView(box)
            .setPositiveButton("Salvar") { _, _ ->
                store.maxEdge = edtEdge.text.toString().toIntOrNull()?.coerceAtLeast(0) ?: store.maxEdge
                store.jpegQuality = edtQuality.text.toString().toIntOrNull() ?: store.jpegQuality
                store.copyToGallery = chkGallery.isChecked
                store.autoImport = chkAuto.isChecked
            }
            .setNeutralButton("Limpar fotos…") { _, _ -> confirmClear() }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun confirmClear() {
        AlertDialog.Builder(this)
            .setTitle("Apagar fotos do app?")
            .setMessage("Remove originais e editadas guardadas no app (as fotos no cartão da câmera não são tocadas). Fotos já importadas não serão importadas de novo.")
            .setPositiveButton("Apagar") { _, _ ->
                store.deleteAllPhotos()
                refreshPhotos()
                status("Fotos apagadas do app.")
            }
            .setNeutralButton("Apagar e esquecer histórico") { _, _ ->
                store.deleteAllPhotos()
                store.forgetImportHistory()
                refreshPhotos()
                status("Fotos e histórico apagados. A próxima importação traz tudo do cartão.")
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    // ---------- UI ----------

    private fun refreshPhotos() {
        val items = store.originals().map { o -> PhotoItem(o, store.editedFor(o).takeIf { it.exists() }) }
        adapter.submit(items)
        txtEmpty.visibility = if (items.isEmpty()) View.VISIBLE else View.GONE
        if (!busy && items.isNotEmpty() && txtStatus.text.isNullOrBlank()) {
            status("${items.size} foto(s) · ${items.count { it.edited != null }} editada(s)")
        }
    }

    private fun updateButtons(selectedCount: Int) {
        val n = adapter.all().size
        btnSelectAll.text = if (n > 0 && selectedCount == n) "Limpar sel." else "Sel. todas"
        btnApply.text = if (selectedCount > 0) "Aplicar preset ($selectedCount)" else "Aplicar preset (todas)"
        val edited = (adapter.selectedItems().ifEmpty { adapter.all() }).count { it.edited != null }
        btnUpload.text = if (edited > 0) "Enviar $edited para Foco Radical" else "Enviar para Foco Radical"
    }

    private fun setBusy(b: Boolean) {
        busy = b
        progress.visibility = if (b) View.VISIBLE else View.GONE
        listOf(btnImport, btnApply, btnUpload, btnSelectAll).forEach { it.isEnabled = !b }
    }

    private fun status(s: String) {
        txtStatus.text = s
    }

    @Suppress("unused")
    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()
}
