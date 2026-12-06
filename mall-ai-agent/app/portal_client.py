"""mall-portal HTTP 工具层，零第三方依赖（urllib）。

统一处理 CommonResult {code, message, data} 与 CommonPage {..., list} 两层包装。
离线用 FakePortalClient 读 fixture，接口形状与真实客户端完全一致。
"""

from __future__ import annotations

import json
import urllib.parse
import urllib.request
from pathlib import Path
from typing import Any

from .config import settings


class PortalError(RuntimeError):
    pass


def unwrap_common_result(payload: dict[str, Any]) -> Any:
    """成功 code=200；失败抛错，绝不把错误文本交给 LLM 当作业务事实。"""
    if not isinstance(payload, dict):
        raise PortalError("invalid CommonResult payload")
    if payload.get("code") != 200:
        raise PortalError(f"portal error {payload.get('code')}: {payload.get('message')}")
    return payload.get("data")


def unwrap_page(data: Any) -> list[dict[str, Any]]:
    if isinstance(data, dict) and isinstance(data.get("list"), list):
        return data["list"]
    if isinstance(data, list):
        return data
    return []


class BasePortalClient:
    def search_products(self, **kwargs: Any) -> list[dict[str, Any]]:
        raise NotImplementedError

    def get_product_detail(self, product_id: int) -> dict[str, Any]:
        raise NotImplementedError

    def query_my_orders(self, **kwargs: Any) -> list[dict[str, Any]]:
        raise NotImplementedError

    def query_my_coupons(self) -> list[dict[str, Any]]:
        raise NotImplementedError

    def list_product_index(self) -> list[tuple[int, str]]:
        """P0 显式商品名识别用的轻量索引；P1 换 mall-search ES 检索。"""
        raise NotImplementedError


class PortalClient(BasePortalClient):
    """真实客户端。base_url 指向网关后的 mall-portal，如 http://127.0.0.1:8201/mall-portal。"""

    def __init__(self, base_url: str | None = None, token: str = "", timeout: float | None = None):
        self.base_url = (base_url or settings.portal_base_url).rstrip("/")
        self.token = token or settings.portal_token
        self.timeout = timeout if timeout is not None else settings.portal_timeout

    def _get(self, path: str, params: dict[str, Any]) -> Any:
        query = urllib.parse.urlencode({k: v for k, v in params.items() if v is not None})
        url = f"{self.base_url}{path}" + (f"?{query}" if query else "")
        headers = {"Accept": "application/json"}
        if self.token:
            headers["Authorization"] = f"Bearer {self.token}"
        req = urllib.request.Request(url, headers=headers, method="GET")
        try:
            with urllib.request.urlopen(req, timeout=self.timeout) as resp:
                return unwrap_common_result(json.loads(resp.read().decode("utf-8")))
        except PortalError:
            raise
        except Exception as exc:  # noqa: BLE001 - 统一转成业务错误，避免模型编造
            raise PortalError(f"portal unavailable: {exc}") from exc

    def search_products(self, **kwargs: Any) -> list[dict[str, Any]]:
        return unwrap_page(self._get("/product/search", kwargs))

    def list_product_index(self) -> list[tuple[int, str]]:
        rows = self.search_products(pageSize=100, sort=0)
        return [(int(r["id"]), str(r.get("name", ""))) for r in rows if r.get("id") is not None]

    def get_product_detail(self, product_id: int) -> dict[str, Any]:
        data = self._get(f"/product/detail/{product_id}", {})
        if not isinstance(data, dict):
            raise PortalError("empty product detail")
        return data

    def query_my_orders(self, **kwargs: Any) -> list[dict[str, Any]]:
        return unwrap_page(self._get("/order/list", kwargs))

    def query_my_coupons(self) -> list[dict[str, Any]]:
        data = self._get("/member/coupon/listHistory", {})
        return data if isinstance(data, list) else []


class FakePortalClient(BasePortalClient):
    """离线联调：刻意返回含下架/无货/未审核商品的结果，用于验证 BFF 二次过滤。"""

    def __init__(self, fixture_path: Path | str | None = None):
        path = Path(fixture_path or settings.fixture_path)
        payload = json.loads(path.read_text(encoding="utf-8"))
        self.products: list[dict[str, Any]] = payload.get("products", [])

    def _by_id(self, product_id: int) -> dict[str, Any] | None:
        for p in self.products:
            if int(p.get("id", -1)) == int(product_id):
                return p
        return None

    def search_products(self, **kwargs: Any) -> list[dict[str, Any]]:
        keyword = str(kwargs.get("keyword") or "")
        result = [p for p in self.products if keyword in str(p.get("name", ""))]
        page_size = int(kwargs.get("pageSize") or 5)
        return result[:page_size]

    def get_product_detail(self, product_id: int) -> dict[str, Any]:
        p = self._by_id(product_id)
        if p is None:
            raise PortalError(f"product {product_id} not found")
        detail = dict(p)
        coupon_list = detail.pop("couponList", [])
        return {
            "product": detail,
            "brand": {},
            "skuStockList": [],
            "productAttributeList": [],
            "productAttributeValueList": [],
            "productLadderList": [],
            "productFullReductionList": [],
            "couponList": coupon_list,
        }

    def query_my_orders(self, **kwargs: Any) -> list[dict[str, Any]]:
        return []

    def query_my_coupons(self) -> list[dict[str, Any]]:
        return []

    def list_product_index(self) -> list[tuple[int, str]]:
        return [(int(p["id"]), str(p.get("name", ""))) for p in self.products]


def get_portal_client() -> BasePortalClient:
    if settings.use_fake_portal:
        return FakePortalClient()
    return PortalClient()
