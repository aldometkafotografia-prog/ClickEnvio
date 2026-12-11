package com.clickenvio.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.hypot
import kotlin.math.pow

/**
 * Um preset de edição. Escalas parecidas com as do Lightroom:
 * exposição em EV (-2..2); demais ajustes -100..100; fade e vinheta 0..100.
 */
data class Preset(
    val name: String,
    val exposure: Float = 0f,
    val contrast: Float = 0f,
    val highlights: Float = 0f,
    val shadows: Float = 0f,
    val saturation: Float = 0f,
    val temperature: Float = 0f,
    val tint: Float = 0f,
    val fade: Float = 0f,
    val vignette: Float = 0f,
    val bw: Boolean = false,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("name", name)
        .put("exposure", exposure.toDouble())
        .put("contrast", contrast.toDouble())
        .put("highlights", highlights.toDouble())
        .put("shadows", shadows.toDouble())
        .put("saturation", saturation.toDouble())
        .put("temperature", temperature.toDouble())
        .put("tint", tint.toDouble())
        .put("fade", fade.toDouble())
        .put("vignette", vignette.toDouble())
        .put("bw", bw)

    companion object {
        fun fromJson(o: JSONObject) = Preset(
            name = o.optString("name", "Preset"),
            exposure = o.optDouble("exposure", 0.0).toFloat(),
            contrast = o.optDouble("contrast", 0.0).toFloat(),
            highlights = o.optDouble("highlights", 0.0).toFloat(),
            shadows = o.optDouble("shadows", 0.0).toFloat(),
            saturation = o.optDouble("saturation", 0.0).toFloat(),
            temperature = o.optDouble("temperature", 0.0).toFloat(),
            tint = o.optDouble("tint", 0.0).toFloat(),
            fade = o.optDouble("fade", 0.0).toFloat(),
            vignette = o.optDouble("vignette", 0.0).toFloat(),
            bw = o.optBoolean("bw", false),
        )

        fun defaults() = listOf(
            Preset("Natural (sem ajuste)"),
            Preset("Esporte Vivo", exposure = 0.15f, contrast = 25f, highlights = -30f, shadows = 25f, saturation = 18f),
            Preset("Corrida Manhã (quente)", exposure = 0.2f, contrast = 12f, highlights = -20f, shadows = 20f, saturation = 10f, temperature = 25f),
            Preset("Trilha / MTB", contrast = 35f, highlights = -40f, shadows = 30f, saturation = 12f, temperature = 8f, vignette = 35f),
            Preset("Sol forte (recuperar céu)", exposure = -0.2f, contrast = 10f, highlights = -60f, shadows = 40f, saturation = 8f),
            Preset("P&B Contraste", contrast = 40f, highlights = -20f, shadows = 15f, vignette = 25f, bw = true),
        )
    }
}

class PresetRepository(context: Context) {
    private val prefs = context.getSharedPreferences("presets", Context.MODE_PRIVATE)

    fun all(): List<Preset> {
        val s = prefs.getString("list", null)
        if (s == null) {
            val d = Preset.defaults()
            saveAll(d)
            return d
        }
        return try {
            val arr = JSONArray(s)
            (0 until arr.length()).map { Preset.fromJson(arr.getJSONObject(it)) }
        } catch (e: Exception) {
            Preset.defaults()
        }
    }

    private fun saveAll(list: List<Preset>) {
        val arr = JSONArray()
        list.forEach { arr.put(it.toJson()) }
        prefs.edit().putString("list", arr.toString()).apply()
    }

    /** Salva [p]; se [oldName] for informado, substitui o preset com esse nome (renomear). */
    fun upsert(p: Preset, oldName: String?) {
        val list = all().toMutableList()
        val idx = list.indexOfFirst { it.name == (oldName ?: p.name) }
        if (idx >= 0) list[idx] = p else list.add(p)
        // remove duplicados com o mesmo nome novo
        val seen = HashSet<String>()
        saveAll(list.filter { seen.add(it.name) })
    }

    fun delete(name: String) = saveAll(all().filter { it.name != name })

    var selected: String?
        get() = prefs.getString("selected", null)
        set(v) = prefs.edit().putString("selected", v).apply()
}

/** Aplica um [Preset] num bitmap. Não altera o bitmap de entrada. */
object PresetRenderer {

    fun render(src: Bitmap, p: Preset): Bitmap {
        val out = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val paint = Paint(Paint.FILTER_BITMAP_FLAG)
        paint.colorFilter = ColorMatrixColorFilter(colorMatrix(p))
        canvas.drawBitmap(src, 0f, 0f, paint)

        toneLut(p)?.let { applyLut(out, it) }

        if (p.vignette > 0f) drawVignette(canvas, out.width, out.height, p.vignette)
        return out
    }

    private fun colorMatrix(p: Preset): ColorMatrix {
        val m = ColorMatrix()

        // Exposição: multiplica a luz por 2^EV
        val e = 2.0.pow(p.exposure.toDouble()).toFloat()
        m.postConcat(ColorMatrix().apply { setScale(e, e, e, 1f) })

        // Balanço de branco: temperatura (azul <-> amarelo) e tint (verde <-> magenta)
        val t = p.temperature / 100f
        val tn = p.tint / 100f
        m.postConcat(ColorMatrix().apply {
            setScale(1f + 0.18f * t + 0.05f * tn, 1f - 0.14f * tn, 1f - 0.18f * t + 0.05f * tn, 1f)
        })

        // Contraste em torno do cinza médio
        val c = 1f + p.contrast / 160f
        val tr = 128f * (1f - c)
        m.postConcat(
            ColorMatrix(
                floatArrayOf(
                    c, 0f, 0f, 0f, tr,
                    0f, c, 0f, 0f, tr,
                    0f, 0f, c, 0f, tr,
                    0f, 0f, 0f, 1f, 0f,
                )
            )
        )

        // Saturação / preto e branco
        m.postConcat(ColorMatrix().apply {
            setSaturation(if (p.bw) 0f else (1f + p.saturation / 100f).coerceAtLeast(0f))
        })
        return m
    }

    /** Curva de tons para realces, sombras e fade. Retorna null se não houver ajuste. */
    private fun toneLut(p: Preset): IntArray? {
        if (p.shadows == 0f && p.highlights == 0f && p.fade == 0f) return null
        val sh = p.shadows / 100f
        val hl = p.highlights / 100f
        val lift = p.fade / 100f * 0.18f
        val lut = IntArray(256)
        for (i in 0..255) {
            var x = i / 255f
            // 6.75 normaliza o pico de x(1-x)^2 e x^2(1-x) para 1
            x += sh * 0.28f * 6.75f * x * (1f - x) * (1f - x)
            x += hl * 0.28f * 6.75f * x * x * (1f - x)
            x = lift + x * (1f - lift)
            lut[i] = (x.coerceIn(0f, 1f) * 255f + 0.5f).toInt()
        }
        return lut
    }

    private fun applyLut(bmp: Bitmap, lut: IntArray) {
        val w = bmp.width
        val row = IntArray(w)
        for (y in 0 until bmp.height) {
            bmp.getPixels(row, 0, w, 0, y, w, 1)
            for (x in 0 until w) {
                val c = row[x]
                row[x] = (c and -0x1000000) or
                        (lut[(c shr 16) and 0xFF] shl 16) or
                        (lut[(c shr 8) and 0xFF] shl 8) or
                        lut[c and 0xFF]
            }
            bmp.setPixels(row, 0, w, 0, y, w, 1)
        }
    }

    private fun drawVignette(canvas: Canvas, w: Int, h: Int, amount: Float) {
        val cx = w / 2f
        val cy = h / 2f
        val alpha = (amount / 100f * 0.75f * 255f).toInt().coerceIn(0, 255)
        val shader = RadialGradient(
            cx, cy, hypot(cx, cy),
            intArrayOf(Color.TRANSPARENT, Color.TRANSPARENT, Color.argb(alpha, 0, 0, 0)),
            floatArrayOf(0f, 0.55f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), Paint().apply { this.shader = shader })
    }
}

/**
 * Converte presets do Lightroom (.xmp ou .lrtemplate) para o formato do app.
 * É uma aproximação: o motor de cor do Lightroom é diferente, então ajuste fino pode ser necessário.
 */
object LightroomImport {

    private fun num(text: String, key: String): Float? {
        val re = Regex("(?<![A-Za-z0-9])" + key + "\\s*(?:=\\s*\"?|>)\\s*([+-]?\\d*\\.?\\d+)")
        return re.find(text)?.groupValues?.get(1)?.toFloatOrNull()
    }

    private fun bool(text: String, key: String): Boolean {
        val re = Regex("(?<![A-Za-z0-9])" + key + "\\s*(?:=\\s*\"?|>)\\s*\"?(true|True|TRUE)")
        return re.containsMatchIn(text)
    }

    private fun presetName(text: String): String? {
        Regex("crs:Name>\\s*<rdf:Alt>\\s*<rdf:li[^>]*>([^<]+)<").find(text)?.let { return it.groupValues[1].trim() }
        Regex("crs:Name=\"([^\"]+)\"").find(text)?.let { return it.groupValues[1].trim() }
        Regex("title\\s*=\\s*\"([^\"]+)\"").find(text)?.let { return it.groupValues[1].trim() }
        return null
    }

    fun parse(text: String, fallbackName: String): Preset {
        val exposure = num(text, "Exposure2012") ?: num(text, "Exposure") ?: 0f
        val contrast = num(text, "Contrast2012") ?: num(text, "Contrast") ?: 0f
        val clarity = num(text, "Clarity2012") ?: num(text, "Clarity") ?: 0f
        val dehaze = num(text, "Dehaze") ?: 0f
        val highlights = num(text, "Highlights2012") ?: 0f
        val shadows = num(text, "Shadows2012") ?: 0f
        val blacks = num(text, "Blacks2012") ?: 0f
        val saturation = num(text, "Saturation") ?: 0f
        val vibrance = num(text, "Vibrance") ?: 0f
        val vignette = num(text, "PostCropVignetteAmount") ?: 0f

        // Em JPEG o Lightroom usa temperatura incremental (-100..100).
        // Se só existir a absoluta (Kelvin, de foto RAW), converte em relação a 5500K.
        val temp = num(text, "IncrementalTemperature")
            ?: num(text, "Temperature")?.let { k -> if (k > 1000f) (k - 5500f) / 40f else k }
            ?: 0f
        val tint = num(text, "IncrementalTint") ?: num(text, "Tint") ?: 0f

        return Preset(
            name = presetName(text) ?: fallbackName,
            exposure = exposure.coerceIn(-2f, 2f),
            contrast = (contrast * 0.7f + (clarity + dehaze) * 0.25f).coerceIn(-100f, 100f),
            highlights = highlights.coerceIn(-100f, 100f),
            shadows = shadows.coerceIn(-100f, 100f),
            saturation = (saturation + vibrance * 0.5f).coerceIn(-100f, 100f),
            temperature = temp.coerceIn(-100f, 100f),
            tint = tint.coerceIn(-100f, 100f),
            fade = (if (blacks > 0f) blacks * 0.6f else 0f).coerceIn(0f, 100f),
            vignette = (if (vignette < 0f) -vignette else 0f).coerceIn(0f, 100f),
            bw = bool(text, "ConvertToGrayscale"),
        )
    }
}
