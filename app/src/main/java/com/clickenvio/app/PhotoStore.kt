package com.clickenvio.app

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.os.Build
import android.provider.MediaStore
import androidx.exifinterface.media.ExifInterface
import java.io.File
import java.io.FileOutputStream
import kotlin.math.max
import kotlin.math.roundToInt

/** Pastas do app e controle de quais fotos da câmera já foram importadas. */
class PhotoStore(private val context: Context) {
    val originalsDir = File(context.filesDir, "originais").apply { mkdirs() }
    val editedDir = File(context.filesDir, "editadas").apply { mkdirs() }
    private val imported = context.getSharedPreferences("importadas", Context.MODE_PRIVATE)
    private val config = context.getSharedPreferences("config", Context.MODE_PRIVATE)

    fun isImported(key: String) = imported.contains(key)
    fun markImported(key: String) = imported.edit().putBoolean(key, true).apply()
    fun forgetImportHistory() = imported.edit().clear().apply()

    private fun isJpeg(f: File) = f.isFile && f.name.lowercase().let { it.endsWith(".jpg") || it.endsWith(".jpeg") }

    /** Originais em ordem de captura. */
    fun originals(): List<File> =
        (originalsDir.listFiles()?.filter(::isJpeg) ?: emptyList())
            .sortedWith(compareBy<File> { it.lastModified() }.thenBy { it.name })

    fun editedFor(original: File) = File(editedDir, original.name)

    /** Arquivo de destino para uma foto vinda da câmera, sem sobrescrever (IMG_0001 de cartões diferentes). */
    fun newOriginalFile(name: String): File {
        val safe = name.replace(Regex("[^A-Za-z0-9._-]"), "_")
        var f = File(originalsDir, safe)
        var n = 1
        while (f.exists()) {
            f = File(originalsDir, safe.substringBeforeLast('.') + "_" + n + "." + safe.substringAfterLast('.', "jpg"))
            n++
        }
        return f
    }

    /** Exclui a foto do app (original e editada). O cartão da câmera não é tocado. */
    fun deletePhoto(original: File) {
        editedFor(original).delete()
        original.delete()
    }

    fun deleteAllPhotos() {
        originalsDir.listFiles()?.forEach { it.delete() }
        editedDir.listFiles()?.forEach { it.delete() }
    }

    // ---- Ajustes ----
    /** Lado maior máximo da foto exportada; 0 = tamanho original. */
    var maxEdge: Int
        get() = config.getInt("maxEdge", 4000)
        set(v) = config.edit().putInt("maxEdge", v).apply()

    var jpegQuality: Int
        get() = config.getInt("quality", 90)
        set(v) = config.edit().putInt("quality", v.coerceIn(50, 100)).apply()

    var copyToGallery: Boolean
        get() = config.getBoolean("gallery", false)
        set(v) = config.edit().putBoolean("gallery", v).apply()

    /** Quantas fotos formam um lote (seleção por lote e envio em lotes). */
    var batchSize: Int
        get() = config.getInt("batchSize", 50)
        set(v) = config.edit().putInt("batchSize", v.coerceIn(1, 1000)).apply()

    /** Abrir o site da Foco Radical na versão de computador. */
    var desktopSite: Boolean
        get() = config.getBoolean("desktopSite", false)
        set(v) = config.edit().putBoolean("desktopSite", v).apply()

    var autoImport: Boolean
        get() = config.getBoolean("autoImport", true)
        set(v) = config.edit().putBoolean("autoImport", v).apply()

    /** Copia uma foto editada para a galeria (Pictures/ClickEnvio). Android 10+. */
    fun copyToGallery(file: File) {
        if (Build.VERSION.SDK_INT < 29) return
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, file.name)
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/ClickEnvio")
        }
        val uri = context.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return
        context.contentResolver.openOutputStream(uri)?.use { out -> file.inputStream().use { it.copyTo(out) } }
    }
}

object ImageUtils {

    private fun orientationMatrix(file: File): Matrix {
        val m = Matrix()
        val o = try {
            ExifInterface(file).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
        } catch (e: Exception) {
            ExifInterface.ORIENTATION_NORMAL
        }
        when (o) {
            ExifInterface.ORIENTATION_ROTATE_90 -> m.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> m.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> m.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> m.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> m.postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> { m.postRotate(90f); m.postScale(-1f, 1f) }
            ExifInterface.ORIENTATION_TRANSVERSE -> { m.postRotate(270f); m.postScale(-1f, 1f) }
        }
        return m
    }

    private fun rotate(bmp: Bitmap, m: Matrix): Bitmap {
        if (m.isIdentity) return bmp
        val r = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
        if (r !== bmp) bmp.recycle()
        return r
    }

    /** Decodifica já na orientação correta, com o lado maior limitado a [maxEdge] (0 = sem limite). */
    fun decodeOriented(file: File, maxEdge: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        val w = bounds.outWidth
        val h = bounds.outHeight
        if (w <= 0 || h <= 0) return null

        var sample = 1
        if (maxEdge > 0) while (max(w, h) / (sample * 2) >= maxEdge) sample *= 2

        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        var bmp = BitmapFactory.decodeFile(file.path, opts) ?: return null

        val longEdge = max(bmp.width, bmp.height)
        if (maxEdge in 1 until longEdge) {
            val s = maxEdge.toFloat() / longEdge
            val scaled = Bitmap.createScaledBitmap(bmp, (bmp.width * s).roundToInt(), (bmp.height * s).roundToInt(), true)
            if (scaled !== bmp) bmp.recycle()
            bmp = scaled
        }
        return rotate(bmp, orientationMatrix(file))
    }

    /** Miniatura rápida para a grade. */
    fun thumbnail(file: File, target: Int): Bitmap? = try {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        var sample = 1
        while (minOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= target) sample *= 2
        val bmp = BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.RGB_565
        })
        bmp?.let { rotate(it, orientationMatrix(file)) }
    } catch (e: Throwable) {
        null
    }

    private val EXIF_TAGS = listOf(
        ExifInterface.TAG_DATETIME,
        ExifInterface.TAG_DATETIME_ORIGINAL,
        ExifInterface.TAG_DATETIME_DIGITIZED,
        ExifInterface.TAG_SUBSEC_TIME_ORIGINAL,
        ExifInterface.TAG_OFFSET_TIME_ORIGINAL,
        ExifInterface.TAG_MAKE,
        ExifInterface.TAG_MODEL,
        ExifInterface.TAG_LENS_MODEL,
        ExifInterface.TAG_EXPOSURE_TIME,
        ExifInterface.TAG_F_NUMBER,
        ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY,
        ExifInterface.TAG_FOCAL_LENGTH,
        ExifInterface.TAG_ARTIST,
        ExifInterface.TAG_COPYRIGHT,
        ExifInterface.TAG_GPS_LATITUDE,
        ExifInterface.TAG_GPS_LATITUDE_REF,
        ExifInterface.TAG_GPS_LONGITUDE,
        ExifInterface.TAG_GPS_LONGITUDE_REF,
    )

    /**
     * Abre o original, aplica o preset e grava o JPEG editado mantendo os dados EXIF
     * (principalmente data/hora, que a plataforma usa para ordenar as fotos).
     */
    fun process(original: File, dest: File, preset: Preset, maxEdge: Int, quality: Int): Boolean {
        val src = decodeOriented(original, maxEdge) ?: return false
        val out = try {
            PresetRenderer.render(src, preset)
        } finally {
            src.recycle()
        }
        val tmp = File(dest.parentFile, dest.name + ".tmp")
        try {
            FileOutputStream(tmp).use { out.compress(Bitmap.CompressFormat.JPEG, quality, it) }
        } finally {
            out.recycle()
        }
        try {
            val from = ExifInterface(original)
            val to = ExifInterface(tmp)
            for (t in EXIF_TAGS) from.getAttribute(t)?.let { to.setAttribute(t, it) }
            to.setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL.toString())
            to.setAttribute(ExifInterface.TAG_SOFTWARE, "ClickEnvio")
            to.saveAttributes()
        } catch (e: Exception) {
            // EXIF é opcional; a foto continua válida
        }
        if (dest.exists()) dest.delete()
        return tmp.renameTo(dest)
    }
}
