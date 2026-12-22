# 蝦皮直播自動領蝦幣

在蝦皮直播間自動領取：

- **直播間蝦幣**：倒數到了就按「領取」。
- **幸運轉盤**：限粉絲的會自動關注。
- **觀看直播任務**：定時開任務面板，把累積的蝦幣領進「待提領」。
- **提領**（可關閉）：把「待提領」轉進「我的蝦幣」。

有三個版本，操作方式、選房規則與功能支援略有不同：

| | 電腦版 | 手機版 | iOS 版 |
|---|---|---|---|
| 位置 | `autocoin/`（Python） | `android/`（Kotlin App「畫面輔助」） | `ios/`（Python） |
| 怎麼控制手機 | ADB + uiautomator2 | 手機上的無障礙服務 | iPhone 上的 [TouchSynthesis](https://github.com/AnotherAvianJay/TouchSynthesis) + Windows OCR |
| 需要電腦開著 | 要 | 不用 | 要 |

研究過程與畫面元件的細節在 [RESEARCH.md](RESEARCH.md)。

## 它會做什麼

1. 打開直播間右上角的「看更多」列表，挑一間直播間進去，優先順序如下：
   - 轉盤次數還有剩：先挑標「抽獎」的。
   - 電腦版挑卡片上「最多 X」最高的；Android App 依估算的下一筆蝦幣／分鐘排序，紀錄會列出前三名。
2. 待在那間：
   - 倒數到了就領。Android App 每輪最多領 3 次，再回列表重新選房。電腦版通常待到這場沒有直播間蝦幣。
   - 離開會讓倒數重來。同一間暫停再開始，Android App 會恢復本輪次數。
3. 有轉盤就轉。每間一次，一天 10 次。Android App 處理完轉盤後會重新選房，轉盤完成後冷卻 10 分鐘。
4. 每 30 分鐘開一次任務獎勵面板（間隔有 ±25% 抖動），領觀看任務的蝦幣。23:35~23:50 之間會再開一次，因為這筆要當天領。
5. 提領（可關閉）的條件：
   - 待提領 ≥ 5 時，選不超過餘額的最大面額。
   - 收尾時只要剩 ≥ 1 也會提領。
   - **每天最多 3 次**。如果你手動提領過，蝦皮回報上限時程式也會停止提領。
6. 直播間蝦幣用完當天的 100 次、轉盤也用完時，改成每間待 10 分鐘累積觀看任務（每天 90 分鐘）。全部做完就休息到隔天。
7. 蝦皮回報「不符合領取此獎勵資格」「偵測到風險活動」「已達裝置數限制」時，**立刻停止**。

## 電腦版

建議使用 Python 3.11 以上。`status` 和 `--help` 只需 Python 標準函式庫，不會連線到裝置或建立紀錄檔。

```powershell
cd D:\proj\shopee-autocoin
python -m venv .venv
.venv\Scripts\pip install -r requirements.txt

.venv\Scripts\python -m autocoin run            # 開始（Ctrl+C 停止）
.venv\Scripts\python -m autocoin run --hours 3  # 跑 3 小時
.venv\Scripts\python -m autocoin run --no-withdraw  # 不自動提領
.venv\Scripts\python -m autocoin status         # 今天的統計
.venv\Scripts\python -m autocoin scan           # 列出「看更多」裡的直播間
.venv\Scripts\python -m autocoin panel          # 開一次任務面板（領觀看任務、視情況提領）
```

- 裝置序號和 adb port 的預設值在 `autocoin/config.py`，也可以用 `--serial`、`--adb-port` 指定。預設連 5037，不受 `ANDROID_ADB_SERVER_PORT` 影響。
- `run --hours` 只接受正的有限時數。到期後不再開面板、按鍵或提領；已送出的裝置請求可能仍需時間返回。如需收尾，請另行執行 `panel`。
- 同一個專案目錄只允許一個 `run`、`scan` 或 `panel` 執行；仍可同時用 `status` 查詢。統計檔損壞時會停止並保留原檔，請先檢查日期與備份。
- `run` 啟動時可以從桌面開一次蝦皮。之後鎖屏、切到桌面或開啟其他 App 都會暫停；解鎖並切回蝦皮才繼續。執行 `scan`、`panel` 前請先把蝦皮切到前景。
- **電腦版預設會自動提領**，可加 `--no-withdraw` 關閉。讀不到即時餘額時不會送出；送出後若結果不明，當天不再自動提領，請手動確認。
- 紀錄檔在 `logs/autocoin.log`，當天統計在 `state.json`。
- 遇到沒看過的畫面，截圖和 UI 樹會存在 `logs/captures/`。
- 執行中手機會被操作，**不要同時用手機**。畫面紀錄可能包含個人資料，分享前請先遮蔽。
- 建議開啟「充電時保持螢幕常亮」，避免鎖屏中斷。

執行電腦版回歸測試（使用合成畫面和暫存統計檔，不操作手機）：

```powershell
.venv\Scripts\python -m unittest discover -s tests
```

## 手機版（畫面輔助）

Android 11 以上可從 [Nightly](https://github.com/AvianJay/shopee-autocoin/releases/tag/nightly) 下載 `autocoin-nightly.apk`。若要自己編譯，使用 JDK 21 和 Android SDK 36：

```powershell
cd D:\proj\shopee-autocoin\android
.\gradlew.bat :app:testDebugUnitTest :app:lintDebug :app:assembleDebug
adb -P 5037 install -r app\build\outputs\apk\debug\app-debug.apk
```

第一次跑測試會由 Gradle 下載 Robolectric 測試用的 Android 元件，不需要連接實機。自行建置的 Debug 版與 Nightly 簽章不同，請勿直接互相覆蓋。

1. 開啟無障礙服務：設定 → 其他設定 → 無障礙 → 畫面輔助 → 開啟。也可以在 App 裡按「開啟無障礙設定」。
2. 開始的方式有兩種：
   - 打開 App 按「開始」。
   - 點畫面最下面的小黑條「蝦幣 ■ 已停止」。
3. 兩種方式都先倒數 3 秒，再點一次可取消。要用手機時，點小黑條或在 App 裡按「停止」。
   - 按「停止」後會取消後續操作，必須再次按「開始」才會執行。
   - 若系統拒絕或取消手勢、逾時未回覆，程式會停止。請先檢查手機畫面再重新啟動。
   - **連點小黑條 3 下**（相鄰點擊間隔不超過 600 毫秒）會立即停止並隱藏。到 App 按「顯示懸浮條」即可恢復顯示。
   - 回到桌面、切到其他 App 或打開系統選單時會暫停，不會自動切回蝦皮；手動切回蝦皮後才繼續。
4. 「自動提領」**預設關閉**。開啟後仍須讀到當下的可用餘額；若送出後程式中斷或無法確認扣款，當天不再自動送出，請到蝦皮手動確認。
5. 執行中，小黑條會讓螢幕保持亮著。如果手機被鎖住，程式會等你解鎖再繼續。

### Android 統計與紀錄

- 每日統計在午夜換日，保留最後看到的待提領餘額；新一天首次讀到的實際餘額才是「今日起始」。房間累計與本輪次數在凌晨 03:00 重設。
- 「本輪」是這次進房的領取次數，「共」是該直播間的累計。卡片上限改變時，只會重設估算等待用的次數。官方「蝦小編的店(官方)」按最高 1.80、每次 0.30 估算，以平台實際入帳為準。
- 紀錄依凌晨 03:00 日界保留三天，最新在上。左右滑可看長行，往下捲會載入更舊的紀錄。查閱舊紀錄或選取文字時不會插入新行，回到頂端會恢復更新。

## iOS 版

iPhone 上裝 TouchSynthesis（AnotherAvianJay 的 fork，CI 產的 IPA 用 SideStore 裝），電腦跟手機在同一個 Wi-Fi。需要 Windows 的「中文(台灣)」OCR 元件。

1. 手機：「自動鎖定」設成「永不」，打開 TouchSynthesis 按 Start UI Automation → Start Server，再切到蝦皮的「直播」分頁。
2. 電腦：

```powershell
.venv\Scripts\pip install -r ios\requirements.txt
$env:TS_HOST = "192.168.31.196"                 # 手機的 IP
.venv\Scripts\python ios\bot.py run             # 開始（Ctrl+C 停止）
.venv\Scripts\python ios\bot.py run --hours 3 --no-withdraw
.venv\Scripts\python ios\bot.py status          # 今天的統計
.venv\Scripts\python ios\bot.py panel           # 開一次任務面板
.venv\Scripts\python ios\bot.py look            # 印出目前畫面的判讀結果（除錯用）
```

跟 Android 版的差別：

- iOS 讀不到元件樹，畫面全靠截圖 OCR。「領取」按鈕看的是顏色（直播間是橘色，面板是黃色）。
- 沒有「看更多」列表，改成往上滑換台，找有「直播間蝦幣」的直播間。滑了 15 間都沒有的話，就在當下那間累積觀看任務。
- 觀看任務的倒數停住 90 秒，就當作這間的 10 分鐘已經算滿。
- 轉盤、紅包雨還沒做。
- 開不了 App。畫面認不得時只按一次返回，之後就等你把手機切回蝦皮的直播間，不會亂點。
- 等待與點擊沒有抖動。
- 統計存在 `state-ios.json`（iOS 跟 Android 是不同的蝦皮帳號），紀錄檔在 `logs/ios.log`，沒看過的畫面存在 `logs/captures-ios/`。

## Nightly 建置（GitHub Actions）

`.github/workflows/nightly.yml` 在 push 到 `main`、每月 1 日台灣時間 00:00 或手動觸發時建置。先跑單元測試和 Android Lint，通過後才簽署 APK。發布前再驗證簽章，並更新同一個 `nightly` release 的 `autocoin-nightly.apk` 和 `autocoin-nightly.apk.sha256`，不清空其他附件。

需要在 repo 的 Settings → Secrets and variables → Actions 設好這三個：

- `KEYSTORE_BASE64`：`base64 -w0 release.jks` 的輸出
- `KEYSTORE_ALIAS`
- `KEYSTORE_PASSWORD`（同時當 store password 和 key password）

本機沒設這三個環境變數時，`build.gradle.kts` 不會建立 signing config，`assembleDebug` 照常可用。

## 降低機器指紋

風控不只看你裝了什麼，也看**行為的規律性**。所以等待時間與點擊座標都加了隨機抖動：

- 所有等待走 `Jitter.ms()`（Kotlin）/ `doze()`（Python），預設 ±18%。
- 點擊不再落在節點正中央，改成中心 ±9 px 的隨機點；滑動端點也一起位移。
- 每個直播間的上限只往上抽（`Jitter.up()`）：觀看任務的 10 分鐘門檻往下抖會做不完，往上抖只是多待一下。
- 面板間隔 ±25%，收尾時間從固定的 23:40 改成 23:35~23:50 之間每天固定一個值。
- 倒數醒來的提前量從固定 2 秒改成 1~6 秒隨機。

抖動量可調：Python 在 `autocoin/config.py` 的 `jitter` / `tap_jitter_px`，Kotlin 在 `Jitter.kt` 的預設參數。

另外無障礙服務的 `app_name` / `service_description` 刻意寫成中性的「畫面輔助」，因為 `getInstalledAccessibilityServiceList()` 會把這兩個字串連同 package 一起讀走。

## 風險

蝦皮服務條款 6.2(k) 禁止用機器人等軟體使用平台。官方說明也寫了，偵測到風險時會拒絕領取或讓領取按鈕消失。使用前請自行評估。
