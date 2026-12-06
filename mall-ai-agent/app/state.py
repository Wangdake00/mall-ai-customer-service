"""LangGraph 状态对象，零第三方依赖。

用 TypedDict 而非 dataclass：LangGraph 的 StateGraph 直接接受 dict 形态状态，
同时纯函数层与 eval 也不需要任何第三方包。
"""

from __future__ import annotations

from typing import Any, TypedDict


class AgentState(TypedDict, total=False):
    session_id: str
    request_id: str
    message: str
    member_id: int | None
    current_product_id: int | None
    channel: str

    intent: str
    slots: dict[str, Any]
    confidence: float
    retrieved_docs: list[dict[str, Any]]
    tool_calls: list[dict[str, Any]]
    tool_violations: list[str]
    card_ids: list[int]
    events: list[dict[str, Any]]
    handoff_reason: str
    blocked: bool
