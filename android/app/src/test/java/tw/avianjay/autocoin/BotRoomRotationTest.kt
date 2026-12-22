package tw.avianjay.autocoin

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class BotRoomRotationTest {
    @Test
    fun highestMaximumWinsWhenRoomsHaveNoPreviousClaims() {
        val lower = card("lower", 4.8)
        val higher = card("higher", 6.0)

        val selected = rankCoinRooms(
            listOf(lower, higher),
            claimsFor = { 0 },
            minCoins = 0.5,
            initialWaitMinutes = 6.0,
            switchSeconds = 25,
        )

        assertSame(higher, selected.first().card)
    }

    @Test
    fun lowerMaximumWinsWhenItsNextClaimIsMoreEfficient() {
        val repeatedlyClaimed = card("repeat", 6.0)
        val fresh = card("fresh", 4.8)

        val selected = rankCoinRooms(
            listOf(repeatedlyClaimed, fresh),
            claimsFor = { key -> if (key == "repeat") 3 else 0 },
            minCoins = 0.5,
            initialWaitMinutes = 6.0,
            switchSeconds = 25,
        )

        assertSame(fresh, selected.first().card)
        assertTrue(
            coinRoomEfficiency(4.8, 0) > coinRoomEfficiency(6.0, 3),
        )
    }

    @Test
    fun officialEditorRoomUsesModeledMaximumInsteadOfCardMaximum() {
        val official = card("蝦小編的店(官方)", 0.1)

        val selected = rankCoinRooms(
            listOf(official),
            claimsFor = { 0 },
            minCoins = 0.5,
            initialWaitMinutes = 6.0,
            switchSeconds = 25,
        )

        assertSame(official, selected.first().card)
    }

    @Test
    fun topThreeMatchStableSortAndReadEachEligibleCountOnce() {
        val candidates = (0..999).map { card("$it", it % 7 * 0.2) }
        val reads = mutableListOf<String>()
        val ranked = rankCoinRooms(
            candidates + listOf(card("bad", Double.POSITIVE_INFINITY), card("empty", Double.NaN)),
            claimsFor = { reads.add(it); it.toInt() % 3 },
            minCoins = 0.5,
            initialWaitMinutes = 6.0,
            switchSeconds = 25,
        )
        val eligible = candidates.filter { it.maxCoins!! >= 0.5 }
        val expected = eligible.sortedByDescending { coinRoomEfficiency(it.maxCoins!!, it.key.toInt() % 3) }
        assertEquals(expected.take(3), ranked.map { it.card })
        assertEquals(eligible.map { it.key }, reads)
    }

    @Test
    fun recycledCardAtSamePositionMustStillIdentifyTheSameRoom() {
        fun listing(host: String, title: String) =
            Card("live_card_cover_0", Pt(0, 0), 400, "", 1.0, false, host, title)
        val original = listing("主播", "活動")
        assertTrue(original.matchesRoom(listing("主播", "新標題")))
        assertTrue(original.matchesRoom(listing("", "活動")))
        assertFalse(original.matchesRoom(listing("另一位", "活動")))
        assertFalse(original.matchesRoom(listing("", "")))
    }

    private fun card(key: String, maxCoins: Double) = Card(
        rid = key,
        center = Pt(0, 0),
        height = 400,
        viewers = "",
        maxCoins = maxCoins,
        lottery = false,
        streamer = key,
        title = "",
    )
}
