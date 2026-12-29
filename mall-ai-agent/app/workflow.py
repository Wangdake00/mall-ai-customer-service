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

_GUIDE_WORDS = (
    "有货", "多少钱", "什么价", "价格", "推荐", "想买", "要买", "买", "这款", "这个",
    "商品", "链接", "看看", "有没有", "选购", "来一款", "来一个", "哪个好", "怎么样",
    "想要", "买个", "购入", "选购", "入手", "来一台",
)
_ORDER_WORDS = ("订单", "物流", "发货", "收货", "付款", "快递", "单号", "包裹", "地址")
_AFTERSALE_WORDS = ("退货", "退款", "售后", "换货", "退钱", "取消订单")
# 明确要求转人工/投诉（优先级最高，避免被「投诉」落到 aftersale、「人工」落到 faq）
_HANDOFF_WORDS = ("转人工", "人工客服", "找人工", "投诉", "举报", "12315", "经理")
# 政策/规则类 FAQ 关键词（对齐 Java IntentRouterNode.FAQ_POLICY，优先级高于导购/订单/售后）
_FAQ_POLICY_WORDS = (
    "多久", "几天", "多少天", "时间", "规则", "门槛", "原因", "政策", "自动",
    "取消", "确认收货", "有效期", "条件", "怎么申请", "如何申请", "流程", "帮助",
    "满减", "积分", "运费", "分类", "品牌", "会员等级", "成长值", "免运费", "几级",
    "支付方式", "怎么支付", "如何付款", "到账", "怎么领", "优惠券", "优惠活动",
    "满减活动", "打折", "折扣", "分期", "包邮", "赠品", "保修", "售后政策",
    "七天无理由", "7天无理由", "退换政策", "退货政策", "退换货", "怎么退货",
    "怎么退款", "怎么换货", "学生优惠", "正品", "质量", "价格问题",
)

# 明显非客服话题（确定性拒答，转人工）：关键词表无法理解语义，用话题词做兜底
_OOD_TOPIC_WORDS = (
    "天气", "电影", "股票", "彩票", "作文", "笑话", "翻译", "圆周率",
    "做 PPT", "做个 PPT", "PPT", "写代码", "写程序", "做菜", "菜谱", "歌曲", "歌词", "小说",
    "现在几点", "几点了", "吃什么", "你是谁", "随便聊", "聊聊天", "唱歌",
)

# 会员专属关键词（对齐 Java MemberIntent.requiresLogin）：匿名问这些 → login_required 转人工
_MEMBER_ONLY_WORDS = (
    "我的订单", "订单状态", "订单号", "查订单", "物流", "快递到哪", "发货了",
    "退款进度", "退货进度", "我的优惠券", "我的积分", "我的地址", "收货地址",
    "我的快递", "查我的", "我的包裹", "查快递", "查物流", "查单号",
    "我要退货", "我要退款", "我要换货", "我要取消", "历史优惠券",
)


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


def detect_intent(message: str, product_index: list[tuple[int, str]] | None = None) -> str:
    """确定性意图路由。product_index 为商品名词典（[(id, name), ...]），
    用于识别「纯商品名/品牌」query（如「海澜之家基础款短袖」）→ product_guide。

    优先级：OOD > 转人工 > 商品名 > 政策FAQ > 导购 > 会员专属(我的) > 订单 > 售后 > faq。

    关键修正（v1.x）：政策 FAQ 提到「导购」之前——「有没有满减活动」「有没有优惠券」
    「这个支持退货吗」这类是政策咨询，不能被「有没有/这个」等宽泛导购词抢走。
    """
    msg = message or ""
    # 明显非客服话题 → 直接拒答转人工（不检索、不调模型）
    if any(w in msg for w in _OOD_TOPIC_WORDS):
        return "out_of_domain"
    # 明确转人工/投诉（最高优先级，避免「投诉」落到 aftersale）
    if any(w in msg for w in _HANDOFF_WORDS):
        return "handoff"
    # 商品名词典命中：query 含商品名关键片段或品牌名 → 导购（优先级最高，仅次于 OOD）
    if product_index and _hit_product_name(msg, product_index):
        return "product_guide"
    # 政策/规则类优先于导购/订单/售后：政策咨询不能被「有没有/这个/订单/退货」等词抢走
    if any(w in msg for w in _FAQ_POLICY_WORDS):
        return "faq"
    if any(w in msg for w in _GUIDE_WORDS):
        return "product_guide"
    # 「我的/查我的」前缀 → 会员专属（订单或售后），需登录；这里按订单/售后词细分
    if _has_member_prefix(msg):
        # 售后词优先（我的退货/退款/优惠券 → 售后），否则订单
        if any(w in msg for w in _AFTERSALE_WORDS) or "优惠券" in msg or "券" in msg:
            return "aftersale"
        return "order_query"
    if any(w in msg for w in _ORDER_WORDS):
        return "order_query"
    if any(w in msg for w in _AFTERSALE_WORDS):
        return "aftersale"
    return "faq"


def _has_member_prefix(msg: str) -> bool:
    """判断 query 是否带「我的/查我的/帮我查」等会员专属前缀。"""
    return any(w in msg for w in ("我的", "查我的", "查一下我的", "帮我查", "看看我的", "我的订单"))


def _hit_product_name(msg: str, product_index: list[tuple[int, str]]) -> bool:
    """判断 query 是否命中商品名词典（品牌名 / 商品关键片段）。

    用「query 的 meaningful bigram 与商品名 bigram 重合」判断，避免整名子串
    匹配对「华为 P20」这类简称失效。命中任一商品即 True。
    """
    from .retriever import tokenize

    q_bigrams = {t for t in tokenize(msg) if len(t) >= 2}
    if not q_bigrams:
        return False
    for _, name in product_index:
        if not name:
            continue
        n_bigrams = {t for t in tokenize(name) if len(t) >= 2}
        # 要求至少命中 2 个 bigram（避免「手机」这类单类目词误触发，单类目词走类目兜底）
        if len(q_bigrams & n_bigrams) >= 2:
            return True
    return False


def _llm_route(message: str, keyword_intent: str, deps: Deps) -> str:
    """LLM 路由（可选 C A/B）：接真实模型时用语义分类覆盖关键词表。

    StubLLM（离线评测）时 mode != remote，直接返回关键词表结果，保证可复现；
    接真实 qwen 后自动启用 LLM 分类，突破关键词表语义天花板。
    """
    try:
        from .router import LLMRouter
    except ImportError:
        return keyword_intent
    router = LLMRouter(deps.llm)
    return router.route(message, keyword_intent)


def requires_login(message: str) -> bool:
    """匿名用户问会员专属（订单/优惠券/退款进度/收货地址）时需登录（对齐 Java MemberIntent）。"""
    msg = message or ""
    return any(w in msg for w in _MEMBER_ONLY_WORDS)


def _append(events: list[dict[str, Any]], *evts: SSEEvent) -> list[dict[str, Any]]:
    return events + [{"event": e.event, "data": e.data} for e in evts]


def _resolve_candidates(state: AgentState, deps: Deps) -> list[int]:
    """P0 显式商品名识别：上下文注入优先，其次用商品名词典做「bigram 重合 + 全名」匹配。

    匹配策略（五段式，向后兼容）：
    1. 全名匹配：商品全名是 query 的子串（原逻辑，如「银色星芒刺绣网纱底裤有货吗」）。
    2. bigram 重合：query 与商品名共享的长度>=2 bigram 越多越匹配（修复中文无空格商品名
       的简称/关键词匹配，如「圆领针织 T恤」命中「…圆领针织布短袖T恤」）。
    3. 类目词 → 类目 ID：query 含「手机/电视/平板/笔记本」等类目词时，按类目 ID 精确过滤，
       再按销量 desc 排序（「推荐一款手机」返回最热销手机，而非按 id 顺序）。
    4. 品牌词兜底：query 含品牌名时，命中该品牌商品。
    5. 泛导购兜底：query 无具体商品名/类目词（如「有货吗」「推荐一款性价比高的」「有没有
       打折商品」）时，按销量降序返回热门商品 Top3，避免「判对导购意图却出不了卡」。
    """
    from .retriever import tokenize

    current = state.get("current_product_id")
    if current:
        return [int(current)]
    index = deps.portal.list_product_index()
    msg = state.get("message", "")

    # 类目词 → 类目 ID（精确映射，避免 bigram 误伤）
    category_word_to_id = {
        "手机": 19, "电视": 35, "平板": 53, "笔记本": 54,
        "固态硬盘": 55, "硬盘": 55, "热水器": 39, "鞋": 29, "T恤": 8,
        "耳机": 19, "SSD": 55,
    }

    q_bigrams = {t for t in tokenize(msg) if len(t) >= 2}

    # 商品 → 匹配分 (score, pid, 商品名)
    # score 越大越优先：全名 10^6 级 > bigram 重合数 > 类目兜底 > 泛导购销量兜底
    scored: list[tuple[int, int, str]] = []
    # 命中类目词：记录类目 ID，用于类目兜底
    matched_category_id: int | None = None
    for word, cid in category_word_to_id.items():
        if word.lower() in msg.lower():
            matched_category_id = cid
            break

    for pid, name in index:
        if not name:
            continue
        # 策略 1：全名子串（权重最高）
        if name in msg:
            scored.append((len(name) * 100000, pid, name))
            continue
        # 策略 2：bigram 重合
        n_bigrams = {t for t in tokenize(name) if len(t) >= 2}
        overlap = len(q_bigrams & n_bigrams)
        if overlap >= 2:
            scored.append((overlap * 1000, pid, name))
            continue
        # 策略 3：类目兜底（类目词命中的商品，按销量排序，score 用固定低值 + 销量微调）
        if matched_category_id is not None:
            try:
                detail = deps.portal.get_product_detail(pid)
                cat = detail.get("product", {}).get("productCategoryId") or detail.get("product", {}).get("product_category_id")
                if cat == matched_category_id:
                    sale = int(detail.get("product", {}).get("sale") or 0)
                    scored.append((100 + sale, pid, name))
            except PortalError:
                continue

    # 策略 5：泛导购兜底（无任何命中时，按销量降序返回热门商品 Top3）
    if not scored:
        try:
            scored = []
            for pid, name in index:
                detail = deps.portal.get_product_detail(pid)
                sale = int(detail.get("product", {}).get("sale") or 0)
                scored.append((1 + sale, pid, name))
        except PortalError:
            pass

    scored.sort(key=lambda x: x[0], reverse=True)
    return [pid for _, pid, _ in scored[:3]]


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
    # 匿名用户问会员专属（订单/优惠券/退款/收货地址）→ 转人工要求登录，不检索、不调工具
    if state.get("member_id") is None and requires_login(state.get("message", "")):
        rid = state.get("request_id", "")
        return {
            "intent": "login_required",
            "handoff_reason": "login_required",
            "events": _append(
                state.get("events", []),
                message_event("查询订单、优惠券、退款进度等需要先登录会员账号。"),
                handoff_event(f"T-{rid[:8]}", "login_required"),
            ),
        }
    # 明显非客服话题 → 拒答转人工
    try:
        index = deps.portal.list_product_index()
    except PortalError:
        index = []
    keyword_intent = detect_intent(state.get("message", ""), product_index=index)
    # LLM 路由：接真实模型时用语义分类覆盖关键词表，失败/未配置时降级为关键词表结果
    intent = _llm_route(state.get("message", ""), keyword_intent, deps)
    if intent == "out_of_domain":
        rid = state.get("request_id", "")
        return {
            "intent": "out_of_domain",
            "handoff_reason": "out_of_domain",
            "events": _append(
                state.get("events", []),
                message_event("这个问题超出客服范围，已为你转接人工客服。"),
                handoff_event(f"T-{rid[:8]}", "out_of_domain"),
            ),
        }
    if intent == "handoff":
        rid = state.get("request_id", "")
        return {
            "intent": "handoff",
            "handoff_reason": "user_requested",
            "events": _append(
                state.get("events", []),
                message_event("已记录你的问题，人工客服会在服务时间内回复。"),
                handoff_event(f"T-{rid[:8]}", "user_requested"),
            ),
        }
    return {"intent": intent}


def node_retrieve(state: AgentState, deps: Deps) -> dict[str, Any]:
    if state.get("blocked") or state.get("intent") in ("product_guide", "login_required", "out_of_domain", "handoff"):
        return {}
    docs = deps.retriever.search(state.get("message", ""), top_k=5)
    return {"retrieved_docs": docs}


def node_act(state: AgentState, deps: Deps) -> dict[str, Any]:
    if state.get("blocked") or state.get("intent") in ("login_required", "out_of_domain", "handoff"):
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
    # P1 只读工具 = 订单列表/详情 + 商品搜索/卡片（无独立「优惠券」「售后」工具），
    # 因此 aftersale（退货/退款/换货/取消）与 order_query 都映射到 queryMyOrders（查订单售后状态）。
    if intent in ("order_query", "aftersale"):
        tool = "queryMyOrders"
        cleaned, v, _ = sanitize_tool_args(tool, {}, member_id)
        violations.extend(v)
        calls.append({"name": tool, "args": cleaned})
        try:
            deps.portal.query_my_orders(**cleaned)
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
