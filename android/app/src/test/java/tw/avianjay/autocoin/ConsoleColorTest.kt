package tw.avianjay.autocoin

import android.graphics.Color
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ConsoleColorTest {
    @Test
    fun successfulLiveCoinClaimColorsThroughConfirmationMethod() {
        val success = "2026-12-17 00:58:00 I 領取結果：成功 +0.35（確認方式：成功提示）｜主播 本輪第 1 次"
        val other = "2026-12-17 00:58:01 I 領取結果：未成功｜主播"
        val displayedSuccess = success.replaceFirst(" I ", " ")
        val displayedOther = other.replaceFirst(" I ", " ")
        val rendered = consoleTextWithClaimHighlights(listOf(success, other))

        assertEquals("$displayedSuccess\n$displayedOther", rendered.toString())
        val span = rendered.getSpans(0, rendered.length, ForegroundColorSpan::class.java).single()
        val messageStart = displayedSuccess.indexOf("領取結果")
        val confirmationEnd = displayedSuccess.indexOf("）", displayedSuccess.indexOf("（確認方式：")) + 1
        assertEquals(Color.rgb(0, 187, 0), span.foregroundColor)
        assertEquals(messageStart, rendered.getSpanStart(span))
        assertEquals(confirmationEnd, rendered.getSpanEnd(span))
    }

    @Test
    fun successfulClaimWithoutConfirmationMethodRemainsUncolored() {
        val rendered = consoleTextWithClaimHighlights(
            listOf("2026-12-17 00:58:00 I 領取結果：成功 +0.35"),
        )

        assertTrue(rendered.getSpans(0, rendered.length, ForegroundColorSpan::class.java).isEmpty())
    }

    @Test
    fun infoWarningAndErrorLabelsAreRemoved() {
        val rendered = consoleTextWithClaimHighlights(
            listOf(
                "2026-12-17 00:58:00 I info message",
                "2026-12-17 00:58:01 W warning message",
                "2026-12-17 00:58:02 E error message",
            ),
        )

        assertEquals(
            "2026-12-17 00:58:00 info message\n" +
                "2026-12-17 00:58:01 warning message\n" +
                "2026-12-17 00:58:02 error message",
            rendered.toString(),
        )
    }

    @Test
    fun linesWithoutSuccessfulClaimRemainUncolored() {
        val rendered = consoleTextWithClaimHighlights(
            listOf(
                "2026-12-17 00:58:00 I 一般訊息",
                "2026-12-17 00:58:01 W 領取結果：成功 +0.35",
                "2026-12-17 00:58:02 I 標題：領取結果：成功 +0.35（確認方式：成功提示）",
            ),
        )

        assertTrue(rendered.getSpans(0, rendered.length, ForegroundColorSpan::class.java).isEmpty())
    }

    @Test
    fun foregroundMessageColorsFromForegroundLabelToLineEnd() {
        val line = "2026-12-17 00:58:00 I 前景是 com.android.launcher，等待返回"
        val displayed = line.replaceFirst(" I ", " ")
        val rendered = consoleTextWithClaimHighlights(listOf(line))
        val span = rendered.getSpans(0, rendered.length, ForegroundColorSpan::class.java).single()

        assertEquals(Color.rgb(255, 128, 0), span.foregroundColor)
        assertEquals(displayed.indexOf("前景是"), rendered.getSpanStart(span))
        assertEquals(displayed.length, rendered.getSpanEnd(span))
    }

    @Test
    fun roomEntryAndExitColorOnlyActionAndPurpose() {
        val entry = "2026-12-17 00:58:00 I → 進入直播間 主播（抽獎，12 人在看）目的：轉盤"
        val exit = "2026-12-17 00:58:01 I ← 離開直播間 主播：已完成（這間領了 1 次）"
        val displayedEntry = entry.replaceFirst(" I ", " ")
        val displayedExit = exit.replaceFirst(" I ", " ")
        val rendered = consoleTextWithClaimHighlights(listOf(entry, exit))
        val greenSpans = rendered.getSpans(0, rendered.length, ForegroundColorSpan::class.java)
            .filter { it.foregroundColor == Color.rgb(0, 145, 0) }

        assertEquals(3, greenSpans.size)
        assertSpanRange(rendered, greenSpans, displayedEntry, "→ 進入直播間")
        assertSpanRange(rendered, greenSpans, displayedEntry, "目的：轉盤")
        assertSpanRange(rendered, greenSpans, displayedExit, "← 離開直播間")
    }

    @Test
    fun operationalMessagesUseConfiguredColorsForRequestedFragments() {
        val linesAndHighlights = listOf(
            Triple("2026-12-19 00:00:00 I 進房計數：阿明 開始新一輪，從 0 次計算", "進房計數", Color.rgb(0, 145, 0)),
            Triple("2026-12-19 00:00:01 I 轉盤成功 +0.01｜阿明直播｜今天還能轉 9 次", "轉盤成功", Color.rgb(2, 200, 116)),
            Triple("2026-12-19 00:00:01 I 轉盤成功 +0.01｜阿明直播｜今天還能轉 9 次", "+0.01", Color.rgb(0, 187, 0)),
            Triple("2026-12-19 00:00:01 I 轉盤成功 +0.01｜阿明直播｜今天還能轉 9 次", "今天還能轉 9 次", Color.rgb(2, 200, 116)),
            Triple("2026-12-19 00:00:02 I 轉盤完成，冷卻 10 分鐘後再尋找", "轉盤完成", Color.rgb(2, 200, 116)),
            Triple("2026-12-19 00:00:02 I 轉盤完成，冷卻 10 分鐘後再尋找", "冷卻 10 分鐘", Color.rgb(2, 200, 116)),
            Triple("2026-12-19 00:00:03 I 轉盤限粉絲，關注 阿明直播", "轉盤限粉絲", Color.rgb(255, 211, 6)),
            Triple("2026-12-19 00:00:04 I 轉盤今天的次數用完了", "轉盤今天的次數用完了", Color.rgb(247, 80, 0)),
            Triple("2026-12-19 00:00:05 I 轉盤沒有結果（可能還沒開始或已結束）", "轉盤沒有結果", Color.rgb(247, 80, 0)),
            Triple("2026-12-19 00:00:06 I 開始：2026-12-19 00:00:06", "開始", Color.rgb(0, 174, 174)),
            Triple("2026-12-19 00:00:07 I 已停止：2026-12-19 00:00:07", "已停止", Color.rgb(206, 0, 0)),
            Triple("2026-12-19 00:00:08 I 選房依據：轉盤優先，選擇 阿明直播", "選房依據", Color.rgb(0, 114, 227)),
            Triple("2026-12-19 00:00:08 I 選房依據：轉盤優先，選擇 阿明直播", "轉盤優先", Color.rgb(70, 163, 255)),
            Triple("2026-12-19 00:00:09 I 選房依據：蝦幣效率最高；選擇 阿明直播", "蝦幣效率最高", Color.rgb(70, 163, 255)),
            Triple("2026-12-19 00:00:10 I 選房依據：沒有可領蝦幣目標，選擇尚未完成觀看任務的 阿明直播", "選房依據", Color.rgb(0, 114, 227)),
            Triple("2026-12-19 00:00:10 I 選房依據：沒有可領蝦幣目標，選擇尚未完成觀看任務的 阿明直播", "沒有可領蝦幣目標", Color.rgb(247, 80, 0)),
            Triple("2026-12-19 00:00:11 W 直播間沒有「看更多」", "直播間沒有「看更多」", Color.rgb(234, 0, 0)),
            Triple("2026-12-19 00:00:12 I 沒有合適的直播間，2 分鐘後再找", "沒有合適的直播間", Color.rgb(234, 0, 0)),
            Triple("2026-12-19 00:00:13 I 掃描摘要：5 間直播、符合蝦幣門檻 2 間", "掃描摘要", Color.rgb(0, 114, 227)),
            Triple("2026-12-19 00:00:14 I 待提領 12.34｜觀看任務 27/90 分鐘", "待提領 12.34", Color.rgb(0, 219, 0)),
            Triple("2026-12-19 00:00:14 I 待提領 12.34｜觀看任務 27/90 分鐘", "27/90", Color.rgb(0, 219, 0)),
        )
        val rendered = consoleTextWithClaimHighlights(linesAndHighlights.map { it.first })
        val spans = rendered.getSpans(0, rendered.length, ForegroundColorSpan::class.java).toList()

        for ((line, fragment, color) in linesAndHighlights) {
            assertSpanRange(
                rendered,
                spans.filter { it.foregroundColor == color },
                line.replaceFirst(Regex(" [IWE] "), " "),
                fragment,
            )
        }
    }

    private fun assertSpanRange(
        rendered: Spanned,
        spans: List<ForegroundColorSpan>,
        line: String,
        value: String,
    ) {
        val lineStart = rendered.indexOf(line)
        val valueStart = line.indexOf(value)
        val expectedStart = lineStart + valueStart
        val expectedEnd = expectedStart + value.length
        assertTrue(
            "Missing colored fragment '$value' in '$line'",
            spans.any {
                rendered.getSpanStart(it) == expectedStart && rendered.getSpanEnd(it) == expectedEnd
            },
        )
    }
}
