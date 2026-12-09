package com.startips.xmusic.core.util

import android.app.Activity
import android.content.ClipData
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.media.MediaScannerConnection
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream

class PosterShareHelper(
  context: Context,
) {
  companion object {
    private val UNSAFE_PREFIX_CHARS = Regex("[^a-zA-Z0-9_\\-\\u4e00-\\u9fa5]")

    internal fun sanitizeFilePrefix(displayName: String?, fallback: String = "xmusic_poster"): String {
      if (displayName.isNullOrBlank()) return fallback
      val cleaned = UNSAFE_PREFIX_CHARS.replace(displayName, "_").trim('_')
      return cleaned.ifBlank { fallback }
    }
  }

  private val appContext = context.applicationContext

  suspend fun saveBitmapToCachePng(
    bitmap: Bitmap,
    prefix: String = "xmusic_lyric_poster",
  ): File = withContext(Dispatchers.IO) {
    val dir = File(appContext.cacheDir, "share_posters").apply {
      if (!exists()) mkdirs()
    }
    val existing = dir.listFiles()
    if (existing != null && existing.size > 6) {
      existing.sortBy { it.lastModified() }
      for (i in 0 until existing.size - 4) {
        try { existing[i].delete() } catch (_: Exception) {}
      }
    }
    val safePrefix = sanitizeFilePrefix(prefix, "xmusic_poster")
    val outFile = File(dir, "${safePrefix}_${System.currentTimeMillis()}.png")
    FileOutputStream(outFile).use { fos ->
      bitmap.compress(Bitmap.CompressFormat.PNG, 100, fos)
    }
    outFile
  }

  fun shareImage(filePath: String, shareTitle: String? = null, activity: Activity? = null) {
    val file = File(filePath)
    require(file.exists()) { "Poster image file does not exist" }
    val authority = "${appContext.packageName}.provider"
    val contentUri = FileProvider.getUriForFile(appContext, authority, file)
    val shareIntent = Intent(Intent.ACTION_SEND).apply {
      type = "image/png"
      putExtra(Intent.EXTRA_STREAM, contentUri)
      clipData = ClipData.newRawUri("Xmusic", contentUri)
      addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    val chooser = Intent.createChooser(shareIntent, shareTitle ?: "Xmusic")
    if (activity != null) {
      activity.startActivity(chooser)
    } else {
      chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
      appContext.startActivity(chooser)
    }
  }

  suspend fun saveImageToGallery(filePath: String, displayName: String? = null): String = withContext(Dispatchers.IO) {
    val src = File(filePath)
    require(src.exists()) { "Source file not found" }
    val prefix = sanitizeFilePrefix(displayName, "xmusic_poster")
    val safeName = "${prefix}_${System.currentTimeMillis()}.png"

    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
      val resolver = appContext.contentResolver
      val values = ContentValues().apply {
        put(MediaStore.Images.Media.DISPLAY_NAME, safeName)
        put(MediaStore.Images.Media.MIME_TYPE, "image/png")
        put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/Xmusic")
        put(MediaStore.Images.Media.IS_PENDING, 1)
      }
      val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
        ?: throw IllegalStateException("Failed to create MediaStore entry")
      try {
        FileInputStream(src).use { input ->
          resolver.openOutputStream(uri)?.use { output ->
            input.copyTo(output, bufferSize = 8192)
          } ?: throw IllegalStateException("Null OutputStream")
        }
        values.clear()
        values.put(MediaStore.Images.Media.IS_PENDING, 0)
        resolver.update(uri, values, null, null)
        uri.toString()
      } catch (t: Throwable) {
        runCatching { resolver.delete(uri, null, null) }
        throw t
      }
    } else {
      @Suppress("DEPRECATION")
      val pubDir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), "Xmusic").apply {
        if (!exists()) mkdirs()
      }
      val dest = File(pubDir, safeName)
      FileInputStream(src).use { input ->
        FileOutputStream(dest).use { output ->
          input.copyTo(output, bufferSize = 8192)
        }
      }
      MediaScannerConnection.scanFile(appContext, arrayOf(dest.absolutePath), arrayOf("image/png"), null)
      dest.absolutePath
    }
  }
}
