package com.remoteby.app.util

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.media.MediaScannerConnection
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.view.PixelCopy
import android.view.SurfaceView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 画面截图工具：保存远端画面到相册（MediaStore）。
 * - RDP：直接读帧像素数组合成 Bitmap；
 * - VNC：用 PixelCopy 截取 SurfaceView 当前画面（不触碰渲染内核，Android 8+）。
 */
object FrameCapture {

    private fun fileName(): String =
        "RemoteBy-${SimpleDateFormat("yyyyMMdd-HHmmss", Locale.getDefault()).format(Date())}.png"

    /** RDP：把帧 ARGB 像素保存为 PNG，成功返回显示名。 */
    fun savePixels(context: Context, pixels: IntArray?, width: Int, height: Int): String? {
        if (pixels == null || width <= 0 || height <= 0) return null
        val bitmap = try {
            Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also {
                it.setPixels(pixels, 0, width, 0, 0, width, height)
            }
        } catch (e: Exception) { return null }
        return saveBitmap(context, bitmap)
    }

    /** VNC：从 GLSurfaceView 截取当前画面并保存，回调显示名（失败为 null）。 */
    fun captureSurface(context: Context, view: SurfaceView, onResult: (String?) -> Unit) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            onResult(null)   // PixelCopy 需 Android 8+
            return
        }
        if (view.width <= 0 || view.height <= 0) { onResult(null); return }
        val bitmap = try {
            Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        } catch (e: Exception) { onResult(null); return }
        try {
            PixelCopy.request(
                view, bitmap,
                { status ->
                    if (status == PixelCopy.SUCCESS) onResult(saveBitmap(context, bitmap))
                    else { bitmap.recycle(); onResult(null) }
                },
                Handler(Looper.getMainLooper())
            )
        } catch (e: Exception) {
            bitmap.recycle()
            onResult(null)
        }
    }

    private fun saveBitmap(context: Context, bitmap: Bitmap): String? = try {
        val name = fileName()
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, name)
            put(MediaStore.Images.Media.MIME_TYPE, "image/png")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/RemoteBy")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
        }
        val collection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
            MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        val uri = resolver.insert(collection, values) ?: run { bitmap.recycle(); return null }
        resolver.openOutputStream(uri)?.use { out ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
        }
        values.clear()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            values.put(MediaStore.Images.Media.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
        } else {
            MediaScannerConnection.scanFile(context, arrayOf(uri.toString()), arrayOf("image/png"), null)
        }
        bitmap.recycle()
        name
    } catch (e: Exception) {
        null
    }
}
