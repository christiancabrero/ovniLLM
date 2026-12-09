package com.fold4llm.app.tools

import android.content.ContentUris
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import android.provider.MediaStore
import android.provider.OpenableColumns
import java.util.Locale

data class InspectedImage(
    val uri: Uri,
    val displayName: String,
    val width: Int,
    val height: Int,
    val sizeKb: Long,
    val aspectLabel: String,
    val dominantColors: String,
    val promptContext: String
)

/**
 * Lightweight on-device image / gallery / infographic inspector for ovniLLM.
 * Reads the latest photo from Android MediaStore or any user-selected image URI,
 * extracts visual metadata (dimensions, layout, palette, brightness) and builds
 * a compact prompt block for local vision/multimodal or lightweight LLM workflows.
 */
object ImageInspectorHelper {
    fun loadLatestGalleryPhoto(ctx: Context): InspectedImage? {
        return runCatching {
            val projection = arrayOf(
                MediaStore.Images.Media._ID,
                MediaStore.Images.Media.DISPLAY_NAME
            )
            ctx.contentResolver.query(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                projection,
                null,
                null,
                "${MediaStore.Images.Media.DATE_ADDED} DESC"
            )?.use { cursor ->
                if (!cursor.moveToFirst()) return null
                val id = cursor.getLong(0)
                val uri = ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id)
                inspectUri(ctx, uri)
            }
        }.getOrNull()
    }

    fun inspectUri(ctx: Context, uri: Uri): InspectedImage? {
        return runCatching {
            var name = "imagen.jpg"
            var sizeBytes = 0L
            ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val ni = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val si = c.getColumnIndex(OpenableColumns.SIZE)
                    if (ni >= 0) name = c.getString(ni) ?: name
                    if (si >= 0) sizeBytes = c.getLong(si)
                }
            }
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            val w = bounds.outWidth.coerceAtLeast(1)
            val h = bounds.outHeight.coerceAtLeast(1)

            // Decode small 64px thumbnail for fast dominant color / brightness inspection
            val sample = (maxOf(w, h) / 64).coerceAtLeast(1)
            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            val bmp = ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
            val palette = if (bmp != null) analyzePalette(bmp).also { bmp.recycle() } else "N/A"
            val aspect = when {
                w > h * 1.35 -> "Panorámica / horizontal"
                h > w * 1.45 -> "Vertical / infografía o captura móvil"
                else -> "Cuadrada / estándar"
            }
            val kb = (sizeBytes / 1024L).coerceAtLeast(1L)
            val ctxBlock = "[Imagen adjunta: $name | ${w}x${h} px | ${kb} KB | $aspect | Paleta: $palette]"
            InspectedImage(
                uri = uri,
                displayName = name,
                width = w,
                height = h,
                sizeKb = kb,
                aspectLabel = aspect,
                dominantColors = palette,
                promptContext = ctxBlock
            )
        }.getOrNull()
    }

    private fun analyzePalette(bmp: Bitmap): String {
        var rSum = 0L
        var gSum = 0L
        var bSum = 0L
        var count = 0L
        for (y in 0 until bmp.height step 2) {
            for (x in 0 until bmp.width step 2) {
                val px = bmp.getPixel(x, y)
                rSum += Color.red(px)
                gSum += Color.green(px)
                bSum += Color.blue(px)
                count++
            }
        }
        if (count == 0L) return "Neutra"
        val r = (rSum / count).toInt()
        val g = (gSum / count).toInt()
        val b = (bSum / count).toInt()
        val luma = (0.299 * r + 0.587 * g + 0.114 * b).toInt()
        val tone = when {
            luma < 65 -> "Oscura"
            luma > 190 -> "Muy clara / fondo blanco"
            else -> "Luminosidad media"
        }
        return String.format(Locale.US, "%s (#%02X%02X%02X)", tone, r, g, b)
    }
}
