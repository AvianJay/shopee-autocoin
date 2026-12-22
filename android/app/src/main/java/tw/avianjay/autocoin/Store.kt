package tw.avianjay.autocoin

import android.content.Context
import android.content.SharedPreferences
import kotlin.math.roundToInt
import org.json.JSONObject
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.util.Locale

internal fun roomRecordDate(now: LocalDateTime): String =
    (if (now.toLocalTime() < LocalTime.of(3, 0)) now.toLocalDate().minusDays(1) else now.toLocalDate()).toString()

/** claims 用於本波獎勵的等待時間，totalClaims 是本房當日累計。 */
internal data class RoomCoinRecord(var maxCoins: Double?, var claims: Int, var totalClaims: Int = claims)
internal data class RoomMaxChange(val key: String, val before: Double, val after: Double, val previousClaims: Int)

/** 使用者可以調的設定。 */
class Settings(ctx: Context) {
    private val prefs = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE)

    /** 是否顯示螢幕上的懸浮狀態球。 */
    var badgeVisible: Boolean
        get() = prefs.getBoolean("badgeVisible", true)
        set(v) = prefs.edit().putBoolean("badgeVisible", v).apply()

    /** 自動提領（待提領 → 我的蝦幣）。 */
    var withdraw: Boolean
        get() = prefs.getBoolean("withdraw", false)
        set(v) = prefs.edit().putBoolean("withdraw", v).apply()

    val minRoomCoins = 0.5          // 卡片上「最多X」低於這個值就不考慮
    val explorePages = 3            // 「看更多」最多往下捲幾次
    val maxRoomMinutes = 75.0       // 保險：單一直播間最多待多久
    val noCoinGraceMs = 60_000L     // 「直播間蝦幣」不見多久就換台（領完、回到直播間時會暫時消失）
    val watchRoomMinutes = 10.5     // 只為觀看任務待的話，每間待多久（每場只算 10 分鐘）
    val panelEveryMinutes = 30.0    // 多久開一次面板，把觀看任務的蝦幣領進待提領
    val wheelCooldownMs = 10 * 60 * 1000L // 每次完成轉盤後，多久再嘗試下一次
    val roomClaimsPerVisit = 3      // 單次進房最多領取次數
    val roomInitialWaitMinutes = 6.0 // 第一次領取前的固定等待時間
    val roomSwitchSeconds = 25      // 切換直播間的估計耗時
    val withdrawMin = 5.0           // 待提領至少這麼多才提領；收尾那次只要 ≥1
    val withdrawDailyLimit = 3      // 蝦皮規定每天最多提領 3 次
}

class RoomStat {
    var coins = 0.0
    var done = false
    var wheel = false      // 試過轉盤
    var wheelGot = false   // 轉盤結果已經記帳
    var watched = false
}

/** 當天的統計（對應電腦版 state.py 的 Day）。 */
class Day(val date: String) {
    var coinClaims = 0
    var coinTotal = 0.0
    var coinLimitHit = false
        get() = field || coinClaims >= 100
    var wheelSpins = 0
    var wheelTotal = 0.0
    var wheelDone = false
        get() = field || wheelSpins >= 10
    var wheelUnavailableCount = 0
    var wheelRetryAfter = 0L
    var wheelCooldownUntil = 0L
    var watchTotal = 0.0
    var watchMinutes = 0
    var watchDone = false
    var withdrawals = 0
    var withdrawn = 0.0
    var withdrawalPending = false
    var pending = 0.0
    var pendingBaselineSet = false
    var pendingBaseline = 0.0
    var pendingLastObserved = 0.0
    var pendingGainLive = 0.0
    var pendingGainWheel = 0.0
    var pendingGainWatch = 0.0
    var pendingGainHint: String = ""
    var lastPanel = 0L
    var finalPanel = false
    val rooms = HashMap<String, RoomStat>()

    fun room(key: String) = rooms.getOrPut(key) { RoomStat() }
    fun roomDone(key: String) = key.isNotEmpty() && rooms[key]?.done == true
    fun flag(key: String, pick: (RoomStat) -> Boolean) = rooms[key]?.let(pick) ?: false
    fun canTryWheel(now: Long) =
        !wheelDone && now >= wheelRetryAfter && now >= wheelCooldownUntil

    fun toJson(): JSONObject = JSONObject().apply {
        put("date", date)
        put("coinClaims", coinClaims); put("coinTotal", coinTotal); put("coinLimitHit", coinLimitHit)
        put("wheelSpins", wheelSpins); put("wheelTotal", wheelTotal); put("wheelDone", wheelDone)
        put("wheelUnavailableCount", wheelUnavailableCount); put("wheelRetryAfter", wheelRetryAfter)
        put("wheelCooldownUntil", wheelCooldownUntil)
        put("watchTotal", watchTotal); put("watchMinutes", watchMinutes); put("watchDone", watchDone)
        put("withdrawals", withdrawals); put("withdrawn", withdrawn); put("pending", pending)
        put("withdrawalPending", withdrawalPending)
        put("pendingBaselineSet", pendingBaselineSet); put("pendingBaseline", pendingBaseline)
        put("pendingLastObserved", pendingLastObserved)
        put("pendingGainLive", pendingGainLive); put("pendingGainWheel", pendingGainWheel)
        put("pendingGainWatch", pendingGainWatch); put("pendingGainHint", pendingGainHint)
        put("lastPanel", lastPanel); put("finalPanel", finalPanel)
        put("rooms", JSONObject().apply {
            for ((k, r) in rooms) put(k, JSONObject().apply {
                put("coins", r.coins); put("done", r.done)
                put("wheel", r.wheel); put("wheelGot", r.wheelGot); put("watched", r.watched)
            })
        })
    }

    companion object {
        fun fromJson(o: JSONObject, includeRooms: Boolean = true) = Day(o.getString("date")).apply {
            coinClaims = o.optInt("coinClaims"); coinTotal = o.optDouble("coinTotal", 0.0)
            coinLimitHit = o.optBoolean("coinLimitHit")
            wheelSpins = o.optInt("wheelSpins"); wheelTotal = o.optDouble("wheelTotal", 0.0)
            wheelDone = o.optBoolean("wheelDone")
            wheelUnavailableCount = o.optInt("wheelUnavailableCount")
            wheelRetryAfter = o.optLong("wheelRetryAfter")
            wheelCooldownUntil = o.optLong("wheelCooldownUntil")
            watchTotal = o.optDouble("watchTotal", 0.0); watchMinutes = o.optInt("watchMinutes")
            watchDone = o.optBoolean("watchDone")
            withdrawals = o.optInt("withdrawals"); withdrawn = o.optDouble("withdrawn", 0.0)
            withdrawalPending = o.optBoolean("withdrawalPending")
            pending = o.optDouble("pending", 0.0)
            pendingBaselineSet = o.optBoolean("pendingBaselineSet")
            pendingBaseline = o.optDouble("pendingBaseline", 0.0)
            pendingLastObserved = o.optDouble("pendingLastObserved", pending)
            pendingGainLive = o.optDouble("pendingGainLive", 0.0)
            pendingGainWheel = o.optDouble("pendingGainWheel", 0.0)
            pendingGainWatch = o.optDouble("pendingGainWatch", 0.0)
            pendingGainHint = o.optString("pendingGainHint")
            lastPanel = o.optLong("lastPanel"); finalPanel = o.optBoolean("finalPanel")
            if (!includeRooms) return@apply
            val rs = o.optJSONObject("rooms") ?: return@apply
            for (k in rs.keys()) {
                val r = rs.getJSONObject(k)
                rooms[k] = RoomStat().apply {
                    coins = r.optDouble("coins", 0.0); done = r.optBoolean("done")
                    wheel = r.optBoolean("wheel"); wheelGot = r.optBoolean("wheelGot")
                    watched = r.optBoolean("watched")
                }
            }
        }
    }
}

internal fun nextDay(previous: Day, date: String) = Day(date).apply {
    pending = previous.pending
    pendingLastObserved = previous.pending
}

internal data class HomeSummarySections(
    val date: String,
    val liveCoins: String,
    val wheel: String,
    val watch: String,
    val withdrawals: String,
    val todayStart: String,
    val todayGain: String,
    val pending: String,
) {
    fun asLine() = listOf(date, liveCoins, wheel, watch, withdrawals, todayStart, todayGain, pending)
        .joinToString("｜")
}

internal fun Day.homeSummary(): HomeSummarySections {
    fun amount(value: Double) = "%.2f".format(Locale.ROOT, value)
    return HomeSummarySections(
        date,
        "直播間蝦幣 $coinClaims 次 +${amount(coinTotal)}",
        "轉盤 $wheelSpins 次 +${amount(wheelTotal)}",
        "觀看任務 $watchMinutes 分鐘 +${amount(watchTotal)}",
        "提領 $withdrawals/3 次 -${amount(withdrawn)}" + if (withdrawalPending) "（結果待確認，今日暫停自動提領）" else "",
        "今日起始 ${amount(pendingBaseline)}",
        "今日增加 +${amount(coinTotal + wheelTotal + watchTotal)}",
        "待提領 ${amount(pending)}",
    )
}

private fun readDay(raw: String?, today: String, includeRooms: Boolean): Day {
    if (raw == null) return Day(today)
    val day = try {
        Day.fromJson(JSONObject(raw), includeRooms)
    } catch (_: Exception) {
        if (includeRooms) AppLog.w("無法確認今日統計，今日暫停自動提領")
        return Day(today).apply { withdrawalPending = true }
    }
    return if (day.date == today) day else nextDay(day, today)
}

/** 唯讀：首頁只在統計或日期改變時解碼，不建立第二份可寫 Store 或遷移房間紀錄。 */
internal class HomeStatsReader(ctx: Context) {
    private val prefs = ctx.getSharedPreferences("state", Context.MODE_PRIVATE)
    private var previous: String? = null
    private var cached: HomeSummarySections? = null

    fun read(today: String = LocalDate.now().toString()): HomeSummarySections {
        val raw = prefs.getString("day", null)
        cached?.let { if (it.date == today && raw == previous) return it }
        previous = raw
        return readDay(raw, today, includeRooms = false).homeSummary().also { cached = it }
    }
}

class Store(ctx: Context, private val clock: () -> LocalDateTime = LocalDateTime::now) {
    private val prefs = ctx.getSharedPreferences("state", Context.MODE_PRIVATE)
    private val roomRecordPrefs = ctx.getSharedPreferences("room_coin_records", Context.MODE_PRIVATE)
    private var current: Day = readDay(prefs.getString("day", null), today(), includeRooms = true)
    private var roomRecordsDate = roomRecordPrefs.getString("date", roomRecordDate(clock()))!!
    private val roomRecords = loadRoomRecords()

    private fun today() = clock().toLocalDate().toString()

    private fun loadRoomRecords(): HashMap<String, RoomCoinRecord> = synchronized(roomRecordPrefs) {
        val raw = roomRecordPrefs.getString("records", null)
        if (raw == null) {
            return@synchronized loadLegacyRoomRecords().also {
                if (it.isNotEmpty()) saveRoomRecords(it)
            }
        }
        try {
            val json = JSONObject(raw)
            HashMap<String, RoomCoinRecord>().apply {
                for (key in json.keys()) {
                    val record = json.getJSONObject(key)
                    val maxCoins = if (record.has("maxCoins") && !record.isNull("maxCoins")) {
                        normalizeMaxCoins(record.optDouble("maxCoins"))
                    } else null
                    val claims = record.optInt("claims")
                    put(key, RoomCoinRecord(maxCoins, claims, record.optInt("totalClaims", claims)))
                }
            }
        } catch (e: Exception) {
            AppLog.w("讀取直播間領取紀錄失敗，從頭開始：$e")
            hashMapOf()
        }
    }

    private fun loadLegacyRoomRecords(): HashMap<String, RoomCoinRecord> {
        val raw = prefs.getString("day", null) ?: return hashMapOf()
        return try {
            val legacy = JSONObject(raw)
            val date = legacy.optString("date")
            // 舊版在午夜換日，凌晨升級時可能仍保有上一日的資料。
            if (date != today() && date != roomRecordsDate) return hashMapOf()
            val rooms = legacy.optJSONObject("rooms") ?: return hashMapOf()
            HashMap<String, RoomCoinRecord>().apply {
                for (key in rooms.keys()) {
                    val claims = rooms.optJSONObject(key)?.optInt("claims") ?: 0
                    if (key.isNotEmpty() && claims > 0) put(key, RoomCoinRecord(null, claims))
                }
            }
        } catch (e: Exception) {
            AppLog.w("遷移直播間領取紀錄失敗：$e")
            hashMapOf()
        }
    }

    private fun ensureRoomRecordDate() {
        val date = roomRecordDate(clock())
        if (roomRecordsDate != date) {
            roomRecords.clear()
            roomRecordsDate = date
            saveRoomRecords { clearRoomVisit(this) }
        }
    }

    private fun saveRoomRecords(
        records: Map<String, RoomCoinRecord> = roomRecords,
        updateVisit: SharedPreferences.Editor.() -> Unit = {},
    ) {
        roomRecordPrefs.edit()
            .putString("date", roomRecordsDate)
            .putString("records", JSONObject().apply {
                for ((key, record) in records) put(key, JSONObject().apply {
                    record.maxCoins?.let { put("maxCoins", it) }
                    put("claims", record.claims)
                    put("totalClaims", record.totalClaims)
                })
            }.toString())
            .apply(updateVisit)
            .apply()
    }

    private fun normalizeMaxCoins(value: Double): Double = roundStoreDiff(0.0, value)

    private fun updateRoomMax(key: String, value: Double?): Boolean {
        if (key.isBlank() || value == null || !value.isFinite() || value < 0.0) return false
        val maxCoins = normalizeMaxCoins(value)
        val record = roomRecords[key]
        if (record == null) {
            roomRecords[key] = RoomCoinRecord(maxCoins, 0)
            return true
        }
        if (record.maxCoins == maxCoins) return false
        if (record.maxCoins != null) record.claims = 0
        record.maxCoins = maxCoins
        return true
    }

    /** 同一次掃描只序列化、寫入一次。首次取得上限不重置既有次數。 */
    @Synchronized
    internal fun observeRoomMaxes(maxima: Map<String, Double?>): List<RoomMaxChange> {
        ensureRoomRecordDate()
        var dirty = false
        val resets = mutableListOf<RoomMaxChange>()
        for ((key, value) in maxima) {
            val previous = roomRecords[key]
            val before = previous?.maxCoins
            val count = previous?.claims ?: 0
            if (!updateRoomMax(key, value)) continue
            dirty = true
            if (before != null) {
                resets.add(RoomMaxChange(key, before, checkNotNull(previous.maxCoins), count))
            }
        }
        if (dirty) saveRoomRecords()
        return resets
    }

    fun observeRoomMax(key: String, maxCoins: Double?) =
        observeRoomMaxes(mapOf(key to maxCoins)).isNotEmpty()

    @Synchronized
    fun roomMaxCoins(key: String): Double? {
        ensureRoomRecordDate()
        return roomRecords[key]?.maxCoins
    }

    @Synchronized
    fun roomClaims(key: String): Int {
        ensureRoomRecordDate()
        return roomRecords[key]?.claims ?: 0
    }

    @Synchronized
    fun roomTotalClaims(key: String): Int {
        ensureRoomRecordDate()
        return roomRecords[key]?.totalClaims ?: 0
    }

    @Synchronized
    fun beginOrResumeRoomVisit(key: String): Int {
        ensureRoomRecordDate()
        if (key.isEmpty()) return 0
        val activeKey = roomRecordPrefs.getString("activeVisitKey", "")
        if (activeKey != key) {
            roomRecordPrefs.edit()
                .putString("activeVisitKey", key)
                .putInt("activeVisitClaims", 0)
                .apply()
            return 0
        }
        return roomRecordPrefs.getInt("activeVisitClaims", 0)
    }

    @Synchronized
    fun hasActiveRoomVisit(key: String): Boolean {
        ensureRoomRecordDate()
        return key.isNotEmpty() && roomRecordPrefs.getString("activeVisitKey", "") == key
    }

    @Synchronized
    fun roomVisitClaims(key: String): Int {
        ensureRoomRecordDate()
        return storedRoomVisitClaims(key)
    }

    private fun storedRoomVisitClaims(key: String): Int =
        if (key.isNotEmpty() && roomRecordPrefs.getString("activeVisitKey", "") == key) {
            roomRecordPrefs.getInt("activeVisitClaims", 0)
        } else {
            0
        }

    private fun clearRoomVisit(editor: SharedPreferences.Editor) =
        editor.remove("activeVisitKey").remove("activeVisitClaims")

    @Synchronized
    fun endRoomVisit() {
        if (roomRecordPrefs.contains("activeVisitKey")) clearRoomVisit(roomRecordPrefs.edit()).apply()
    }

    @Synchronized
    fun recordRoomClaim(keys: Set<String>, maxCoins: Double?, visitKey: String = "") {
        ensureRoomRecordDate()
        for (key in keys) {
            if (key.isBlank()) continue
            updateRoomMax(key, maxCoins)
            val record = roomRecords.getOrPut(key) { RoomCoinRecord(null, 0) }
            record.claims++
            record.totalClaims++
        }
        saveRoomRecords {
            if (visitKey.isNotBlank() && visitKey in keys) {
                putString("activeVisitKey", visitKey)
                putInt("activeVisitClaims", storedRoomVisitClaims(visitKey) + 1)
            }
        }
    }

    /** 換日時自動重來。 */
    @get:Synchronized
    val day: Day
        get() {
            val date = today()
            if (current.date != date) {
                AppLog.i("換日了：${current.homeSummary().asLine()}")
                current = nextDay(current, date)
                save()
            }
            return current
        }

    @Synchronized
    fun save() {
        prefs.edit().putString("day", current.toJson().toString()).apply()
    }

    /** 只有送出提領前需要等待落盤；此方法由 bot 工作執行緒呼叫。 */
    @Synchronized
    internal fun beginWithdrawal(expected: Day): Boolean {
        if (day !== expected || expected.withdrawalPending) return false
        expected.withdrawalPending = true
        return prefs.edit().putString("day", expected.toJson().toString()).commit()
    }

    /** 記錄待領取蝦幣的正向變化；來源未知時一律歸入直播間蝦幣。 */
    @Synchronized
    fun observePending(value: Double, sourceHint: String = ""): Double {
        val day = this.day
        if (!value.isFinite() || value < 0) return 0.0
        if (day.pendingBaselineSet && day.pendingLastObserved == value && day.pendingGainHint.isEmpty()) {
            return (value - day.pendingBaseline).coerceAtLeast(0.0)
        }
        if (!day.pendingBaselineSet) {
            day.pendingBaselineSet = true
            day.pendingBaseline = value
            day.pendingLastObserved = value
        } else {
            val gain = roundStoreDiff(day.pendingLastObserved, value)
            if (gain > 0.0) {
                val source = sourceHint.ifEmpty { day.pendingGainHint }.ifEmpty { "live" }
                when (source) {
                    "wheel" -> day.pendingGainWheel = roundStoreAdd(day.pendingGainWheel, gain)
                    "watch" -> day.pendingGainWatch = roundStoreAdd(day.pendingGainWatch, gain)
                    else -> day.pendingGainLive = roundStoreAdd(day.pendingGainLive, gain)
                }
            }
            day.pendingLastObserved = value
        }
        day.pending = value
        day.pendingGainHint = ""
        save()
        return (value - day.pendingBaseline).coerceAtLeast(0.0)
    }

    @Synchronized
    fun markPendingGainHint(source: String) {
        day.pendingGainHint = source
        save()
    }

    @Synchronized
    fun recordWheelUnavailable(now: Long = System.currentTimeMillis()) {
        val day = this.day
        if (day.wheelRetryAfter > 0L && now >= day.wheelRetryAfter) {
            day.wheelUnavailableCount = 0
            day.wheelRetryAfter = 0L
        }
        day.wheelUnavailableCount++
        if (day.wheelUnavailableCount >= 2) {
            day.wheelRetryAfter = now + 60 * 60 * 1000L
            day.wheelUnavailableCount = 0
            AppLog.i("連續兩間直播間無法使用轉盤，暫停尋找轉盤 1 小時")
        }
        save()
    }

    private fun roundStoreDiff(a: Double, b: Double): Double =
        ((b - a) * 100).roundToInt() / 100.0

    private fun roundStoreAdd(a: Double, b: Double): Double =
        ((a + b) * 100).roundToInt() / 100.0

    fun summary(): String = day.homeSummary().asLine()
}
