package tw.avianjay.autocoin

import android.app.Application
import android.graphics.Rect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class BotWheelTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()

    @Test
    fun completedWheelLeavesRoomBeforeClaimingLiveCoins() {
        val phone = RoomPhone(startOnList = true)
        val statuses = mutableListOf<String>()
        val store = runBot(phone, statuses = statuses)

        assertEquals(listOf("card", "wheel", "spin", "close"), phone.taps)
        assertEquals(1, store.day.wheelSpins)
        assertEquals(0, store.day.coinClaims)
        assertFalse(store.day.roomDone("主播"))
        assertTrue(AppLog.recent().any { "轉盤成功 +0.01｜主播｜今天還能轉 9 次" in it })
        assertTrue(statuses.contains("轉盤｜主播"))
        assertTrue(statuses.contains("轉盤｜已完成｜主播"))
        assertTrue(statuses.contains("等待退出直播間"))
    }

    @Test
    fun wheelOnlyVisitDoesNotMarkTheRoomDone() {
        val phone = RoomPhone(startOnList = true)
        val store = runBot(phone) {
            day.coinLimitHit = true
            day.watchDone = true
        }

        assertEquals(listOf("card", "wheel", "spin", "close"), phone.taps)
        assertTrue(store.day.room("主播").wheel)
        assertFalse(store.day.roomDone("主播"))
    }

    @Test
    fun cooldownAlsoAppliesToTheCurrentRoom() {
        val phone = RoomPhone()
        runBot(phone) {
            recordWheelUnavailable()
            recordWheelUnavailable()
        }

        assertEquals(listOf("coin"), phone.taps)
    }

    @Test
    fun hundredthConfirmedClaimEndsTheVisitWithoutWaitingForASecondTap() {
        val phone = RoomPhone(stopAfterFirstClaim = false)
        val store = runBot(phone) {
            day.coinClaims = 99
            day.wheelDone = true
            day.watchDone = true
            day.finalPanel = true
        }
        assertEquals(listOf("coin"), phone.taps)
        assertTrue(store.day.coinLimitHit)
        assertEquals(100, Store(app).day.coinClaims)
    }

    @Test
    fun successfulClaimSurvivesStoppingBeforeTheBalanceRead() {
        val phone = RoomPhone()
        val statuses = mutableListOf<String>()
        runBot(phone, statuses = statuses) { day.wheelDone = true }

        assertEquals(listOf("coin"), phone.taps)
        val saved = Store(app).day
        assertEquals(1, saved.coinClaims)
        assertEquals(0.35, saved.coinTotal, 0.001)
        assertEquals(1, Store(app).roomClaims("主播"))
        assertEquals(1, Store(app).beginOrResumeRoomVisit("主播"))
        val clickingStatus = statuses.indexOf("直播間｜正在點擊領取｜主播")
        val confirmingStatus = statuses.indexOf("直播間｜正在確認領取｜主播")
        val completedStatus = statuses.indexOf("直播間｜本輪 1 次 共 1 次｜主播")
        assertTrue(clickingStatus >= 0)
        assertTrue(confirmingStatus > clickingStatus)
        assertTrue(completedStatus > confirmingStatus)
        assertTrue(AppLog.recent().any { "領取結果：成功 +0.35（確認方式：成功提示）" in it })
    }

    @Test
    fun resumedRoomVisitIsReportedInTheConsole() {
        runBot(RoomPhone(), setup = {
            day.wheelDone = true
            recordRoomClaim(setOf("主播"), 0.6, visitKey = "主播")
        })

        assertTrue(AppLog.recent().any { "進房計數：恢復 主播 的本輪次數 1" in it })
    }

    @Test
    fun changedMaximumLogsRoomAndResetClaimPenaltyDuringScan() {
        runBot(RoomPhone(startOnList = true, cardName = "X變更主播"), setup = {
            day.wheelDone = true
            repeat(2) { recordRoomClaim(setOf("X變更主播"), 0.4) }
        })

        assertTrue(
            AppLog.recent().any {
                "領取懲罰次數歸零：X變更主播（最高 X 0.40 → 0.60；本波已領 2 次 → 0 次）" in it
            },
        )
    }

    @Test
    fun percentSignsInRoomNamesAreLiteralInTheSelectionMessage() {
        val name = "50% 折扣 %s %1\$d"
        val phone = RoomPhone(startOnList = true, cardName = name)
        val store = runBot(phone) { day.wheelDone = true }
        assertEquals(listOf("card", "coin"), phone.taps)
        assertEquals(1, store.day.coinClaims)
        assertTrue(AppLog.recent().any { "選擇 $name（" in it && "預估 " in it })
    }

    @Test
    fun officialEditorRoomUsesFixedClaimAmountAndMaximum() {
        val officialName = "蝦小編的店(官方)"
        val phone = RoomPhone(startOnList = true, cardName = officialName, cardMaxCoins = 0.1)
        val store = runBot(phone) { day.wheelDone = true }

        assertEquals(listOf("card", "coin"), phone.taps)
        assertEquals(0.3, store.day.coinTotal, 0.001)
        assertEquals(0.3, store.day.room("主播").coins, 0.001)
        assertEquals(1.8, store.roomMaxCoins(officialName) ?: 0.0, 0.001)
        assertEquals(1.8, store.roomMaxCoins("主播") ?: 0.0, 0.001)
        assertTrue(AppLog.recent().any { "估算最高 1.80（每次 0.30）" in it })
        assertTrue(AppLog.recent().any { "領取結果：成功 +0.30" in it })
    }

    @Test
    fun wheelIgnoresLimitTextInTheLiveChat() {
        val phone = RoomPhone(chat = "達到每日參與上限")
        val store = runBot(phone)

        assertEquals(listOf("wheel", "spin", "close"), phone.taps)
        assertFalse(store.day.wheelDone)
    }

    @Test
    fun wheelLimitToastLeavesRoomWithoutClaimingItsLiveCoins() {
        val phone = RoomPhone(wheelToast = "達到每日參與上限")
        val statuses = mutableListOf<String>()
        val store = runBot(phone, statuses = statuses)

        assertEquals(listOf("wheel", "close"), phone.taps)
        assertTrue(store.day.wheelDone)
        assertEquals(0, store.day.coinClaims)
        assertTrue(statuses.contains("等待退出直播間"))
    }

    @Test
    fun roomVisitStopsAtThreeClaimsDespiteDifferentHistoryForCardAndRoomNames() {
        val phone = RoomPhone(startOnList = true, cardName = "卡片主播", stopAfterFirstClaim = false)
        val statuses = mutableListOf<String>()
        val store = runBot(phone, statuses = statuses) {
            day.wheelDone = true
            repeat(3) { recordRoomClaim(setOf("卡片主播"), 0.6) }
            recordRoomClaim(setOf("主播"), 0.6, visitKey = "主播")
        }

        assertEquals(listOf("card", "coin", "coin", "coin"), phone.taps)
        assertEquals(3, store.day.coinClaims)
        assertTrue(statuses.contains("等待退出直播間"))
        assertEquals(3, Store(app).roomVisitClaims("主播"))
        assertTrue(statuses.contains("直播間｜本輪 0 次 共 1 次｜主播"))
        assertTrue(statuses.contains("直播間｜本輪 1 次 共 2 次｜主播"))
        assertTrue(statuses.contains("直播間｜本輪 2 次 共 3 次｜主播"))
        assertTrue(statuses.contains("直播間｜本輪 3 次 共 4 次｜主播"))
        val console = AppLog.recent()
        assertTrue(console.any { "掃描摘要：" in it && "1 間直播" in it })
        val selectionMessage = console.firstOrNull { "選房依據：蝦幣效率最高" in it }
        assertTrue(
            "Unexpected selection message: $selectionMessage",
            selectionMessage?.contains(
                "選房依據：蝦幣效率最高；候選前 1 間：\n${" ".repeat(28)}卡片主播(",
            ) == true && selectionMessage.contains("\n${" ".repeat(23)}選擇 卡片主播（"),
        )
        assertTrue(console.any { "進房計數：主播 開始新一輪，從 0 次計算" in it })
        assertTrue(console.any { "→ 進入直播間 卡片主播" in it && "目的：直播間蝦幣" in it })
        assertTrue(console.any { "← 離開直播間 " in it && "目的：" !in it })
    }

    @Test
    fun riskPromptAfterThirdClaimStopsBeforeLeavingTheRoom() {
        val phone = RoomPhone(stopAfterFirstClaim = false, riskAfterThirdClaim = true)
        val statuses = mutableListOf<String>()
        val store = runBot(phone, statuses = statuses) { day.wheelDone = true }

        assertEquals(3, store.day.coinClaims)
        assertTrue(phone.captures.any { it.endsWith("-risk.txt") })
        assertFalse(statuses.contains("等待退出直播間"))
    }

    private fun runBot(
        phone: RoomPhone,
        statuses: MutableList<String>? = null,
        setup: Store.() -> Unit = {},
    ): Store {
        app.getSharedPreferences("room_coin_records", android.content.Context.MODE_PRIVATE)
            .edit().clear().commit()
        AppLog.init(app)
        val store = Store(app)
        store.day.lastPanel = Long.MAX_VALUE
        store.observePending(0.0)
        store.setup()
        Bot(phone, store, Settings(app)) { status ->
            statuses?.add(status)
            if (status == "沒有合適的直播間，稍後再找" || status == "今天領完了，明天再來") {
                throw InterruptedException()
            }
        }.run()
        return store
    }

    private class RoomPhone(
        startOnList: Boolean = false,
        private val chat: String = "",
        private val wheelToast: String = "",
        private val cardName: String = "主播",
        private val cardMaxCoins: Double = 0.6,
        private val stopAfterFirstClaim: Boolean = true,
        private val riskAfterThirdClaim: Boolean = false,
    ) : Phone {
        override val width = 1080
        override val height = 2400
        val taps = mutableListOf<String>()
        val captures = mutableListOf<String>()
        private var screen = if (startOnList) Screen.EXPLORE else Screen.ROOM
        private var claimReads = 0
        private var coinTaps = 0
        private var toast = ""
        private var elapsed = 1L

        override fun elapsedMs() = elapsed
        override fun delay(ms: Long) {
            elapsed += ms
            if (elapsed > 120_000) throw AssertionError("Unexpected wait in $screen: $elapsed ms")
        }

        override fun snapshot(): Snap {
            val nodes = when (screen) {
                Screen.EXPLORE -> listOf(
                    node(0, "live_card_cover_0", end = 4, y = 200, height = 400),
                    node(1, "", "抽獎"),
                    node(2, "", "最多 $cardMaxCoins"),
                    node(3, "", cardName, y = 500),
                )
                Screen.ROOM -> {
                    val claimFrame = if (coinTaps == 0) -1 else claimReads++
                    if (stopAfterFirstClaim && claimFrame > 0) throw InterruptedException()
                    val claimed = claimFrame == 0
                    val coinState = if (claimFrame in 1..2) "00:01" else "領取"
                    val showRisk = riskAfterThirdClaim && coinTaps == 3 && claimFrame >= 3
                    listOf(
                        node(0, "tv_anchor_name", "主播"),
                        node(1, "box_view_lucky_draw", end = 3, y = 700),
                        node(2, "tv_state_btn", "參加"),
                        node(3, "box_view_coin_streamer", end = 6),
                        node(4, "tv_state_btn", coinState, y = 900),
                        node(5, "tv_coin_num", "0.35"),
                        node(6, "tv_coin_claimed_content", if (claimed) "成功領取 0.35 Coins" else ""),
                        node(7, "risk_prompt", if (showRisk) "偵測到風險活動" else ""),
                    )
                }
                Screen.WHEEL -> listOf(
                    node(0, "main_play_layout", end = 3),
                    node(1, "draw_title", "幸運轉盤"),
                    node(2, "iv_draw_light", y = 1100),
                    node(3, "public_screen_view", chat),
                    node(4, "ic_close", y = 1300),
                )
                Screen.WHEEL_RESULT -> listOf(
                    node(0, "fl_lucky_result"),
                    node(1, "tv_result", "你獲得 0.01 蝦幣！"),
                    node(2, "tv_more", "今天還有 9 次的抽獎機會。"),
                    node(3, "ic_close", y = 1300),
                )
                else -> throw AssertionError("Unexpected screen: $screen")
            }
            return Snap(nodes, SHOPEE, "")
        }

        override fun tap(p: Pt) {
            val action = when (p.y) {
                400 -> "card"
                710 -> "wheel"
                910 -> "coin"
                1110 -> "spin"
                1310 -> "close"
                else -> throw AssertionError("Unexpected tap: $p")
            }
            taps.add(action)
            when (action) {
                "card", "close" -> screen = Screen.ROOM
                "wheel" -> {
                    screen = Screen.WHEEL
                    toast = wheelToast
                }
                "spin" -> screen = Screen.WHEEL_RESULT
                "coin" -> {
                    coinTaps++
                    if (coinTaps > 3) throw AssertionError("The room visit exceeded three claims")
                    claimReads = 0
                }
            }
        }

        override fun lastToast() = toast
        override fun clearToast() { toast = "" }
        override fun checkActive() {}
        override fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, ms: Long) {}
        override fun foreground() = SHOPEE
        override fun screenOn() = true
        override fun locked() = false
        override fun back() = throw AssertionError("Unexpected back")
        override fun launchShopee(initial: Boolean) = throw AssertionError("Unexpected launch")
        override fun save(name: String, content: String) { captures.add(name) }
    }

    companion object {
        private fun node(
            index: Int,
            id: String,
            text: String = "",
            end: Int = index + 1,
            y: Int = 0,
            height: Int = 20,
        ) = N(id, text, "", Rect(0, y, 200, y + height), false, index).apply { this.end = end }
    }
}
