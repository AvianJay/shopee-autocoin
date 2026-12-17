package tw.avianjay.autocoin

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Spannable
import android.text.SpannableStringBuilder
import android.text.style.ForegroundColorSpan
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView

internal fun consoleTextWithClaimHighlights(lines: List<String>): SpannableStringBuilder {
    val text = SpannableStringBuilder()
    lines.forEachIndexed { index, line ->
        if (index > 0) text.append("\n")
        val lineStart = text.length
        text.append(line)
        val levelMarker = line.indexOf(" I ")
        val messageStart = levelMarker + 3
        if (levelMarker >= 0 && line.startsWith("領取結果：成功", messageStart)) {
            text.setSpan(
                ForegroundColorSpan(Color.rgb(0, 145, 0)),
                lineStart + levelMarker + 1,
                lineStart + line.length,
                Spannable.SPAN_EXCLUSIVE_EXCLUSIVE,
            )
        }
    }
    return text
}

/** 主畫面：開無障礙設定、開始／停止、自動提領開關、今天的統計和紀錄。 */
class MainActivity : Activity() {
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var serviceState: TextView
    private lateinit var startStop: Button
    private lateinit var badgeVisibility: Button
    private var stopDisplayed = false
    private lateinit var summary: TextView
    private lateinit var version: TextView
    private lateinit var logView: TextView

    private val tick = object : Runnable {
        override fun run() {
            refresh()
            handler.postDelayed(this, 1000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppLog.init(this)
        val settings = Settings(this)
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
        summary = TextView(this).apply {
            textSize = 13f
            setPadding(0, pad / 2, 0, pad / 2)
        }
        version = TextView(this).apply {
            textSize = 12f
        }
        val consoleDivider = View(this).apply {
            setBackgroundColor(0x33000000)
        }
        logView = TextView(this).apply {
            typeface = Typeface.MONOSPACE
            textSize = 11f
            setTextIsSelectable(true)
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
            addView(serviceState)
            addView(openSettings)
            addView(controls)
            addView(withdraw)
            addView(summary)
            addView(version)
            addView(
                consoleDivider,
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1).apply {
                    topMargin = pad / 2
                    bottomMargin = pad / 2
                },
            )
            addView(ScrollView(this@MainActivity).apply { addView(logView) },
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        }
        setContentView(root)
    }

    override fun onResume() {
        super.onResume()
        handler.post(tick)
    }

    override fun onPause() {
        super.onPause()
        handler.removeCallbacks(tick)
    }

    private fun refresh() {
        val svc = CoinService.instance
        serviceState.text = if (svc == null) "無障礙服務：未開啟（請在設定裡開啟「蝦幣助手」）"
        else "無障礙服務：已開啟｜${svc.statusText}"
        startStop.isEnabled = svc != null && !svc.stopping
        stopDisplayed = svc?.running == true || svc?.stopping == true || svc?.countingDown == true
        startStop.text = when {
            svc?.stopping == true -> "停止中…"
            svc?.running == true -> "停止"
            svc?.countingDown == true -> "取消開始(${svc.startCountdownSeconds}s)"
            else -> "開始"
        }
        badgeVisibility.text = if (Settings(this).badgeVisible) "隱藏懸浮球" else "顯示懸浮球"
        summary.text = Store(this).summary().replace("｜", "\n")
        version.text = "版本：${BuildConfig.BUILD_TIME}\nCommit：${BuildConfig.BUILD_COMMIT}"
        logView.text = consoleTextWithClaimHighlights(AppLog.recent(150).asReversed())
    }
}
