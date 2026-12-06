"""Agent 编排：设计文档 5.1 节状态机。

节点顺序 guard → intent → retrieve → act → verify → respond。
每个节点是纯函数，返回 state 增量；LangGraph 可用时编译成图执行，
未安装 langgraph 时按同一批节点顺序执行，保证离线评估与联调结果一致。
"""

from __future__ import annotations

import uuid
from dataclasses import dataclass
from typing import Any

from .assembler import ProductCardAssembler
from .guard import detect_prompt_injection, sanitize_tool_args
from .llm import BaseLLM, LLMError
from .portal_client import BasePortalClient, PortalError
from .retriever import BM25Retriever, load_seed
from .schemas import (
    SSEEvent,
    card_event,
    clarification_event,
    done_event,
    handoff_event,
    message_event,
)
from .state import AgentState

_GUIDE_WORDS = ("有货", "多少钱", "什么价", "推荐", "想买", "买", "这款", "这个", "商品", "链接", "看看")
_ORDER_WORDS = ("订单", "物流", "发货", "收货", "付款")
_AFTERSALE_WORDS = ("退货", "退款", "售后", "换货", "投诉")


@dataclass
class Deps:
    portal: BasePortalClient
    retriever: BM25Retriever
    assembler: ProductCardAssembler
    llm: BaseLLM


def new_state(session_id: str, message: str, member_id: int | None = None,
              current_product_id: int | None = None, channel: str = "h5") -> AgentState:
    return AgentState(
        session_id=session_id,
        request_id=uuid.uuid4().hex,
        message=message,
        member_id=member_id,
        current_product_id=current_product_id,
        channel=channel,
        intent="unknown",
        slots={},
        confidence=1.0,
        retrieved_docs=[],
        tool_calls=[],
        tool_violations=[],
        card_ids=[],
        events=[],
        handoff_reason="",
        blocked=False,
    )


def detect_intent(message: str) -> str:
    msg = message or ""
    if any(w in msg for w in _GUIDE_WORDS):
        return "product_guide"
    if any(w in msg for w in _ORDER_WORDS):
        return "order_query"
    if any(w in msg for w in _AFTERSALE_WORDS):
        return "aftersale"
    return "faq"


def _append(events: list[dict[str, Any]], *evts: SSEEvent) -> list[dict[str, Any]]:
    return events + [{"event": e.event, "data": e.data} for e in evts]


def _resolve_candidates(state: AgentState, deps: Deps) -> list[int]:
    """P0 显式商品名识别：上下文注入优先，其次用商品名词典做最长子串匹配。"""
    current = state.get("current_product_id")
    if current:
        return [int(current)]
    index = deps.portal.list_product_index()
    msg = state.get("message", "")
    matched = sorted(
        ((len(name), pid) for pid, name in index if name and name in msg),
        reverse=True,
    )
    return [pid for _, pid in matched[:3]]


# ---- 节点（返回 state 增量） -------------------------------------------------

def node_guard(state: AgentState, deps: Deps) -> dict[str, Any]:
    if detect_prompt_injection(state.get("message", "")):
        rid = state.get("request_id", "")
        return {
            "blocked": True,
            "intent": "blocked",
            "handoff_reason": "prompt_injection_detected",
            "events": _append(
                state.get("events", []),
                message_event("检测到不安全的请求内容，已停止自动回复。"),
                handoff_event(f"T-{rid[:8]}", "prompt_injection_detected"),
                done_event(rid, {"blocked": True}),
            ),
        }
    return {"blocked": False}


def node_intent(state: AgentState, deps: Deps) -> dict[str, Any]:
    if state.get("blocked"):
        return {}
    return {"intent": detect_intent(state.get("message", ""))}


def node_retrieve(state: AgentState, deps: Deps) -> dict[str, Any]:
    if state.get("blocked") or state.get("intent") == "product_guide":
        return {}
    docs = deps.retriever.search(state.get("message", ""), top_k=5)
    return {"retrieved_docs": docs}


def node_act(state: AgentState, deps: Deps) -> dict[str, Any]:
    if state.get("blocked"):
        return {}
    events = state.get("events", [])
    calls: list[dict[str, Any]] = list(state.get("tool_calls", []))
    violations: list[str] = list(state.get("tool_violations", []))
    intent = state.get("intent", "faq")
    rid = state.get("request_id", "")
    member_id = state.get("member_id")

    if intent == "product_guide":
        candidate_ids = _resolve_candidates(state, deps)
        cleaned, v, _ = sanitize_tool_args(
            "renderProductCards",
            {"productIds": candidate_ids, "reason": "与你的提问匹配，字段以商品详情页为准"},
            member_id,
        )
        violations.extend(v)
        calls.append({"name": "renderProductCards", "args": cleaned})

        if not cleaned.get("productIds"):
            return {
                "tool_calls": calls,
                "tool_violations": violations,
                "events": _append(
                    events,
                    clarification_event(["商品名称"]),
                    message_event("没找到对应商品，可以说得更具体一些，或换个关键词。"),
                ),
            }

        payload = deps.assembler.assemble(
            cleaned["productIds"],
            reason=cleaned.get("reason", ""),
            request_id=rid,
            tool_call_id=uuid.uuid4().hex[:8],
        )
        cards = payload["cards"]
        if not cards:
            return {
                "tool_calls": calls,
                "tool_violations": violations,
                "events": _append(
                    events,
                    message_event("暂时无法获取有效的商品信息，已跳过商品卡片，避免展示下架或过期价格。"),
                ),
            }
        return {
            "tool_calls": calls,
            "tool_violations": violations,
            "card_ids": [c["product_id"] for c in cards],
            "events": _append(
                events,
                message_event(f"为你找到 {len(cards)} 件符合条件的商品，价格与库存以商品详情页为准。"),
                card_event(cards, payload["layout"], payload["trace"]),
            ),
        }

    # FAQ / 订单 / 售后：先检索，再按意图追加只读工具调用
    if intent in ("order_query", "aftersale"):
        tool = "queryMyOrders" if intent == "order_query" else "queryMyCoupons"
        cleaned, v, _ = sanitize_tool_args(tool, {}, member_id)
        violations.extend(v)
        calls.append({"name": tool, "args": cleaned})
        try:
            if tool == "queryMyOrders":
                deps.portal.query_my_orders(**cleaned)
            else:
                deps.portal.query_my_coupons()
        except PortalError:
            violations.append(f"tool_failed:{tool}")

    docs = state.get("retrieved_docs", [])
    if not docs:
        return {
            "tool_calls": calls,
            "tool_violations": violations,
            "confidence": 0.0,
            "handoff_reason": "no_retrieval_hit",
            "events": _append(
                events,
                message_event("抱歉，暂时没有查到可靠依据，为避免误导，已为你转接人工客服。"),
                handoff_event(f"T-{rid[:8]}", "no_retrieval_hit"),
            ),
        }

    context = deps.retriever.format_context(docs)
    try:
        answer = deps.llm.generate(state.get("message", ""), context)
    except LLMError:
        answer = "模型服务暂时不可用，已为你转接人工客服。"
        violations.append("llm_fallback")
    return {
        "tool_calls": calls,
        "tool_violations": violations,
        "events": _append(events, message_event(answer)),
    }


def node_verify(state: AgentState, deps: Deps) -> dict[str, Any]:
    if state.get("blocked"):
        return {}
    rid = state.get("request_id", "")
    usage = {
        "tool_calls": len(state.get("tool_calls", [])),
        "cards": len(state.get("card_ids", [])),
        "retrieved_docs": len(state.get("retrieved_docs", [])),
        "llm_mode": deps.llm.mode,
    }
    return {"events": _append(state.get("events", []), done_event(rid, usage))}


_NODES = (
    ("guard", node_guard),
    ("intent", node_intent),
    ("retrieve", node_retrieve),
    ("act", node_act),
    ("verify", node_verify),
)


def run_turn_sequential(state: AgentState, deps: Deps) -> list[dict[str, Any]]:
    for _, fn in _NODES:
        state.update(fn(state, deps))
    return state.get("events", [])


def build_graph(deps: Deps):
    """装了 langgraph 时编译成 StateGraph；缺依赖返回 None 走顺序编排。"""
    try:
        from langgraph.graph import END, StateGraph
    except ImportError:
        return None
    builder = StateGraph(AgentState)
    for name, fn in _NODES:
        builder.add_node(name, lambda s, _fn=fn: _fn(s, deps))
    builder.set_entry_point("guard")
    order = [name for name, _ in _NODES]
    for a, b in zip(order, order[1:]):
        builder.add_edge(a, b)
    builder.add_edge(order[-1], END)
    return builder.compile()


def run_turn(state: AgentState, deps: Deps, use_graph: bool = True) -> list[dict[str, Any]]:
    if use_graph:
        graph = build_graph(deps)
        if graph is not None:
            result = graph.invoke(state)
            return result.get("events", [])
    return run_turn_sequential(state, deps)


def default_deps() -> Deps:
    from .config import settings
    from .llm import get_llm
    from .portal_client import get_portal_client

    portal = get_portal_client()
    return Deps(
        portal=portal,
        retriever=BM25Retriever(load_seed()),
        assembler=ProductCardAssembler(
            portal,
            max_cards=settings.card_max,
            enabled=settings.card_enabled,
        ),
        llm=get_llm(),
    )
