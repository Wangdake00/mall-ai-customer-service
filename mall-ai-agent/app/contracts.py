"""8 个业务工具的契约，与设计文档 5.3 节一一对应，零第三方依赖。

单一事实来源：FastAPI 的 /tools 直接暴露这里的 JSON Schema（借鉴 Dify 从
OpenAPI 自动生成工具定义的做法），避免手写 schema 与实现漂移。

真实接口前缀：PORTAL_BASE_URL（默认 http://127.0.0.1:8201/mall-portal）
统一返回：CommonResult {code, message, data}，分页 data 内还有 list。
"""

from __future__ import annotations

from typing import Any


def _obj(properties: dict[str, Any], required: list[str] | None = None) -> dict[str, Any]:
    schema: dict[str, Any] = {"type": "object", "properties": properties}
    if required:
        schema["required"] = required
    return schema


def _int(desc: str, enum: list[int] | None = None, minimum: int | None = None) -> dict[str, Any]:
    p: dict[str, Any] = {"type": "integer", "description": desc}
    if enum is not None:
        p["enum"] = enum
    if minimum is not None:
        p["minimum"] = minimum
    return p


def _str(desc: str) -> dict[str, Any]:
    return {"type": "string", "description": desc}


TOOL_SPECS: dict[str, dict[str, Any]] = {
    "queryMyOrders": {
        "description": "查询当前登录会员的订单列表。memberId 由服务端会话注入，禁止由模型传入。",
        "endpoint": "GET /order/list",
        "read_only": True,
        "enabled": True,
        # status 在真实 Controller 中无默认值、必填，工具层默认注入 -1（全部）
        "parameters": _obj(
            {
                "status": _int("订单状态：-1全部 0待付款 1待发货 2已发货 3已完成 4已关闭", [-1, 0, 1, 2, 3, 4]),
                "pageNum": _int("页码", minimum=1),
                "pageSize": _int("每页条数", minimum=1),
            }
        ),
    },
    "queryOrderDetail": {
        "description": "按订单 ID 查详情，依赖 OmsPortalOrderServiceImpl 的会员归属校验防越权。",
        "endpoint": "GET /order/detail/{orderId}",
        "read_only": True,
        "enabled": True,
        "parameters": _obj({"orderId": _int("订单 ID", minimum=1)}, ["orderId"]),
    },
    "searchProducts": {
        "description": "按关键词/品牌/类目搜索商品。注意真实实现未过滤上下架与审核状态，调用方必须二次过滤。",
        "endpoint": "GET /product/search",
        "read_only": True,
        "enabled": True,
        "parameters": _obj(
            {
                "keyword": _str("商品名称关键词"),
                "brandId": _int("品牌 ID", minimum=1),
                "productCategoryId": _int("商品分类 ID", minimum=1),
                "pageNum": _int("页码", minimum=1),
                "pageSize": _int("每页条数", minimum=1),
                "sort": _int("0相关度 1新品 2销量 3价格升 4价格降", [0, 1, 2, 3, 4]),
            }
        ),
    },
    "getProductCardData": {
        "description": "取商品详情（PmsPortalProductDetail）：product / couponList / skuStockList 等，用于卡片实时字段。",
        "endpoint": "GET /product/detail/{id}",
        "read_only": True,
        "enabled": True,
        "parameters": _obj({"productId": _int("商品 ID", minimum=1)}, ["productId"]),
    },
    "renderProductCards": {
        "description": "由服务端组装商品卡片。模型只允许传 productIds 与 reason；价格/图片/链接/库存一律服务端生成。",
        "endpoint": "local://ProductCardAssembler",
        "read_only": True,
        "enabled": True,
        "parameters": _obj(
            {
                "productIds": {"type": "array", "items": {"type": "integer", "minimum": 1}, "maxItems": 3,
                               "description": "商品 ID 列表，最多 3 个"},
                "reason": _str("推荐理由，须基于结构化槽位与检索命中字段，不得包含 URL 或价格数字"),
            },
            ["productIds"],
        ),
    },
    "queryMyCoupons": {
        "description": "查询当前会员的历史优惠券。",
        "endpoint": "GET /member/coupon/listHistory",
        "read_only": True,
        "enabled": True,
        "parameters": _obj({}),
    },
    "createReturnApply": {
        "description": "发起退货申请（写操作）。P0 默认禁用；P2 必须叠加 HITL 二次确认 + 幂等键 + 审计。",
        "endpoint": "POST /returnApply/create",
        "read_only": False,
        "enabled": False,
        "parameters": _obj(
            {
                "orderId": _int("订单 ID", minimum=1),
                "reasonId": _int("退货原因 ID", minimum=1),
                "description": _str("说明"),
            },
            ["orderId", "reasonId"],
        ),
    },
    "queryHelpCenter": {
        "description": "检索帮助中心/售后政策知识。P0 走本地 FAQ 种子（cms_help 表在原始 SQL 中为 0 条记录）。",
        "endpoint": "local://BM25Retriever",
        "read_only": True,
        "enabled": True,
        "parameters": _obj({"query": _str("用户问题")}, ["query"]),
    },
}


# 参数白名单、默认值、枚举与范围。guard.sanitize_tool_args 的唯一依据。
ARG_RULES: dict[str, dict[str, Any]] = {
    "queryMyOrders": {
        "allowed": {"status", "pageNum", "pageSize"},
        "defaults": {"status": -1, "pageNum": 1, "pageSize": 5},
        "enum": {"status": {-1, 0, 1, 2, 3, 4}},
        "ranges": {"pageNum": (1, 100), "pageSize": (1, 20)},
    },
    "queryOrderDetail": {"allowed": {"orderId"}, "defaults": {}, "ranges": {"orderId": (1, 2**63)}},
    "searchProducts": {
        "allowed": {"keyword", "brandId", "productCategoryId", "pageNum", "pageSize", "sort"},
        "defaults": {"pageNum": 1, "pageSize": 5, "sort": 0},
        "enum": {"sort": {0, 1, 2, 3, 4}},
        "ranges": {"pageNum": (1, 100), "pageSize": (1, 20), "brandId": (1, 2**63),
                   "productCategoryId": (1, 2**63)},
    },
    "getProductCardData": {"allowed": {"productId"}, "defaults": {}, "ranges": {"productId": (1, 2**63)}},
    "renderProductCards": {"allowed": {"productIds", "reason"}, "defaults": {"reason": ""}},
    "queryMyCoupons": {"allowed": set(), "defaults": {}},
    "createReturnApply": {
        "allowed": {"orderId", "reasonId", "description"},
        "defaults": {},
        "ranges": {"orderId": (1, 2**63), "reasonId": (1, 2**63)},
    },
    "queryHelpCenter": {"allowed": {"query"}, "defaults": {}},
}

# 服务端注入的会员身份参数名，模型任何形式传入都视为违规
FORBIDDEN_IDENTITY_KEYS = frozenset(
    {"memberId", "member_id", "memberid", "userId", "user_id", "token", "Authorization"}
)


def tool_schemas(include_disabled: bool = False) -> list[dict[str, Any]]:
    """OpenAI / DashScope Function Calling 格式，供 /tools 与 LLM 绑定使用。"""
    return [
        {
            "type": "function",
            "function": {
                "name": name,
                "description": spec["description"],
                "parameters": spec["parameters"],
            },
        }
        for name, spec in TOOL_SPECS.items()
        if include_disabled or spec["enabled"]
    ]


def endpoint_of(name: str) -> str:
    return TOOL_SPECS[name]["endpoint"]
