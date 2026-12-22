package tw.avianjay.autocoin

import android.os.Looper
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.ScrollView
import android.widget.TextView
import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ConsoleLayoutTest {
    @Test
    @Config(sdk = [30, 34, 36, 37])
    fun compactScreenKeepsBothControlsAndConsoleUsable() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).create()
        try {
            val activity = controller.get()
            val vertical = ReflectionHelpers.getField<ScrollView>(activity, "verticalLogScroll")
            val root = vertical.parent as android.widget.LinearLayout
            root.measure(
                View.MeasureSpec.makeMeasureSpec(620, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(320, View.MeasureSpec.EXACTLY),
            )
            root.layout(0, 0, 620, 320)
            assertTrue(root.getChildAt(0) is ScrollView)
            assertTrue(root.getChildAt(0).height > 0)
            assertTrue(vertical.height > 0)
        } finally {
            controller.destroy()
        }
    }

    @Test
    fun actualActivityRendersNewLogsButDoesNotReplaceUnchangedTextOrRefreshInBackground() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).create()
        val activity = controller.get()
        val main = shadowOf(Looper.getMainLooper())
        val logView = ReflectionHelpers.getField<TextView>(activity, "logView")
        fun drainReader() {
            val done = CountDownLatch(1)
            AppLog.readAsync(activity) { done.countDown() }
            assertTrue(done.await(5, TimeUnit.SECONDS))
            main.idle()
        }
        try {
            AppLog.init(activity)
            AppLog.i("first")
            controller.start().resume()
            main.idle()
            drainReader()
            val first = logView.text
            assertTrue(first.endsWith("first"))
            main.idleFor(1, TimeUnit.SECONDS)
            drainReader()
            assertTrue(first === logView.text)
            controller.pause()
            AppLog.i("second")
            main.idleFor(2, TimeUnit.SECONDS)
            drainReader()
            assertTrue(first === logView.text)
            controller.resume()
            main.idle()
            drainReader()
            assertTrue(logView.text.lines().first().endsWith("second"))
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun consoleUsesHorizontalScrollingWithoutAutomaticWrapping() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).create()
        val activity = controller.get()
        val logView = ReflectionHelpers.getField<TextView>(activity, "logView")

        assertTrue(logView.isHorizontallyScrollable)
        assertTrue(logView.parent is HorizontalScrollView)
        assertTrue(logView.parent.parent is ScrollView)

        controller.destroy()
    }

    @Test
    fun unchangedConsoleTextIsNotReassignedOnRefresh() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).create()
        val activity = controller.get()
        val logView = ReflectionHelpers.getField<TextView>(activity, "logView")
        val horizontalScroll = ReflectionHelpers.getField<HorizontalScrollView>(activity, "horizontalLogScroll")
        val verticalScroll = ReflectionHelpers.getField<ScrollView>(activity, "verticalLogScroll")
        val line = "2026-12-17 22:46:00 I a console message"
        val currentText = consoleTextWithClaimHighlights(listOf(line))
        logView.text = currentText

        assertFalse(updateConsoleText(logView, horizontalScroll, verticalScroll, currentText))
        assertEquals(currentText.toString(), logView.text.toString())
        val older = consoleTextWithClaimHighlights(listOf("2026-12-17 22:45:59 I 掃描摘要：測試"))
        assertTrue(updateConsoleText(logView, horizontalScroll, verticalScroll, older, append = true))
        assertEquals("$currentText\n$older", logView.text.toString())
        assertTrue(logView.isTextSelectable)

        controller.destroy()
    }
}
