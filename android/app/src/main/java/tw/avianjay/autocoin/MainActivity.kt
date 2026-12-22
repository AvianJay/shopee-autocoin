package tw.avianjay.autocoin

import android.app.Activity
import android.content.Intent
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.widget.Button
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView

/** 主畫面：開無障礙設定、開始／停止、自動提領開關、今天的統計和紀錄。 */
class MainActivity : Activity() {
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var settings: Settings
    private lateinit var statsReader: HomeStatsReader
    private var shownStats: HomeSummarySections? = null
    private var resumed = false
    private var readingConsole = false
    private var cursor: ConsoleCursor? = null
    private lateinit var serviceState: TextView
    private lateinit var startStop: Button
    private lateinit var badgeVisibility: Button
    private var stopDisplayed = false
    private lateinit var summaryDate: TextView
    private lateinit var coinStats: TextView
    private lateinit var balanceStats: TextView
    private lateinit var withdrawalStats: TextView
    private lateinit var logView: TextView
    private lateinit var horizontalLogScroll: HorizontalScrollView
    private lateinit var verticalLogScroll: ScrollView

    private val tick = object : Runnable {
        override fun run() {
            refresh()
            handler.postDelayed(this, 1000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        settings = Settings(this)
        statsReader = HomeStatsReader(this)
        val pad = (16 * resources.displayMetrics.density).toInt()

        serviceState = TextView(this).apply { textSize = 15f }
        val openSettings = Button(this).apply {
            text = "開啟無障礙設定"
            setOnClickListener { startActivity(Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        }
        startStop = Button(this).apply {
            setOnClickListener {
                val svc = CoinService.instance ?: return@setOnClickListener
                // 按鈕動作跟顯示的文字一致，避免狀態刷新前按「停止」反而重新開始。
                if (stopDisplayed) {
                    svc.stopBot()
                } else {
                    settings.badgeVisible = true
                    svc.setBadgeVisible(true)
                    svc.startBotWithCountdown()
                }
                refresh()
            }
        }
        badgeVisibility = Button(this).apply {
            setOnClickListener {
                val visible = !settings.badgeVisible
                settings.badgeVisible = visible
                CoinService.instance?.setBadgeVisible(visible)
                refresh()
            }
        }
        val controls = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(startStop, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(badgeVisibility, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        }
        val withdraw = Switch(this).apply {
            text = "自動提領到「我的蝦幣」（每天最多 3 次）"
            isChecked = settings.withdraw
            setOnCheckedChangeListener { _, checked -> settings.withdraw = checked }
        }
        summaryDate = TextView(this).apply {
            textSize = 13f
        }
        coinStats = TextView(this).apply {
            textSize = 13f
            gravity = Gravity.CENTER_VERTICAL or Gravity.START
        }
        balanceStats = TextView(this).apply {
            textSize = 13f
            gravity = Gravity.CENTER_VERTICAL or Gravity.START
        }
        withdrawalStats = TextView(this).apply {
            textSize = 13f
        }
        val pairedStats = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(coinStats, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(balanceStats, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        }
        val summary = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, pad / 2, 0, pad / 2)
            addView(summaryDate)
            addView(pairedStats)
            addView(withdrawalStats)
        }
        val version = TextView(this).apply {
            textSize = 12f
            text = getString(R.string.version_info, BuildConfig.BUILD_TIME, BuildConfig.BUILD_COMMIT)
        }
        val consoleDivider = View(this).apply {
            setBackgroundColor(0x33000000)
        }
        logView = TextView(this).apply {
            typeface = Typeface.MONOSPACE
            textSize = 11f
            setHorizontallyScrolling(true)
            setTextIsSelectable(true)
        }
        horizontalLogScroll = HorizontalScrollView(this).apply {
            isFillViewport = true
            addView(logView)
        }
        verticalLogScroll = ScrollView(this).apply {
            addView(horizontalLogScroll)
            setOnScrollChangeListener { _, _, y, _, oldY ->
                if (y > oldY || y == 0) refreshConsole()
            }
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(serviceState)
            addView(openSettings)
            addView(controls)
            addView(withdraw)
            addView(summary)
            addView(version, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                topMargin = pad / 2
            })
        }
        // 小螢幕、橫向或大字體時，控制區仍可捲動，不會把紀錄擠到螢幕外。
        val headerScroll = object : ScrollView(this) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                val height = MeasureSpec.getSize(heightMeasureSpec)
                super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(height * 2 / 3, MeasureSpec.AT_MOST))
            }
        }.apply { addView(header) }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
            setOnApplyWindowInsetsListener { view, insets ->
                val safe = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                view.setPadding(pad + safe.left, pad + safe.top, pad + safe.right, pad + safe.bottom)
                insets
            }
            addView(headerScroll, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT,
            ))
            addView(
                consoleDivider,
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1).apply {
                    topMargin = pad / 2
                    bottomMargin = pad / 2
                },
            )
            addView(
                verticalLogScroll,
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f),
            )
        }
        setContentView(root)
    }

    override fun onResume() {
        super.onResume()
        resumed = true
        handler.post(tick)
    }

    override fun onPause() {
        resumed = false
        handler.removeCallbacks(tick)
        super.onPause()
    }

    private fun TextView.show(value: String) {
        if (text != value) text = value
    }

    private fun refresh() {
        val svc = CoinService.instance
        serviceState.show(
            if (svc == null) "無障礙服務：未開啟（請在設定裡開啟「${getString(R.string.app_name)}」）"
            else "無障礙服務：已開啟｜${svc.statusText}",
        )
        startStop.isEnabled = svc != null && !svc.stopping
        stopDisplayed = svc?.running == true || svc?.stopping == true || svc?.countingDown == true
        startStop.show(when {
            svc?.stopping == true -> "停止中…"
            svc?.running == true -> "停止"
            svc?.countingDown == true -> "取消開始(${svc.startCountdownSeconds}s)"
            else -> "開始"
        })
        badgeVisibility.show(if (settings.badgeVisible) "隱藏懸浮條" else "顯示懸浮條")
        val stats = statsReader.read()
        if (stats != shownStats) {
            summaryDate.show(stats.date)
            coinStats.show(listOf(stats.liveCoins, stats.wheel, stats.watch).joinToString("\n"))
            balanceStats.show(listOf(stats.todayStart, stats.todayGain, stats.pending).joinToString("\n"))
            withdrawalStats.show(stats.withdrawals)
            shownStats = stats
        }
        refreshConsole()
    }

    private fun refreshConsole() {
        if (!resumed || readingConsole || logView.hasSelection()) return
        val previous = cursor
        val older = verticalLogScroll.scrollY > 0
        // 瀏覽舊紀錄時不往上插入新行，回到頂端才追蹤最新訊息。
        if (older) {
            if (previous == null || previous.first == 0) return
            val remaining = horizontalLogScroll.height - verticalLogScroll.scrollY - verticalLogScroll.height
            if (remaining > logView.lineHeight * 8) return
        }
        readingConsole = true
        AppLog.readAsync(this) {
            val page = AppLog.page(previous, older)
            val rendered = page?.let { consoleTextWithClaimHighlights(it.lines) }
            handler.post {
                readingConsole = false
                if (!resumed || page == null || rendered == null || logView.hasSelection()) return@post
                if (older != (verticalLogScroll.scrollY > 0)) return@post
                cursor = page.cursor
                updateConsoleText(logView, horizontalLogScroll, verticalLogScroll, rendered, page.append)
            }
        }
    }
}
