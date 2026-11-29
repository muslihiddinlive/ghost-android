package uz.ghost.app

import android.accessibilityservice.AccessibilityService
import android.graphics.Bitmap
import android.os.Build
import android.util.Base64
import android.view.Display
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.ByteArrayOutputStream
import kotlin.coroutines.resume
import kotlin.math.max
import kotlin.math.min

/** Skrinshot natijasi: rasm (AI ga yuborish uchun) va/yoki telefonda o'qilgan OCR matni. */
data class ShotResult(val b64: String?, val ocr: String?)

object Shots {
    fun scaled(bmp: Bitmap, maxSide: Int): Bitmap {
        val sc = min(1f, maxSide.toFloat() / max(bmp.width, bmp.height).toFloat())
        if (sc >= 1f) return bmp
        return Bitmap.createScaledBitmap(bmp, (bmp.width * sc).toInt(), (bmp.height * sc).toInt(), true)
    }

    fun toB64(bmp: Bitmap): String {
        val out = ByteArrayOutputStream()
        scaled(bmp, 1024).compress(Bitmap.CompressFormat.JPEG, 70, out)
        return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
    }
}

/** Telefonning o'zida matn o'qish (ML Kit, lotin yozuvi). Rasm internetga chiqmaydi. */
object Ocr {
    suspend fun read(bmp: Bitmap): String = suspendCancellableCoroutine { cont ->
        try {
            val rec = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
            rec.process(InputImage.fromBitmap(Shots.scaled(bmp, 1600), 0))
                .addOnSuccessListener { r -> if (cont.isActive) cont.resume(r.text.take(3000)) }
                .addOnFailureListener { if (cont.isActive) cont.resume("") }
        } catch (e: Exception) {
            if (cont.isActive) cont.resume("")
        }
    }
}

/** Android 11+: ko'rinib turgan ekranning bitmapi. */
suspend fun AccessibilityService.screenshotBitmap(): Bitmap? = suspendCancellableCoroutine { cont ->
    if (Build.VERSION.SDK_INT < 30) {
        cont.resume(null)
    } else {
        takeScreenshot(Display.DEFAULT_DISPLAY, mainExecutor, object : AccessibilityService.TakeScreenshotCallback {
            override fun onSuccess(result: AccessibilityService.ScreenshotResult) {
                try {
                    val hw = Bitmap.wrapHardwareBuffer(result.hardwareBuffer, result.colorSpace)
                    val bmp = hw?.copy(Bitmap.Config.ARGB_8888, false)
                    result.hardwareBuffer.close()
                    cont.resume(bmp)
                } catch (e: Exception) {
                    cont.resume(null)
                }
            }

            override fun onFailure(errorCode: Int) {
                cont.resume(null)
            }
        })
    }
}
