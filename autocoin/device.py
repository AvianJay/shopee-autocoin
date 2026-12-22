"""手機連線（ADB + uiautomator2）與基本操作。"""
from __future__ import annotations

import logging
import random
import time

import adbutils
import uiautomator2 as u2
from uiautomator2.exceptions import DeviceError, RPCError

from .ui import PKG, Node, Snapshot

log = logging.getLogger(__name__)
TRANSPORT_ERRORS = (adbutils.AdbError, DeviceError, RPCError, OSError, ValueError, RuntimeError)


class AppInBackground(Exception):
    """前景已變更；不可使用上一張畫面的座標。"""


class DeadlineReached(Exception):
    """本次執行時間已到。"""


class DeviceReadError(RuntimeError):
    """無法取得有效的裝置狀態，可以在重新檢查前景後再讀取。"""


class DeviceActionError(RuntimeError):
    """送出的動作不一定失敗，不能盲目重送。"""


class Device:
    deadline: float | None = None
    _snapshot_device: u2.Device | None = None

    def __init__(self, serial: str, host: str = "127.0.0.1", port: int = 5037):
        self.serial = serial
        # 不用 adbutils 預設的 client：它讀 ANDROID_ADB_SERVER_PORT，使用者環境裡是 5137
        self.adb = adbutils.AdbClient(host=host, port=port)
        self.d: u2.Device | None = None
        try:
            self.connect()
        except TRANSPORT_ERRORS:
            raise DeviceReadError("無法連接裝置，請確認 ADB 連線。") from None

    def connect(self):
        if ":" in self.serial:  # 無線偵錯
            try:
                self.adb.connect(self.serial, timeout=10)
            except TRANSPORT_ERRORS as e:
                log.warning("adb connect 失敗：%s", type(e).__name__)
        self.d = u2.connect(self.adb.device(self.serial))

    def _check_deadline(self):
        if self.deadline is not None and time.monotonic() >= self.deadline:
            raise DeadlineReached()

    def _retry(self, fn):
        """只有讀取可以重試；操作逾時不代表裝置沒有執行。"""
        for attempt in range(3):
            self._check_deadline()
            try:
                return fn()
            except TRANSPORT_ERRORS as e:
                if attempt == 2:
                    raise DeviceReadError("讀取裝置狀態失敗") from None
                log.warning("裝置讀取失敗（%s），重新連線後重試", type(e).__name__)
                wait = 3 * (attempt + 1)
                if self.deadline is not None:
                    wait = min(wait, max(0.0, self.deadline - time.monotonic()))
                time.sleep(wait)
                self._check_deadline()
                try:
                    self.connect()
                except TRANSPORT_ERRORS as e2:
                    log.warning("重新連線失敗：%s", type(e2).__name__)

    def _act(self, fn, *, expected_package: str = PKG):
        self._check_deadline()
        device = self.d
        if self._snapshot_device is not None and self._snapshot_device is not device:
            raise AppInBackground()
        if not self.screen_on() or self.locked() or self.d is not device:
            raise AppInBackground()
        # 只讀一次，失敗就丟棄整個舊動作；重新連線後畫面可能早已改變。
        try:
            foreground = self.d.app_current().get("package")
        except TRANSPORT_ERRORS:
            raise AppInBackground() from None
        if not expected_package or foreground != expected_package:
            raise AppInBackground()
        self._check_deadline()
        try:
            fn()
        except TRANSPORT_ERRORS:
            raise DeviceActionError("裝置未回覆，操作結果不明，請檢查手機後再啟動。") from None

    def shell(self, cmd: str) -> str:
        return self._retry(lambda: self.adb.device(self.serial).shell(cmd))

    # ---------- 讀取 ----------
    def snapshot(self) -> Snapshot:
        xml = self._retry(lambda: self.d.dump_hierarchy())
        device = self.d
        cur = self.current()
        if self.d is not device or cur.get("package") != PKG:
            raise AppInBackground()
        try:
            snapshot = Snapshot(xml, PKG, cur.get("activity", ""))
        except (SyntaxError, ValueError):
            raise DeviceReadError("畫面結構無法解析") from None
        self._snapshot_device = device
        return snapshot

    def current(self) -> dict:
        try:
            return self._retry(lambda: self.d.app_current())
        except DeviceReadError:
            return {}

    def screen_on(self) -> bool:
        return "mWakefulness=Awake" in self.shell("dumpsys power | grep mWakefulness=")

    def locked(self) -> bool:
        return "isKeyguardShowing=true" in self.shell("dumpsys window | grep isKeyguardShowing")

    def home_package(self) -> str:
        out = self.shell("cmd package resolve-activity --brief -a android.intent.action.MAIN "
                         "-c android.intent.category.HOME").strip().splitlines()
        return out[-1].split("/")[0] if out else ""

    def last_toast(self) -> str:
        try:
            return self._retry(lambda: self.d.last_toast) or ""
        except DeviceReadError:
            return ""

    def clear_toast(self):
        device = self.d
        self._retry(lambda: self.d.clear_toast())
        if self.d is not device:
            raise AppInBackground()

    def screenshot(self, path: str):
        self._act(lambda: self.d.screenshot(path))

    # ---------- 操作 ----------
    # 抖動量：每次都點同一個像素、滑動時間一模一樣，是很明顯的機器特徵
    tap_jitter_px = 9
    swipe_jitter = 0.3

    def _jitter_xy(self, x: int, y: int) -> tuple[int, int]:
        r = self.tap_jitter_px
        return x + random.randint(-r, r), y + random.randint(-r, r)

    def tap(self, x: int, y: int):
        jx, jy = self._jitter_xy(x, y)
        self._act(lambda: self.d.click(jx, jy))

    def tap_node(self, node: Node | None):
        if node is None or node.width <= 0 or node.height <= 0:
            raise DeviceReadError("找不到可點擊的畫面元件")
        self.tap(*node.spot)

    def swipe(self, fx: int, fy: int, tx: int, ty: int, duration: float = 0.4):
        dx, dy = random.randint(-12, 12), random.randint(-12, 12)
        dur = max(0.05, duration * random.uniform(1 - self.swipe_jitter, 1 + self.swipe_jitter))
        self._act(lambda: self.d.swipe(fx + dx, fy + dy, tx + dx, ty + dy, duration=dur))

    def back(self):
        self._act(lambda: self.d.press("back"))

    def launch(self, launcher: str):
        self._act(lambda: self.d.app_start(PKG), expected_package=launcher)

    def restart_app(self):
        self._act(lambda: self.d.app_start(PKG, stop=True))
