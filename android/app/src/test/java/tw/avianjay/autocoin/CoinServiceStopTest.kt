package tw.avianjay.autocoin

import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.view.View
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Button
import android.widget.TextView
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.annotation.LooperMode
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowAccessibilityService
import org.robolectric.shadows.ShadowSystemClock
import org.robolectric.util.ReflectionHelpers
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@LooperMode(LooperMode.Mode.PAUSED)
class CoinServiceStopTest {
    private lateinit var service: CoinService

    @Before
    fun setUp() {
        service = Robolectric.buildService(CoinService::class.java).create().get()
        Settings(service).badgeVisible = true
        shadowOf(service.getSystemService(PowerManager::class.java)).turnScreenOn(true)
        val launcher = ComponentName(SHOPEE, "$SHOPEE.MainActivity")
        val packages = shadowOf(service.packageManager)
        packages.addActivityIfNotPresent(launcher)
        packages.addIntentFilterForActivity(launcher, IntentFilter(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_LAUNCHER)
        })
        assertNotNull(service.packageManager.getLaunchIntentForPackage(SHOPEE))
    }

    @After
    fun tearDown() {
        service.stopBot()
        worker()?.join(5000)
        shadowOf(Looper.getMainLooper()).idle()
        service.onDestroy()
    }

    @Test
    fun stopCancelsQueuedLaunchAndPendingStatusUpdates() {
        service.startBot()
        val thread = waitForQueuedLaunch()

        service.stopBot()
        thread.join(5000)
        assertFalse(thread.isAlive)
        shadowOf(Looper.getMainLooper()).idle()

        assertNull(shadowOf(service as AccessibilityService).nextStartedActivity)
        assertFalse(service.running)
        assertFalse(service.stopping)
        assertEquals("已停止", service.statusText)
    }

    @Test
    fun tripleBadgeTapStopsBotAndHidesBadgeWithoutSwitchingApps() {
        ReflectionHelpers.callInstanceMethod<Unit>(service, "onServiceConnected")
        val badge = checkNotNull(ReflectionHelpers.getField<TextView>(service, "badge"))

        repeat(3) { assertTrue(badge.performClick()) }

        val thread = worker()
        thread?.join(5000)
        shadowOf(Looper.getMainLooper()).idle()

        assertFalse(service.running)
        assertFalse(service.stopping)
        assertEquals("已停止", service.statusText)
        assertFalse(Settings(service).badgeVisible)
        assertEquals(View.INVISIBLE, badge.visibility)
        assertNull(shadowOf(service as AccessibilityService).nextStartedActivity)
    }

    @Test
    fun doubleTapAfterStoppingCannotRestartEvenWhenWorkerHasAlreadyExited() {
        ReflectionHelpers.callInstanceMethod<Unit>(service, "onServiceConnected")
        val badge = checkNotNull(ReflectionHelpers.getField<TextView>(service, "badge"))
        service.startBot()
        val thread = waitForQueuedLaunch()
        assertTrue(badge.performClick())
        thread.join(5000)
        val main = shadowOf(Looper.getMainLooper())
        main.idle()
        assertNull(worker())
        main.idleFor(400, TimeUnit.MILLISECONDS)
        assertTrue(badge.performClick())
        assertFalse(service.countingDown)
        main.idleFor(4, TimeUnit.SECONDS)
        assertNull(worker())
        assertNull(shadowOf(service as AccessibilityService).nextStartedActivity)

        // 連點視窗過後的單點仍能正常開始倒數。
        assertTrue(badge.performClick())
        assertTrue(service.countingDown)
    }

    @Test
    fun tripleTapDuringShutdownStillHidesAndLeavesNoDelayedStart() {
        ReflectionHelpers.callInstanceMethod<Unit>(service, "onServiceConnected")
        val badge = checkNotNull(ReflectionHelpers.getField<TextView>(service, "badge"))
        service.startBot()
        val thread = waitForQueuedLaunch()
        assertTrue(badge.performClick())
        assertTrue(service.stopping)
        repeat(2) {
            assertTrue(badge.isEnabled)
            assertTrue(badge.performClick())
            assertFalse(service.countingDown)
        }
        thread.join(5000)
        shadowOf(Looper.getMainLooper()).idleFor(4, TimeUnit.SECONDS)
        assertNull(worker())
        assertFalse(Settings(service).badgeVisible)
        assertEquals(View.INVISIBLE, badge.visibility)
        assertFalse(badge.isEnabled)
        assertNull(shadowOf(service as AccessibilityService).nextStartedActivity)
    }

    @Test
    fun cancelledCountdownCannotRunEvenIfAStaleCallbackIsDelivered() {
        service.startBotWithCountdown()
        val stale = checkNotNull(ReflectionHelpers.getField<Runnable>(service, "startCountdownTask"))
        service.stopBot()
        shadowOf(Looper.getMainLooper()).idleFor(4, TimeUnit.SECONDS)
        stale.run()
        assertNull(worker())
        assertFalse(service.countingDown)
        assertEquals("已停止", service.statusText)
    }

    @Test
    fun badgeStartsBotAfterThreeSecondCountdown() {
        ReflectionHelpers.callInstanceMethod<Unit>(service, "onServiceConnected")
        val badge = checkNotNull(ReflectionHelpers.getField<TextView>(service, "badge"))

        assertTrue(badge.performClick())
        assertTrue(service.countingDown)
        assertEquals(3, service.startCountdownSeconds)
        assertEquals("即將開始(3s)", service.statusText)
        assertNull(worker())

        val thread = finishCountdownBeforeLaunch()
        service.stopBot()
        thread.join(5000)
        shadowOf(Looper.getMainLooper()).idle()

        assertFalse(thread.isAlive)
        assertFalse(service.countingDown)
        assertEquals("已停止", service.statusText)
        assertNull(shadowOf(service as AccessibilityService).nextStartedActivity)
    }

    @Test
    fun repeatedStartWhileStoppingCannotCreateAnotherWorker() {
        service.startBot()
        val thread = waitForQueuedLaunch()

        service.stopBot()
        service.startBot()

        assertSame(thread, worker())
        assertFalse(service.running)
        assertTrue(service.stopping)
        thread.join(5000)
        shadowOf(Looper.getMainLooper()).idle()
        assertNull(shadowOf(service as AccessibilityService).nextStartedActivity)
        assertEquals("已停止", service.statusText)
    }

    @Test
    fun appStartButtonCanCancelTheCountdown() {
        ReflectionHelpers.callInstanceMethod<Unit>(service, "onServiceConnected")
        val controller = Robolectric.buildActivity(MainActivity::class.java).create()
        val activity = controller.get()

        service.startBotWithCountdown()
        ReflectionHelpers.callInstanceMethod<Unit>(activity, "refresh")
        val button = ReflectionHelpers.getField<Button>(activity, "startStop")
        assertEquals("取消開始(3s)", button.text.toString())
        assertEquals("即將開始(3s)", service.statusText)
        assertNull(worker())

        shadowOf(Looper.getMainLooper()).idleFor(1, TimeUnit.SECONDS)
        ReflectionHelpers.callInstanceMethod<Unit>(activity, "refresh")
        assertEquals("取消開始(2s)", button.text.toString())
        assertNull(worker())

        assertTrue(button.isEnabled)
        assertTrue(button.performClick())
        shadowOf(Looper.getMainLooper()).idleFor(3, TimeUnit.SECONDS)
        assertNull(worker())
        assertFalse(service.countingDown)
        assertEquals("開始", button.text.toString())
        controller.destroy()
    }

    @Test
    fun countdownStartsBotAfterThreeSeconds() {
        service.startBotWithCountdown()
        val thread = finishCountdownBeforeLaunch()
        service.stopBot()
        thread.join(5000)
        shadowOf(Looper.getMainLooper()).idle()

        assertFalse(thread.isAlive)
        assertEquals("已停止", service.statusText)
        assertNull(shadowOf(service as AccessibilityService).nextStartedActivity)
    }

    @Test
    fun delayedCountdownCallbackDoesNotPostponeTheRemainingTicks() {
        val main = shadowOf(Looper.getMainLooper())
        val start = SystemClock.uptimeMillis()
        service.startBotWithCountdown()
        // 模擬主執行緒忙碌，第一個回呼晚 450 ms 才處理。
        ShadowSystemClock.advanceBy(1450, TimeUnit.MILLISECONDS)
        main.idle()
        assertEquals(2, service.startCountdownSeconds)
        assertEquals(2000L, main.nextScheduledTaskTime.toMillis() - start)
        main.idleFor(1549, TimeUnit.MILLISECONDS)
        assertEquals(1, service.startCountdownSeconds)
        assertNull(worker())
        assertEquals(3000L, main.nextScheduledTaskTime.toMillis() - start)
        service.stopBot()
        main.idleFor(1, TimeUnit.SECONDS)
        assertNull(worker())
        assertNull(shadowOf(service as AccessibilityService).nextStartedActivity)
    }

    @Test
    fun serviceInterruptionAlsoStopsPendingAutomation() {
        service.startBot()
        val thread = waitForQueuedLaunch()

        service.onInterrupt()
        thread.join(5000)
        shadowOf(Looper.getMainLooper()).idle()

        assertNull(shadowOf(service as AccessibilityService).nextStartedActivity)
        assertFalse(service.running)
        assertEquals("已停止", service.statusText)
    }

    @Test
    fun riskToastCancelsAQueuedActionWithoutWaitingForTheNextSnapshot() {
        service.startBot()
        val thread = waitForQueuedLaunch()
        val event = AccessibilityEvent(AccessibilityEvent.TYPE_NOTIFICATION_STATE_CHANGED).apply {
            packageName = SHOPEE
            className = "android.widget.Toast"
            text.add("偵測到風險活動")
        }
        service.onAccessibilityEvent(event)
        thread.join(5000)
        shadowOf(Looper.getMainLooper()).idle()
        assertFalse(thread.isAlive)
        assertFalse(service.running)
        assertNull(shadowOf(service as AccessibilityService).nextStartedActivity)
    }

    @Test
    fun onlyShopeeToastsUpdateTheBotToast() {
        fun sendToast(pkg: String, message: String) {
            val event = AccessibilityEvent(AccessibilityEvent.TYPE_NOTIFICATION_STATE_CHANGED)
            event.packageName = pkg
            event.className = "android.widget.Toast"
            event.text.add(message)
            service.onAccessibilityEvent(event)
        }

        sendToast("android", "other toast")
        assertEquals("", service.lastToast())

        sendToast(SHOPEE, "Shopee toast")
        sendToast("android", "other toast")
        assertEquals("Shopee toast", service.lastToast())
    }

    @Test
    fun stopCancelsQueuedTap() {
        setForeground(SHOPEE, "tab_bar_button_video_and_live")
        service.startBot()
        val thread = waitForQueuedAction("tap")

        service.stopBot()
        thread.join(5000)
        shadowOf(Looper.getMainLooper()).idle()

        assertTrue(shadowOf(service as AccessibilityService).gesturesDispatched.isEmpty())
        assertEquals("已停止", service.statusText)
    }

    @Test
    fun rejectedGestureStopsBeforeAnyFollowupAction() {
        setForeground(SHOPEE, "tab_bar_button_video_and_live")
        val shadow = shadowOf(service as AccessibilityService)
        shadow.setCanDispatchGestures(false)
        service.startBot()
        val thread = waitForQueuedAction("tap")
        shadowOf(Looper.getMainLooper()).idle()
        thread.join(5000)
        shadowOf(Looper.getMainLooper()).idle()
        assertFalse(thread.isAlive)
        assertTrue(shadow.gesturesDispatched.isEmpty())
        assertTrue(shadow.globalActionsPerformed.isEmpty())
        assertTrue(AppLog.recent().any { "手勢未完成" in it })
    }

    @Test
    fun cancelledGestureDoesNotTriggerASecondTap() {
        setForeground(SHOPEE, "tab_bar_button_video_and_live")
        val shadow = shadowOf(service as AccessibilityService)
        service.startBot()
        val thread = waitForQueuedAction("tap")
        shadowOf(Looper.getMainLooper()).idle()
        val sent = shadow.gesturesDispatched.single()
        sent.callback().onCancelled(sent.description())
        thread.join(5000)
        shadowOf(Looper.getMainLooper()).idle()
        assertFalse(thread.isAlive)
        assertEquals(1, shadow.gesturesDispatched.size)
        assertTrue(shadow.globalActionsPerformed.isEmpty())
        assertEquals("已停止", service.statusText)
    }

    @Test
    fun goingHomeBeforeQueuedBackPreventsOperatingTheLauncher() {
        setForeground(SHOPEE)
        service.startBot()
        val thread = waitForQueuedAction("back")

        setForeground("com.android.launcher")
        shadowOf(Looper.getMainLooper()).idle()
        val deadline = System.nanoTime() + 5_000_000_000L
        while (thread.state != Thread.State.TIMED_WAITING && System.nanoTime() < deadline) {
            Thread.sleep(1)
        }
        shadowOf(Looper.getMainLooper()).idle()

        val shadow = shadowOf(service as AccessibilityService)
        assertTrue(shadow.globalActionsPerformed.isEmpty())
        assertTrue(shadow.gesturesDispatched.isEmpty())
        assertNull(shadow.nextStartedActivity)
        assertEquals("已暫停，請切回蝦皮繼續", service.statusText)
    }

    @Test
    fun clickingAStopButtonBeforeItsNextRefreshCannotRestartTheBot() {
        ReflectionHelpers.callInstanceMethod<Unit>(service, "onServiceConnected")
        val controller = Robolectric.buildActivity(MainActivity::class.java).create()
        val activity = controller.get()
        service.startBot()
        val thread = waitForQueuedLaunch()
        ReflectionHelpers.callInstanceMethod<Unit>(activity, "refresh")
        val button = ReflectionHelpers.getField<Button>(activity, "startStop")
        assertEquals("停止", button.text.toString())

        service.stopBot()
        thread.join(5000)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals("停止", button.text.toString())
        button.performClick()

        assertFalse(service.running)
        assertNull(worker())
        assertNull(shadowOf(service as AccessibilityService).nextStartedActivity)
        controller.destroy()
    }

    @Test
    @Config(shadows = [InterruptConsumingAccessibilityShadow::class])
    fun stopStillWorksWhenAndroidConsumesTheThreadInterrupt() {
        setForeground(SHOPEE)
        val shadow = Shadow.extract<InterruptConsumingAccessibilityShadow>(service)
        service.startBot()
        val thread = checkNotNull(worker())
        assertTrue("Bot should reach the blocking UI read", shadow.readStarted.await(5, TimeUnit.SECONDS))

        service.stopBot()
        thread.join(5000)
        assertFalse("Bot must exit even after the interrupt flag is cleared", thread.isAlive)
        shadowOf(Looper.getMainLooper()).idle()

        assertTrue(shadow.interruptConsumed)
        assertTrue(shadow.globalActionsPerformed.isEmpty())
        assertTrue(shadow.gesturesDispatched.isEmpty())
        assertNull(shadow.nextStartedActivity)
        assertEquals("已停止", service.statusText)
    }

    private fun setForeground(pkg: String, desc: String = "") {
        val root = AccessibilityNodeInfo().apply {
            packageName = pkg
            contentDescription = desc
            isVisibleToUser = true
        }
        shadowOf(service as AccessibilityService).setRootInActiveWindow(root)
        assertEquals(pkg, service.foreground())
    }

    private fun worker(): Thread? = ReflectionHelpers.getField(service, "worker")

    /** idleFor 跨過倒數終點會連 worker 剛送出的啟動要求也執行，取決於執行緒先後。
     * 先確認 2999 ms 時尚未啟動，再只執行倒數的最後一個回呼，讓啟動要求留在佇列。 */
    private fun finishCountdownBeforeLaunch(): Thread {
        val main = shadowOf(Looper.getMainLooper())
        val start = SystemClock.uptimeMillis()
        main.idleFor(2999, TimeUnit.MILLISECONDS)
        assertTrue(service.countingDown)
        assertEquals(1, service.startCountdownSeconds)
        assertNull(worker())
        assertEquals(3000L, main.nextScheduledTaskTime.toMillis() - start)
        main.runOneTask()
        assertFalse(service.countingDown)
        return waitForQueuedLaunch()
    }

    private fun waitForQueuedLaunch() = waitForQueuedAction("launchShopee")

    private fun waitForQueuedAction(method: String): Thread {
        val thread = checkNotNull(worker())
        val deadline = System.nanoTime() + 5_000_000_000L
        fun queued(): Boolean {
            val frames = thread.stackTrace.filter { it.className == CoinService::class.java.name }
            return thread.state == Thread.State.WAITING &&
                frames.any { it.methodName == "botAction" } && frames.any { it.methodName == method }
        }
        while (!queued() && System.nanoTime() < deadline) {
            Thread.sleep(1)
        }
        assertTrue("Bot should be waiting for queued $method: ${thread.stackTrace.toList()}", queued())
        return thread
    }
}

/** 模擬 Android 在等待 UI 回應時吃掉 InterruptedException 的情況。 */
@Implements(AccessibilityService::class)
class InterruptConsumingAccessibilityShadow : ShadowAccessibilityService() {
    val readStarted = CountDownLatch(1)
    @Volatile var interruptConsumed = false
    private var reads = 0

    @Implementation
    override fun getRootInActiveWindow(): AccessibilityNodeInfo? {
        if (Thread.currentThread().name == "autocoin" && ++reads == 2) {
            readStarted.countDown()
            try {
                CountDownLatch(1).await(5, TimeUnit.SECONDS)
            } catch (_: InterruptedException) {
                interruptConsumed = true
            }
        }
        return super.getRootInActiveWindow()
    }
}
