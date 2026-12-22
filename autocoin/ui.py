"""uiautomator 階層 XML 的解析與查詢。"""
from __future__ import annotations

import random
import re
from collections.abc import Iterable, Iterator

from lxml import etree

PKG = "com.shopee.tw"
FREE_TEXT_IDS = frozenset(("public_screen_view", "danmaku_view", "scr_pin", "tv_live_title", "tv_anchor_name"))
_BOUNDS = re.compile(r"\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\]")


class Node:
    """單一 UI 節點的唯讀包裝。"""

    __slots__ = ("_bounds", "el", "rid")

    def __init__(self, el: etree._Element):
        self.el = el
        # RN 的 testID 不一定有套件前綴。一份快照會查詢同一個 ID 多次。
        self.rid = (el.get("resource-id") or "").split(":id/", 1)[-1]
        self._bounds = None

    @property
    def text(self) -> str:
        return self.el.get("text") or ""

    @property
    def desc(self) -> str:
        return self.el.get("content-desc") or ""

    @property
    def clickable(self) -> bool:
        return self.el.get("clickable") == "true"

    @property
    def bounds(self) -> tuple[int, int, int, int]:
        if self._bounds is None:
            m = _BOUNDS.fullmatch(self.el.get("bounds") or "")
            self._bounds = tuple(int(v) for v in m.groups()) if m else (0, 0, 0, 0)
        return self._bounds

    @property
    def center(self) -> tuple[int, int]:
        x1, y1, x2, y2 = self.bounds
        return (x1 + x2) // 2, (y1 + y2) // 2

    @property
    def spot(self) -> tuple[int, int]:
        """節點內的隨機一點：每次都點正中央是同一個像素，很好認。"""
        cx, cy = self.center
        r = min(10, max(2, min(self.width, self.height) // 3))
        return cx + random.randint(-r, r), cy + random.randint(-r, r)

    @property
    def width(self) -> int:
        x1, _, x2, _ = self.bounds
        return x2 - x1

    @property
    def height(self) -> int:
        _, y1, _, y2 = self.bounds
        return y2 - y1

    def iter(self) -> Iterator[Node]:
        """自己與所有子孫節點。"""
        for el in self.el.iter("node"):
            if el.get("package") == PKG:
                yield Node(el)

    def find(self, rid: str) -> Node | None:
        return next((n for n in self.iter() if n.rid == rid), None)

    def texts(self) -> list[str]:
        return [n.text for n in self.iter() if n.text]

    def __repr__(self) -> str:
        return f"<Node {self.rid or '-'} {self.text!r} {self.bounds}>"


class Snapshot:
    """一次 dump 的結果，只保留蝦皮自己的節點。"""

    def __init__(self, xml: str, package: str = "", activity: str = ""):
        self.package = package
        self.activity = activity
        parser = etree.XMLParser(load_dtd=False, resolve_entities=False, no_network=True)
        self._root = etree.fromstring(xml.encode("utf-8"), parser)
        if self._root.getroottree().docinfo.doctype:
            raise ValueError("UI 階層不得包含 DTD")
        self.nodes: list[Node] = []
        self._ids: dict[str, list[Node]] = {}
        hidden = set()
        private = set()
        for el in self._root.iter("node"):
            if el.get("password") == "true":
                private.update(el.iter("node"))
            if el.get("package") != PKG or el in private:
                # 不將其他 App 或密碼欄位的內容留在診斷檔中。
                el.attrib.clear()
                el.text = None
                continue
            node = Node(el)
            self.nodes.append(node)
            self._ids.setdefault(node.rid, []).append(node)
            if node.rid in FREE_TEXT_IDS or node.rid.startswith("live_card_cover_"):
                hidden.update(el.iter("node"))
        # 聊天內容、主播名稱與卡片標題不可用來判斷按鈕、面板、風險提示或餘額。
        self.labels = [n for n in self.nodes if n.el not in hidden and n.text]

    @property
    def xml(self) -> str:
        return etree.tostring(self._root, encoding="unicode")

    def id(self, rid: str) -> Node | None:
        matches = self._ids.get(rid)
        return matches[0] if matches else None

    def by_id(self, rid: str) -> list[Node]:
        return list(self._ids.get(rid, ()))

    def by_prefix(self, prefix: str) -> list[Node]:
        return [n for n in self.nodes if n.rid.startswith(prefix)]

    def text(self, text: str) -> Node | None:
        return next((n for n in self.labels if n.text == text), None)

    def desc(self, desc: str) -> Node | None:
        return next((n for n in self.nodes if n.desc == desc), None)

    def texts_excluding(self, container_ids: Iterable[str]) -> list[str]:
        """全部文字，但略過指定容器底下的（例如聊天室，觀眾可以打任何字）。"""
        container_ids = frozenset(container_ids)
        if container_ids == FREE_TEXT_IDS:
            return [n.text for n in self.labels]
        skip = set()
        for rid in container_ids:
            for box in self.by_id(rid):
                skip.update(box.el.iter("node"))
        return [n.text for n in self.nodes if n.text and n.el not in skip]
