package com.startips.xmusic.playback.lyric

import android.os.Handler
import android.os.Looper
import java.util.regex.Pattern

data class LyricLine(
  val time: Int,
  val text: String,
  val extendedLyrics: MutableList<String>,
)

open class LyricPlayer {
  private val timeFieldExp = "^(?:\\[[\\d:.]+])+"
  private val timeExp = "\\d{1,3}(:\\d{1,3}){0,2}(?:\\.\\d{1,3})?"
  private val tagPattern = Pattern.compile("\\[(ti|ar|al|offset|by):([^\\]]*)]")

  private val timeoutHandler: Handler by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
    Handler(Looper.getMainLooper())
  }
  private var pendingTimeoutTask: Runnable? = null

  private var lyric: String = ""
  private var extendedLyrics: List<String> = emptyList()
  protected var lines: List<LyricLine> = emptyList()
  private val tags: MutableMap<String, Any> = HashMap()

  val tagOffsetMs: Int
    get() = (tags["offset"] as? Int) ?: 0

  private var isPlay: Boolean = false
  @JvmField
  protected var playbackRate: Float = 1f
  private var curLineNum: Int = 0
  private var maxLine: Int = 0
  private val offset: Int = 150
  private var performanceTime: Long = 0L
  private var startPlayTime: Int = 0

  private fun startTimeout(delayMs: Long, action: () -> Unit) {
    stopTimeout()
    val task = Runnable { action() }
    pendingTimeoutTask = task
    timeoutHandler.postDelayed(task, delayMs.coerceAtLeast(0L))
  }

  private fun stopTimeout() {
    pendingTimeoutTask?.let { timeoutHandler.removeCallbacks(it) }
    pendingTimeoutTask = null
  }

  private val timeFieldPattern = Pattern.compile(timeFieldExp)
  private val timePattern = Pattern.compile(timeExp)

  private fun getNow(): Long = System.nanoTime() / 1_000_000L

  private fun getCurrentTime(): Int =
    ((getNow() - performanceTime) * playbackRate).toInt() + startPlayTime

  private fun initTag() {
    tags.clear()
    val matcher = tagPattern.matcher(lyric)
    while (matcher.find()) {
      val key = matcher.group(1) ?: continue
      val value = matcher.group(2)?.trim().orEmpty()
      tags[key] = value
    }
    val offsetStr = tags["offset"] as? String
    tags["offset"] = if (offsetStr.isNullOrEmpty()) {
      0
    } else {
      offsetStr.toIntOrNull() ?: 0
    }
  }

  private fun parseTimeLabelMs(rawLabel: String): Int? {
    val parts = rawLabel.split(':')
    val hoursStr: String
    val minutesStr: String
    var secondsPart: String
    when (parts.size) {
      3 -> {
        hoursStr = parts[0]
        minutesStr = parts[1]
        secondsPart = parts[2]
      }
      2 -> {
        hoursStr = "0"
        minutesStr = parts[0]
        secondsPart = parts[1]
      }
      1 -> {
        hoursStr = "0"
        minutesStr = "0"
        secondsPart = parts[0]
      }
      else -> return null
    }
    var ms = 0
    val dotIdx = secondsPart.indexOf('.')
    if (dotIdx >= 0) {
      val frac = secondsPart.substring(dotIdx + 1)
      secondsPart = secondsPart.substring(0, dotIdx)
      if (frac.isNotEmpty()) {
        val clipped = if (frac.length > 3) frac.substring(0, 3) else frac
        val rawNum = clipped.toIntOrNull() ?: return null
        ms = when (clipped.length) {
          1 -> rawNum * 100
          2 -> rawNum * 10
          else -> rawNum
        }
      }
    }
    val hours = hoursStr.toIntOrNull() ?: return null
    val minutes = minutesStr.toIntOrNull() ?: return null
    val seconds = secondsPart.toIntOrNull() ?: return null
    return hours * 3_600_000 + minutes * 60_000 + seconds * 1_000 + ms
  }

  private fun parseExtendedLyric(linesMap: Map<Int, LyricLine>, extendedLyric: String) {
    val extendedLyricLines = extendedLyric.split(Regex("\r\n|\n|\r"))
    for (translationLine in extendedLyricLines) {
      val line = translationLine.trim()
      val timeFieldResult = timeFieldPattern.matcher(line)
      if (timeFieldResult.find()) {
        val timeField = timeFieldResult.group()
        val text = line.replace(Regex(timeFieldExp), "").trim()
        if (text.isNotEmpty()) {
          val timeMatchResult = timePattern.matcher(timeField)
          while (timeMatchResult.find()) {
            val timeMs = parseTimeLabelMs(timeMatchResult.group()) ?: continue
            val direct = linesMap[timeMs]
            if (direct != null) {
              direct.extendedLyrics.add(text)
            } else {
              var nearest: LyricLine? = null
              var bestDiff = 81
              for ((k, v) in linesMap) {
                val diff = kotlin.math.abs(k - timeMs)
                if (diff < bestDiff) {
                  bestDiff = diff
                  nearest = v
                }
              }
              nearest?.extendedLyrics?.add(text)
            }
          }
        }
      }
    }
  }

  private fun initLines() {
    val linesStr = lyric.split(Regex("\r\n|\n|\r"))
    val linesMap = HashMap<Int, LyricLine>()
    val timeFieldRegex = Regex(timeFieldExp)

    for (lineStr in linesStr) {
      val line = lineStr.trim()
      val timeFieldResult = timeFieldPattern.matcher(line)
      if (timeFieldResult.find()) {
        val timeField = timeFieldResult.group()
        val text = line.replace(timeFieldRegex, "").trim()
        if (text.isNotEmpty()) {
          val timeMatchResult = timePattern.matcher(timeField)
          while (timeMatchResult.find()) {
            val time = parseTimeLabelMs(timeMatchResult.group()) ?: continue
            val existing = linesMap[time]
            if (existing != null) {
              existing.extendedLyrics.add(text)
              continue
            }
            linesMap[time] = LyricLine(time, text, ArrayList(extendedLyrics.size))
          }
        }
      }
    }

    for (ext in extendedLyrics) {
      parseExtendedLyric(linesMap, ext)
    }

    val sortedEntries = linesMap.entries.sortedBy { it.key }
    val resultLines = ArrayList<LyricLine>(sortedEntries.size)
    for (entry in sortedEntries) {
      resultLines.add(entry.value)
    }
    lines = resultLines
    maxLine = lines.size - 1
  }

  private fun init() {
    initTag()
    initLines()
    onSetLyric(lines)
  }

  fun pause() {
    if (!isPlay) return
    isPlay = false
    stopTimeout()
    if (curLineNum == maxLine) return
    val nextLineNum = findCurLineNum(getCurrentTime())
    if (curLineNum != nextLineNum) {
      curLineNum = nextLineNum
      onPlay(curLineNum)
    }
  }

  fun play(curTime: Int) {
    if (lines.isEmpty()) return
    pause()
    isPlay = true
    val tagOffset = (tags["offset"] as? Int) ?: 0
    performanceTime = getNow() - tagOffset - offset
    startPlayTime = curTime
    curLineNum = findCurLineNum(getCurrentTime()) - 1
    refresh()
  }

  private fun findCurLineNum(curTime: Int, startIndex: Int = 0): Int {
    if (curTime <= 0) return 0
    val length = lines.size
    for (index in startIndex until length) {
      if (curTime < lines[index].time) {
        return if (index == 0) 0 else index - 1
      }
    }
    return length - 1
  }

  private fun handleMaxLine() {
    onPlay(curLineNum)
    pause()
  }

  private fun refresh() {
    val maxSteps = (lines.size + 4).coerceAtLeast(8)
    var steps = 0
    while (steps < maxSteps) {
      steps++
      curLineNum++

      if (curLineNum >= maxLine) {
        curLineNum = maxLine.coerceAtLeast(0)
        handleMaxLine()
        return
      }
      val curLine = lines[curLineNum]
      val currentTime = getCurrentTime()
      val driftTime = currentTime - curLine.time

      if (driftTime >= 0 || curLineNum == 0) {
        val nextLine = lines[curLineNum + 1]
        val delay = ((nextLine.time - curLine.time - driftTime) / playbackRate).toLong()
        if (delay > 0L) {
          if (isPlay) {
            startTimeout(delay) {
              if (!isPlay) return@startTimeout
              refresh()
            }
          }
          onPlay(curLineNum)
          return
        } else {
          val newCurLineNum = findCurLineNum(currentTime, curLineNum + 1)
          if (newCurLineNum > curLineNum) curLineNum = newCurLineNum - 1
        }
      } else {
        curLineNum = findCurLineNum(currentTime, curLineNum) - 1
      }
    }
    if (curLineNum in lines.indices) {
      onPlay(curLineNum)
    }
  }

  fun setLyric(lyric: String?, extendedLyrics: List<String>?) {
    if (isPlay) pause()
    this.lyric = lyric.orEmpty()
    this.extendedLyrics = extendedLyrics ?: emptyList()
    init()
  }

  fun setPlaybackRate(playbackRate: Float) {
    this.playbackRate = playbackRate.coerceIn(0.25f, 4.0f)
    if (lines.isEmpty() || !isPlay) return
    play(getCurrentTime())
  }

  open fun onPlay(lineNum: Int) {}

  open fun onSetLyric(lines: List<LyricLine>) {}
}
