package tw.avianjay.autocoin

import android.text.Spannable
import android.text.SpannableStringBuilder
import android.text.style.ForegroundColorSpan
import android.widget.HorizontalScrollView
import android.widget.ScrollView
import android.widget.TextView

private val CONSOLE_LEVEL_PREFIX = Regex("""^(\d{4}-\d{2}-\d{2} \d{2}:\d{2}:\d{2}) ([IWE]) """)
private val CONSOLE_ENTRY_LEAVE_PREFIX = Regex("""[←→] (進入直播間|離開直播間)""")
private val CONSOLE_WHEEL_AMOUNT = Regex("""\+\d+\.\d{2}""")
private val CONSOLE_WHEEL_REMAINING = Regex("""今天還能轉 [^｜]+ 次""")
private val CONSOLE_WHEEL_COOLDOWN = Regex("""冷卻 \d+ 分鐘""")
private val CONSOLE_PENDING_AMOUNT = Regex("""待提領 \d+\.\d{2}""")
private val CONSOLE_WATCH_PROGRESS = Regex("""\d+/90""")

internal fun consoleTextWithClaimHighlights(lines: List<String>): SpannableStringBuilder {
    val text = SpannableStringBuilder()
    lines.forEachIndexed { index, line ->
        if (index > 0) text.append("\n")
        val lineStart = text.length
        val prefix = CONSOLE_LEVEL_PREFIX.find(line)
        val displayLine = if (prefix == null) line else {
            line.replaceRange(prefix.range, "${prefix.groupValues[1]} ")
        }
        text.append(displayLine)
        fun colorRange(start: Int, end: Int, color: Int) {
            if (start >= 0 && end > start) {
                text.setSpan(
                    ForegroundColorSpan(color),
                    lineStart + start,
                    lineStart + end,
                    Spannable.SPAN_EXCLUSIVE_EXCLUSIVE,
                )
            }
        }
        fun colorFirst(phrase: String, color: Int) {
            val start = displayLine.indexOf(phrase)
            if (start >= 0) colorRange(start, start + phrase.length, color)
        }

        val messageStart = displayLine.indexOf("領取結果：成功")
        if (prefix?.groupValues?.get(2) == "I" && messageStart == prefix.groupValues[1].length + 1) {
            val confirmationStart = displayLine.indexOf("（確認方式：", messageStart)
            val confirmationEnd = displayLine.indexOf("）", confirmationStart)
            if (confirmationStart >= 0 && confirmationEnd >= 0) {
                colorRange(
                    messageStart,
                    confirmationEnd + 1,
                    ConsoleTextColors.claimSuccess,
                )
            }
        }
        val foregroundStart = displayLine.indexOf("前景是")
        if (foregroundStart >= 0) {
            colorRange(foregroundStart, displayLine.length, ConsoleTextColors.foregroundWarning)
        }

        colorFirst("進房計數", ConsoleTextColors.roomNavigation)
        if ("轉盤成功" in displayLine) {
            colorFirst("轉盤成功", ConsoleTextColors.wheelStatus)
            CONSOLE_WHEEL_AMOUNT.find(displayLine)?.let {
                colorRange(it.range.first, it.range.last + 1, ConsoleTextColors.claimSuccess)
            }
            CONSOLE_WHEEL_REMAINING.find(displayLine)?.let {
                colorRange(it.range.first, it.range.last + 1, ConsoleTextColors.wheelStatus)
            }
        }
        colorFirst("轉盤完成", ConsoleTextColors.wheelStatus)
        CONSOLE_WHEEL_COOLDOWN.find(displayLine)?.let {
            colorRange(it.range.first, it.range.last + 1, ConsoleTextColors.wheelStatus)
        }
        colorFirst("轉盤限粉絲", ConsoleTextColors.wheelFollowRequired)
        colorFirst("轉盤今天的次數用完了", ConsoleTextColors.attentionWarning)
        colorFirst("轉盤沒有結果", ConsoleTextColors.wheelNoResult)
        if ("開始：" in displayLine) colorFirst("開始", ConsoleTextColors.startMessage)
        colorFirst("已停止", ConsoleTextColors.stoppedMessage)

        colorFirst("選房依據", ConsoleTextColors.selectionReason)
        colorFirst("轉盤優先", ConsoleTextColors.selectionStrategy)
        colorFirst("蝦幣效率最高", ConsoleTextColors.selectionStrategy)
        colorFirst("沒有可領蝦幣目標", ConsoleTextColors.attentionWarning)

        colorFirst("直播間沒有「看更多」", ConsoleTextColors.roomUnavailable)
        colorFirst("沒有合適的直播間", ConsoleTextColors.roomUnavailable)
        colorFirst("掃描摘要", ConsoleTextColors.scanSummary)
        CONSOLE_PENDING_AMOUNT.find(displayLine)?.let {
            colorRange(it.range.first, it.range.last + 1, ConsoleTextColors.pendingBalance)
        }
        CONSOLE_WATCH_PROGRESS.find(displayLine)?.let {
            colorRange(it.range.first, it.range.last + 1, ConsoleTextColors.pendingBalance)
        }

        val entryLeave = CONSOLE_ENTRY_LEAVE_PREFIX.find(displayLine)
        if (entryLeave != null) {
            colorRange(
                entryLeave.range.first,
                entryLeave.range.last + 1,
                ConsoleTextColors.roomNavigation,
            )
            val purposeStart = displayLine.indexOf("目的：")
            if (purposeStart >= 0) {
                colorRange(purposeStart, displayLine.length, ConsoleTextColors.roomNavigation)
            }
        }
    }
    return text
}

internal fun updateConsoleText(
    logView: TextView,
    horizontalScroll: HorizontalScrollView,
    verticalScroll: ScrollView,
    updatedText: CharSequence,
    append: Boolean = false,
): Boolean {
    if (!append && logView.text.toString().contentEquals(updatedText)) return false

    val scrollX = horizontalScroll.scrollX
    val scrollY = verticalScroll.scrollY
    if (append && logView.length() > 0) {
        logView.append(SpannableStringBuilder("\n").append(updatedText))
    } else {
        logView.text = updatedText
    }
    logView.post {
        horizontalScroll.scrollTo(scrollX, 0)
        verticalScroll.scrollTo(0, scrollY)
    }
    return true
}
