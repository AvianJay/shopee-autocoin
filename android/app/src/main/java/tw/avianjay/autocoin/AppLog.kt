package tw.avianjay.autocoin

import android.content.Context
import android.util.Log
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.Executors

internal data class ConsoleLogEntry(val date: LocalDate, val line: String)

// 索引只在同一批紀錄中有效。追加不改變舊索引，清理或重讀時 generation 才會改變。
internal data class ConsoleCursor(val generation: Long, val size: Int, val first: Int)
internal data class ConsolePage(val cursor: ConsoleCursor, val lines: List<String>, val append: Boolean)

private fun firstConsoleDate(now: LocalDateTime): LocalDate =
    now.toLocalDate().minusDays(if (now.toLocalTime() < LocalTime.of(3, 0)) 3 else 2)

internal fun retainConsoleEntries(
    entries: List<ConsoleLogEntry>,
    now: LocalDateTime,
): List<ConsoleLogEntry> {
    val today = now.toLocalDate()
    val firstAllowedDate = firstConsoleDate(now)
    return entries.filter { !it.date.isBefore(firstAllowedDate) && !it.date.isAfter(today) }
}

internal fun renderConsoleLines(entries: List<ConsoleLogEntry>, after: LocalDate? = null): List<String> {
    val rendered = ArrayList<String>(entries.size + 3)
    var previousDate = after
    for (entry in entries) {
        if (previousDate != null && previousDate != entry.date) {
            rendered.add("--------------------")
        }
        rendered.add(entry.line)
        previousDate = entry.date
    }
    return rendered
}

/** App 內的紀錄：console 保留最近三個 03:00 日界線日期，診斷紀錄另寫入檔案。 */
object AppLog {
    private const val TAG = "autocoin"
    private val fmt = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss", Locale.ROOT)
    private val lines = ArrayDeque<ConsoleLogEntry>()
    private var file: File? = null
    private var consoleFile: File? = null
    private var loadedConsolePath: String? = null
    private var checkedToday: LocalDate? = null
    private var checkedFirst: LocalDate? = null
    private var generation = 0L
    private var needsRewrite = false
    private val reader = Executors.newSingleThreadExecutor { Thread(it, "console-reader") }

    /** 冷啟動可能要讀取三天的紀錄；服務與首頁都不在主執行緒解析檔案。 */
    internal fun readAsync(ctx: Context, action: () -> Unit) {
        val app = ctx.applicationContext
        reader.execute {
            init(app)
            action()
        }
    }

    @Synchronized
    fun init(ctx: Context) {
        val dir = ctx.filesDir
        if (consoleFile?.parentFile != dir) {
            file = File(dir, "autocoin.log")
            consoleFile = File(dir, "autocoin-console.log")
        }
        prepareConsole(LocalDateTime.now())
    }

    fun i(msg: String) = add("I", msg)
    fun w(msg: String) = add("W", msg)
    fun e(msg: String, t: Throwable? = null) = add("E", if (t == null) msg else "$msg\n${Log.getStackTraceString(t)}")
    fun d(msg: String) = add("D", msg, show = false)

    @Synchronized
    private fun add(level: String, msg: String, show: Boolean = true) {
        val now = LocalDateTime.now()
        prepareConsole(now)
        val line = "${now.format(fmt)} $level $msg"
        Log.i(TAG, line)
        if (show) {
            val entry = ConsoleLogEntry(now.toLocalDate(), line)
            lines.addLast(entry)
            if (needsRewrite) rewriteConsole() else appendConsole(entry)
        }
        file?.let { f ->
            try {
                if (f.length() > 2_000_000) f.renameTo(File(f.parentFile, "autocoin.old.log"))
                f.appendText(line + "\n")
            } catch (_: Exception) {
            }
        }
    }

    @Synchronized
    fun recent(): List<String> {
        prepareConsole(LocalDateTime.now())
        return renderConsoleLines(lines)
    }

    /** 首頁只取一頁，捲到底再接續舊紀錄。沒有變更時不複製、不重新上色。 */
    @Synchronized
    internal fun page(previous: ConsoleCursor?, older: Boolean, limit: Int = 120): ConsolePage? {
        require(limit > 0)
        prepareConsole(LocalDateTime.now())
        val cursor = previous?.takeIf { it.generation == generation }
        val append = older && cursor != null
        if (append && cursor.first == 0) return null
        if (!append && cursor?.size == lines.size) return null
        val end = if (append) cursor.first else lines.size
        val start = (end - limit).coerceAtLeast(0)
        val page = renderConsoleLines(lines.subList(start, end).asReversed(), lines.getOrNull(end)?.date)
        return ConsolePage(ConsoleCursor(generation, if (append) cursor.size else lines.size, start), page, append)
    }

    private fun prepareConsole(now: LocalDateTime) {
        val target = consoleFile ?: return
        if (loadedConsolePath != target.absolutePath) {
            lines.clear()
            generation++
            checkedToday = null
            needsRewrite = false
            if (target.exists()) {
                try {
                    RandomAccessFile(target, "r").use { file ->
                        if (file.length() > 0) {
                            file.seek(file.length() - 1)
                            needsRewrite = file.read() != '\n'.code
                        }
                    }
                    target.forEachLine { raw ->
                        try {
                            val obj = JSONObject(raw)
                            val date = LocalDate.parse(obj.getString("date"))
                            lines.addLast(ConsoleLogEntry(date, obj.getString("line")))
                        } catch (_: Exception) {
                            needsRewrite = true
                            Log.w(TAG, "略過不完整的 console 紀錄")
                        }
                    }
                } catch (e: Exception) {
                    // 不以讀到一半的內容覆蓋磁碟上尚未讀到的紀錄。
                    loadedConsolePath = null
                    needsRewrite = false
                    Log.e(TAG, "讀取 console 紀錄失敗", e)
                    return
                }
            }
            loadedConsolePath = target.absolutePath
        }

        val today = now.toLocalDate()
        val first = firstConsoleDate(now)
        if (checkedToday == today && checkedFirst == first) return
        checkedToday = today
        checkedFirst = first
        val retained = retainConsoleEntries(lines, now)
        if (retained.size != lines.size) {
            lines.clear()
            lines.addAll(retained)
            generation++
            needsRewrite = true
        }
        if (needsRewrite) rewriteConsole()
    }

    private fun ConsoleLogEntry.encode(): String = JSONObject()
        .put("date", date.toString())
        .put("line", line)
        .toString()

    private fun appendConsole(entry: ConsoleLogEntry) {
        val target = consoleFile ?: return
        try {
            val separator = if (loadedConsolePath == target.absolutePath) "" else "\n"
            target.appendText(separator + entry.encode() + "\n")
        } catch (e: Exception) {
            needsRewrite = loadedConsolePath == target.absolutePath
            Log.e(TAG, "寫入 console 紀錄失敗", e)
        }
    }

    private fun rewriteConsole() {
        val target = consoleFile ?: return
        // 先在同一個目錄逐行寫入並同步，再原子替換。失敗時保留原檔，下一筆重試，
        // 避免在截斷的 JSON 後繼續追加而破壞後面的紀錄。
        val temp = File(target.parentFile, "${target.name}.new")
        try {
            FileOutputStream(temp).use { stream ->
                val writer = stream.bufferedWriter()
                for (entry in lines) {
                    writer.write(entry.encode())
                    writer.write("\n")
                }
                writer.flush()
                stream.fd.sync()
            }
            Files.move(temp.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            needsRewrite = false
        } catch (e: Exception) {
            temp.delete()
            Log.e(TAG, "整理 console 紀錄失敗", e)
        }
    }
}
