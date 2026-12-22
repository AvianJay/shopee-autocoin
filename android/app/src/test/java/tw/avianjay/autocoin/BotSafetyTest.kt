package tw.avianjay.autocoin

import android.graphics.Rect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** 只重播合成的 UI 節點；不連接裝置、帳號或外部服務。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class BotSafetyTest {
    private val app get() = RuntimeEnvironment.getApplication()

    @Test
    fun riskDuringInitialBalanceReadCannotBeSwallowedByRecovery() {
        val phone = Replay(room(risk = true))
        run(phone, baseline = false)
        assertTrue(phone.taps.isEmpty())
        assertTrue(phone.captures.single().endsWith("-risk.txt"))
        assertTrue(AppLog.recent().any { "為了帳號安全先停止" in it })
    }

    @Test
    fun riskToastTakesPrecedenceEvenOverSimultaneousSuccess() {
        val phone = Replay(room()) {
            frame = room(success = true)
            toast = "偵測到風險活動"
        }
        val result = run(phone)
        assertEquals(listOf(COIN), phone.taps)
        assertEquals(0, result.coinClaims)
        assertTrue(phone.captures.single().endsWith("-risk.txt"))
    }

    @Test
    fun dailyLimitReportedOnlyInToastImmediatelyEndsVisit() {
        val phone = Replay(room()) { toast = "您已達領取上限" }
        val day = run(phone)
        assertTrue(day.coinLimitHit)
        assertEquals(0, day.coinClaims)
        assertEquals(listOf(COIN), phone.taps)
        assertTrue(Store(app).day.coinLimitHit)
    }

    @Test
    fun finishedRoomToastIsNotRetriedEvenIfTheClaimButtonIsStillVisible() {
        val phone = Replay(room()) { toast = "直播蝦幣已全部發放" }
        assertTrue(run(phone).roomDone("主播"))
        assertEquals(listOf(COIN), phone.taps)
    }

    @Test
    fun switchedOrAnonymousRoomCannotCreditOldVisit() {
        for (name in listOf("另一間", "")) {
            val phone = Replay(room()) { frame = room(name, state = "05:59", success = true) }
            val day = run(phone)
            assertEquals(0, day.coinClaims)
            assertEquals(0.0, day.coinTotal, 0.001)
            assertEquals(listOf(COIN), phone.taps)
            if (name.isNotEmpty()) assertFalse(Store(app).hasActiveRoomVisit("主播"))
        }
    }

    @Test
    fun explicitFailureContainingSuccessCharactersIsNotCredited() {
        val phone = Replay(room()) {
            frame = room(result = "本次領取未成功，請稍後再試")
        }
        assertEquals(0, run(phone).coinClaims)
        assertEquals(listOf(COIN), phone.taps)
    }

    @Test
    fun staleClaimButtonTimesOutOnceWithoutGuessingSuccess() {
        val phone = Replay(room())
        val result = run(phone)
        assertEquals(0, result.coinClaims)
        assertTrue(result.roomDone("主播"))
        assertEquals(listOf(COIN), phone.taps)
        assertTrue(phone.captures.single().endsWith("-claim-unknown.txt"))
    }

    @Test
    fun countdownRestartInTheSameRoomCanConfirmAClaimWithoutPopup() {
        val phone = Replay(room()) { frame = room(state = "05:59") }
        val result = run(phone)
        assertEquals(1, result.coinClaims)
        assertEquals(0.35, result.coinTotal, 0.001)
        assertEquals(listOf(COIN), phone.taps)
        assertTrue(AppLog.recent().any { "確認方式：倒數重新開始" in it })
    }

    @Test
    fun chatCannotTurnTheRoomIntoAWithdrawScreenOrInjectBalances() {
        val snap = Snap(listOf(
            node(0, "tv_anchor_name", "確認"),
            node(1, "public_screen_view", "", end = 6),
            node(2, "", "立即提領"),
            node(3, "", "待提領蝦幣數"),
            node(4, "", "999.00", 140),
            node(5, "", "偵測到風險活動"),
            node(6, "tv_live_title", "領取"),
            node(7, "other", "正常", 100),
            node(8, "other", "2.50", 180),
        ), SHOPEE, "")
        assertEquals(Screen.ROOM, detect(snap))
        assertNull(snap.text("立即提領"))
        assertNull(snap.text("確認"))
        assertNull(snap.text("領取"))
        assertEquals(7, snap.id("other")!!.index)
        assertEquals(2.50, numberNear(snap, snap.id("other")!!, below = true)!!, 0.001)
        assertEquals(listOf("正常", "2.50"), snap.labels.map { it.text })
    }

    @Test
    fun malformedTimersAndAmountsNeverBecomeValidRewards() {
        assertNull(countdown("00:60"))
        assertNull(countdown("999999999999:00"))
        assertNull(num("9".repeat(400)))
        assertEquals(359, countdown(" 05:59 "))
    }

    @Test
    fun watchTaskRequiresObservedIncrease() {
        for ((after, expected) in listOf("6.00" to 0.0, "6.25" to 0.25)) {
            val phone = Replay(room()) { action ->
                frame = when (action) {
                    BANNER -> panel("6.00", watch = true)
                    WATCH -> panel(after)
                    else -> throw AssertionError("unexpected tap: $action")
                }
            }
            val day = run(phone, openPanel = true)
            assertEquals(listOf(BANNER, WATCH), phone.taps)
            assertEquals(expected, day.watchTotal, 0.001)
            assertEquals(after.toDouble(), day.pending, 0.001)
            assertEquals(30, day.watchMinutes)
        }
    }

    @Test
    fun rememberedBalanceNeverAuthorizesWithdrawalWhenPanelReadFails() {
        val phone = Replay(room()) { frame = panel(null) }
        val day = run(phone, openPanel = true, withdraw = true)
        assertEquals(listOf(BANNER), phone.taps)
        assertEquals(0, day.withdrawals)
        assertFalse(day.withdrawalPending)
    }

    @Test
    fun changedBalanceBetweenSelectionAndSubmitCancelsTheOperation() {
        val phone = withdrawalReplay(onSelect = { frame = withdrawal("4.00") })
        val day = run(phone, openPanel = true, withdraw = true)
        assertEquals(listOf(BANNER, WITHDRAW, FIVE), phone.taps)
        assertFalse(day.withdrawalPending)
    }

    @Test
    fun interruptionAfterSubmitLeavesADurableGuardAgainstDuplicateSubmission() {
        val phone = withdrawalReplay(onSubmit = { throw InterruptedException() })
        run(phone, openPanel = true, withdraw = true)
        val restored = Store(app)
        assertTrue(restored.day.withdrawalPending)
        assertEquals(0, restored.day.withdrawals)
        assertTrue("結果待確認" in restored.summary())
        val again = withdrawalReplay()
        run(again, openPanel = true, withdraw = true)
        assertEquals(listOf(BANNER), again.taps)
        assertFalse(nextDay(restored.day, "2030-01-01").withdrawalPending)
    }

    @Test
    fun stuckConfirmationIsPressedOnceAndAnAmbiguousResultIsNotCounted() {
        val phone = withdrawalReplay(onSubmit = { frame = withdrawal("6.00", confirm = true) })
        val day = run(phone, openPanel = true, withdraw = true)
        assertEquals(listOf(BANNER, WITHDRAW, FIVE, SUBMIT, CONFIRM), phone.taps)
        assertEquals(0, day.withdrawals)
        assertTrue(day.withdrawalPending)
        assertTrue(phone.captures.single().endsWith("-withdraw-unknown.txt"))
    }

    @Test
    fun matchingDebitConfirmsOnceAndClearsTheGuard() {
        val phone = withdrawalReplay(onSubmit = { frame = withdrawal("1.00") })
        val day = run(phone, openPanel = true, withdraw = true)
        assertEquals(listOf(BANNER, WITHDRAW, FIVE, SUBMIT), phone.taps)
        assertEquals(1, day.withdrawals)
        assertEquals(5.0, day.withdrawn, 0.001)
        assertEquals(1.0, day.pending, 0.001)
        assertFalse(Store(app).day.withdrawalPending)
    }

    private fun withdrawalReplay(
        onSelect: Replay.() -> Unit = {},
        onSubmit: Replay.() -> Unit = {},
    ) = Replay(room()) { action ->
        when (action) {
            BANNER -> frame = panel("6.00")
            WITHDRAW -> frame = withdrawal("6.00")
            FIVE -> onSelect()
            SUBMIT -> onSubmit()
            CONFIRM -> Unit
            else -> throw AssertionError("unexpected tap: $action")
        }
    }

    private fun run(phone: Replay, baseline: Boolean = true, openPanel: Boolean = false, withdraw: Boolean = false): Day {
        AppLog.init(app)
        val store = Store(app)
        val settings = Settings(app).apply { this.withdraw = withdraw }
        store.day.wheelDone = true
        store.day.lastPanel = if (openPanel) 0L else Long.MAX_VALUE
        if (baseline) store.observePending(6.0)
        Bot(phone, store, settings) {
            if (it == "等待退出直播間" || it.endsWith("｜另一間")) throw InterruptedException()
            if ("本輪 1 次" in it) phone.stopBeforeNextRead = true
        }.run()
        return store.day
    }

    private class Replay(var frame: Snap, val onTap: Replay.(Int) -> Unit = {}) : Phone {
        val taps = mutableListOf<Int>()
        val captures = mutableListOf<String>()
        var toast = ""
        var stopBeforeNextRead = false
        private var elapsed = 1L
        override val width = 1080
        override val height = 2400
        override fun snapshot(): Snap {
            if (stopBeforeNextRead) throw InterruptedException()
            return frame
        }
        override fun elapsedMs() = elapsed
        override fun delay(ms: Long) {
            elapsed += ms
            if (elapsed > 60_000) throw AssertionError("Unexpected long wait: $taps")
        }
        override fun tap(p: Pt) {
            taps.add(p.y)
            if (taps.size > 8) throw AssertionError("Too many taps: $taps")
            onTap(p.y)
        }
        override fun checkActive() {}
        override fun back(): Unit = throw InterruptedException()
        override fun lastToast() = toast
        override fun clearToast() { toast = "" }
        override fun save(name: String, content: String) { captures.add(name) }
        override fun foreground() = SHOPEE
        override fun screenOn() = true
        override fun locked() = false
        override fun launchShopee(initial: Boolean) = throw AssertionError("Unexpected launch")
        override fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, ms: Long) = throw AssertionError("Unexpected swipe")
    }

    companion object {
        private const val COIN = 200
        private const val BANNER = 300
        private const val WATCH = 550
        private const val WITHDRAW = 750
        private const val FIVE = 850
        private const val SUBMIT = 1000
        private const val CONFIRM = 1100

        private fun node(i: Int, id: String, text: String, y: Int = 0, end: Int = i + 1) =
            N(id, text, "", Rect(0, y - 10, 200, y + 10), false, i).also { it.end = end }

        private fun room(
            name: String = "主播",
            state: String = "領取",
            success: Boolean = false,
            risk: Boolean = false,
            result: String = if (success) "成功領取 0.35 Coins" else "",
        ) = Snap(listOf(
            node(0, "tv_anchor_name", name),
            node(1, "box_view_coin_streamer", "", end = 4),
            node(2, "tv_state_btn", state, COIN),
            node(3, "tv_coin_num", "0.35"),
            node(4, "tv_coin_claimed_content", result),
            node(5, "iv_banner", "", BANNER),
            node(6, "warning", if (risk) "不符合領取此獎勵資格" else ""),
        ), SHOPEE, "")

        private fun panel(balance: String?, watch: Boolean = false) = Snap(listOf(
            node(0, "", "待提領蝦幣數", 100),
            node(1, "", balance.orEmpty(), 150),
            node(2, "", "0.25", 500),
            node(3, "", if (watch) "領取" else "", WATCH),
            node(4, "", "提領", WITHDRAW),
            node(5, "", "30分鐘"),
            node(6, "", "90分鐘"),
        ), SHOPEE, "")

        private fun withdrawal(balance: String, confirm: Boolean = false) = Snap(listOf(
            node(0, "", "待提領蝦幣數：$balance"),
            node(1, "", "1.00", 800),
            node(2, "", "5.00", FIVE),
            node(3, "", "10.00", 900),
            node(4, "", "立即提領", SUBMIT),
            node(5, "", if (confirm) "確認" else "", CONFIRM),
        ), SHOPEE, "")
    }
}
