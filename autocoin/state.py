"""每日統計與處理過的直播間，存成 JSON，重開程式也記得。"""
from __future__ import annotations

import dataclasses
import json
import logging
import math
import os
import tempfile
from dataclasses import dataclass, field
from datetime import date, datetime, timezone
from pathlib import Path

log = logging.getLogger(__name__)


def local_now() -> datetime:
    """以執行端當地時間決定換日；操作逾時另用單調時鐘。"""
    return datetime.now(timezone.utc).astimezone()


class StateError(RuntimeError):
    """不能確認持久化狀態時停止，不將累積計數重設後繼續操作。"""


@dataclass
class Day:
    date: str
    coin_claims: int = 0            # 直播間蝦幣領取次數（官方上限每天 100）
    coin_total: float = 0.0
    coin_limit_hit: bool = False
    wheel_spins: int = 0            # 轉盤（每天 10 次）
    wheel_total: float = 0.0
    wheel_done: bool = False
    watch_total: float = 0.0        # 在面板領到的觀看任務蝦幣
    watch_minutes: int = 0          # 面板上的觀看進度（滿 90 分鐘）
    watch_done: bool = False
    withdrawals: int = 0            # 提領次數（每天 3 次）
    withdrawn: float = 0.0
    withdrawal_pending: bool = False
    pending: float = 0.0            # 最後一次看到的待提領蝦幣數
    last_panel: float = 0.0         # 最後一次開面板的時間（epoch）
    final_panel: bool = False       # 今天收尾的面板操作做過了沒
    rooms: dict = field(default_factory=dict)

    def room(self, key: str) -> dict:
        return self.rooms.setdefault(key, {"claims": 0, "coins": 0.0, "done": False,
                                           "wheel": False, "watched": False})

    def room_done(self, key: str) -> bool:
        return bool(key) and self.rooms.get(key, {}).get("done", False)


class Store:
    def __init__(self, path: str | Path):
        self.path = Path(path)
        self._day = self._load()

    def _load(self) -> Day:
        today = local_now().date().isoformat()
        try:
            data = json.loads(self.path.read_text(encoding="utf-8"))
            if not isinstance(data, dict):
                raise TypeError
            saved_date = date.fromisoformat(data["date"]).isoformat()
            if saved_date < today:
                return Day(date=today)
            if data["date"] != today:
                raise ValueError
            names = {f.name for f in dataclasses.fields(Day)}
            day = Day(**{k: v for k, v in data.items() if k in names})
            if not isinstance(day.rooms, dict) or not all(isinstance(r, dict) for r in day.rooms.values()):
                raise ValueError
            for room in day.rooms.values():
                claims = room.setdefault("claims", 0)
                coins = room.setdefault("coins", 0.0)
                if type(claims) is not int or claims < 0:
                    raise ValueError
                if type(coins) not in (float, int) or not math.isfinite(coins) or coins < 0:
                    raise ValueError
            for name in ("coin_claims", "wheel_spins", "withdrawals", "watch_minutes"):
                value = getattr(day, name)
                if type(value) is not int or value < 0:
                    raise ValueError
            for name in ("pending", "withdrawn", "coin_total", "wheel_total", "watch_total", "last_panel"):
                value = getattr(day, name)
                if type(value) not in (float, int) or not math.isfinite(value) or value < 0:
                    raise ValueError
            for name in ("withdrawal_pending", "coin_limit_hit", "wheel_done", "watch_done", "final_panel"):
                if type(getattr(day, name)) is not bool:
                    raise ValueError
            day.coin_limit_hit |= day.coin_claims >= 100
            day.wheel_done |= day.wheel_spins >= 10
            return day
        except FileNotFoundError:
            return Day(date=today)
        except (OSError, KeyError, ValueError, TypeError, OverflowError):
            raise StateError(f"{self.path.name} 無法讀取或資料異常，請先檢查日期與統計檔；原檔未變更。") from None

    @property
    def day(self) -> Day:
        today = local_now().date().isoformat()
        if self._day.date > today:
            raise StateError("系統日期倒退，請確認裝置日期後再執行。")
        if self._day.date != today:
            log.info("換日了：%s", self.summary())
            self._day = Day(date=today)
            self.save()
        return self._day

    def save(self):
        tmp = None
        try:
            self.path.parent.mkdir(parents=True, exist_ok=True)
            with tempfile.NamedTemporaryFile(mode="w", encoding="utf-8", dir=self.path.parent,
                                             prefix=f".{self.path.name}.", suffix=".tmp", delete=False) as f:
                tmp = Path(f.name)
                data = {field.name: getattr(self._day, field.name) for field in dataclasses.fields(Day)}
                json.dump(data, f, ensure_ascii=False, allow_nan=False, indent=1)
                f.flush()
                os.fsync(f.fileno())
            tmp.replace(self.path)
            tmp = None
        except (OSError, TypeError, ValueError):
            raise StateError(f"無法安全保存 {self.path.name}，已停止，以免重複操作。") from None
        finally:
            if tmp is not None:
                try:
                    tmp.unlink(missing_ok=True)
                except OSError:
                    log.warning("無法清除暫存統計檔")

    def summary(self) -> str:
        d = self._day
        return (f"{d.date} 直播間蝦幣 {d.coin_claims} 次 +{d.coin_total:.2f}｜"
                f"轉盤 {d.wheel_spins} 次 +{d.wheel_total:.2f}｜"
                f"觀看任務 {d.watch_minutes} 分鐘 +{d.watch_total:.2f}｜"
                f"提領 {d.withdrawals} 次 {d.withdrawn:.0f}｜待提領 {d.pending:.2f}" +
                ("（提領結果待確認，今日暫停自動提領）" if d.withdrawal_pending else ""))
