package app.suprsend.notification

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.RectF
import androidx.annotation.VisibleForTesting
import app.suprsend.base.SSConstants
import app.suprsend.log.Logger
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL

internal object BitmapHelper {

    private const val MAX_IMAGE_BYTES = 5 * 1024 * 1024

    // All pushes render on one thread, so a stalled image host must not block the ones after it.
    @VisibleForTesting
    internal var connectTimeoutMillis = 10_000

    @VisibleForTesting
    internal var readTimeoutMillis = 15_000

    /**
     * Downloads a notification image. Images at least twice [maxDimension] are downsampled, never below it.
     * Returns null (the notification shows without the image) on any failure, including running out of memory.
     */
    fun getBitmapFromUrl(url: String, maxDimension: Int): Bitmap? {
        Logger.i(SSConstants.TAG_SUPRSEND, "Image Url : $url")
        if (!url.startsWith("http://", ignoreCase = true) && !url.startsWith("https://", ignoreCase = true)) {
            Logger.e(SSConstants.TAG_SUPRSEND, "Image Url is not http(s) : $url")
            return null
        }
        var connection: HttpURLConnection? = null
        return try {
            connection = URL(url).openConnection() as HttpURLConnection
            connection.connectTimeout = connectTimeoutMillis
            connection.readTimeout = readTimeoutMillis
            if (connection.responseCode !in 200..299) {
                Logger.e(SSConstants.TAG_SUPRSEND, "Image Url : $url returned ${connection.responseCode}")
                return null
            }
            if (connection.contentLength > MAX_IMAGE_BYTES) {
                Logger.e(SSConstants.TAG_SUPRSEND, "Image Url : $url is larger than $MAX_IMAGE_BYTES bytes")
                return null
            }
            val bytes = connection.inputStream.use { readAtMost(it, MAX_IMAGE_BYTES) }
            if (bytes == null) {
                Logger.e(SSConstants.TAG_SUPRSEND, "Image Url : $url is larger than $MAX_IMAGE_BYTES bytes")
                return null
            }
            decode(bytes, maxDimension)
        } catch (e: Exception) {
            Logger.e(SSConstants.TAG_SUPRSEND, "Image Url : $url", e)
            null
        } catch (e: OutOfMemoryError) {
            Logger.e(SSConstants.TAG_SUPRSEND, "Image Url : $url", e)
            null
        } finally {
            connection?.disconnect()
        }
    }

    /** Reads the whole stream, or returns null once it passes [limit] bytes (the length header can be missing). */
    private fun readAtMost(input: InputStream, limit: Int): ByteArray? {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(8 * 1024)
        var total = 0
        while (true) {
            val read = input.read(buffer)
            if (read < 0) return output.toByteArray()
            total += read
            if (total > limit) return null
            output.write(buffer, 0, read)
        }
    }

    private fun decode(bytes: ByteArray, maxDimension: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        val options = BitmapFactory.Options().apply {
            inSampleSize = calculateInSampleSize(bounds.outWidth, bounds.outHeight, maxDimension)
        }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
    }

    /** The largest power of 2 that keeps the longest side at or above [maxDimension] (1 if sizes are unknown). */
    internal fun calculateInSampleSize(width: Int, height: Int, maxDimension: Int): Int {
        val longest = maxOf(width, height)
        if (longest <= 0 || maxDimension <= 0) return 1
        var sampleSize = 1
        while (longest / (sampleSize * 2) >= maxDimension) {
            sampleSize *= 2
        }
        return sampleSize
    }

    fun getBitmapFromRes(context: Context, res: Int): Bitmap? {
        return try {
            BitmapFactory.decodeResource(context.resources, res)
        } catch (e: Exception) {
            Logger.e("bitmap", "Resource Loading : $res", e)
            null
        }
    }

    fun toCircleBitmap(bitmap: Bitmap): Bitmap? {
        return try {
            val dstBmp: Bitmap = if (bitmap.width > bitmap.height) {
                Bitmap.createBitmap(
                    bitmap,
                    (bitmap.width - bitmap.height) / 2, // bitmap.getWidth()/2 - bitmap.getHeight()/2,
                    0,
                    bitmap.height,
                    bitmap.height
                )
            } else {
                Bitmap.createBitmap(
                    bitmap,
                    0,
                    (bitmap.height - bitmap.width) / 2,
                    bitmap.width,
                    bitmap.width
                )
            }
            val output = Bitmap.createBitmap(
                dstBmp.width,
                dstBmp.height, Bitmap.Config.ARGB_8888
            )
            val canvas = Canvas(output)
            val color = Color.BLACK
            val paint = Paint()
            val rect = Rect(0, 0, dstBmp.width, dstBmp.height)
            val rectF = RectF(rect)
            paint.isAntiAlias = true
            canvas.drawARGB(0, 0, 0, 0)
            paint.color = color
            canvas.drawOval(rectF, paint)
            paint.xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_IN)
            canvas.drawBitmap(dstBmp, rect, rect, paint)
            output
        } catch (e: Exception) {
            Logger.e("bitmap", "Bitmap Failed", e)
            null
        }
    }
}
