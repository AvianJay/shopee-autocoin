package tw.avianjay.autocoin

import android.os.SystemClock
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

// 主流程（對應電腦版 bot.py）：挑有蝦幣的直播間、待著領取、轉盤、定時開面板領觀看任務與提領。

/** Bot 需要手機提供的操作，由無障礙服務實作。 */
interface Phone {
    val width: Int
    val height: Int
    fun checkActive()
    fun elapsedMs(): Long = SystemClock.elapsedRealtime()
    fun delay(ms: Long) = Thread.sleep(ms)
    fun snapshot(): Snap
    fun tap(p: Pt)
    fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, ms: Long = 400)
    fun back()
    fun foreground(): String
    fun screenOn(): Boolean
    fun locked(): Boolean
    fun launchShopee(initial: Boolean = false)
    fun lastToast(): String
    fun clearToast()
    fun save(name: String, content: String)
}

class StopBot(msg: String) : Exception(msg)
class AppInBackground : Exception()

internal fun roomPurposeLabel(purpose: String): String = when (purpose) {
    "wheel" -> "轉盤"
    "coins" -> "直播間蝦幣"
    "watch" -> "觀看任務"
    else -> purpose
}

// App 內的提示文字（取自 APK 的 zh-rTW 字串）
private val MSG_RISK = listOf("不符合領取此獎勵資格", "偵測到風險活動", "您已達多裝置使用上限", "已達裝置數限制")
internal fun riskMessage(text: String): String? = MSG_RISK.firstOrNull { it in text }
private val MSG_DAILY_LIMIT = listOf("已超過今天領取的次數限制", "您已達領取上限")
private val MSG_ROOM_DONE = listOf("直播蝦幣已全部發放")
private val MSG_WHEEL_LIMIT = listOf("達到每日參與上限", "達到每日上限")
private val CONFIRM_TEXTS = setOf("確認", "確定", "確認提領")
private val WATCH_MINUTES = Regex("""(\d{1,3})分鐘""")
private val WITHDRAW_OPTION = Regex("""(\d{1,8})\.00""")

private val REASONS = mapOf(
    "no_coins" to "沒有直播間蝦幣",
    "room_done" to "這場的蝦幣發完了",
    "daily_limit" to "今天的直播間蝦幣次數用完了",
    "timeout" to "待太久了",
    "watched" to "觀看任務在這間已累計 10 分鐘",
    "wheel_checked" to "轉盤處理完了",
    "wheel_completed" to "轉盤完成，離開直播間重新選擇",
    "claim_batch" to "本次已領滿 3 次，尋找效率更高的直播間",
    "claim_unknown" to "無法確認本次領取狀態，避免重複點擊",
    "lost" to "畫面跑掉了",
    "switched" to "直播間被換掉了",
)
// 因為這些原因離開的直播間，今天就不再進去
private val DONE_REASONS = setOf("no_coins", "room_done", "timeout", "watched", "claim_unknown")
private val STAMP = DateTimeFormatter.ofPattern("MMdd-HHmmss")
private val EVENT_STAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
private const val STATUS_REFRESH_SECONDS = 10
private const val OFFICIAL_EDITOR_ROOM = "蝦小編的店(官方)"
private const val OFFICIAL_EDITOR_MAX_COINS = 1.8
private const val OFFICIAL_EDITOR_CLAIM_COINS = 0.3

private fun isOfficialEditorRoom(name: String?): Boolean = name?.trim() == OFFICIAL_EDITOR_ROOM

private fun isOfficialEditorRoom(card: Card): Boolean =
    isOfficialEditorRoom(card.key) || isOfficialEditorRoom(card.streamer) || isOfficialEditorRoom(card.title)

private fun effectiveMaxCoins(card: Card): Double? =
    if (isOfficialEditorRoom(card)) OFFICIAL_EDITOR_MAX_COINS else card.maxCoins

private fun Double.coins() = "%.2f".format(Locale.ROOT, this)

private fun cardMaxLabel(card: Card): String =
    if (isOfficialEditorRoom(card)) {
        "估算最高 1.80（每次 0.30）"
    } else {
        card.maxCoins?.let { "最高 ${it.coins()}" } ?: "最高未知"
    }

private fun cardEntryBadge(card: Card): String =
    if (isOfficialEditorRoom(card)) {
        "估算 1.8（0.3/次）"
    } else {
        card.maxCoins?.let { "最多 ${it.coins().trimEnd('0').trimEnd('.')}" }
            ?: if (card.lottery) "抽獎" else "-"
    }

internal fun coinRoomEfficiency(
    maxCoins: Double,
    claims: Int,
    initialWaitMinutes: Double = 6.0,
    switchSeconds: Int = 25,
): Double {
    val reward = maxCoins / 6.0
    val waitMinutes = initialWaitMinutes + claims.coerceAtLeast(0)
    return reward / (waitMinutes + switchSeconds / 60.0)
}

internal data class RankedRoom(val card: Card, val efficiency: Double)

/** 只保留紀錄要顯示的前三名；相同分數依原掃描順序，第一名即實際選擇。 */
internal fun rankCoinRooms(
    cards: Collection<Card>,
    claimsFor: (String) -> Int,
    minCoins: Double,
    initialWaitMinutes: Double,
    switchSeconds: Int,
): List<RankedRoom> {
    val best = ArrayList<RankedRoom>(3)
    for (card in cards) {
        val max = effectiveMaxCoins(card) ?: continue
        if (!max.isFinite() || max < minCoins || card.key.isBlank()) continue
        val rate = coinRoomEfficiency(max, claimsFor(card.key), initialWaitMinutes, switchSeconds)
        var index = 0
        while (index < best.size && best[index].efficiency >= rate) index++
        if (index >= 3) continue
        if (best.size == 3) best.removeAt(2)
        best.add(index, RankedRoom(card, rate))
    }
    return best
}

private fun roomChoiceMessage(ranked: List<RankedRoom>, totalClaims: (String) -> Int): String {
    val indent = " ".repeat(28)
    val candidates = ranked.joinToString("；\n$indent") { (card, rate) ->
        "${card.key}(${cardMaxLabel(card)}，共領 ${totalClaims(card.key)} 次，效率 ${"%.4f".format(Locale.ROOT, rate)}/分)"
    }
    val (selected, rate) = ranked.first()
    // 只格式化數字，房名含「50%」等符號也不能變成格式字串。
    return "選房依據：蝦幣效率最高；候選前 ${ranked.size} 間：\n$indent$candidates。\n" +
        "${" ".repeat(23)}選擇 ${selected.key}（${cardMaxLabel(selected)}，共領 ${totalClaims(selected.key)} 次，" +
        "預估 ${"%.4f".format(Locale.ROOT, rate)} 蝦幣/分）"
}

private fun round2(v: Double) = (v * 100).roundToInt() / 100.0

class Bot(
    private val phone: Phone,
    private val store: Store,
    private val cfg: Settings,
    private val status: (String) -> Unit,
) {
    private val day get() = store.day
    private val rainSeen = HashSet<String>()

    // 原本在 1080x2400 上量的座標，換算成目前螢幕
    private fun x(v: Int) = v * phone.width / 1080
    private fun y(v: Int) = v * phone.height / 2400

    // ---------------- 基本工具 ----------------
    // 持久化的時間點使用日曆時鐘；單次操作的逾時使用不受校時影響的單調時鐘。
    private fun now() = System.currentTimeMillis()
    private fun sleep(ms: Long) {
        phone.checkActive()
        phone.delay(Jitter.ms(ms))
        phone.checkActive()
    }

    // 每個直播間用不同的上限，避免「每次都剛好待 10.5 分鐘」這種固定週期指紋
    private val roomCaps = HashMap<String, Double>()
    private var forceExploreNextCycle = false
    private fun roomCap(key: String, base: Double, pct: Double = 0.25): Double =
        roomCaps.getOrPut("$key@$base") { Jitter.up(base, pct) }

    /** 不只領取時檢查：初次開面板、轉盤及確認頁也可能出現風險提示。 */
    private fun snapshot(): Snap {
        val snap = phone.snapshot()
        if (snap.pkg != SHOPEE) throw AppInBackground()
        val toast = phone.lastToast()
        val risk = riskMessage(toast) ?: snap.labels.firstNotNullOfOrNull { riskMessage(it.text) }
        if (risk != null) {
            capture("risk", snap)
            throw StopBot("蝦皮回報「$risk」，為了帳號安全先停止")
        }
        return snap
    }

    private fun look(): Pair<Screen, Snap> {
        val s = snapshot()
        val screen = detect(s)
        if (screen == Screen.HOME || screen == Screen.VIDEO_TAB || screen == Screen.LIVE_PREVIEW) {
            store.endRoomVisit()
        }
        return screen to s
    }

    private fun waitFor(wanted: Set<Screen>, timeoutMs: Long = 10_000): Pair<Screen, Snap> {
        val deadline = phone.elapsedMs() + timeoutMs
        while (true) {
            val cur = look()
            if (cur.first in wanted || phone.elapsedMs() >= deadline) return cur
            sleep(700)
        }
    }

    /** 存下目前畫面的 UI 樹（文字版），之後分析沒看過的狀態用。 */
    private fun capture(tag: String, s: Snap?) {
        try {
            val snap = s ?: snapshot()
            phone.save("${LocalDateTime.now().format(STAMP)}-${tag.replace(Regex("""[^\w.-]+"""), "_")}.txt", snap.dump())
        } catch (e: Exception) {
            if (e is InterruptedException || e is StopBot || e is AppInBackground) throw e
            AppLog.d("存畫面失敗：$e")
        }
    }

    /** 回傳 daily_limit / room_done / 空字串。 */
    private fun checkMessages(s: Snap, toast: String = ""): String {
        fun hit(keys: List<String>) = keys.firstOrNull { it in toast }
            ?: s.labels.firstNotNullOfOrNull { node -> keys.firstOrNull { it in node.text } }
        hit(MSG_DAILY_LIMIT)?.let {
            if (!day.coinLimitHit) {
                AppLog.i("直播間蝦幣今天的次數用完了（$it）")
                day.coinLimitHit = true
                store.save()
            }
            return "daily_limit"
        }
        return if (hit(MSG_ROOM_DONE) != null) "room_done" else ""
    }

    // ---------------- 等使用者回到蝦皮，不搶走其他 App 的前景 ----------------
    private fun ensureApp() {
        var waiting = ""
        while (true) {
            phone.checkActive()
            if (!phone.screenOn() || phone.locked()) {
                if (waiting != "screen") {
                    AppLog.w("螢幕關著或鎖定中，等解鎖…")
                    waiting = "screen"
                }
                status("等待解鎖")
                sleep(15_000)
                continue
            }
            val pkg = phone.foreground()
            if (pkg == SHOPEE) {
                if (waiting.isNotEmpty()) AppLog.i("蝦皮回到前景，繼續")
                return
            }
            if (waiting != pkg) {
                AppLog.i("前景是 $pkg，可能有人在用手機，等它結束…")
                waiting = pkg
            }
            status("已暫停，請切回蝦皮繼續")
            sleep(2000)
        }
    }

    // ---------------- 導航 ----------------
    private fun closeOverlay(s: Snap) {
        val btn = s.id("ic_close")
        if (btn != null) phone.tap(btn.center) else phone.back()
    }

    private fun closeExplore(s: Snap) {
        val btn = s.id("collapse_icon")
        if (btn != null) phone.tap(btn.center) else phone.back()
    }

    /** 不管現在在哪，回到某個直播間。 */
    private fun goLive(): Snap {
        repeat(2) {
            var last: Snap? = null
            for (i in 0 until 10) {
                val (scr, s) = look()
                last = s
                if (scr == Screen.ROOM) return s
                AppLog.d("goLive：目前在${scr.label}")
                when (scr) {
                    Screen.LIVE_PREVIEW -> phone.swipe(x(540), y(1800), x(540), y(600), 300)
                    Screen.VIDEO_TAB -> s.desc("click 1 tab")?.let { phone.tap(it.center) }
                    Screen.HOME -> s.desc("tab_bar_button_video_and_live")?.let { phone.tap(it.center) }
                    Screen.EXPLORE -> closeExplore(s)
                    Screen.WHEEL, Screen.WHEEL_RESULT -> closeOverlay(s)
                    Screen.FOLLOW_DIALOG -> s.id("tv_cancel")?.let { phone.tap(it.center) }
                    Screen.OTHER_APP -> ensureApp()
                    else -> phone.back()
                }
                sleep(2500)
            }
            AppLog.w("一直回不到直播間，重新打開蝦皮")
            capture("lost", last)
            phone.launchShopee()
            sleep(10_000)
            ensureApp()
        }
        throw IllegalStateException("回不到直播間")
    }

    /** 收掉蓋在直播間上面的東西（轉盤、面板、提領頁…）。回不到直播間就回傳 false。 */
    private fun backToRoom(scr0: Screen, s0: Snap): Boolean {
        var scr = scr0
        var s = s0
        repeat(4) {
            when (scr) {
                Screen.ROOM -> return true
                Screen.WHEEL, Screen.WHEEL_RESULT -> closeOverlay(s)
                Screen.FOLLOW_DIALOG -> s.id("tv_cancel")?.let { phone.tap(it.center) }
                Screen.PANEL, Screen.WITHDRAW, Screen.WEB, Screen.UNKNOWN -> {
                    if (scr == Screen.UNKNOWN) capture("unknown", s)
                    phone.back()
                }
                Screen.OTHER_APP -> ensureApp()
                else -> return false
            }
            sleep(2000)
            val cur = look()
            scr = cur.first
            s = cur.second
        }
        return scr == Screen.ROOM
    }

    /** 打開直播間右上角的「看更多」列表。 */
    private fun openExplore(): Snap? {
        repeat(3) {
            var (scr, s) = look()
            if (scr != Screen.EXPLORE) {
                if (scr != Screen.ROOM) s = goLive()
                val r = readRoom(s)
                when {
                    r.explore != null -> phone.tap(r.explore)
                    r.close != null -> {  // 沒有「看更多」的獨立直播間，先關掉
                        phone.tap(r.close)
                        sleep(2500)
                        return@repeat
                    }
                    else -> {
                        AppLog.w("直播間沒有「看更多」")
                        capture("no-explore", s)
                        return null
                    }
                }
                val cur = waitFor(setOf(Screen.EXPLORE), 8000)
                if (cur.first != Screen.EXPLORE) return@repeat
                sleep(2000)  // 廣告彈窗通常晚一點才出來
                s = snapshot()
            }
            if (dismissPopup(s)) {
                sleep(1000)
                s = snapshot()
            }
            return s
        }
        return null
    }

    /** 「看更多」列表上偶爾蓋著廣告：一張大圖＋下面一個小關閉鈕，兩者都沒有文字或 ID。 */
    private fun dismissPopup(s: Snap): Boolean {
        val bare = s.nodes.filter { it.clickable && it.rid.isEmpty() && it.text.isEmpty() && it.desc.isEmpty() }
        val big = bare.firstOrNull { it.width > x(600) && it.height > y(700) } ?: return false
        val close = bare.firstOrNull {
            it.width in x(60)..x(150) && it.height in x(60)..x(150) && it.bounds.top >= big.bounds.bottom - 30
        } ?: return false
        AppLog.i("關掉廣告彈窗")
        phone.tap(close.center)
        return true
    }

    private fun scrollTop(s0: Snap): Snap {
        var s = s0
        repeat(cfg.explorePages + 3) {
            if (readCards(s).any { it.rid == "live_card_cover_0" }) return s
            phone.swipe(x(590), y(700), x(590), y(2000), 300)
            sleep(800)
            s = snapshot()
        }
        return s
    }

    /** 往下捲「看更多」列表，收集卡片（rid → Card）。 */
    private fun scan(s0: Snap): Map<String, Card> {
        var s = s0
        val cards = LinkedHashMap<String, Card>()
        var scannedPages = 0
        var swipes = 0
        for (page in 0..cfg.explorePages) {
            scannedPages++
            var new = 0
            for (c in readCards(s)) {
                if (c.key.isEmpty()) continue
                val old = cards[c.rid]
                if (old == null) new++
                // 卡片露出越多資訊越完整（標題、直播主）
                if (old == null || c.height > old.height) cards[c.rid] = c
            }
            if (page == cfg.explorePages || (page > 0 && new == 0)) break
            phone.swipe(x(590), y(1900), x(590), y(700), 500)
            swipes++
            sleep(1200)
            s = snapshot()
        }
        val coinRooms = cards.values.count { (effectiveMaxCoins(it) ?: 0.0) >= cfg.minRoomCoins }
        val wheelRooms = cards.values.count { it.lottery }
        AppLog.i(
            "掃描摘要：${cards.size} 間直播、符合蝦幣門檻 $coinRooms 間、標記轉盤 $wheelRooms 間；" +
                "掃描 $scannedPages 頁、下滑 $swipes 次",
        )
        return cards
    }

    /** 挑下一間：轉盤優先；直播間蝦幣依下一筆預期收益率排序；最後累積觀看任務。 */
    private fun choose(cards: Map<String, Card>): Pair<Card?, String> {
        val day = this.day
        val rooms = cards.values.distinctBy { it.key }
        observeRoomMaxes(rooms.associate { it.key to effectiveMaxCoins(it) })
        val fresh = rooms.filterNot { day.roomDone(it.key) }
        if (day.canTryWheel(now())) {
            fresh.firstOrNull { it.lottery && !day.flag(it.key) { r -> r.wheel } }?.let {
                AppLog.i("選房依據：轉盤優先，選擇 ${it.key}（${cardMaxLabel(it)}）")
                status("找直播間中｜尋找轉盤")
                return it to (if (day.coinLimitHit) "wheel" else "coins")
            }
        }
        if (!day.coinLimitHit) {
            val ranked = rankCoinRooms(
                fresh,
                claimsFor = store::roomClaims,
                minCoins = cfg.minRoomCoins,
                initialWaitMinutes = cfg.roomInitialWaitMinutes,
                switchSeconds = cfg.roomSwitchSeconds,
            )
            if (ranked.isNotEmpty()) {
                AppLog.i(roomChoiceMessage(ranked, store::roomTotalClaims))
                status("找直播間中｜尋找直播間蝦幣")
                return ranked.first().card to "coins"
            }
        }
        if (!day.watchDone) {
            fresh.firstOrNull { !day.flag(it.key) { r -> r.watched } }?.let {
                AppLog.i("選房依據：沒有可領蝦幣目標，選擇尚未完成觀看任務的 ${it.key}")
                status("找直播間中｜尋找任務")
                return it to "watch"
            }
        }
        AppLog.i("選房結果：沒有可執行目標（掃描 ${cards.size} 間，未完成 ${fresh.size} 間）")
        status("找直播間中｜沒有可執行目標")
        return null to ""
    }

    private fun observeRoomMaxes(maxima: Map<String, Double?>) {
        val resets = store.observeRoomMaxes(maxima)
        for ((key, before, after, previousClaims) in resets) {
            day.room(key).done = false
            AppLog.i(
                "領取懲罰次數歸零：$key（最高 X ${before.coins()} → ${after.coins()}；" +
                    "本波已領 $previousClaims 次 → 0 次）",
            )
        }
        if (resets.isNotEmpty()) store.save()
    }

    /** 捲回那張卡片並點進去。 */
    private fun enter(card: Card): Snap? {
        repeat(cfg.explorePages * 2 + 2) {
            val s = snapshot()
            val hit = readCards(s).firstOrNull { it.rid == card.rid && it.height >= y(300) }
            if (hit != null) {
                if (!card.matchesRoom(hit)) {
                    AppLog.w("列表卡片已變更，取消進入 ${card.key}")
                    return null
                }
                phone.tap(hit.center)
                val (scr, room) = waitFor(setOf(Screen.ROOM), 15_000)
                if (scr != Screen.ROOM) return null
                // 從列表進房會重新倒數，即使點回同一個直播間。
                store.endRoomVisit()
                return room
            }
            phone.swipe(x(590), y(800), x(590), y(1700), 500)  // 往回捲
            sleep(1000)
        }
        AppLog.w("列表裡找不到 ${card.key}")
        return null
    }

    private fun pick(): Pair<Card?, String> {
        val day = this.day
        val target = when {
            day.canTryWheel(now()) -> "轉盤"
            !day.coinLimitHit -> "直播間蝦幣"
            !day.watchDone -> "任務"
            else -> "可用目標"
        }
        status("找直播間中｜尋找$target")
        val s = openExplore() ?: return null to ""
        val cards = scan(scrollTop(s))
        val (card, purpose) = choose(cards)
        if (card == null) {
            closeExplore(snapshot())
            return null to ""
        }
        val badge = cardEntryBadge(card)
        if (enter(card) == null) return null to ""
        AppLog.i("→ 進入直播間 ${card.key}（$badge，${card.viewers} 人在看）目的：${roomPurposeLabel(purpose)}")
        return card to purpose
    }

    /** 離開目前的直播間。獨立直播間按 X；首頁直播分頁裡那間不用關，下次直接開「看更多」。 */
    private fun leave() {
        status("等待退出直播間")
        val (scr, s) = look()
        if (scr == Screen.ROOM) {
            readRoom(s).close?.let {
                phone.tap(it)
                sleep(2500)
            }
        }
    }

    // ---------------- 待在直播間 ----------------
    /** 待在目前的直播間直到該走了。purpose：coins / wheel / watch。回傳（原因, 直播主）。 */
    private fun stay(purpose: String, card: Card? = null): Pair<String, String> {
        val start = phone.elapsedMs()
        var coinMissing = 0L
        var oddState = 0L
        var watchStuck = 0L
        var unidentifiedSince = 0L
        var wheelChecked = false
        var lastWheel = ""
        var key = ""
        var roomKeys = emptySet<String>()
        var maxCoins = card?.maxCoins
        var official = card?.let { isOfficialEditorRoom(it) } == true
        while (true) {
            val (scr, s) = look()
            if (scr != Screen.ROOM) {
                if (!backToRoom(scr, s)) return "lost" to key
                continue
            }
            val r = readRoom(s)
            if (key.isNotEmpty() && r.key.isNotEmpty() && r.key != key) {
                store.endRoomVisit()
                return "switched" to key
            }
            val day = this.day
            if (key.isEmpty() && r.key.isNotBlank()) {
                AppLog.d("進房：${r.key}｜直播間蝦幣 ${r.coin.coin} ${r.coin.state.ifEmpty { "-" }}｜轉盤 '${r.wheel}'｜紅包雨 ${r.rains.ifEmpty { "-" }}")
                key = r.key
                val hadActiveVisit = store.hasActiveRoomVisit(key)
                val visitClaims = store.beginOrResumeRoomVisit(key)
                AppLog.i(
                    if (hadActiveVisit) {
                        "進房計數：恢復 ${key} 的本輪次數 $visitClaims"
                    } else {
                        "進房計數：${key} 開始新一輪，從 0 次計算"
                    },
                )
                roomKeys = setOfNotNull(key, card?.key?.takeIf { it.isNotBlank() })
                official = official || isOfficialEditorRoom(key)
                if (official) maxCoins = OFFICIAL_EDITOR_MAX_COINS
                observeRoomMaxes(roomKeys.associateWith { maxCoins })
            } else if (r.wheel != lastWheel) {
                AppLog.d("轉盤狀態：'$lastWheel' → '${r.wheel}'")
            }
            lastWheel = r.wheel
            val verdict = checkMessages(s)
            if (verdict == "room_done" || (verdict == "daily_limit" && purpose == "coins")) return verdict to key
            if (purpose == "coins" && day.coinLimitHit) return "daily_limit" to key
            if (r.key.isBlank()) {
                if (unidentifiedSince == 0L) unidentifiedSince = phone.elapsedMs()
                if (phone.elapsedMs() - unidentifiedSince > 30_000L) return "lost" to key
                sleep(1000)
                continue
            }
            unidentifiedSince = 0L
            val visitClaims = store.roomVisitClaims(key)
            if (purpose == "coins" && visitClaims >= cfg.roomClaimsPerVisit) return "claim_batch" to key

            // 幸運轉盤：每間一次，每天 10 次。「已參加」只代表關注過，不代表轉過
            if (!wheelChecked && day.canTryWheel(now())) {
                val hasWheel = r.wheel == "參加" || r.wheel == "已參加"
                if ((hasWheel || card?.lottery == true) && roomKeys.none { day.flag(it) { stat -> stat.wheel } }) {
                    wheelChecked = true
                    val settled = hasWheel && playWheel(r)
                    for (roomKey in roomKeys) day.room(roomKey).wheel = true
                    if (settled || day.wheelDone) {
                        day.wheelUnavailableCount = 0
                        store.save()
                    } else {
                        store.recordWheelUnavailable()
                    }
                    if (settled) return "wheel_completed" to key
                    return "wheel_checked" to key
                }
            }
            if (purpose == "wheel") return "wheel_checked" to key

            if (r.rains.isNotEmpty()) observeRain(r, s)

            // 觀看任務到點會自己領，卡在「領取」太久才幫忙按
            if (r.watch.claimable) {
                if (watchStuck == 0L) watchStuck = phone.elapsedMs()
                if (phone.elapsedMs() - watchStuck > 15_000) {
                    r.watch.button?.let { phone.tap(it) }
                    watchStuck = 0L
                    sleep(1000)
                    continue // 點擊後不可再依照舊畫面發出第二次操作。
                }
            } else {
                watchStuck = 0L
            }
            if (r.watch.state == "明天再來" && !day.watchDone) {
                AppLog.i("觀看任務今天做完了")
                day.watchDone = true
                store.save()
            }

            if (panelDue()) {
                panelTasks()
                continue
            }

            val elapsed = phone.elapsedMs() - start
            if (elapsed > roomCap(key, cfg.maxRoomMinutes) * 60_000) return "timeout" to key
            if (purpose == "watch") {
                if (elapsed > roomCap(key, cfg.watchRoomMinutes) * 60_000) return "watched" to key
                status("任務｜${key.take(12)}")
                sleep(STATUS_REFRESH_SECONDS * 1000L)
                continue
            }

            // 直播間蝦幣
            if (!r.coin.present) {
                if (coinMissing == 0L) coinMissing = phone.elapsedMs()
                if (phone.elapsedMs() - coinMissing > cfg.noCoinGraceMs) return "no_coins" to key
                sleep(3000)
                continue
            }
            coinMissing = 0L
            status(liveCoinStatus(key, visitClaims))
            if (r.coin.claimable) {
                if (r.claimSucceeded) {
                    sleep(1000)  // 上一次的成功提示還在，按鈕還沒換掉
                } else {
                    claim(r, key, roomKeys, maxCoins, official)?.let { return it to key }
                }
                continue
            }
            val secs = r.coin.seconds
            if (secs == null) {
                if (oddState == 0L) oddState = phone.elapsedMs()
                if (phone.elapsedMs() - oddState > 30_000) {
                    capture("coin-${r.coin.state}", s)
                    return "coin_state:${r.coin.state}" to key
                }
                sleep(3000)
                continue
            }
            oddState = 0L
            var nap = secs - Jitter.int(1, 6)  // 不要每次都剛好提前 2 秒醒
            for (state in r.rains.values) countdown(state)?.let { nap = minOf(nap, it - 2) }  // 紅包雨快開始時要醒著
            sleep(nap.coerceIn(1, STATUS_REFRESH_SECONDS) * 1000L)
        }
    }

    private fun liveCoinStatus(key: String, visitClaims: Int): String =
        "直播間｜本輪 $visitClaims 次 共 ${store.roomTotalClaims(key)} 次｜${key.take(12)}"

    /** 回傳必須離房的原因。Toast 可能只出現一次，不可等下一張快照再次判斷。 */
    private fun claim(
        r: Room,
        key: String,
        roomKeys: Set<String>,
        maxCoins: Double?,
        officialEditorRoom: Boolean,
    ): String? {
        val button = r.coin.button
        if (button == null) {
            AppLog.w("領取結果：無法點擊 $key，畫面沒有領取按鈕")
            return "claim_unknown"
        }
        status("直播間｜正在點擊領取｜${key.take(12)}")
        val before = r.coin.coin ?: 0.0
        phone.clearToast()
        phone.tap(button)
        status("直播間｜正在確認領取｜${key.take(12)}")
        val confirmation: String
        val amount: Double
        val deadline = phone.elapsedMs() + 8000
        while (true) {
            val s = snapshot()
            val current = readRoom(s)
            if (current.key.isNotEmpty() && current.key != key) {
                AppLog.w("領取結果：確認期間房間從 $key 切換為 ${current.key}，取消記帳")
                store.endRoomVisit()
                return "switched"
            }
            if (current.key == key && current.claimSucceeded) {
                amount = num(current.claimed) ?: before
                confirmation = "成功提示"
                break
            }
            val verdict = checkMessages(s, phone.lastToast())
            if (verdict.isNotEmpty()) {
                AppLog.i("領取結果：未成功，${REASONS[verdict] ?: verdict}")
                return verdict
            }
            if (phone.elapsedMs() >= deadline) {
                if (current.key == key && (current.coin.seconds ?: 0) > 120) {
                    amount = before
                    confirmation = "倒數重新開始"
                    break
                }
                AppLog.w("領取結果：逾時且未確認成功（目前顯示：${current.coin.state.ifEmpty { "不見了" }}）")
                capture("claim-unknown", s)
                return "claim_unknown"
            }
            sleep(300)
        }
        val day = this.day
        val creditedAmount = if (officialEditorRoom) OFFICIAL_EDITOR_CLAIM_COINS else amount
        val room = day.room(key)
        room.coins = round2(room.coins + creditedAmount)
        store.recordRoomClaim(roomKeys, maxCoins, visitKey = key)
        day.coinClaims++
        day.coinTotal = round2(day.coinTotal + creditedAmount)
        store.save()
        val visitClaims = store.roomVisitClaims(key)
        status(liveCoinStatus(key, visitClaims))
        AppLog.i(
            "領取結果：成功 +%.2f（確認方式：%s）｜%s 本輪第 %d 次、今天第 %d 次，共 %.2f".format(
                Locale.ROOT,
                creditedAmount,
                if (officialEditorRoom) "$confirmation，金額估算" else confirmation,
                key,
                visitClaims,
                day.coinClaims,
                day.coinTotal,
            ),
        )
        if (day.coinLimitHit) return "daily_limit"
        pendingAmount(snapshot())?.let { store.observePending(it, "live") }
        // 成功提示出來時按鈕常常還停在「領取」；等它換掉再走，免得又按一次
        //（那個位置按下去會打開任務獎勵面板）
        for (i in 0 until 10) {
            sleep(800)
            if (!readRoom(snapshot()).coin.claimable) return null
        }
        return "claim_unknown"
    }

    /** 轉這間的幸運轉盤。看到結果（這次轉的或之前轉過的）就回傳 true。 */
    private fun playWheel(r: Room): Boolean {
        val key = r.key
        status("轉盤｜${key.take(12)}")
        phone.clearToast()
        r.wheelButton?.let { phone.tap(it) }
        var cur = waitFor(setOf(Screen.WHEEL, Screen.WHEEL_RESULT), 6000)
        var spins = 0
        for (i in 0 until 6) {
            val (scr, s) = cur
            if (scr == Screen.WHEEL_RESULT) {
                wheelResult(s, key)
                return true
            }
            if (wheelLimitReached(scr, s)) {
                wheelExhausted()
                break
            }
            if (scr == Screen.FOLLOW_DIALOG) {
                AppLog.i("轉盤限粉絲，關注 $key")
                s.id("tv_confirm")?.let { phone.tap(it.center) }
                // 對話框關掉後它的空殼視窗會擋一陣子，期間讀不到底下的轉盤（轉盤其實還開著）
                cur = waitFor(setOf(Screen.WHEEL, Screen.WHEEL_RESULT), 8000)
                if (cur.first == Screen.UNKNOWN) cur = Screen.WHEEL to cur.second
                continue
            }
            if (scr != Screen.WHEEL || spins >= 3) break
            // 「開始」沒有獨立節點，按轉盤正中央
            phone.clearToast()
            phone.tap(s.id("iv_draw_light")?.center ?: Pt(x(540), y(1100)))
            spins++
            cur = waitFor(setOf(Screen.WHEEL_RESULT, Screen.FOLLOW_DIALOG), 12_000)
        }
        AppLog.i("轉盤沒有結果（可能還沒開始或已結束）")
        capture("wheel-unknown", cur.second)
        if (cur.first != Screen.ROOM) closeOverlay(cur.second)
        return false
    }

    private fun wheelResult(s: Snap, key: String) {
        val text = s.id("tv_result")?.text ?: ""
        val amount = if ("獲得" in text) num(text) else null
        val left = num(s.id("tv_more")?.text)
        val day = this.day
        val room = day.room(key)
        day.wheelCooldownUntil = now() + cfg.wheelCooldownMs
        // 每間只能轉一次，第一次看到結果就記帳（按「關注」時可能就直接轉了，當下讀不到結果）
        if (amount != null && !room.wheelGot) {
            room.wheelGot = true
            day.wheelSpins++
            day.wheelTotal = round2(day.wheelTotal + amount)
            AppLog.i("轉盤成功 +${amount.coins()}｜$key｜今天還能轉 ${left?.toInt()?.toString() ?: "?"} 次")
        } else if (text.isNotEmpty()) {
            AppLog.i("轉盤：$text")
        }
        AppLog.i("轉盤完成，冷卻 ${cfg.wheelCooldownMs / 60_000} 分鐘後再尋找")
        if (left == 0.0 || MSG_WHEEL_LIMIT.any { it in text }) wheelExhausted()
        store.save()
        status("轉盤｜已完成｜${key.take(12)}")
        closeOverlay(s)
        pendingAmount(snapshot())?.let { store.observePending(it, "wheel") }
    }

    /** 轉盤達上限可能只透過 Toast 回報，不一定會出現在目前畫面的節點樹。 */
    private fun wheelLimitReached(screen: Screen, s: Snap): Boolean {
        val toast = phone.lastToast()
        if (MSG_WHEEL_LIMIT.any { it in toast }) return true
        if (screen != Screen.WHEEL) return false
        val wheel = s.id("main_play_layout") ?: return false
        if (s.texts(wheel).any { text -> MSG_WHEEL_LIMIT.any { it in text } }) return true
        return num(s.find(wheel, "tv_more")?.text) == 0.0
    }

    private fun wheelExhausted() {
        if (!day.wheelDone) {
            AppLog.i("轉盤今天的次數用完了")
            day.wheelDone = true
            store.save()
        }
    }

    /** 紅包雨還沒實際遇過，先把畫面存下來，之後再補玩法。 */
    private fun observeRain(r: Room, s: Snap) {
        for ((name, state) in r.rains) {
            val started = state.isNotEmpty() && countdown(state) == null
            val tag = "${r.key}|$name|${if (started) "start" else "seen"}"
            if (!rainSeen.add(tag)) continue
            val label = if (name == "luck_rain") "寵粉紅包雨" else "蝦皮紅包雨"
            AppLog.i("發現$label（${r.key}）：${state.ifEmpty { "沒有倒數文字" }}")
            capture("rain-$name", s)
            if (started) {  // 連拍幾張，記錄開始後的樣子
                for (i in 0 until 8) {
                    sleep(1000)
                    capture("rain-$name-$i", null)
                }
            }
        }
    }

    // ---------------- 任務獎勵面板 ----------------
    private fun panelDue(): Boolean {
        // 門檻每個週期只抽一次，避免「每跑一圈都重抽」而提早觸發
        val base = (cfg.panelEveryMinutes * 60_000).toLong()
        if (panelKey != day.lastPanel) {
            panelKey = day.lastPanel
            panelThresholdMs = Jitter.ms(base, 0.25)
        }
        if (now() - day.lastPanel > panelThresholdMs) return true
        // 觀看任務的蝦幣要當天領，23:35~23:50 之間隨機挑一個時間點再開一次
        val late = latePanelAt()
        return now() >= late && day.lastPanel < late
    }

    private var panelKey = -1L
    private var panelThresholdMs = 0L

    /** 每天固定的收尾時間（同一天內固定，換日才會變）。 */
    private fun latePanelAt(): Long {
        val minute = 35 + (day.date.hashCode().mod(16))
        return LocalDateTime.now().withHour(23).withMinute(minute).withSecond(0).withNano(0)
            .atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
    }

    private fun pendingAmount(s: Snap): Double? {
        s.text("待提領蝦幣數")?.let { return numberNear(s, it, below = true) }
        val n = s.labels.firstOrNull { it.text.startsWith("待提領蝦幣數:") || it.text.startsWith("待提領蝦幣數：") }
        return n?.let { num(it.text) }
    }

    /** 開任務獎勵面板：把觀看任務的蝦幣領進待提領，需要時提領。直播間會縮成浮窗，倒數不受影響。 */
    private fun panelTasks(final: Boolean = false) {
        status("任務｜確認待提領蝦幣數")
        val day = this.day
        day.lastPanel = now()
        store.save()
        var (scr, s) = look()
        if (scr == Screen.ROOM) {
            val banner = readRoom(s).banner
            if (banner == null) {
                AppLog.i("這間沒有任務獎勵入口，晚點再開面板")
                return
            }
            phone.tap(banner)
            val cur = waitFor(setOf(Screen.PANEL), 10_000)
            scr = cur.first
            s = cur.second
        }
        if (scr != Screen.PANEL) {
            AppLog.w("任務獎勵面板沒打開（目前在${scr.label}）")
            backToRoom(scr, s)
            return
        }
        sleep(1500)  // 等 RN 畫面載完
        s = snapshot()
        if (detect(s) != Screen.PANEL) return
        val before = pendingAmount(s)
        before?.let { store.observePending(it) }
        val btn = s.text("領取")
        if (btn != null) {
            val expected = numberNear(s, btn, below = false)
            phone.tap(btn.center)
            sleep(3000)
            s = snapshot()
            if (detect(s) != Screen.PANEL) return
            val after = pendingAmount(s)
            val increase = if (after != null && before != null) round2(after - before) else 0.0
            if (expected != null && expected > 0 && increase >= expected) {
                val current = this.day
                current.watchTotal = round2(current.watchTotal + expected)
                AppLog.i("✔ 觀看任務 +${expected.coins()}（領進待提領）")
            } else {
                AppLog.w("觀看任務：尚未確認待提領增加，不記帳")
            }
            after?.let { store.observePending(it, "watch") }
        }
        if (day !== this.day) return
        // 進度條下有「N分鐘」和終點的「90分鐘」兩個標籤；只剩一個 90 的話分不出是哪個，就不更新
        val minutes = s.labels.mapNotNull { WATCH_MINUTES.matchEntire(it.text)?.groupValues?.get(1)?.toInt() }
            .filter { it in 0..90 }
        minutes.minOrNull()?.let { if (minutes.size >= 2 || it != 90) day.watchMinutes = it }
        if (s.text("明天再來") != null || day.watchMinutes >= 90) day.watchDone = true
        store.save()
        val pending = pendingAmount(s)
        AppLog.i("待提領 ${pending?.coins() ?: "讀取失敗"}｜觀看任務 ${day.watchMinutes}/90 分鐘")
        // 跨日保留的餘額只供顯示；不能拿它代替本次面板讀值送出提領。
        if (pending != null && shouldWithdraw(pending, final)) withdraw(s, final)
        val cur = look()
        backToRoom(cur.first, cur.second)
    }

    private fun shouldWithdraw(pending: Double, final: Boolean): Boolean {
        val day = this.day
        // 提領是可選的，而且蝦皮規定每天最多 3 次
        if (!cfg.withdraw || day.withdrawalPending || day.withdrawals >= cfg.withdrawDailyLimit || pending < 1) return false
        return pending >= cfg.withdrawMin || final || now() >= latePanelAt()
    }

    /** 在面板按「提領」，選不超過待提領的最大面額，送出並確認待提領有變少。 */
    private fun withdraw(panel: Snap, final: Boolean) {
        status("任務｜提領蝦幣")
        val day = this.day
        val btn = panel.text("提領") ?: return
        phone.tap(btn.center)
        val (scr, _) = waitFor(setOf(Screen.WITHDRAW), 10_000)
        if (scr != Screen.WITHDRAW) {
            AppLog.w("提領頁沒打開（目前在${scr.label}）")
            return
        }
        sleep(1000)
        var s = snapshot()
        val pending = pendingAmount(s)
        if (detect(s) != Screen.WITHDRAW || pending == null || !shouldWithdraw(pending, final) || this.day !== day) {
            AppLog.w("提領頁未能確認可用餘額或條件已變更，不送出")
            return
        }
        val floatWin = s.id("rl_float_window")?.bounds  // 直播浮窗會蓋住部分選項
        val options = s.labels.mapNotNull { n ->
            val amt = WITHDRAW_OPTION.matchEntire(n.text)?.groupValues?.get(1)?.toInt() ?: return@mapNotNull null
            if (amt <= 0 || amt > pending || floatWin?.contains(n.cx, n.cy) == true) null else amt to n
        }
        val choice = options.maxByOrNull { it.first }
        if (choice == null) {
            AppLog.i("待提領 ${pending.coins()}，沒有能選的提領金額")
            return
        }
        val (amount, node) = choice
        phone.tap(node.center)
        sleep(1000)
        val ready = snapshot()
        val submit = ready.text("立即提領")
        if (submit == null || detect(ready) != Screen.WITHDRAW || pendingAmount(ready) != pending ||
            !shouldWithdraw(pending, final) || this.day !== day
        ) {
            AppLog.w("提領條件或餘額已變更，取消送出")
            return
        }
        phone.clearToast()
        // 送出前先保存。若停止、切到其他 App 或程序中斷，重啟也不會在當天重複送出。
        if (!store.beginWithdrawal(day)) {
            AppLog.w("無法保存提領中的狀態，取消送出")
            return
        }
        phone.tap(submit.center)
        var confirmed = false
        for (i in 0 until 10) {
            sleep(1000)
            s = snapshot()
            if (this.day !== day) break
            // 每天只能提領 3 次；如果手動提領過，計數會少算，看到上限提示就當作今天用完
            fun atLimit(text: String) = "上限" in text || ("次" in text && "已" in text && "提領" in text)
            if (atLimit(phone.lastToast()) || s.labels.any { atLimit(it.text) }) {
                AppLog.i("提領被拒：已達上限，今天不再提領")
                day.withdrawals = cfg.withdrawDailyLimit
                day.withdrawalPending = false
                store.save()
                return
            }
            val after = pendingAmount(s)
            if (after != null && round2(pending - after) == amount.toDouble()) {
                day.withdrawals++
                day.withdrawn += amount
                day.withdrawalPending = false
                store.observePending(after)
                store.save()
                AppLog.i("✔ 提領 $amount 蝦幣到「我的蝦幣」（待提領剩 ${after.coins()}，今天第 ${day.withdrawals}/3 次）")
                return
            }
            val confirm = s.labels.firstOrNull { it.text in CONFIRM_TEXTS }
            if (!confirmed && confirm != null && cfg.withdraw &&
                (confirm.text == "確認提領" || detect(s) == Screen.WITHDRAW)
            ) {
                phone.tap(confirm.center)
                confirmed = true
            }
        }
        AppLog.w("提領結果不明，今日暫停自動提領，請手動確認")
        capture("withdraw-unknown", s)
    }

    // ---------------- 主迴圈 ----------------
    /** 每天第一次啟動時先讀待領取，但不領取、不提領。 */
    private fun initializePendingBaseline() {
        val day = this.day
        if (day.pendingBaselineSet) return
        try {
            val room = goLive()
            val banner = readRoom(room).banner
            if (banner == null) {
                AppLog.i("第一次啟動時找不到任務獎勵面板，會在下一次讀到待領取數時建立基準")
                return
            }
            phone.tap(banner)
            val (scr, s) = waitFor(setOf(Screen.PANEL), 10_000)
            if (scr == Screen.PANEL) pendingAmount(s)?.let { store.observePending(it) }
            backToRoom(scr, s)
        } catch (_: AppInBackground) {
            // 主迴圈會等待使用者回到蝦皮。
        } catch (e: Exception) {
            if (e is InterruptedException || e is StopBot) throw e
            AppLog.w("建立待領取基準失敗，會在下次讀到待領取數時重試：$e")
        }
    }

    fun run() {
        AppLog.i("開始：${LocalDateTime.now().format(EVENT_STAMP)}")
        try {
            phone.checkActive()
            // 只有使用者按「開始」時可以從桌面或其他 App 開啟蝦皮。
            while (!phone.screenOn() || phone.locked()) {
                status("等待解鎖")
                sleep(2000)
            }
            if (phone.foreground() != SHOPEE) {
                phone.launchShopee(initial = true)
                sleep(8000)
            }
            ensureApp()
            initializePendingBaseline()
            while (true) {
                try {
                    phone.checkActive()
                    ensureApp()
                    cycle()
                } catch (e: StopBot) {
                    throw e
                } catch (e: InterruptedException) {
                    throw e
                } catch (_: AppInBackground) {
                    // 讀畫面與送出操作之間切到桌面時，回到等待流程。
                } catch (e: Exception) {
                    AppLog.e("出錯了，10 秒後繼續", e)
                    sleep(10_000)
                }
            }
        } catch (e: StopBot) {
            AppLog.e("停止：${e.message}")
        } catch (e: InterruptedException) {
            AppLog.i("已停止：${LocalDateTime.now().format(EVENT_STAMP)}")
        }
    }

    private fun cycle() {
        val day = this.day
        val mustExplore = forceExploreNextCycle
        forceExploreNextCycle = false
        if (day.coinLimitHit && day.wheelDone && day.watchDone) {
            restUntilTomorrow()
            return
        }
        // 若目前已在直播間就先待著；離開後再進房會從完整等待時間重新倒數。
        val (scr, s) = look()
        if (scr == Screen.ROOM && !mustExplore) {
            val r = readRoom(s)
            if (r.coin.present && !day.coinLimitHit && !day.roomDone(r.key)) {
                val (reason, key) = stay("coins")
                finishRoom(setOf(key), reason, "coins")
                return
            }
        }
        val (card, purpose) = pick()
        if (card == null) {
            AppLog.i("沒有合適的直播間，2 分鐘後再找")
            status("沒有合適的直播間，稍後再找")
            sleep(120_000)
            return
        }
        val (reason, key) = stay(purpose, card)
        finishRoom(setOf(card.key, key), reason, purpose)
    }

    private fun finishRoom(keys0: Set<String>, reason: String, purpose: String) {
        val day = this.day
        if (reason == "claim_batch" || reason == "wheel_completed" || reason == "wheel_checked") {
            forceExploreNextCycle = true
        }
        val keys = keys0.filter { it.isNotEmpty() }
        for (k in keys) {
            val room = day.room(k)
            if (purpose == "watch") room.watched = true
            if (reason in DONE_REASONS || reason.startsWith("coin_state")) room.done = true
        }
        store.save()
        val claims = keys.maxOfOrNull { store.roomClaims(it) } ?: 0
        AppLog.i(
            "← 離開直播間 ${keys.sorted().joinToString("／").ifEmpty { "?" }}：" +
                "${REASONS[reason] ?: reason}（這間領了 $claims 次）",
        )
        if (reason != "switched") leave()
    }

    private fun restUntilTomorrow() {
        val day = this.day
        if (!day.finalPanel) {
            goLive()
            panelTasks(final = true)
            day.finalPanel = true
            store.save()
        }
        AppLog.i("今天能領的都領完了，休息到明天：${store.summary()}")
        status("今天領完了，明天再來")
        val wake = LocalDateTime.now().plusDays(1).withHour(0).withMinute(3).withSecond(0)
            .atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        while (now() < wake) sleep(minOf(300_000L, maxOf(1000L, wake - now())))
    }
}
