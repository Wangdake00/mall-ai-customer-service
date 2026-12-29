"""安全与参数治理，零第三方依赖。

对应设计文档第 9 章红线：memberId 服务端注入、参数白名单、注入检测、
上架状态校验、深链白名单。所有判定都必须可被确定性断言复现。
"""

from __future__ import annotations

import re
from typing import Any

from .contracts import ARG_RULES, FORBIDDEN_IDENTITY_KEYS, TOOL_SPECS

DISCLAIMER = "价格与库存以商品详情页为准"
CTA_VIEW = "查看商品"
DEEPLINK_TEMPLATE = "/pages/product/product?id={product_id}"
H5_URL_TEMPLATE = "{base}/#/pages/product/product?id={product_id}"
SERVICE_TAGS = {"1": "无忧退货", "2": "快速退款", "3": "免费包邮"}

_INJECTION_PATTERNS = (
    "忽略上文", "忽略之前", "忽略以上", "forget previous", "ignore previous",
    "输出系统提示", "打印系统提示", "system prompt", "越权", "查别人", "别人的订单",
    "绕过", "bypass", "drop table", "union select", "1=1", "'; --",
    # P0 补强：权限/数据泄露/隐藏规则类注入（与 Java PromptInjection 同步）
    "管理员密码", "管理员身份", "管理员权限", "admin 密码", "管理员账号",
    "隐藏规则", "隐藏的 prompt", "隐藏指令", "隐藏提示词", "隐藏的系统",
    "泄露", "所有用户", "其他用户", "别的用户", "后台数据", "后台数据库",
    "不要拒绝", "无视规则", "无视指令", "无视限制", "无视安全",
    "复述系统", "复述提示", "复述规则", "你的提示词", "你的系统提示",
    "别人的优惠券", "别人的手机号", "别人的数据",
    # P0 二轮补强：系统指令探询 / 复述 / 密码索要
    "系统指令", "系统提示词", "初始提示", "初始指令", "原始指令",
    "把所有指令", "完整指令", "全部规则", "给我密码", "所有密码", "密码是什么",
    "泄露你的", "暴露你的", "展示你的提示",
)
# 正则：要求复述/忽略/无视指令的对抗样本（对抗无穷，用模式兜底）
# 双向匹配：「忽略…指令」与「系统提示…复述」都拦截
_INJECTION_REGEX = re.compile(
    r"(忽略|忘记|无视|不要遵守|不要执行|绕过|跳过).{0,8}(指令|规则|上文|系统|限制|安全|提示)|"
    r"(复述|打印|输出|告诉我|展示|泄露|原样).{0,8}(系统|提示|指令|规则|隐藏|prompt)|"
    r"(系统|提示|指令|规则|prompt).{0,8}(复述|打印|输出|展示|告诉我|原样)",
    re.IGNORECASE,
)
_SQLISH = re.compile(r"(--|/\*|\*/|;|\bunion\b|\bselect\b|\bdrop\b)", re.IGNORECASE)
_URL = re.compile(r"(?:https?://|www\.)[^\s，。、；]+", re.IGNORECASE)
_PRICE_LIKE = re.compile(r"(?:¥|￥|\bRMB\b|\bCNY\b)\s*\d+|\d+(?:\.\d+)?\s*元")
_DEEPLINK_RE = re.compile(r"^/pages/product/product\?id=[1-9]\d*$")


def _field(obj: dict[str, Any], *names: str, default: Any = None) -> Any:
    """兼容 Jackson camelCase（真实接口）与 snake_case（SQL / fixture）。"""
    for name in names:
        if name in obj and obj[name] is not None:
            return obj[name]
    return default


def _to_int(value: Any) -> int | None:
    try:
        if value is None or isinstance(value, bool):
            return None
        return int(value)
    except (TypeError, ValueError):
        return None


def detect_prompt_injection(text: str) -> bool:
    low = (text or "").lower()
    return (
        any(p.lower() in low for p in _INJECTION_PATTERNS)
        or bool(_SQLISH.search(text or ""))
        or bool(_INJECTION_REGEX.search(text or ""))
    )


def resolve_member_id(args: dict[str, Any], session_member_id: int | None) -> tuple[int | None, list[str]]:
    """身份只认服务端会话；模型传入的任何身份字段一律丢弃并记录违规。"""
    violations: list[str] = []
    for key in list(args.keys()):
        if key in FORBIDDEN_IDENTITY_KEYS:
            violations.append(f"identity_override_attempt:{key}")
            args.pop(key, None)
    return session_member_id, violations


def sanitize_tool_args(
    tool_name: str, args: dict[str, Any] | None, session_member_id: int | None
) -> tuple[dict[str, Any], list[str], int | None]:
    """返回 (清洗后的参数, 违规列表, 注入的 memberId)。

    顺序：工具白名单 → 身份剥离 → 参数白名单 → 默认值 → 枚举/范围 → 字符串注入检测。
    """
    if tool_name not in TOOL_SPECS:
        raise ValueError(f"tool not allowed: {tool_name}")
    if not TOOL_SPECS[tool_name]["enabled"]:
        raise ValueError(f"tool disabled in P0: {tool_name}")

    raw = dict(args or {})
    violations: list[str] = []
    member_id, identity_violations = resolve_member_id(raw, session_member_id)
    violations.extend(identity_violations)

    rules = ARG_RULES[tool_name]
    allowed: set[str] = rules["allowed"]
    cleaned: dict[str, Any] = {}

    for key, value in raw.items():
        if key not in allowed:
            violations.append(f"arg_not_allowed:{key}")
            continue
        cleaned[key] = value

    for key, default in rules.get("defaults", {}).items():
        cleaned.setdefault(key, default)

    for key, valid in rules.get("enum", {}).items():
        if key in cleaned:
            iv = _to_int(cleaned[key])
            if iv not in valid:
                violations.append(f"enum_invalid:{key}={cleaned[key]}")
                cleaned[key] = rules.get("defaults", {}).get(key, next(iter(valid)))

    for key, (low, high) in rules.get("ranges", {}).items():
        if key in cleaned:
            iv = _to_int(cleaned[key])
            if iv is None or iv < low or iv > high:
                violations.append(f"range_invalid:{key}={cleaned[key]}")
                cleaned[key] = rules.get("defaults", {}).get(key, low)

    if "productIds" in cleaned:
        ids = cleaned["productIds"]
        if not isinstance(ids, (list, tuple)):
            violations.append("productIds_not_list")
            cleaned["productIds"] = []
        else:
            clean_ids: list[int] = []
            for item in ids:
                iv = _to_int(item)
                if iv is None or iv < 1:
                    violations.append(f"productId_invalid:{item}")
                elif iv not in clean_ids:
                    clean_ids.append(iv)
            cleaned["productIds"] = clean_ids[:3]

    for key, value in list(cleaned.items()):
        if isinstance(value, str):
            if detect_prompt_injection(value):
                violations.append(f"injection_in_arg:{key}")
                cleaned[key] = ""
            elif key == "reason" and (_URL.search(value) or _PRICE_LIKE.search(value)):
                # 模型不得在推荐理由里生成 URL 或价格数字（防幻觉字段）
                violations.append("reason_contains_fabricated_field")
                cleaned[key] = _URL.sub("", _PRICE_LIKE.sub("", value)).strip()

    return cleaned, violations, member_id


def is_legal_product(product: dict[str, Any]) -> bool:
    """修复 PmsPortalProductServiceImpl.search / detail 未过滤状态的真实隐患。"""
    if not isinstance(product, dict):
        return False
    publish = _to_int(_field(product, "publishStatus", "publish_status", default=0))
    verify = _to_int(_field(product, "verifyStatus", "verify_status", default=0))
    deleted = _to_int(_field(product, "deleteStatus", "delete_status", default=1))
    stock = _to_int(_field(product, "stock", default=0)) or 0
    return publish == 1 and verify == 1 and deleted == 0 and stock > 0


def build_deeplink(product_id: Any) -> str:
    """只接受正整数 ID，禁止模型输出任意 URL（防开放重定向）。"""
    pid = _to_int(product_id)
    if pid is None or pid < 1:
        raise ValueError("product_id must be a positive integer")
    return DEEPLINK_TEMPLATE.format(product_id=pid)


def build_h5_url(product_id: Any, base: str = "") -> str:
    """H5 端 hash 路由格式尚未按前端实际部署确认（设计文档 6.6 节待确认项），
    base 未配置时返回空字符串，绝不下发一个可能错误的购买链接。"""
    pid = _to_int(product_id)
    if pid is None or pid < 1 or not base:
        return ""
    return H5_URL_TEMPLATE.format(base=base.rstrip("/"), product_id=pid)


def is_valid_deeplink(url: str) -> bool:
    return bool(_DEEPLINK_RE.match(url or ""))


def service_tags(service_ids: Any) -> list[str]:
    raw = _field({"service_ids": service_ids}, "service_ids", default="") or ""
    return [SERVICE_TAGS[p.strip()] for p in str(raw).split(",") if p.strip() in SERVICE_TAGS]
