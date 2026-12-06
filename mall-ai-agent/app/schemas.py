"""请求 / SSE 事件 / 商品卡片数据结构，零第三方依赖。

字段与设计文档 6.4 节一致；卡片字段一律由服务端组装。
"""

from __future__ import annotations

import json
from dataclasses import dataclass, field, asdict
from typing import Any


@dataclass
class ChatRequest:
    session_id: str
    message: str
    member_id: int | None = None
    current_product_id: int | None = None
    channel: str = "h5"

    @classmethod
    def from_dict(cls, raw: dict[str, Any]) -> "ChatRequest":
        return cls(
            session_id=str(raw.get("session_id") or "anonymous"),
            message=str(raw.get("message") or ""),
            member_id=_as_int(raw.get("member_id")),
            current_product_id=_as_int(raw.get("current_product_id")),
            channel=str(raw.get("channel") or "h5"),
        )


@dataclass
class ToolCall:
    name: str
    args: dict[str, Any] = field(default_factory=dict)


@dataclass
class ProductCard:
    product_id: int
    title: str
    sub_title: str
    image: str
    price: str
    original_price: str
    tags: list[str]
    coupon_hint: str
    stock_hint: str
    deeplink: str
    h5_url: str
    cta: str
    reason: str
    source: str
    disclaimer: str
    position: int = 0

    def to_dict(self) -> dict[str, Any]:
        return asdict(self)


@dataclass
class SSEEvent:
    """设计文档 6.5 节的事件协议。"""

    event: str
    data: dict[str, Any]

    def format(self) -> str:
        payload = json.dumps(self.data, ensure_ascii=False, separators=(",", ":"))
        return f"event: {self.event}\ndata: {payload}\n\n"


def message_event(delta: str) -> SSEEvent:
    return SSEEvent("message", {"delta": delta})


def card_event(cards: list[dict[str, Any]], layout: str, trace: dict[str, Any]) -> SSEEvent:
    return SSEEvent("product_card", {"cards": cards, "layout": layout, "trace": trace})


def clarification_event(missing_slots: list[str]) -> SSEEvent:
    return SSEEvent("clarification", {"missing_slots": missing_slots})


def handoff_event(ticket_id: str, reason: str) -> SSEEvent:
    return SSEEvent("handoff", {"ticket_id": ticket_id, "reason": reason})


def done_event(request_id: str, usage: dict[str, Any] | None = None) -> SSEEvent:
    return SSEEvent("done", {"request_id": request_id, "usage": usage or {}})


def _as_int(value: Any) -> int | None:
    try:
        if value is None or isinstance(value, bool):
            return None
        return int(value)
    except (TypeError, ValueError):
        return None
