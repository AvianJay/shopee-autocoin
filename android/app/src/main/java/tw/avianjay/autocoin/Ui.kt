package tw.avianjay.autocoin

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo

const val SHOPEE = "com.shopee.tw"

// 這些容器的文字來自觀眾或直播主，不能拿來辨認面板、提示、按鈕或金額。
private val FREE_TEXT_IDS = setOf("public_screen_view", "danmaku_view", "scr_pin", "tv_live_title", "tv_anchor_name")

/** 一個 UI 節點的快照。讀完就不再碰 AccessibilityNodeInfo，之後的查詢都在記憶體裡做。 */
class N(
    val rid: String,
    val text: String,
    val desc: String,
    val bounds: Rect,
    val clickable: Boolean,
    val index: Int,
) {
    /** 自己和子孫在 [Snap.nodes] 裡的範圍是 [index, end)。 */
    var end: Int = index + 1
    val cx get() = bounds.centerX()
    val cy get() = bounds.centerY()
    val center get() = Pt(cx, cy)
    val width get() = bounds.width()
    val height get() = bounds.height()
    override fun toString() = "N($rid '$text' $bounds)"
}

data class Pt(val x: Int, val y: Int)

/** 一次讀取的畫面，只保留蝦皮自己的節點（跟電腦版的 uiautomator dump 看到的一樣）。 */
class Snap(val nodes: List<N>, val pkg: String, val activity: String) {
    // 一張快照會查詢數十個 ID。保留第一個同名節點，子樹內的查詢仍由 find 限定範圍。
    private val firstById by lazy(LazyThreadSafetyMode.NONE) {
        val ids = HashMap<String, N>()
        for (node in nodes) if (node.rid.isNotEmpty()) ids.putIfAbsent(node.rid, node)
        ids
    }

    val labels: List<N> by lazy(LazyThreadSafetyMode.NONE) {
        val result = ArrayList<N>()
        var index = 0
        while (index < nodes.size) {
            val node = nodes[index]
            if (node.rid in FREE_TEXT_IDS || node.rid.startsWith("live_card_cover_")) {
                index = maxOf(index + 1, node.end)
            } else {
                if (node.text.isNotEmpty()) result.add(node)
                index++
            }
        }
        result
    }

    fun id(rid: String) = firstById[rid]
    fun byPrefix(prefix: String) = nodes.filter { it.rid.startsWith(prefix) }
    fun text(t: String) = labels.firstOrNull { it.text == t }
    fun desc(d: String) = nodes.firstOrNull { it.desc == d }
    fun sub(n: N): List<N> = nodes.subList(n.index, n.end)
    fun find(n: N, rid: String): N? {
        for (i in n.index until n.end) if (nodes[i].rid == rid) return nodes[i]
        return null
    }
    fun texts(n: N) = sub(n).mapNotNull { it.text.takeIf(String::isNotEmpty) }

    /** 給除錯用的文字版 dump。 */
    fun dump(): String = buildString {
        for (n in nodes) {
            if (n.rid.isEmpty() && n.text.isEmpty() && n.desc.isEmpty()) continue
            append("${n.rid.ifEmpty { "-" }}\t${n.text}\t${n.desc}\t${n.bounds.toShortString()}")
            if (n.clickable) append("\tC")
            append('\n')
        }
    }

    companion object {
        fun build(roots: List<AccessibilityNodeInfo>, pkg: String, activity: String): Snap {
            val out = ArrayList<N>(800)
            for (r in roots) walk(r, out, 0)
            return Snap(out, pkg, activity)
        }

        private fun walk(info: AccessibilityNodeInfo, out: MutableList<N>, depth: Int) {
            if (depth > 80 || !info.isVisibleToUser || info.isPassword) return
            val rect = Rect()
            info.getBoundsInScreen(rect)
            val n = N(
                // RN 的 testID 沒有「套件:id/」前綴，substringAfter 找不到時會原樣回傳
                rid = info.viewIdResourceName?.substringAfter(":id/") ?: "",
                text = info.text?.toString() ?: "",
                desc = info.contentDescription?.toString() ?: "",
                bounds = rect,
                clickable = info.isClickable,
                index = out.size,
            )
            out.add(n)
            for (i in 0 until info.childCount) {
                val child = info.getChild(i) ?: continue
                walk(child, out, depth + 1)
            }
            n.end = out.size
        }
    }
}
