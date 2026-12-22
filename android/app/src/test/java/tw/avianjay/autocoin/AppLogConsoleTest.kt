package tw.avianjay.autocoin

import java.io.File
import java.time.LocalDate
import java.time.LocalDateTime
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AppLogConsoleTest {
    @Test
    fun consoleRetainsThreeDaysAcrossThreeAmBoundary() {
        val entries = (1..4).map { day ->
            ConsoleLogEntry(LocalDate.of(2027, 1, day), "day $day")
        }

        assertEquals(
            listOf(1, 2, 3, 4),
            retainConsoleEntries(entries, LocalDateTime.of(2027, 1, 4, 0, 1))
                .map { it.date.dayOfMonth },
        )
        assertEquals(
            listOf(2, 3, 4),
            retainConsoleEntries(entries, LocalDateTime.of(2027, 1, 4, 3, 1))
                .map { it.date.dayOfMonth },
        )
    }

    @Test
    fun consoleAddsDividerBetweenDatesAndReturnsAllEntries() {
        val entries = listOf(
            ConsoleLogEntry(LocalDate.of(2026, 11, 24), "older"),
            ConsoleLogEntry(LocalDate.of(2026, 11, 25), "newer"),
        )

        assertEquals(
            listOf("older", "--------------------", "newer"),
            renderConsoleLines(entries),
        )
    }

    @Test
    fun consoleDoesNotTruncateEntriesAbovePreviousLimit() {
        val entries = (1..200).map {
            ConsoleLogEntry(LocalDate.of(2026, 11, 25), "entry $it")
        }

        assertEquals(entries.map { it.line }, renderConsoleLines(entries))
    }

    @Test
    fun truncatedConsoleEntryDoesNotEraseHistoryOrBreakLaterAppends() {
        val app = RuntimeEnvironment.getApplication()
        val today = LocalDate.now().toString()
        val valid = JSONObject().put("date", today).put("line", "previous entry")
        val file = File(app.filesDir, "autocoin-console.log")
        file.writeText(valid.toString() + "\n{\"date\":")

        AppLog.init(app)
        assertEquals(listOf("previous entry"), AppLog.recent())
        AppLog.i("new entry")

        val saved = file.readLines().map { JSONObject(it).getString("line") }
        assertEquals(2, saved.size)
        assertEquals("previous entry", saved.first())
        assertTrue(saved.last().endsWith("new entry"))
    }

    @Test
    fun repairsMissingTerminatorAndSkipsOnlyBrokenOrExpiredRecords() {
        val app = RuntimeEnvironment.getApplication()
        val today = LocalDate.now()
        fun row(day: LocalDate, line: String) =
            JSONObject().put("date", day.toString()).put("line", line).toString()

        val file = File(app.filesDir, "autocoin-console.log")
        file.writeText(
            listOf(row(today.minusDays(10), "old"), row(today, "one"), "{", row(today, "two\nlines"))
                .joinToString("\n"),
        )
        AppLog.init(app)
        AppLog.i("three")

        val saved = file.readLines().map { JSONObject(it).getString("line") }
        assertEquals(listOf("one", "two\nlines"), saved.take(2))
        assertEquals(3, saved.size)
        assertTrue(saved.last().endsWith("three"))
        assertFalse(File(file.parentFile, "${file.name}.new").exists())
    }

    @Test
    fun unchangedRefreshSkipsWorkAndPagingKeepsItsAnchorWhileNewLinesArrive() {
        val app = RuntimeEnvironment.getApplication()
        val today = LocalDate.now()
        val file = File(app.filesDir, "autocoin-console.log")
        file.bufferedWriter().use { writer ->
            for (i in 1..1000) {
                val date = if (i <= 900) today.minusDays(1) else today
                writer.appendLine(JSONObject().put("date", date.toString()).put("line", "entry $i").toString())
            }
        }
        AppLog.init(app)
        val newest = checkNotNull(AppLog.page(null, older = false, limit = 100))
        assertFalse(newest.append)
        assertEquals((1000 downTo 901).map { "entry $it" }, newest.lines)
        AppLog.d("not for the console")
        assertNull(AppLog.page(newest.cursor, older = false))
        AppLog.i("newer")

        val all = newest.lines.toMutableList()
        var cursor = newest.cursor
        while (true) {
            val older = AppLog.page(cursor, older = true) ?: break
            assertTrue(older.append)
            all.addAll(older.lines)
            cursor = older.cursor
        }
        assertEquals(1001, all.size)
        assertEquals("--------------------", all[100])
        assertEquals("entry 1", all.last())
        assertEquals(AppLog.recent().asReversed().drop(1), all)
        val latest = checkNotNull(AppLog.page(cursor, older = false))
        assertFalse(latest.append)
        assertTrue(latest.lines.first().endsWith("newer"))
    }
}
