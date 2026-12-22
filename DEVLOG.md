# 開發紀錄

本文記錄可從 Git 歷史及已確認需求追溯的 Android 版功能、規則與觀察。未能確認的根因不作推測；尚待確認的現象會標為「待查」。

### 2026-12-19 10:12:39 — 擴充 console 狀態與餘額上色
- **涉及檔案**：`android/app/src/main/java/tw/avianjay/autocoin/ConsoleTextColors.kt`、`android/app/src/main/java/tw/avianjay/autocoin/MainActivity.kt`、`android/app/src/test/java/tw/avianjay/autocoin/ConsoleColorTest.kt`
- **變更說明**：直播間沒有「看更多」及沒有合適直播間訊息改為紅色；掃描摘要標藍；待提領金額及變動位數的觀看任務 `N/90` 進度標綠。新增相應訊息範圍與色值測試，保留既有開始訊息顏色設定。
- **驗證結果**：`ConsoleColorTest` 與 `:app:assembleDebug` 通過。

### 2026-12-19 00:50:36 — 擴充 console 訊息上色
- **涉及檔案**：`android/app/src/main/java/tw/avianjay/autocoin/ConsoleTextColors.kt`、`android/app/src/main/java/tw/avianjay/autocoin/MainActivity.kt`、`android/app/src/test/java/tw/avianjay/autocoin/ConsoleColorTest.kt`
- **變更說明**：集中補充 console 顏色常數及其對應訊息註解，並為進房計數、轉盤各狀態、開始／停止及選房依據相關指定片段套用個別顏色；保留既有成功領取、前景提示與進出房上色。
- **驗證結果**：`ConsoleColorTest` 與 `:app:assembleDebug` 通過。

## 直播間探索與蝦幣領取

- 掃描「看更多」直播卡片時，以直播間識別值去重，最多掃描 `explorePages + 1` 頁；連續頁沒有新卡片時提早結束。候選房依轉盤優先、蝦幣效率及觀看任務等條件挑選。
- 蝦幣候選依預估蝦幣／分鐘排序。預估會納入首次等待、領取後的等待增加及切換直播間耗時；log 顯示排名依據，避免只因單次最高蝦幣數而選房。
- 每次領取後，下次直播間蝦幣的等待會增加；新一波獎勵開始時重新計算等待懲罰。
- 單次進入直播間最多領取 3 次。轉盤處理完成、失敗或遇到每日上限後離開直播間並重新掃描，不在同一房接著領取直播間蝦幣。
- 直播間蝦幣領取若遇到最高蝦幣數變更，效率排序用的房間領取次數會重設，避免用舊獎勵波次的次數估算新一波效率；懸浮條的房間累計次數另行保存。
- 曾討論「符合門檻的房都領過一輪後多滑兩次」；當時選擇只說明、不修改。此額外下滑規則未實作。

## 直播間計數與跨日資料

- 懸浮狀態會分開顯示目前進房本輪次數與房間累計次數；「最高 X」變動時，效率排序用的房間領取次數重設。
- 手動停止後再開始，若仍是同一個直播間，會從儲存資料恢復本輪成功次數；離開直播間、回到列表或切換房間時結束舊輪次。
- 房間配對／累計紀錄於凌晨 3 點後，在程式下次讀取或更新時清除；不另設背景排程。其他每日統計依原有日界線重設。
- 每日新增待提領蝦幣改以每日第一次啟用時的待提領餘額為基準，不再只統計由程式領取的金額。之後餘額增加而無法歸因於程式操作的部分，計入直播間蝦幣項目；直播間、任務及轉盤等非程式直接領取來源亦依此口徑呈現。
- 待提領餘額跨日保留，不因每日統計換日而歸零；新日的其他每日統計仍按日重設。
- 自動提領預設關閉，需由使用者自行開啟。

## 懸浮狀態條與 console

- 懸浮狀態條用來顯示開始／停止及機器人進度；開始、尋找房間、等待離開、直播間領取等狀態會更新文字。狀態條可由 App 介面控制顯示／隱藏。
- 領取狀態分為「正在點擊領取」與「正在確認領取」，成功後更新本輪及累計狀態。
- console 增加掃描摘要（直播間數、門檻符合數、轉盤標記數、掃描頁數及下滑次數）、選房理由、進房次數恢復／新開提示，以及領取成功、失敗、切房取消記帳與逾時未確認等結果。
- 領取結果會指出成功確認方式：成功提示或倒數重新開始。診斷訊息使用可顯示於 App console 的資訊／警告層級；詳細除錯 log 不一定顯示在 UI console。

## 懸浮條三連點：最新變更與待查現象

- 三連點判定為相鄰點擊間隔不超過 600 毫秒；第三次點擊會停止機器人、保存懸浮條為隱藏，並隱藏懸浮條。設計目標是留在目前 App，不透過 Shopee 畫面完成操作；單點原有開始／停止行為保留。
- 已有 Robolectric 測試檢查三連點後機器人停止、懸浮條隱藏、隱藏設定保存，且沒有啟動其他 Activity。
- 變更後已執行 `:app:testDebugUnitTest --tests tw.avianjay.autocoin.CoinServiceStopTest` 與 `:app:assembleDebug`，皆通過。
- **待查／可能的嚴重錯誤：** 目前每次點擊會立即執行原本的單擊開始／停止動作，並非等 600 毫秒確認是否構成三連點。因此三連點的前兩下可能已先啟動或停止機器人；特別是原本停止時，第一下會開始機器人，可能在第三下隱藏懸浮條前操作或切換 Shopee。現有測試只檢查最後狀態，沒有覆蓋這段中間行為或真機操作；實際錯誤現象及根因尚未確認。

## GitHub Actions APK 建置

- APK workflow 保留 push 到 `main` 及手動觸發；另新增每月 1 日台灣時間 00:00 的排程。
- GitHub Actions cron 使用 UTC，在每月 UTC 日期 28–31 日 16:00 觸發，再以 `Asia/Taipei` 日期是否為 1 日作為建置門檻，以涵蓋不同月份長度並避免月末多次建置。
- 建置會更新同一個 `nightly` release 並替換舊 APK assets，不會每次建立新的 release。

## 相關 Android 檔案

- `android/app/src/main/java/tw/avianjay/autocoin/Bot.kt`：掃描、選房、直播間操作、領取及 console 訊息。
- `android/app/src/main/java/tw/avianjay/autocoin/Store.kt`：設定、每日統計、待提領餘額及房間／本輪計數持久化。
- `android/app/src/main/java/tw/avianjay/autocoin/CoinService.kt`：無障礙服務、懸浮狀態條及開始／停止操作。
- `android/app/src/main/java/tw/avianjay/autocoin/MainActivity.kt`：App 內控制項及懸浮條顯示設定。

## 可追溯提交

- `18aadf3`：懸浮條連點隱藏與停止；有「感覺有嚴重錯誤」的待查紀錄，詳見上節。
- `658f933`：APK workflow 改為每月排程。
- `1c3d322`：細化 Android console 訊息。
- `871cf8d`：待提領餘額跨日保留。
- `6bfe9be`：拆分懸浮條點擊領取與確認領取狀態。
- `9082e8e`、`69754df`、`ee645a9`：修正懸浮條直播間輪次與房間累計顯示。
- `fcc7c46`：修正轉盤結束後離開直播間的流程。
- `1f4e42b`、`599a80a`：Android 停止／恢復、房間限制及直播間蝦幣等待與判斷相關調整。
- `dcc64dc`、`d232f4b`、`46b87f2`：待提領／每日增加統計來源與轉盤冷卻、獎勵狀態相關調整。

---

### 版面位置修正

- 版本與 Commit 資訊放在提領統計下方，與提領資訊之間保留間距；統計欄位及 console 區域間距不變。

## 依日期排序的開發紀錄

## 2026-12-16 — 記錄最高 X 變更與懲罰次數歸零

- **涉及檔案**：`android/app/src/main/java/tw/avianjay/autocoin/Bot.kt`、`android/app/src/main/java/tw/avianjay/autocoin/Store.kt`、`android/app/src/test/java/tw/avianjay/autocoin/BotWheelTest.kt`
- **變更說明**：掃描或進房核對直播間資料時，若已知的最高 X 與新掃描值不同，懲罰次數重設時會在 console 記錄直播間名稱、變更前後最高 X，以及本波已領次數歸零。首次建立最高 X 紀錄不視為變更，不輸出重設訊息。
- **原因**：讓使用者能確認哪些直播間因獎勵上限變化而重新計算領取等待懲罰，並能看到重設前的次數。
- **驗證**：`BotWheelTest` 與 `StorePendingTest` 定向測試通過；新增測試涵蓋最高 X 由 0.40 變為 0.60、懲罰次數由 2 歸零的 console 訊息。

## 2026-12-17 23:54:41 — 調整 console 進出房訊息

- **涉及檔案**：`android/app/src/main/java/tw/avianjay/autocoin/Bot.kt`、`android/app/src/main/java/tw/avianjay/autocoin/MainActivity.kt`、相關測試
- **變更說明**：前景等待訊息從「前景是」至行尾改為橘色；進出房訊息補上「直播間」與左右箭頭，目的顯示為「轉盤／直播間蝦幣／觀看任務」，僅箭頭及目的標籤以 `#009100` 顯示。新增 console 色彩、前景提示與進出房文字測試。
- **驗證結果**：`ConsoleColorTest`、`BotForegroundTest`、`BotWheelTest` 與 `:app:assembleDebug` 通過。

## 2026-12-17 — 懸浮條啟動加入 3 秒倒數

- **涉及檔案**：`android/app/src/main/java/tw/avianjay/autocoin/CoinService.kt`、`android/app/src/test/java/tw/avianjay/autocoin/CoinServiceStopTest.kt`
- **變更說明**：從懸浮條啟動時改為呼叫共用的 3 秒倒數流程；倒數期間再次點擊仍可取消，停止中的機器人操作不變。
- **原因**：讓懸浮條啟動與 App 內啟動按鈕一致，避免點一下便立即開始自動操作。
- **驗證**：新增測試確認點擊懸浮條先顯示 3 秒倒數，倒數結束才啟動機器人。

## 2026-12-17 — 官方蝦小編直播間採固定蝦幣估值

- **涉及檔案**：`android/app/src/main/java/tw/avianjay/autocoin/Bot.kt`、`android/app/src/test/java/tw/avianjay/autocoin/BotWheelTest.kt`、`android/app/src/test/java/tw/avianjay/autocoin/BotRoomRotationTest.kt`
- **變更說明**：直播間名稱或卡片名稱為「蝦小編的店(官方)」時，不採用卡片讀到的最高 X；選房門檻、效率排序及房間懲罰紀錄一律以最高 1.8 蝦幣估算。成功領取後的每日與房間統計固定記入 0.3 蝦幣，console 也標示此為估值。
- **原因**：此官方直播間顯示的最高 X 並非實際獎勵數據，避免錯誤值影響選房、等待懲罰和蝦幣統計。
- **驗證**：新增測試確認低於一般門檻的讀取值仍可依固定估值入選，並確認成功領取記帳為 0.30、最高值保存為 1.8。

## 2026-12-17 — Console 保留三天紀錄

- **涉及檔案**：`android/app/src/main/java/tw/avianjay/autocoin/AppLog.kt`、`android/app/src/test/java/tw/avianjay/autocoin/AppLogConsoleTest.kt`
- **變更說明**：Console 改為依每日 03:00 日界線保留三天，不再於 03:00 清空全部紀錄。00:00–02:59 以昨日作為保留日，並保留今天已產生的紀錄；03:00 起以今天作為保留日。舊紀錄在 AppLog 下次初始化、讀取或寫入時清理。
- **原因**：符合指定保留範圍：1/4 00:01 可看到 1/1–1/4；1/4 03:01 可看到 1/2–1/4。
- **驗證**：新增跨 03:00 邊界的日期範圍測試，覆蓋上述兩種保留結果。

## 2026-12-17 — Console 成功領取訊息標綠

- **涉及檔案**：`android/app/src/main/java/tw/avianjay/autocoin/MainActivity.kt`、`android/app/src/test/java/tw/avianjay/autocoin/ConsoleColorTest.kt`
- **變更說明**：App 內 console 中，資訊層級且以「領取結果：成功」開頭的直播間蝦幣成功訊息，從「領取結果」至「（確認方式：...）」結尾套用顏色；其他訊息及紀錄文字不變。初始顏色為 `#00EC00`。
- **原因**：讓成功領取訊息在 console 更容易辨識。
- **驗證**：新增測試檢查顏色、起訖位置，並確認一般訊息與警告層級不套色。

## 2026-12-17 — 縮小成功領取訊息上色範圍

- **涉及檔案**：`android/app/src/main/java/tw/avianjay/autocoin/MainActivity.kt`、`android/app/src/test/java/tw/avianjay/autocoin/ConsoleColorTest.kt`
- **變更說明**：保留使用者調整的 `rgb(0, 187, 0)`；上色範圍改為從「領取結果」開始，至全形右括號 `）`（確認方式內容結尾）為止，不再包含前面的時間／`I` 或後方房間統計。
- **原因**：只突出領取成功及確認方式，降低整行綠色造成的干擾。
- **驗證**：測試檢查精確起訖範圍、顏色，以及缺少確認方式時不套色。

## 2026-12-17 — 隱藏 Console 資訊與警告標記

- **涉及檔案**：`android/app/src/main/java/tw/avianjay/autocoin/MainActivity.kt`、`android/app/src/test/java/tw/avianjay/autocoin/ConsoleColorTest.kt`
- **變更說明**：App 內 console 顯示時移除時間戳後的 `I`（資訊）、`W`（警告）與 `E`（錯誤）標記。儲存的原始紀錄與診斷檔不變，成功領取訊息的綠色範圍仍從「領取結果」至確認方式結尾。
- **原因**：依需求簡化 console，不顯示訊息等級代碼。
- **驗證**：測試確認 I/W/E 標記皆隱藏，並驗證成功訊息上色位置。

## 2026-12-17 — 調整首頁統計欄位排列

- **涉及檔案**：`android/app/src/main/java/tw/avianjay/autocoin/MainActivity.kt`、`android/app/src/test/java/tw/avianjay/autocoin/HomeSummaryLayoutTest.kt`
- **變更說明**：「今日起始」、「今日增加」、「待提領」移至「直播間蝦幣」、「轉盤」、「觀看任務」右側，兩欄各自左對齊且垂直置中排列；提領次數保留在統計區下方。版本與 Commit 資訊移至統計上方，統計區原有上下留白與 console 分隔線留白保留。
- **原因**：讓每日餘額摘要與各來源蝦幣統計並排顯示，減少首頁垂直佔用。
- **驗證**：新增統計摘要欄位解析測試，確認左右欄位映射正確。

## 2026-12-17 — Console 改為橫向捲動

- **涉及檔案**：`android/app/src/main/java/tw/avianjay/autocoin/MainActivity.kt`、`android/app/src/test/java/tw/avianjay/autocoin/ConsoleLayoutTest.kt`
- **變更說明**：Console 文字關閉自動折行，改用水平捲動檢視包住文字區；外層仍保留垂直捲動，原有文字選取及成功訊息上色不變。
- **原因**：長訊息自動換行後續行沒有日期，改成水平捲動可維持每條原始紀錄的單行顯示。
- **驗證**：新增版面測試確認文字啟用水平捲動，並置於水平與垂直捲動容器內。

## 2026-12-17 — 修正 Console 捲動位置重設

- **涉及檔案**：`android/app/src/main/java/tw/avianjay/autocoin/MainActivity.kt`、`android/app/src/test/java/tw/avianjay/autocoin/ConsoleLayoutTest.kt`
- **變更說明**：首頁每秒刷新時，只有 console 內容確實改變才重新設定文字；有新內容時保存並在版面更新後還原水平、垂直捲動位置。
- **原因**：使用者回報瀏覽 console 時會彈回最左／最上；原因是每秒刷新都重設 TextView 內容，即使內容相同也會重置捲動。
- **驗證**：新增測試確認內容未變時不重新指定文字，避免刷新重置捲動狀態。

## 2026-12-18 22:50:11 — 精簡進出房目的文字

- **涉及檔案**：`android/app/src/main/java/tw/avianjay/autocoin/Bot.kt`、`android/app/src/main/java/tw/avianjay/autocoin/MainActivity.kt`、相關測試
- **變更說明**：進入直播間訊息的目的標籤移除方括號，離開直播間訊息不再顯示目的；同步調整目的文字上色範圍與訊息測試。
- **驗證結果**：`ConsoleColorTest`、`BotWheelTest` 與 `:app:assembleDebug` 通過。

## 2026-12-18 23:21:18 — 顯示保留日期內的全部 console 訊息

- **涉及檔案**：`android/app/src/main/java/tw/avianjay/autocoin/AppLog.kt`、`android/app/src/main/java/tw/avianjay/autocoin/MainActivity.kt`、`android/app/src/test/java/tw/avianjay/autocoin/AppLogConsoleTest.kt`
- **變更說明**：移除 console 最近 150 筆的顯示上限，讓三個 03:00 日界線日期保留範圍內的訊息全部顯示；既有日期保留規則不變。新增超過原上限仍完整顯示的測試。
- **驗證結果**：新增的 console 全量輸出測試與 Debug APK 建置通過；完整 `AppLogConsoleTest` 執行時，既有的 `truncatedConsoleEntryDoesNotEraseHistoryOrBreakLaterAppends` 測試因損壞資料 fixture 失敗，與本次顯示筆數修改無關。

## 2026-12-18 23:54:51 — 調整轉盤成功訊息

- **涉及檔案**：`android/app/src/main/java/tw/avianjay/autocoin/Bot.kt`、`android/app/src/test/java/tw/avianjay/autocoin/BotWheelTest.kt`
- **變更說明**：轉盤獎勵成功訊息改以「轉盤成功」開頭，移除打勾符號；獎勵數量、直播主與剩餘次數格式不變。
- **驗證結果**：`BotWheelTest` 與 `:app:assembleDebug` 通過。

## 2026-12-19 00:34:53 — 集中管理 console 文字顏色

- **涉及檔案**：`android/app/src/main/java/tw/avianjay/autocoin/ConsoleTextColors.kt`、`android/app/src/main/java/tw/avianjay/autocoin/MainActivity.kt`
- **變更說明**：新增 console 文字顏色設定檔，集中管理成功領取、前景警告及進出房訊息顏色；console 渲染器改由此設定讀取，便於後續調整。
- **驗證結果**：`ConsoleColorTest` 與 `:app:assembleDebug` 通過。

## 2026-12-22 16:02:24 — PR #7 合併前修正與驗證

- **首頁與紀錄**（`AppLog.kt`、`Console.kt`、`MainActivity.kt`、`Store.kt`）：記錄讀取與上色移至背景，每次載入 120 筆，往下捲才接續載入；查閱舊訊息時不插入新行。統計沒有變動時重用上一份摘要。修正寫入中斷後新 JSON 緊接在壞行後面的問題；整理時逐行寫入同目錄的暫存檔，再原子替換。
- **懸浮條**（`CoinService.kt`）：第一下可立即停止，第二下不重啟，停止中仍可接收第三下並隱藏。已補測倒數取消後的舊回呼、工作執行緒剛退出以及尚未退出時的連點；釐清上方三連點待查項目。
- **選房與記帳**（`Bot.kt`、`Store.kt`、`Screens.kt`、`Ui.kt`）：批次寫入本次掃描的最高額，前三名與實際選擇共用同一份結果，修正房名含 `%` 時的格式錯誤。卡片重用、房間切換、只有 Toast 的領取上限及未確認的領取不再沿用舊畫面重試。聊天文字不參與按鈕和餘額判讀。觀看任務需確認待提領增加才記帳，提領送出前先保存狀態，結果不明時當天不再自動送出。
- **建置**（`.github/workflows/nightly.yml`、`android/app/build.gradle.kts`、`README.md`）：沿用每月 1 日台灣時間 00:00、push 到 `main` 和手動觸發，直接指定 `Asia/Taipei`，不再啟動月末檢查工作。由 Gradle 預先解析 Robolectric SDK；簽署前先跑測試與 Lint，驗證 APK 簽章後只替換同名附件。
- **本機驗證**：原 PR 59 項測試中有 3 項失敗（截斷紀錄、顏色、縮排）；修正後 93 項全過。新增合成畫面重播與 API 30、34、36、37 小螢幕版面測試。已有依賴快取下，離線乾淨建置 Debug 與未簽署 Release 成功，Lint 無錯誤，`actionlint` 通過。未操作真機或實際帳號。

## 2026-12-22 16:27:48 — 電腦版執行時限、狀態保存與 Android 操作保護

- **電腦版**（`autocoin/__main__.py`、`bot.py`、`device.py`、`state.py`）：讀取可以重試，但按鍵、點擊、滑動不再因通訊中斷而重送。使用單調時鐘限制執行時間，切換 App、鎖定、換連線或超時均不使用舊座標。同一目錄的操作命令互斥，查詢統計時不開啟裝置。暫存檔同步後原子替換，狀態異常時不覆蓋。提領前保存待確認狀態，未確認扣款時當日不重送。
- **畫面解析**（`autocoin/ui.py`、`screens.py`）：單次解析建立 ID 索引，保留重複 ID 與子樹查詢順序。聊天室與卡片文字不能冒充面板按鈕；忽略其他 App 和密碼節點。在同一台電腦讀取 855 節點的合成畫面（含 850 個聊天節點），每組 15 次取 5 組中位數，解析、判斷畫面、讀取直播間與過濾提示的時間約為原先四分之一，不含裝置傳輸。
- **Android**（`Bot.kt`、`Store.kt`、`CoinService.kt`）：本地記錄滿 100 次或轉盤滿 10 次時主動套用每日上限。手勢被拒、取消或沒有完成回覆時不繼續操作；統計無法載入時不授權自動提領。
- **驗證**：`tests/test_desktop.py` 36 項與 Android 98 項測試通過，Ruff、Android Lint、Debug / Release 建置通過。測試僅用假裝置及暫存檔。已核對 PR #7 / #8 合併後的 Nightly 84 與上一版使用同一簽章，APK 檢查碼符合。

## 2026-12-22 16:40:31 — 固定倒數截止時間及測試執行順序

- **涉及檔案**：`CoinService.kt`、`CoinServiceStopTest.kt`。
- **原因與修正**：Nightly 85 在簽署前因懸浮條倒數測試失敗而中止。測試不再一次快轉越過倒數終點，改為檢查 2999 毫秒時尚無工作執行緒、最後一個回呼排在 3000 毫秒，只跑該回呼再驗證取消啟動。實際排程則以原截止時間計算下一次等待，不累積主執行緒延遲。
- **驗證**：服務測試連續重跑三輪通過。另新增第一個回呼延後 450 毫秒的回歸案例；完整 Android 99 項測試無失敗或略過，Lint 無錯誤，Debug / Release 建置通過。
