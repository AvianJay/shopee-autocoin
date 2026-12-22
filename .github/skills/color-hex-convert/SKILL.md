---
name: color-hex-convert
description: 在 Kotlin / Android 程式碼中，將 Color.rgb(r, g, b) 等顏色定義轉換為 Color.parseColor("#RRGGBB") 寫法，並在行尾以 // rgb(r, g, b) 附註對應的 RGB 數值。當使用者要求把顏色改成 HEX、整理 ConsoleTextColors、轉換色碼格式或補上 RGB 註解、偵測到有修改顏色時啟用。
---

## 轉換與附註規則
1. 將 `Color.rgb(r, g, b)` 轉換為 `Color.parseColor("#RRGGBB")`，HEX 字母一律大寫並補滿兩位（例如 `0` → `00`、`187` → `BB`）。
2. 在同一行結尾加上 Kotlin 註解 `// rgb(r, g, b)`（不可使用 `#` 作為註解符號，以免編譯錯誤）。
3. 若原本寫法已是 `Color.parseColor("#RRGGBB")`，則只補上或同步更新行尾的 `// rgb(r, g, b)` 註解。
4. 完整保留該行上方的中文說明註解、常數名稱與其他無關邏輯。
5. 若日後修改了 HEX 色碼，必須同步更新行尾的 `// rgb(r, g, b)` 數值，避免註解與實際顏色不一致。

## 輸出範例
```kotlin
internal object ConsoleTextColors {
    // 「領取結果：成功」至「確認方式」結尾，以及轉盤成功訊息中的 +X.XX。
    val claimSuccess = Color.parseColor("#00BB00") // rgb(0, 187, 0)
}