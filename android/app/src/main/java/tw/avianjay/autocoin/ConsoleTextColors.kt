package tw.avianjay.autocoin

import android.graphics.Color

internal object ConsoleTextColors {
    // 「領取結果：成功」至「確認方式」結尾，以及轉盤成功訊息中的 +X.XX。
    val claimSuccess = Color.parseColor("#00BB00") // rgb(0, 187, 0)

    // 「前景是」至該行結尾。
    val foregroundWarning = Color.parseColor("#FF8000") // rgb(255, 128, 0)

    // 「直播間沒有『看更多』」與「沒有合適的直播間」。
    val roomUnavailable = Color.parseColor("#EA0000") // rgb(234, 0, 0)

    // 進出直播間箭頭與名稱，以及目的標籤；「進房計數」。
    val roomNavigation = Color.parseColor("#009100") // rgb(0, 145, 0)

    // 「掃描摘要」。
    val scanSummary = Color.parseColor("#0072E3") // rgb(0, 114, 227)

    // 「待提領 XX.XX」及觀看任務進度「XX/90」。
    val pendingBalance = Color.parseColor("#00DB00") // rgb(0, 219, 0)

    // 「轉盤成功」與「今天還能轉 N 次」，以及「轉盤完成」與「冷卻 N 分鐘」。
    val wheelStatus = Color.parseColor("#02C874") // rgb(2, 200, 116)

    // 「轉盤限粉絲」。
    val wheelFollowRequired = Color.parseColor("#FFD306") // rgb(255, 211, 6)

    // 「轉盤今天的次數用完了」及「沒有可領蝦幣目標」。
    val attentionWarning = Color.parseColor("#F75000") // rgb(247, 80, 0)

    // 「轉盤沒有結果」。
    val wheelNoResult = Color.parseColor("#F75000") // rgb(247, 80, 0)

    // 「開始」訊息。
    val startMessage = Color.parseColor("#00AEAE") // rgb(0, 174, 174)

    // 「已停止」訊息。
    val stoppedMessage = Color.parseColor("#CE0000") // rgb(206, 0, 0)

    // 「選房依據」。
    val selectionReason = Color.parseColor("#0072E3") // rgb(0, 114, 227)

    // 「轉盤優先」與「蝦幣效率最高」。
    val selectionStrategy = Color.parseColor("#46A3FF") // rgb(70, 163, 255)
}
