package com.startips.xmusic.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.os.Build
import android.os.Looper
import android.widget.RemoteViews
import androidx.media3.common.util.UnstableApi
import com.startips.xmusic.MainActivity
import com.startips.xmusic.R
import com.startips.xmusic.playback.XmusicPlaybackService
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.Executors
import kotlin.math.min
import kotlin.math.roundToInt

object XmusicWidgetUpdater {
  const val PREFS_NAME = "xmusic_widget_state"
  const val ACTION_PLAY_PAUSE = "com.startips.xmusic.WIDGET_ACTION_PLAY_PAUSE"
  const val ACTION_PREV = "com.startips.xmusic.WIDGET_ACTION_PREV"
  const val ACTION_NEXT = "com.startips.xmusic.WIDGET_ACTION_NEXT"
  const val ACTION_FAVORITE = "com.startips.xmusic.WIDGET_ACTION_FAVORITE"

  private const val DEFAULT_ACCENT = 0xFF4DAF7C.toInt()
  private val widgetIoExecutor = Executors.newSingleThreadExecutor { r ->
    Thread(r, "xmusic-widget-io").apply { isDaemon = true }
  }
  private val coverLock = Any()
  private var cachedCoverMtime: Long = -1L
  private var cachedCoverSize: Long = -1L
  private var cachedVinylAccent: Int = 0
  private var cachedRoundedCover: Bitmap? = null
  private var cachedVinylCover: Bitmap? = null

  fun hasActiveWidgets(context: Context): Boolean {
    return try {
      val appCtx = context.applicationContext
      val mgr = AppWidgetManager.getInstance(appCtx) ?: return false
      val capsuleIds = mgr.getAppWidgetIds(ComponentName(appCtx, XmusicCapsuleWidgetProvider::class.java))
      if (capsuleIds != null && capsuleIds.isNotEmpty()) return true
      val cardIds = mgr.getAppWidgetIds(ComponentName(appCtx, XmusicCardWidgetProvider::class.java))
      cardIds != null && cardIds.isNotEmpty()
    } catch (_: Exception) {
      false
    }
  }

  /**
   * Single atomic writer for cacheDir/widget_cover.png, synchronized with widget readers.
   */
  fun persistCoverBitmap(context: Context, bitmap: Bitmap): Boolean {
    if (bitmap.isRecycled || bitmap.width <= 0 || bitmap.height <= 0) return false
    val cacheDir = context.applicationContext.cacheDir
    return synchronized(coverLock) {
      val tmp = File(cacheDir, "widget_cover.tmp")
      val out = File(cacheDir, "widget_cover.png")
      try {
        FileOutputStream(tmp).use { fos ->
          bitmap.compress(Bitmap.CompressFormat.PNG, 92, fos)
          fos.flush()
        }
        if (out.exists()) out.delete()
        if (tmp.renameTo(out)) {
          cachedCoverMtime = -1L
          cachedCoverSize = -1L
          cachedVinylAccent = 0
          cachedRoundedCover = null
          cachedVinylCover = null
          true
        } else {
          tmp.delete()
          false
        }
      } catch (_: Exception) {
        try { tmp.delete() } catch (_: Exception) {}
        false
      }
    }
  }

  fun clearCoverBitmap(context: Context) {
    val cacheDir = context.applicationContext.cacheDir
    synchronized(coverLock) {
      try {
        val out = File(cacheDir, "widget_cover.png")
        if (out.exists()) out.delete()
      } catch (_: Exception) {}
      cachedCoverMtime = -1L
      cachedCoverSize = -1L
      cachedVinylAccent = 0
      cachedRoundedCover = null
      cachedVinylCover = null
    }
  }

  fun savePartialState(
    context: Context,
    title: String?,
    artist: String?,
    lyric: String?,
    isPlaying: Boolean?,
    isFavorite: Boolean?,
    accentColor: Int?,
  ) {
    saveStateAndRefresh(context, title, artist, lyric, isPlaying, isFavorite, accentColor, false)
  }

  fun saveStateAndRefresh(
    context: Context,
    title: String?,
    artist: String?,
    lyric: String?,
    isPlaying: Boolean?,
    isFavorite: Boolean?,
    accentColor: Int?,
    partialOnly: Boolean,
  ) {
    val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    prefs.edit().apply {
      if (title != null) putString("title", title)
      if (artist != null) putString("artist", artist)
      if (lyric != null) putString("lyric", lyric)
      if (isPlaying != null) putBoolean("isPlaying", isPlaying)
      if (isFavorite != null) putBoolean("isFavorite", isFavorite)
      if (accentColor != null && accentColor != 0) putInt("accentColor", accentColor)
      apply()
    }
    val appCtx = context.applicationContext
    if (partialOnly) {
      widgetIoExecutor.execute { updateWidgetsLight(appCtx) }
    } else {
      widgetIoExecutor.execute { updateAllWidgets(appCtx) }
    }
  }

  fun updateWidgetsLight(context: Context) {
    val appCtx = context.applicationContext
    if (Looper.myLooper() == Looper.getMainLooper()) {
      widgetIoExecutor.execute { updateWidgetsLight(appCtx) }
      return
    }
    val mgr = AppWidgetManager.getInstance(appCtx) ?: return

    val capsuleIds = mgr.getAppWidgetIds(ComponentName(appCtx, XmusicCapsuleWidgetProvider::class.java))
    val cardIds = mgr.getAppWidgetIds(ComponentName(appCtx, XmusicCardWidgetProvider::class.java))
    val hasCapsule = capsuleIds != null && capsuleIds.isNotEmpty()
    val hasCard = cardIds != null && cardIds.isNotEmpty()
    if (!hasCapsule && !hasCard) return

    val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    val title = prefs.getString("title", "").orEmpty()
    val artist = prefs.getString("artist", "").orEmpty()
    val lyric = prefs.getString("lyric", "").orEmpty()
    val isPlaying = prefs.getBoolean("isPlaying", false)
    val isFavorite = prefs.getBoolean("isFavorite", false)
    val accent = prefs.getInt("accentColor", DEFAULT_ACCENT)

    val displayTitle = title.ifBlank { "Xmusic" }
    val night = isNightMode(appCtx)
    val lyricColor = resolveWidgetLyricColor(accent, night)
    val playIconTint = resolveWidgetPrimaryIconTint(accent)

    if (hasCapsule) {
      val displaySubtitle = when {
        isPlaying && lyric.isNotBlank() -> "♪ ${lyric.trim()}"
        artist.isNotBlank() -> artist
        else -> appCtx.getString(R.string.widget_capsule_idle_subtitle)
      }
      val rv = RemoteViews(appCtx.packageName, R.layout.widget_xmusic_capsule).apply {
        setTextViewText(R.id.widget_title, displayTitle)
        setTextViewText(R.id.widget_subtitle, displaySubtitle)
        setInt(R.id.widget_btn_play_icon, "setColorFilter", playIconTint)
        setImageViewResource(
          R.id.widget_btn_play_icon,
          if (isPlaying) R.drawable.ic_widget_pause else R.drawable.ic_widget_play,
        )
      }
      mgr.partiallyUpdateAppWidget(capsuleIds, rv)
    }

    if (hasCard) {
      val displayArtist = artist.ifBlank { appCtx.getString(R.string.widget_card_idle_artist) }
      val displayLyric = if (lyric.isBlank()) {
        appCtx.getString(R.string.widget_card_idle_lyric)
      } else {
        "♪ ${lyric.trim()}"
      }
      val rv = RemoteViews(appCtx.packageName, R.layout.widget_xmusic_card).apply {
        setTextViewText(R.id.widget_title, displayTitle)
        setTextViewText(R.id.widget_artist, displayArtist)
        setTextViewText(R.id.widget_lyric, displayLyric)
        setTextColor(R.id.widget_lyric, lyricColor)
        setInt(R.id.widget_btn_play_icon, "setColorFilter", playIconTint)
        setImageViewResource(
          R.id.widget_btn_play_icon,
          if (isPlaying) R.drawable.ic_widget_pause else R.drawable.ic_widget_play,
        )
        setImageViewResource(
          R.id.widget_btn_fav,
          if (isFavorite) R.drawable.ic_media_favorite_on else R.drawable.ic_widget_favorite_off,
        )
      }
      mgr.partiallyUpdateAppWidget(cardIds, rv)
    }
  }

  fun updateAllWidgets(context: Context) {
    val appCtx = context.applicationContext
    if (Looper.myLooper() == Looper.getMainLooper()) {
      widgetIoExecutor.execute { updateAllWidgets(appCtx) }
      return
    }
    val mgr = AppWidgetManager.getInstance(appCtx) ?: return

    val capsuleIds = mgr.getAppWidgetIds(ComponentName(appCtx, XmusicCapsuleWidgetProvider::class.java))
    if (capsuleIds != null && capsuleIds.isNotEmpty()) {
      updateCapsuleWidgets(appCtx, mgr, capsuleIds)
    }

    val cardIds = mgr.getAppWidgetIds(ComponentName(appCtx, XmusicCardWidgetProvider::class.java))
    if (cardIds != null && cardIds.isNotEmpty()) {
      updateCardWidgets(appCtx, mgr, cardIds)
    }
  }

  fun updateCapsuleWidgets(context: Context, mgr: AppWidgetManager, appWidgetIds: IntArray) {
    val appCtx = context.applicationContext
    val idsCopy = appWidgetIds.copyOf()
    if (Looper.myLooper() == Looper.getMainLooper()) {
      widgetIoExecutor.execute { updateCapsuleWidgets(appCtx, mgr, idsCopy) }
      return
    }
    val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    val title = prefs.getString("title", "").orEmpty()
    val artist = prefs.getString("artist", "").orEmpty()
    val lyric = prefs.getString("lyric", "").orEmpty()
    val isPlaying = prefs.getBoolean("isPlaying", false)
    val accent = prefs.getInt("accentColor", DEFAULT_ACCENT)

    val displayTitle = title.ifBlank { "Xmusic" }
    val displaySubtitle = when {
      isPlaying && lyric.isNotBlank() -> "♪ ${lyric.trim()}"
      artist.isNotBlank() -> artist
      else -> context.getString(R.string.widget_capsule_idle_subtitle)
    }

    val roundedCover = getCachedRoundedCover(context)
    val playIconTint = resolveWidgetPrimaryIconTint(accent)

    for (id in appWidgetIds) {
      val rv = RemoteViews(context.packageName, R.layout.widget_xmusic_capsule).apply {
        setTextViewText(R.id.widget_title, displayTitle)
        setTextViewText(R.id.widget_subtitle, displaySubtitle)
        setInt(R.id.widget_btn_play_bg, "setColorFilter", accent)
        setInt(R.id.widget_btn_play_icon, "setColorFilter", playIconTint)
        setImageViewResource(
          R.id.widget_btn_play_icon,
          if (isPlaying) R.drawable.ic_widget_pause else R.drawable.ic_widget_play,
        )
        if (roundedCover != null && !roundedCover.isRecycled) {
          setImageViewBitmap(R.id.widget_cover, roundedCover)
        } else {
          setImageViewResource(R.id.widget_cover, R.drawable.ic_widget_disc)
        }

        setOnClickPendingIntent(R.id.widget_root, createOpenAppIntent(context))
        setOnClickPendingIntent(R.id.widget_btn_prev, createActionIntent(context, ACTION_PREV, 2101))
        setOnClickPendingIntent(R.id.widget_btn_play_wrap, createActionIntent(context, ACTION_PLAY_PAUSE, 2102))
        setOnClickPendingIntent(R.id.widget_btn_next, createActionIntent(context, ACTION_NEXT, 2103))
      }
      mgr.updateAppWidget(id, rv)
    }
  }

  fun updateCardWidgets(context: Context, mgr: AppWidgetManager, appWidgetIds: IntArray) {
    val appCtx = context.applicationContext
    val idsCopy = appWidgetIds.copyOf()
    if (Looper.myLooper() == Looper.getMainLooper()) {
      widgetIoExecutor.execute { updateCardWidgets(appCtx, mgr, idsCopy) }
      return
    }
    val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    val title = prefs.getString("title", "").orEmpty()
    val artist = prefs.getString("artist", "").orEmpty()
    val lyric = prefs.getString("lyric", "").orEmpty()
    val isPlaying = prefs.getBoolean("isPlaying", false)
    val isFavorite = prefs.getBoolean("isFavorite", false)
    val accent = prefs.getInt("accentColor", DEFAULT_ACCENT)

    val displayTitle = title.ifBlank { "Xmusic" }
    val displayArtist = artist.ifBlank { context.getString(R.string.widget_card_idle_artist) }
    val displayLyric = if (lyric.isBlank()) {
      context.getString(R.string.widget_card_idle_lyric)
    } else {
      "♪ ${lyric.trim()}"
    }

    val vinylCover = getCachedVinylCover(context, accent)
    val lyricColor = resolveWidgetLyricColor(accent, isNightMode(context))
    val playIconTint = resolveWidgetPrimaryIconTint(accent)

    for (id in appWidgetIds) {
      val rv = RemoteViews(context.packageName, R.layout.widget_xmusic_card).apply {
        setTextViewText(R.id.widget_title, displayTitle)
        setTextViewText(R.id.widget_artist, displayArtist)
        setTextViewText(R.id.widget_lyric, displayLyric)
        setTextColor(R.id.widget_lyric, lyricColor)
        setInt(R.id.widget_btn_play_bg, "setColorFilter", accent)
        setInt(R.id.widget_btn_play_icon, "setColorFilter", playIconTint)
        setImageViewResource(
          R.id.widget_btn_play_icon,
          if (isPlaying) R.drawable.ic_widget_pause else R.drawable.ic_widget_play,
        )
        setImageViewResource(
          R.id.widget_btn_fav,
          if (isFavorite) R.drawable.ic_media_favorite_on else R.drawable.ic_widget_favorite_off,
        )
        if (vinylCover != null && !vinylCover.isRecycled) {
          setImageViewBitmap(R.id.widget_cover, vinylCover)
        } else {
          setImageViewResource(R.id.widget_cover, R.drawable.ic_widget_disc)
        }

        setOnClickPendingIntent(R.id.widget_root, createOpenAppIntent(context))
        setOnClickPendingIntent(R.id.widget_btn_prev, createActionIntent(context, ACTION_PREV, 2201))
        setOnClickPendingIntent(R.id.widget_btn_play_wrap, createActionIntent(context, ACTION_PLAY_PAUSE, 2202))
        setOnClickPendingIntent(R.id.widget_btn_next, createActionIntent(context, ACTION_NEXT, 2203))
        setOnClickPendingIntent(R.id.widget_btn_fav, createActionIntent(context, ACTION_FAVORITE, 2204))
      }
      mgr.updateAppWidget(id, rv)
    }
  }

  private fun isNightMode(context: Context): Boolean =
    (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES

  internal fun resolveWidgetLyricColor(accent: Int, isNight: Boolean): Int {
    val red = (accent ushr 16) and 0xFF
    val green = (accent ushr 8) and 0xFF
    val blue = accent and 0xFF
    val (r, g, b) = if (isNight) {
      Triple(
        min(255, (red * 0.72f + 255 * 0.28f).toInt()),
        min(255, (green * 0.72f + 255 * 0.28f).toInt()),
        min(255, (blue * 0.72f + 255 * 0.28f).toInt()),
      )
    } else {
      Triple(
        (red * 0.72f).toInt().coerceIn(0, 255),
        (green * 0.72f).toInt().coerceIn(0, 255),
        (blue * 0.72f).toInt().coerceIn(0, 255),
      )
    }
    return (242 shl 24) or (r shl 16) or (g shl 8) or b
  }

  internal fun resolveWidgetPrimaryIconTint(bgColor: Int): Int {
    val red = (bgColor ushr 16) and 0xFF
    val green = (bgColor ushr 8) and 0xFF
    val blue = bgColor and 0xFF
    val luma = 0.299 * red + 0.587 * green + 0.114 * blue
    return if (luma > 168.0) 0xFF1A191E.toInt() else 0xFFFFFFFF.toInt()
  }

  private fun getCachedRoundedCover(context: Context): Bitmap? {
    synchronized(coverLock) {
      val f = File(context.cacheDir, "widget_cover.png")
      if (!f.exists() || f.length() == 0L) {
        cachedCoverMtime = -1L
        cachedCoverSize = -1L
        cachedRoundedCover = null
        cachedVinylCover = null
        return null
      }
      val mtime = f.lastModified()
      val len = f.length()
      val existing = cachedRoundedCover
      if (mtime == cachedCoverMtime && len == cachedCoverSize && existing != null && !existing.isRecycled) {
        return existing
      }
      val raw = loadCachedCover(f) ?: return null
      if (mtime != cachedCoverMtime || len != cachedCoverSize) {
        cachedVinylCover = null
      }
      cachedCoverMtime = mtime
      cachedCoverSize = len
      cachedRoundedCover = buildRoundedSquareCover(raw, 128, 34f)
      if (!raw.isRecycled) raw.recycle()
      return cachedRoundedCover
    }
  }

  private fun getCachedVinylCover(context: Context, accent: Int): Bitmap? {
    synchronized(coverLock) {
      val f = File(context.cacheDir, "widget_cover.png")
      if (!f.exists() || f.length() == 0L) {
        cachedCoverMtime = -1L
        cachedCoverSize = -1L
        cachedRoundedCover = null
        cachedVinylCover = null
        return null
      }
      val mtime = f.lastModified()
      val len = f.length()
      val existing = cachedVinylCover
      if (
        mtime == cachedCoverMtime &&
        len == cachedCoverSize &&
        cachedVinylAccent == accent &&
        existing != null &&
        !existing.isRecycled
      ) {
        return existing
      }
      val raw = loadCachedCover(f) ?: return null
      if (mtime != cachedCoverMtime || len != cachedCoverSize) {
        cachedRoundedCover = null
      }
      cachedCoverMtime = mtime
      cachedCoverSize = len
      cachedVinylAccent = accent
      cachedVinylCover = buildVinylCover(raw, 156, accent)
      if (!raw.isRecycled) raw.recycle()
      return cachedVinylCover
    }
  }

  private fun loadCachedCover(f: File): Bitmap? = try {
    if (!f.exists() || f.length() == 0L) null else BitmapFactory.decodeFile(f.absolutePath)
  } catch (_: Exception) {
    null
  }

  private fun buildRoundedSquareCover(src: Bitmap, sizePx: Int, radiusPx: Float): Bitmap {
    val scaled = Bitmap.createScaledBitmap(src, sizePx, sizePx, true)
    val out = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(out)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG).apply {
      shader = BitmapShader(scaled, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
    }
    canvas.drawRoundRect(RectF(0f, 0f, sizePx.toFloat(), sizePx.toFloat()), radiusPx, radiusPx, paint)
    if (scaled != src && !scaled.isRecycled) scaled.recycle()
    return out
  }

  private fun buildVinylCover(src: Bitmap, sizePx: Int, accentColor: Int): Bitmap {
    val out = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(out)
    val center = sizePx * 0.5f

    val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF101014.toInt() }
    canvas.drawCircle(center, center, center, rimPaint)

    val groovePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
      style = Paint.Style.STROKE
      strokeWidth = 1.5f
      color = 0x28FFFFFF
    }
    canvas.drawCircle(center, center, center * 0.91f, groovePaint)

    val artSize = (sizePx * 0.78f).roundToInt()
    val artOffset = (sizePx - artSize) * 0.5f
    val scaled = Bitmap.createScaledBitmap(src, artSize, artSize, true)
    val artCircle = Bitmap.createBitmap(artSize, artSize, Bitmap.Config.ARGB_8888)
    val artCanvas = Canvas(artCircle)
    val artPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG).apply {
      shader = BitmapShader(scaled, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
    }
    artCanvas.drawCircle(artSize * 0.5f, artSize * 0.5f, artSize * 0.5f, artPaint)
    canvas.drawBitmap(artCircle, artOffset, artOffset, null)

    val spindleRing = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = accentColor }
    canvas.drawCircle(center, center, sizePx * 0.085f, spindleRing)
    val spindleHole = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF18171C.toInt() }
    canvas.drawCircle(center, center, sizePx * 0.042f, spindleHole)

    if (scaled != src && !scaled.isRecycled) scaled.recycle()
    artCircle.recycle()
    return out
  }

  private fun createOpenAppIntent(context: Context): PendingIntent {
    val intent = Intent(context, MainActivity::class.java).apply {
      addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
    }
    val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
      PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    } else {
      PendingIntent.FLAG_UPDATE_CURRENT
    }
    return PendingIntent.getActivity(context, 2000, intent, flags)
  }

  @androidx.annotation.OptIn(UnstableApi::class)
  private fun createActionIntent(context: Context, action: String, reqCode: Int): PendingIntent {
    val serviceAction = when (action) {
      ACTION_PLAY_PAUSE -> "xmusic_widget_play_pause"
      ACTION_PREV -> "xmusic_widget_prev"
      ACTION_NEXT -> "xmusic_widget_next"
      ACTION_FAVORITE -> "xmusic_toggle_favorite"
      else -> action
    }
    val intent = Intent(context, XmusicPlaybackService::class.java).apply {
      this.action = serviceAction
      putExtra("started_as_fgs", true)
    }
    val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
      PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    } else {
      PendingIntent.FLAG_UPDATE_CURRENT
    }
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
      PendingIntent.getForegroundService(context, reqCode, intent, flags)
    } else {
      PendingIntent.getService(context, reqCode, intent, flags)
    }
  }
}
