package com.startips.xmusic.playback.lyric

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.roundToInt

/**
 * Floating system overlay lyric pill using [WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY].
 */
class DesktopLyricOverlay(
  context: Context,
) {
  private val appContext = context.applicationContext
  private val mainHandler = Handler(Looper.getMainLooper())
  private val windowManager: WindowManager? =
    appContext.getSystemService(Context.WINDOW_SERVICE) as? WindowManager

  private var rootView: LinearLayout? = null
  private var primaryLineView: TextView? = null
  private var secondaryLineView: TextView? = null
  private var layoutParams: WindowManager.LayoutParams? = null

  private var currentPrimary: String = ""
  private var currentTranslation: String = ""
  private var fontSizeSp: Int = 18
  private var isLocked: Boolean = false
  private var accentColor: Int = Color.parseColor("#4DAF7C")
  @Volatile
  private var isShowing: Boolean = false

  fun hasOverlayPermission(): Boolean {
    return Settings.canDrawOverlays(appContext)
  }

  fun update(
    enabled: Boolean,
    locked: Boolean,
    fontSizeSp: Int,
    primaryLyric: String,
    translation: String,
    accentArgb: Int,
  ) {
    val safeFont = fontSizeSp.coerceIn(12, 32)
    mainHandler.removeCallbacksAndMessages(null)
    if (!enabled && !isShowing) return

    val applyBlock = {
      this.isLocked = locked
      this.fontSizeSp = safeFont
      this.currentPrimary = primaryLyric
      this.currentTranslation = translation
      this.accentColor = accentArgb
      if (!enabled || !hasOverlayPermission()) {
        hideInternal()
      } else {
        showOrUpdateInternal()
      }
    }
    if (Looper.myLooper() == Looper.getMainLooper()) {
      applyBlock()
    } else {
      mainHandler.post(applyBlock)
    }
  }

  fun hide() {
    mainHandler.removeCallbacksAndMessages(null)
    if (Looper.myLooper() == Looper.getMainLooper()) {
      hideInternal()
    } else {
      mainHandler.post { hideInternal() }
    }
  }

  @SuppressLint("ClickableViewAccessibility")
  private fun showOrUpdateInternal() {
    val wm = windowManager ?: return
    if (rootView == null) {
      val density = appContext.resources.displayMetrics.density
      val padH = (16 * density).roundToInt()
      val padV = (10 * density).roundToInt()
      val corner = 24 * density

      val container = LinearLayout(appContext).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        setPadding(padH, padV, padH, padV)
        background = GradientDrawable().apply {
          shape = GradientDrawable.RECTANGLE
          cornerRadius = corner
          setColor(Color.argb(215, 22, 26, 30))
          setStroke((1 * density).roundToInt().coerceAtLeast(1), Color.argb(80, 255, 255, 255))
        }
      }

      val primaryTv = TextView(appContext).apply {
        gravity = Gravity.CENTER
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        setTextColor(Color.WHITE)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, fontSizeSp.toFloat())
      }

      val secondaryTv = TextView(appContext).apply {
        gravity = Gravity.CENTER
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        setTextColor(Color.argb(190, 226, 232, 240))
        setTextSize(TypedValue.COMPLEX_UNIT_SP, (fontSizeSp - 4).coerceAtLeast(11).toFloat())
      }

      container.addView(primaryTv)
      container.addView(secondaryTv)

      val flags = baseFlags(isLocked)
      val lp = WindowManager.LayoutParams(
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        flags,
        PixelFormat.TRANSLUCENT,
      ).apply {
        gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
        y = (120 * density).roundToInt()
      }

      var downRawX = 0f
      var downRawY = 0f
      var startX = 0
      var startY = 0
      container.setOnTouchListener { _, event ->
        if (isLocked) return@setOnTouchListener false
        when (event.action) {
          MotionEvent.ACTION_DOWN -> {
            downRawX = event.rawX
            downRawY = event.rawY
            startX = lp.x
            startY = lp.y
            true
          }
          MotionEvent.ACTION_MOVE -> {
            val dm = appContext.resources.displayMetrics
            val maxX = (dm.widthPixels / 2).coerceAtLeast(0)
            val maxY = (dm.heightPixels - container.height).coerceAtLeast(0)
            lp.x = (startX + (event.rawX - downRawX).roundToInt()).coerceIn(-maxX, maxX)
            lp.y = (startY + (event.rawY - downRawY).roundToInt()).coerceIn(0, maxY)
            runCatching { wm.updateViewLayout(container, lp) }
            true
          }
          else -> false
        }
      }

      val added = runCatching { wm.addView(container, lp) }.isSuccess
      if (!added) return
      rootView = container
      primaryLineView = primaryTv
      secondaryLineView = secondaryTv
      layoutParams = lp
      isShowing = true
    }

    val container = rootView ?: return
    val lp = layoutParams ?: return
    val targetFlags = baseFlags(isLocked)
    if (lp.flags != targetFlags) {
      lp.flags = targetFlags
      runCatching { wm.updateViewLayout(container, lp) }
    }

    primaryLineView?.apply {
      setTextSize(TypedValue.COMPLEX_UNIT_SP, fontSizeSp.toFloat())
      text = currentPrimary.ifBlank { "♪ Xmusic" }
      setTextColor(if (currentPrimary.isNotBlank()) accentColor else Color.WHITE)
    }
    secondaryLineView?.apply {
      setTextSize(TypedValue.COMPLEX_UNIT_SP, (fontSizeSp - 4).coerceAtLeast(11).toFloat())
      if (currentTranslation.isNotBlank()) {
        visibility = TextView.VISIBLE
        text = currentTranslation
      } else {
        visibility = TextView.GONE
      }
    }
  }

  private fun baseFlags(locked: Boolean): Int {
    var flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
      WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
    if (locked) {
      flags = flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
    }
    return flags
  }

  private fun hideInternal() {
    val view = rootView ?: return
    view.setOnTouchListener(null)
    if (isShowing) {
      runCatching { windowManager?.removeViewImmediate(view) }
    }
    rootView = null
    primaryLineView = null
    secondaryLineView = null
    layoutParams = null
    isShowing = false
  }
}
