package com.clickenvio.app

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.mtp.MtpConstants
import android.mtp.MtpDevice
import android.os.Build

/**
 * Lê fotos JPEG direto da câmera ligada no cabo USB-OTG, usando o protocolo PTP/MTP
 * que Canon, Nikon, Sony, Fujifilm etc. falam pela porta USB.
 */
class CameraImporter(private val context: Context) {

    val usb: UsbManager = context.getSystemService(Context.USB_SERVICE) as UsbManager

    data class Result(val imported: Int, val alreadyHad: Int, val failed: Int, val error: String? = null)

    private data class CamPhoto(val handle: Int, val name: String, val dateCreated: Long, val key: String)

    fun findCamera(): UsbDevice? = usb.deviceList.values.firstOrNull(::isCamera)

    private fun isCamera(d: UsbDevice): Boolean {
        if (d.deviceClass == UsbConstants.USB_CLASS_STILL_IMAGE) return true
        for (i in 0 until d.interfaceCount) {
            if (d.getInterface(i).interfaceClass == UsbConstants.USB_CLASS_STILL_IMAGE) return true
        }
        return false
    }

    fun describe(d: UsbDevice): String = try {
        listOfNotNull(d.manufacturerName, d.productName).joinToString(" ").ifBlank { "Câmera USB" }
    } catch (e: Exception) {
        "Câmera USB"
    }

    fun requestPermission(d: UsbDevice, action: String) {
        val intent = Intent(action).setPackage(context.packageName)
        val flags = if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
        usb.requestPermission(d, PendingIntent.getBroadcast(context, 0, intent, flags))
    }

    /**
     * Copia para o celular todas as fotos JPEG que ainda não foram importadas.
     * Roda em thread de fundo. [onProgress] recebe (feitas, total, texto).
     */
    fun importNew(d: UsbDevice, store: PhotoStore, onProgress: (Int, Int, String) -> Unit): Result {
        val conn = usb.openDevice(d)
            ?: return Result(0, 0, 0, "Não consegui abrir a câmera. Desconecte e conecte o cabo e aceite a permissão.")
        val mtp = MtpDevice(d)
        if (!mtp.open(conn)) {
            conn.close()
            return Result(
                0, 0, 0,
                "A câmera não respondeu em modo PTP/MTP. Confira no menu da câmera se a conexão USB está em PTP/MTP " +
                        "e feche outros apps que possam estar usando a câmera (ex.: app Arquivos)."
            )
        }
        try {
            onProgress(0, 0, "Lendo lista de fotos da câmera…")
            val photos = listJpegs(mtp)
            val pending = photos.filter { !store.isImported(it.key) }
            var ok = 0
            var fail = 0
            pending.forEachIndexed { i, p ->
                onProgress(i, pending.size, "Importando ${p.name} (${i + 1}/${pending.size})")
                val dest = store.newOriginalFile(p.name)
                if (mtp.importFile(p.handle, dest.absolutePath) && dest.length() > 0) {
                    if (p.dateCreated > 0) dest.setLastModified(p.dateCreated)
                    store.markImported(p.key)
                    ok++
                } else {
                    dest.delete()
                    fail++
                }
            }
            return Result(ok, photos.size - pending.size, fail)
        } catch (e: Exception) {
            return Result(0, 0, 0, "Erro durante a importação: ${e.message}")
        } finally {
            mtp.close()
            try { conn.close() } catch (_: Exception) {}
        }
    }

    private fun listJpegs(mtp: MtpDevice): List<CamPhoto> {
        val out = ArrayList<CamPhoto>()
        val storages = mtp.storageIds ?: return out
        for (sid in storages) {
            // Pede só JPEG; algumas câmeras não filtram por formato, então caímos para "todos".
            var handles = mtp.getObjectHandles(sid, MtpConstants.FORMAT_EXIF_JPEG, 0)
            if (handles == null || handles.isEmpty()) handles = mtp.getObjectHandles(sid, 0, 0)
            if (handles == null) continue
            for (h in handles) {
                val info = mtp.getObjectInfo(h) ?: continue
                if (info.format == MtpConstants.FORMAT_ASSOCIATION) continue // pasta
                val name = info.name ?: continue
                val lower = name.lowercase()
                val jpeg = info.format == MtpConstants.FORMAT_EXIF_JPEG || lower.endsWith(".jpg") || lower.endsWith(".jpeg")
                if (!jpeg) continue
                val key = "$name|${info.dateCreated}|${info.compressedSizeLong}"
                out += CamPhoto(h, name, info.dateCreated, key)
            }
        }
        out.sortWith(compareBy<CamPhoto> { it.dateCreated }.thenBy { it.name })
        return out
    }
}
