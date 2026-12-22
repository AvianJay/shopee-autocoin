package tw.avianjay.autocoin

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.json.JSONObject
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.LocalDateTime

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class StorePendingTest {
    private lateinit var store: Store

    @Before
    fun setUp() {
        val app = RuntimeEnvironment.getApplication()
        app.getSharedPreferences("state", android.content.Context.MODE_PRIVATE).edit().clear().commit()
        app.getSharedPreferences("room_coin_records", android.content.Context.MODE_PRIVATE).edit().clear().commit()
        app.getSharedPreferences("settings", android.content.Context.MODE_PRIVATE).edit().clear().commit()
        store = Store(app)
    }

    @Test
    fun localDailyLimitsApplyToOldRecordsEvenBeforeAPlatformWarning() {
        val today = LocalDate.now().toString()
        val restored = Day.fromJson(JSONObject().put("date", today).put("coinClaims", 100).put("wheelSpins", 10))
        assertTrue(restored.coinLimitHit)
        assertTrue(restored.wheelDone)
        assertFalse(restored.canTryWheel(Long.MAX_VALUE))
        val tomorrow = nextDay(restored, LocalDate.now().plusDays(1).toString())
        assertFalse(tomorrow.coinLimitHit)
        assertTrue(tomorrow.canTryWheel(Long.MAX_VALUE))
    }

    @Test
    fun corruptStatsMustNotSilentlyAuthorizeAnotherWithdrawal() {
        val app = RuntimeEnvironment.getApplication()
        app.getSharedPreferences("state", android.content.Context.MODE_PRIVATE)
            .edit().putString("day", "{\"date\":").commit()
        val restored = Store(app)
        assertTrue(restored.day.withdrawalPending)
        assertTrue("今日暫停自動提領" in HomeStatsReader(app).read().withdrawals)
    }

    @Test
    fun roomClaimRecordUsesRoomAndMaximumAndResetsCountWhenMaximumChanges() {
        store.recordRoomClaim(setOf("主播"), 6.0)
        store.day.coinTotal = 1.25
        store.save()

        assertEquals(1, Store(RuntimeEnvironment.getApplication()).roomClaims("主播"))
        assertTrue(store.observeRoomMax("主播", 5.5))
        assertEquals(0, store.roomClaims("主播"))
        assertEquals(1, store.roomTotalClaims("主播"))
        assertEquals(1.25, store.day.coinTotal, 0.001)
        assertFalse(store.observeRoomMax("主播", 5.5))

        store.recordRoomClaim(setOf("主播"), 5.5)
        val restored = Store(RuntimeEnvironment.getApplication())
        assertEquals(1, restored.roomClaims("主播"))
        assertEquals(2, restored.roomTotalClaims("主播"))
    }

    @Test
    fun scanningManyRoomsPersistsAllRecordsAndOnlyResetsChangedMaxima() {
        val rooms = (1..100).associate { "主播$it" to 1.2 }
        assertTrue(store.observeRoomMaxes(rooms).isEmpty())
        store.recordRoomClaim(setOf("主播1", "主播2"), 1.2, visitKey = "主播1")
        val update = rooms + mapOf("主播1" to 0.6, "主播2" to null, "主播3" to 1.201, "主播4" to Double.NaN)
        assertEquals(listOf(RoomMaxChange("主播1", 1.2, 0.6, 1)), store.observeRoomMaxes(update))
        assertTrue(store.observeRoomMaxes(update).isEmpty())
        val restored = Store(RuntimeEnvironment.getApplication())
        assertEquals(0, restored.roomClaims("主播1"))
        assertEquals(1, restored.roomTotalClaims("主播1"))
        assertEquals(1, restored.roomVisitClaims("主播1"))
        assertEquals(1, restored.roomClaims("主播2"))
        for (i in 2..100) assertEquals(1.2, restored.roomMaxCoins("主播$i")!!, 0.001)
    }

    @Test
    fun firstKnownMaximumKeepsEarlierRoomClaims() {
        val app = RuntimeEnvironment.getApplication()
        store.recordRoomClaim(setOf("主播"), null)

        assertFalse(store.observeRoomMax("主播", 6.0))
        val restored = Store(app)
        assertEquals(1, restored.roomClaims("主播"))
        assertTrue(restored.observeRoomMax("主播", 5.5))
        assertEquals(0, restored.roomClaims("主播"))
    }

    @Test
    fun perRoomClaimCountSurvivesUpgradeAndTheNextStateSave() {
        val app = RuntimeEnvironment.getApplication()
        val oldRoom = JSONObject().put("claims", 3).put("coins", 1.25)
        val oldDay = JSONObject()
            .put("date", LocalDate.now().toString())
            .put("coinClaims", 3)
            .put("rooms", JSONObject().put("主播", oldRoom))
        app.getSharedPreferences("state", android.content.Context.MODE_PRIVATE).edit()
            .putString("day", oldDay.toString()).commit()

        val upgraded = Store(app)
        assertEquals(3, upgraded.day.coinClaims)
        assertEquals(3, upgraded.roomClaims("主播"))
        assertEquals(3, upgraded.roomTotalClaims("主播"))
        upgraded.save()
        assertEquals(3, Store(app).roomClaims("主播"))
    }

    @Test
    fun roomClaimRecordDateRollsOverAtThreeAm() {
        assertEquals(
            "2026-11-25",
            roomRecordDate(LocalDateTime.of(2026, 11, 26, 2, 59)),
        )
        assertEquals(
            "2026-11-26",
            roomRecordDate(LocalDateTime.of(2026, 11, 26, 3, 0)),
        )
    }

    @Test
    fun pendingBalanceSurvivesLoadingStateFromPreviousDay() {
        val app = RuntimeEnvironment.getApplication()
        val previousDay = JSONObject()
            .put("date", LocalDate.now().minusDays(1).toString())
            .put("coinClaims", 4)
            .put("pending", 7.25)
            .put("pendingBaselineSet", true)
            .put("pendingBaseline", 5.0)
        app.getSharedPreferences("state", android.content.Context.MODE_PRIVATE).edit()
            .putString("day", previousDay.toString()).commit()

        val next = Store(app).day

        assertEquals(7.25, next.pending, 0.001)
        assertEquals(7.25, next.pendingLastObserved, 0.001)
        assertFalse(next.pendingBaselineSet)
        assertEquals(0, next.coinClaims)
    }

    @Test
    fun midnightObservationAndThreeAmRolloverUseDifferentBoundariesWithoutRestart() {
        var now = LocalDateTime.of(2026, 12, 31, 23, 59)
        val app = RuntimeEnvironment.getApplication()
        val active = Store(app) { now }
        active.observePending(5.0)
        active.recordRoomClaim(setOf("主播"), 1.2, "主播")
        active.day.coinClaims = 1
        active.markPendingGainHint("wheel")
        now = now.plusMinutes(1)
        active.observePending(5.2)
        assertEquals("2027-01-01", active.day.date)
        assertEquals(5.2, active.day.pendingBaseline, 0.001)
        assertEquals(0.0, active.day.pendingGainWheel, 0.001)
        assertEquals(0, active.day.coinClaims)
        assertEquals(1, active.roomVisitClaims("主播"))
        now = now.plusHours(3)
        assertEquals(0, active.roomVisitClaims("主播"))
        assertEquals(0, active.roomTotalClaims("主播"))
        assertEquals(5.2, Store(app) { now }.day.pending, 0.001)
    }

    @Test
    fun homeSummaryReusesUnchangedStatsAndReflectsWorkerWritesAndMidnight() {
        val app = RuntimeEnvironment.getApplication()
        val reader = HomeStatsReader(app)
        store.day.coinClaims = 1
        store.observePending(2.5)
        val first = reader.read()
        repeat(100) { assertSame(first, reader.read()) }
        store.observePending(3.75)
        assertEquals("待提領 3.75", reader.read().pending)
        val next = reader.read(LocalDate.now().plusDays(1).toString())
        assertEquals("待提領 3.75", next.pending)
        assertEquals("直播間蝦幣 0 次 +0.00", next.liveCoins)
        assertEquals("今日起始 0.00", next.todayStart)
        assertEquals(1, Store(app).day.coinClaims)
    }

    @Test
    fun invalidBalancesCannotCorruptPersistedState() {
        store.observePending(3.75)
        listOf(-1.0, Double.NaN, Double.POSITIVE_INFINITY).forEach { store.observePending(it) }
        assertEquals(3.75, store.day.pending, 0.001)
        assertEquals(3.75, Store(RuntimeEnvironment.getApplication()).day.pending, 0.001)
    }

    @Test
    fun roomVisitCountSurvivesStoreRestartUntilRoomIsLeft() {
        assertEquals(0, store.beginOrResumeRoomVisit("主播"))
        repeat(2) { store.recordRoomClaim(setOf("主播"), null, visitKey = "主播") }

        val restarted = Store(RuntimeEnvironment.getApplication())
        assertEquals(2, restarted.beginOrResumeRoomVisit("主播"))
        assertEquals(2, restarted.roomVisitClaims("主播"))

        restarted.endRoomVisit()
        assertEquals(0, Store(RuntimeEnvironment.getApplication()).beginOrResumeRoomVisit("主播"))
        assertEquals(2, restarted.roomTotalClaims("主播"))
    }

    @Test
    fun roomVisitAndRoomTotalBothResetOnRoomRecordRollover() {
        val app = RuntimeEnvironment.getApplication()
        store.recordRoomClaim(setOf("主播"), 0.6, visitKey = "主播")
        app.getSharedPreferences("room_coin_records", android.content.Context.MODE_PRIVATE)
            .edit().putString("date", "2000-01-01").commit()

        val restored = Store(app)
        assertEquals(0, restored.beginOrResumeRoomVisit("主播"))
        assertEquals(0, restored.roomTotalClaims("主播"))
        restored.recordRoomClaim(setOf("主播"), 0.6, visitKey = "主播")
        assertEquals(1, restored.roomVisitClaims("主播"))
        assertEquals(1, restored.roomTotalClaims("主播"))
    }

    @Test
    fun firstPendingObservationIsOnlyBaseline() {
        store.observePending(12.34)

        val day = store.day
        assertTrue(day.pendingBaselineSet)
        assertEquals(12.34, day.pendingBaseline, 0.001)
        assertEquals(0.0, day.pendingGainLive, 0.001)
        assertEquals(0.0, day.pendingGainWatch, 0.001)
        assertEquals(0.0, day.pendingGainWheel, 0.001)
    }

    @Test
    fun positivePendingChangesAreAttributedAndWithdrawalIsNotGain() {
        store.observePending(10.0)
        store.markPendingGainHint("live")
        store.observePending(10.35)
        store.observePending(10.35, "watch")
        store.markPendingGainHint("wheel")
        store.observePending(10.45, "wheel")
        store.observePending(5.45)

        val day = store.day
        assertEquals(0.35, day.pendingGainLive, 0.001)
        assertEquals(0.0, day.pendingGainWatch, 0.001)
        assertEquals(0.10, day.pendingGainWheel, 0.001)
        assertEquals(5.45, day.pending, 0.001)
    }

    @Test
    fun unknownSourceFallsBackToLiveCoins() {
        store.observePending(8.0)
        store.observePending(8.50)

        assertEquals(0.50, store.day.pendingGainLive, 0.001)
    }

    @Test
    fun watchGainIsAttributedSeparately() {
        store.observePending(8.0)
        store.observePending(8.21, "watch")

        val day = store.day
        assertEquals(0.21, day.pendingGainWatch, 0.001)
        assertEquals(0.0, day.pendingGainLive, 0.001)
    }

    @Test
    fun withdrawalDefaultsOff() {
        val app = RuntimeEnvironment.getApplication()
        val settings = Settings(app)

        assertFalse(settings.withdraw)
    }

    @Test
    fun badgeVisibilityDefaultsOnAndCanBeChanged() {
        val app = RuntimeEnvironment.getApplication()
        val settings = Settings(app)

        assertTrue(settings.badgeVisible)
        settings.badgeVisible = false

        assertFalse(Settings(app).badgeVisible)
    }

    @Test
    fun twoUnavailableWheelsStartOneHourCooldown() {
        val start = 1_000_000L

        store.recordWheelUnavailable(start)
        assertEquals(1, store.day.wheelUnavailableCount)
        assertEquals(0L, store.day.wheelRetryAfter)

        store.recordWheelUnavailable(start + 1_000L)
        assertEquals(0, store.day.wheelUnavailableCount)
        assertEquals(start + 1_000L + 60 * 60 * 1000L, store.day.wheelRetryAfter)
    }

    @Test
    fun wheelCooldownBlocksRetryUntilExpiry() {
        val now = 2_000_000L
        store.day.wheelCooldownUntil = now + 10 * 60 * 1000L
        store.save()

        val restored = Store(RuntimeEnvironment.getApplication())
        assertFalse(restored.day.canTryWheel(now))
        assertTrue(restored.day.canTryWheel(now + 10 * 60 * 1000L))
    }

    @Test
    fun summaryShowsOperationTotalsAndPendingBaseline() {
        store.observePending(10.0)
        store.observePending(10.25)
        store.day.coinClaims = 1
        store.day.coinTotal = 0.25
        store.day.wheelSpins = 1
        store.day.wheelTotal = 0.15
        store.day.watchMinutes = 10
        store.day.watchTotal = 0.20

        val summary = store.summary()
        assertTrue(summary.contains("直播間蝦幣 1 次 +0.25"))
        assertTrue(summary.contains("轉盤 1 次 +0.15"))
        assertTrue(summary.contains("觀看任務 10 分鐘 +0.20"))
        assertTrue(summary.contains("提領 0/3 次 -0.00"))
        assertTrue(summary.contains("今日起始 10.00"))
        assertTrue(summary.contains("今日增加 +0.60"))
        assertFalse(summary.contains("待領新增"))
    }
}
