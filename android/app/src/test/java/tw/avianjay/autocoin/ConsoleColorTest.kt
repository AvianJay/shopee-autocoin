package tw.avianjay.autocoin

import android.graphics.Color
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
    fun successfulLiveCoinClaimColorsFromInfoLevelToLineEnd() {
        val success = "2026-12-17 00:58:00 I 領取結果：成功 +0.35｜主播 本輪第 1 次"
        val other = "2026-12-17 00:58:01 I 領取結果：未成功｜主播"
        val rendered = consoleTextWithClaimHighlights(listOf(success, other))

        assertEquals("$success\n$other", rendered.toString())
        val span = rendered.getSpans(0, rendered.length, ForegroundColorSpan::class.java).single()
        val marker = success.indexOf(" I ") + 1
        assertEquals(Color.rgb(0, 236, 0), span.foregroundColor)
        assertEquals(marker, rendered.getSpanStart(span))
        assertEquals(success.length, rendered.getSpanEnd(span))
    }

    @Test
    fun linesWithoutSuccessfulClaimRemainUncolored() {
        val rendered = consoleTextWithClaimHighlights(
            listOf(
                "2026-12-17 00:58:00 I 一般訊息",
                "2026-12-17 00:58:01 W 領取結果：成功 +0.35",
            ),
        )

        assertTrue(rendered.getSpans(0, rendered.length, ForegroundColorSpan::class.java).isEmpty())
    }
}
