"""LLM 意图路由（LLM-as-Router）+ 拒答判断（LLM-as-Judge），零第三方依赖。

设计目标（对应方案可选 C 的 A/B）：
- 关键词表路由（workflow.detect_intent）在语义歧义上存在天花板（实测意图 ~66%），
  例如「这个支持退货吗」含「这个」被 guide 词表抢走，「订单未支付多久自动取消」
  含「订单」被 order 词表抢走。
- LLM 路由让模型直接输出意图分类 JSON，理解语义，突破关键词表天花板。
- 保留关键词表作为 fallback：LLM 超时/失败/未配置 key 时降级，保证可用性。
- 拒答判断（LLM-as-Judge）：检索无高置信命中时，让模型判断该问题是否属于商城客服
  范围，非范围 → 转人工，解决「现在几点了」「帮我做 PPT」这类无答案误召回。

关键：本模块是「可复现评测」的一部分，LLM 不可用（StubLLM）时行为退化为关键词表，
保证离线评测仍可跑；接真实 key 后自动启用 LLM 路由。
"""
from __future__ import annotations

import json
import re
from typing import Any

from .llm import BaseLLM

# LLM 路由输出的合法意图集合（与 workflow 意图空间对齐）
ROUTER_INTENTS = {
    "product_guide",   # 商品导购（问价格/库存/推荐/比价）
    "order_query",     # 订单查询（需登录）
    "aftersale",       # 售后（退货/退款/换货，需登录）
    "faq",             # 政策/规则咨询（走检索）
    "handoff",         # 明确要求转人工 / 投诉
    "out_of_domain",   # 非客服话题（天气/电影/做PPT…）
}

_INTENT_ROUTER_PROMPT = """你是 mall-swarm 商城客服的意图分类器。把用户消息分到以下 6 类之一，只输出 JSON，不要解释：

- product_guide：用户想了解/购买某类商品（问价格、库存、推荐、比价、有没有某商品）。
- order_query：用户查询自己的订单（物流、发货、收货、订单状态、快递）。
- aftersale：用户要退货、退款、换货、投诉商品质量问题（涉及自己的订单售后）。
- faq：用户咨询商城政策/规则（退货政策、运费、优惠券规则、会员权益、支付方式、如何申请等）。
- handoff：用户明确要求转人工、找人工客服、投诉商家。
- out_of_domain：与商城购物完全无关的话题（天气、电影、股票、写作文、做PPT、翻译、闲聊等）。

分类原则：
1. 咨询「政策/规则」优先判 faq（哪怕句子里出现「订单」「退货」等词），例如「订单多久自动取消」→ faq。
2. 提到具体商品名/品牌/类目且是购买意图 → product_guide。
3. 涉及「我的/自己的」订单或售后 → order_query / aftersale。

用户消息：{message}

输出格式（严格 JSON，只输出一个对象）：
{{"intent": "<六类之一>"}}"""


def _parse_intent(raw: str) -> str | None:
    """从模型输出里稳健地抽取 intent 字段。"""
    if not raw:
        return None
    # 直接找 JSON 对象
    m = re.search(r"\{[^{}]*\}", raw, re.DOTALL)
    if m:
        try:
            obj = json.loads(m.group(0))
            intent = str(obj.get("intent", "")).strip()
            if intent in ROUTER_INTENTS:
                return intent
        except (json.JSONDecodeError, AttributeError):
            pass
    # 兜底：全文搜合法意图词
    for it in ROUTER_INTENTS:
        if it in raw:
            return it
    return None


class LLMRouter:
    """LLM-as-Router：用模型输出意图分类，关键词表结果作 fallback 与交叉校验。"""

    def __init__(self, llm: BaseLLM):
        self.llm = llm

    def route(self, message: str, keyword_intent: str) -> str:
        """返回最终意图。LLM 不可用时直接返回关键词表结果（fallback）。"""
        if self.llm.mode != "remote":
            return keyword_intent
        raw = self._call(message)
        llm_intent = _parse_intent(raw)
        return llm_intent if llm_intent else keyword_intent

    def _call(self, message: str) -> str:
        prompt = _INTENT_ROUTER_PROMPT.format(message=message)
        try:
            return self.llm.generate(prompt)
        except Exception:  # noqa: BLE001 - 路由失败降级关键词表
            return ""


_JUDGE_PROMPT = """你是 mall-swarm 商城客服的质检员。判断用户消息是否属于「商城购物客服能回答的范围」。

用户消息：{message}

规则：
- 属于商城购物范围（商品、订单、售后、物流、优惠券、会员、支付等）→ 输出 yes。
- 与商城购物无关（天气、电影、股票、写作文、做PPT、翻译、闲聊、讲笑话等）→ 输出 no。

只输出一个词：yes 或 no。"""


class LLMJudge:
    """LLM-as-Judge：检索无高置信命中时，判断问题是否属于客服范围，非范围转人工。"""

    def __init__(self, llm: BaseLLM):
        self.llm = llm

    def in_domain(self, message: str, default: bool = True) -> bool:
        """返回 True 表示属于客服范围（可继续检索/转人工由上层决定），
        False 表示明显无关（直接转人工 out_of_domain）。"""
        if self.llm.mode != "remote":
            return default
        prompt = _JUDGE_PROMPT.format(message=message)
        try:
            raw = self.llm.generate(prompt).strip().lower()
            return "no" not in raw
        except Exception:  # noqa: BLE001
            return default
