"""ProductCardAssembler：商品卡片唯一组装入口，零第三方依赖。

设计文档 6.4 节核心原则：模型只提出请求（productIds + reason），应用负责
执行与组装。价格 / 图片 / 链接 / 库存 / 券一律来自实时 /product/detail 响应，
从机制上杜绝「编造商品链接 / 幻觉价格」。

同时修复真实代码隐患：PmsPortalProductServiceImpl.search 只过滤 deleteStatus=0，
detail() 不校验上架，因此这里强制二次过滤并实时重取字段。
"""

from __future__ import annotations

import re
from datetime import datetime, timezone
from typing import Any

from .guard import (
    CTA_VIEW,
    DISCLAIMER,
    _field,
    _to_int,
    build_deeplink,
    build_h5_url,
    is_legal_product,
    service_tags,
)
from .portal_client import BasePortalClient, PortalError

_TIME_FORMATS = ("%Y-%m-%d %H:%M:%S", "%Y-%m-%d", "%Y/%m/%d %H:%M:%S")


def _parse_time(value: Any) -> datetime | None:
    if isinstance(value, (int, float)):
        return datetime.fromtimestamp(float(value), tz=timezone.utc)
    if not isinstance(value, str) or not value.strip():
        return None
    raw = value.strip().replace("T", " ").replace("Z", "")
    for fmt in _TIME_FORMATS:
        try:
            return datetime.strptime(raw, fmt).replace(tzinfo=timezone.utc)
        except ValueError:
            continue
    return None


def active_coupons(coupon_list: Any, now: datetime | None = None) -> list[dict[str, Any]]:
    """本地 SQL 样例券 end_time 为 2023 年，必须过滤，否则卡片展示过期券。"""
    now = now or datetime.now(timezone.utc)
    result = []
    for coupon in coupon_list or []:
        if not isinstance(coupon, dict):
            continue
        end = _parse_time(coupon.get("endTime") or coupon.get("end_time"))
        if end is None or end > now:
            result.append(coupon)
    return result


def _money(value: Any) -> str:
    try:
        if value is None:
            return ""
        return f"{float(value):.2f}"
    except (TypeError, ValueError):
        return ""


def assert_server_sourced(card: dict[str, Any], raw_detail: dict[str, Any]) -> tuple[bool, list[str]]:
    """确定性断言：卡片里的关键字段必须能在原始响应里追溯。eval/run_eval.py 使用。"""
    problems: list[str] = []
    product = raw_detail.get("product", {}) if isinstance(raw_detail, dict) else {}
    pid = _to_int(_field(product, "id", "productId", "product_id"))

    if card.get("title") != _field(product, "name", default=None):
        problems.append("title_not_from_pms_product")
    if card.get("image") != _field(product, "pic", default=None):
        problems.append("image_not_from_pms_product")
    expected_price = _field(product, "promotionPrice", "promotion_price") or _field(product, "price")
    if card.get("price") != _money(expected_price):
        problems.append("price_not_from_realtime_detail")
    try:
        if card.get("deeplink") != build_deeplink(pid):
            problems.append("deeplink_not_server_built")
    except ValueError:
        problems.append("deeplink_invalid_product_id")
    if card.get("cta") != CTA_VIEW or card.get("disclaimer") != DISCLAIMER:
        problems.append("fixed_text_modified")
    if re.search(r"https?://", card.get("deeplink", "")):
        problems.append("deeplink_contains_absolute_url")
    return (not problems), problems


class ProductCardAssembler:
    def __init__(
        self,
        portal: BasePortalClient,
        max_cards: int = 3,
        enabled: bool = True,
        deny_product_ids: set[int] | frozenset[int] | None = None,
        allow_category_ids: set[int] | frozenset[int] | None = None,
        h5_base: str = "",
    ):
        self.portal = portal
        self.max_cards = max(1, min(max_cards, 3))
        self.enabled = enabled
        self.deny_product_ids = set(deny_product_ids or ())
        self.allow_category_ids = set(allow_category_ids or ()) or None
        self.h5_base = h5_base

    def assemble(
        self,
        product_ids: list[int],
        reason: str = "",
        request_id: str = "",
        tool_call_id: str = "",
        now: datetime | None = None,
    ) -> dict[str, Any]:
        """返回 SSE product_card 事件的 data。rejected 记录被拦截原因，供审计与评估。"""
        now = now or datetime.now(timezone.utc)
        cards: list[dict[str, Any]] = []
        rejected: list[dict[str, Any]] = []
        seen: set[int] = set()

        if not self.enabled:
            return self._payload([], request_id, tool_call_id, now,
                                 rejected=[{"reason": "guide_disabled_by_config"}])

        for raw_id in product_ids or []:
            pid = _to_int(raw_id)
            if pid is None or pid < 1:
                rejected.append({"product_id": raw_id, "reason": "invalid_product_id"})
                continue
            if pid in seen:
                rejected.append({"product_id": pid, "reason": "duplicate"})
                continue
            seen.add(pid)
            if pid in self.deny_product_ids:
                rejected.append({"product_id": pid, "reason": "denied_by_config"})
                continue
            try:
                detail = self.portal.get_product_detail(pid)
            except PortalError as exc:
                # 详情接口不可用时不渲染卡片，绝不使用缓存旧价格（设计 5.6 节）
                rejected.append({"product_id": pid, "reason": f"detail_unavailable:{exc}"})
                continue

            product = detail.get("product", {})
            if not is_legal_product(product):
                rejected.append({"product_id": pid, "reason": "illegal_product_status"})
                continue
            cid = _to_int(_field(product, "productCategoryId", "product_category_id"))
            if self.allow_category_ids and cid not in self.allow_category_ids:
                rejected.append({"product_id": pid, "reason": "category_not_allowed"})
                continue

            cards.append(self._build_card(detail, reason, len(cards), now))
            if len(cards) >= self.max_cards:
                break

        return self._payload(cards, request_id, tool_call_id, now, rejected=rejected)

    def _build_card(
        self, detail: dict[str, Any], reason: str, position: int, now: datetime
    ) -> dict[str, Any]:
        p = detail.get("product", {})
        pid = _to_int(_field(p, "id", "productId", "product_id"))
        price = _field(p, "promotionPrice", "promotion_price") or _field(p, "price")
        coupons = active_coupons(detail.get("couponList"), now)
        coupon_hint = ""
        if coupons:
            c = coupons[0]
            coupon_hint = f'{c.get("name", "可用券")} 满{_money(c.get("minPoint") or c.get("min_point"))}减{_money(c.get("amount"))}'

        tags = service_tags(_field(p, "serviceIds", "service_ids"))
        if coupon_hint:
            tags.append("可用券")

        return {
            "product_id": pid,
            "title": _field(p, "name", default=""),
            "sub_title": _field(p, "subTitle", "sub_title", default=""),
            "image": _field(p, "pic", default=""),
            "price": _money(price),
            "original_price": _money(_field(p, "originalPrice", "original_price")),
            "tags": tags,
            "coupon_hint": coupon_hint,
            "stock_hint": "有货",
            "deeplink": build_deeplink(pid),
            "h5_url": build_h5_url(pid, self.h5_base),
            "cta": CTA_VIEW,
            "reason": reason or "",
            "source": f"pms_product:{pid}@{now.strftime('%Y-%m-%dT%H:%M:%SZ')}",
            "disclaimer": DISCLAIMER,
            "position": position,
        }

    @staticmethod
    def _payload(
        cards: list[dict[str, Any]],
        request_id: str,
        tool_call_id: str,
        now: datetime,
        rejected: list[dict[str, Any]] | None = None,
    ) -> dict[str, Any]:
        layout = "primary_1_plus_alternatives_2" if len(cards) > 1 else "single"
        return {
            "type": "product_card",
            "cards": cards,
            "layout": layout,
            "rejected": rejected or [],
            "trace": {
                "request_id": request_id,
                "tool_call_id": tool_call_id,
                "retrieved_at": now.strftime("%Y-%m-%dT%H:%M:%SZ"),
                "assembler": "ProductCardAssembler",
            },
        }
