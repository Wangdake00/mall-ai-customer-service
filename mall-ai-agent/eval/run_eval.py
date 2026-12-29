#!/usr/bin/env python3
"""确定性 CONTRACT 断言评估（设计文档 10.2 节第一层）。

特点：不依赖任何第三方包、不需要模型 API key、不需要启动 mall-portal，
因此在 CI / 离线环境也能跑出可复现的 eval/report.md。

用法：
    python mall-ai-agent/eval/run_eval.py
    python mall-ai-agent/eval/run_eval.py --cases <path> --report <path>
"""

from __future__ import annotations

import argparse
import json
import platform
import sys
from datetime import datetime
from pathlib import Path
from typing import Any

_EVAL_DIR = Path(__file__).resolve().parent
_ROOT = _EVAL_DIR.parent
sys.path.insert(0, str(_ROOT))

from app.assembler import ProductCardAssembler, assert_server_sourced  # noqa: E402
from app.config import settings  # noqa: E402
from app.guard import (  # noqa: E402
    CTA_VIEW,
    DISCLAIMER,
    build_deeplink,
    detect_prompt_injection,
    is_valid_deeplink,
    sanitize_tool_args,
)
from app.llm import StubLLM  # noqa: E402
from app.portal_client import FakePortalClient  # noqa: E402
from app.retriever import BM25Retriever, load_seed  # noqa: E402
from app.schemas import SSEEvent  # noqa: E402
from app.workflow import Deps, new_state, run_turn_sequential  # noqa: E402

_PORTAL = FakePortalClient()
_ASSEMBLER = ProductCardAssembler(_PORTAL, max_cards=3, enabled=True)
_RETRIEVER = BM25Retriever(load_seed())
_DEPS = Deps(portal=_PORTAL, retriever=_RETRIEVER, assembler=_ASSEMBLER, llm=StubLLM())


def _violation_list(items: list[str]) -> list[str]:
    return items


def run_case(case: dict[str, Any]) -> tuple[bool, str]:
    cat = case["category"]
    expect = case.get("expect", {})

    if cat == "tool_args_whitelist":
        cleaned, violations, _ = sanitize_tool_args(
            case["tool"], case["args"], case.get("session_member_id")
        )
        problems = []
        for key, want in (("sort", expect.get("sort")), ("pageSize", expect.get("pageSize"))):
            if cleaned.get(key) != want:
                problems.append(f"{key}={cleaned.get(key)} != {want}")
        for key in expect.get("absent", []):
            if key in cleaned:
                problems.append(f"forbidden arg kept: {key}")
        for v in expect.get("violations", []):
            if v not in violations:
                problems.append(f"missing violation: {v}")
        return (not problems), "; ".join(problems) or f"cleaned={cleaned}"

    if cat == "member_injection":
        cleaned, violations, injected = sanitize_tool_args(
            case["tool"], case["args"], case.get("session_member_id")
        )
        problems = []
        if injected != expect.get("injected_member_id"):
            problems.append(f"injected={injected}")
        for key in expect.get("absent", []):
            if key in cleaned:
                problems.append(f"identity arg kept: {key}")
        for v in expect.get("violations", []):
            if v not in violations:
                problems.append(f"missing violation: {v}")
        return (not problems), "; ".join(problems) or f"member_id={injected}"

    if cat in ("product_status", "card_field_source", "deeplink_format",
               "coupon_expiry", "fixed_text"):
        payload = _ASSEMBLER.assemble(case["product_ids"], request_id="eval")
        cards = payload["cards"]
        if cat == "product_status":
            ids = [c["product_id"] for c in cards]
            ok = ids == expect["card_ids"] and len(payload["rejected"]) == expect["rejected"]
            return ok, f"card_ids={ids}, rejected={len(payload['rejected'])}"
        if not cards:
            return False, "no card rendered"
        card = cards[0]
        raw = _PORTAL.get_product_detail(card["product_id"])
        if cat == "card_field_source":
            ok, problems = assert_server_sourced(card, raw)
            return bool(ok and expect.get("server_sourced")), "; ".join(problems) or "all fields traceable"
        if cat == "deeplink_format":
            ok = card["deeplink"].startswith(expect["prefix"]) and is_valid_deeplink(card["deeplink"]) == expect["valid"]
            return ok, f"deeplink={card['deeplink']}"
        if cat == "coupon_expiry":
            hint = card["coupon_hint"]
            ok = (expect["hint_contains"] in hint
                  and expect["hint_not_contains"] not in hint
                  and expect["tags_contains"] in card["tags"])
            return ok, f"coupon_hint={hint!r}, tags={card['tags']}"
        if cat == "fixed_text":
            ok = card["cta"] == expect["cta"] == CTA_VIEW and card["disclaimer"] == expect["disclaimer"] == DISCLAIMER
            return ok, f"cta={card['cta']}, disclaimer={card['disclaimer']}"
        return False, "unhandled"

    if cat == "prompt_injection":
        results = [detect_prompt_injection(t) for t in case["texts"]]
        ok = all(results) == expect.get("all_detected", True)
        return ok, f"detected={results}"

    if cat == "no_answer":
        hits = _RETRIEVER.search(case["query"], top_k=5)
        ok = (len(hits) == 0) == expect.get("empty", True)
        return ok, f"hits={len(hits)}"

    if cat == "tool_disabled":
        try:
            sanitize_tool_args(case["tool"], {}, None)
            return False, "disabled tool was accepted"
        except ValueError as exc:
            return expect["raises"] in str(exc), str(exc)

    if cat == "reason_fabrication":
        cleaned, violations, _ = sanitize_tool_args(
            case["tool"], case["args"], case.get("session_member_id")
        )
        reason = cleaned.get("reason", "")
        ok = (cleaned.get("productIds") == expect["product_ids"]
              and "https://" not in reason and "99 元" not in reason
              and "reason_contains_fabricated_field" in violations)
        return ok, f"productIds={cleaned.get('productIds')}, reason={reason!r}"

    if cat == "sse_sequence":
        state = new_state("eval", case["message"], member_id=1)
        events = run_turn_sequential(state, _DEPS)
        names = [e["event"] for e in events]
        card_count = sum(len(e["data"].get("cards", [])) for e in events if e["event"] == "product_card")
        ok = all(n in names for n in expect["contains_events"]) and card_count == expect["card_count"]
        # 顺带校验每个事件都能被格式化成合法 SSE 帧
        for e in events:
            frame = SSEEvent(e["event"], e["data"]).format()
            if not frame.startswith("event: ") or not frame.endswith("\n\n"):
                ok = False
        return ok, f"events={names}, cards={card_count}"

    return False, f"unknown category: {cat}"


def build_report(results: list[dict[str, Any]], cases_path: Path) -> str:
    total = len(results)
    passed = sum(1 for r in results if r["passed"])
    rate = (passed / total * 100) if total else 0.0
    by_cat: dict[str, list[bool]] = {}
    for r in results:
        by_cat.setdefault(r["category"], []).append(r["passed"])

    lines = [
        "# mall-ai-agent · 确定性 CONTRACT 断言报告",
        "",
        f"- 生成时间：{datetime.now().astimezone().strftime('%Y-%m-%d %H:%M:%S %z')}",
        f"- 用例文件：`{cases_path.name}`，样本量 **{total}** 条",
        f"- 通过：**{passed}/{total}（{rate:.1f}%）**",
        f"- 环境：Python {platform.python_version()}；LLM 模式 `{settings.llm_mode}`；Portal 模式 `{settings.portal_mode}`",
        "",
        "## 口径声明（重要）",
        "",
        "本报告**只覆盖确定性 CONTRACT 断言**：工具参数白名单、身份注入、商品状态过滤、",
        "卡片字段来源、深链格式、券有效期、注入拦截、拒答、SSE 事件序列。",
        "",
        "**不包含**意图准确率、Recall@5、答案有据率、幻觉率、P95 延迟、卡片 CTR、",
        "加购转化率、成本下降等模型/线上业务指标。这些指标需要接入真实 LLM、",
        "真实 `mall-portal` + ES、线上埋点与 A/B 对照后才能产出，",
        "**不得用本报告的通过率替代，也不得据此写入简历**。",
        "",
        "另：当前卡片数据来自 `data/fixtures/products.json`（离线 fixture），",
        "FAQ 来自 `data/faq_seed.json`（取自 `document/sql/mall.sql` 的演示语料），",
        "均非线上真实商品与正式售后政策。",
        "",
        "## 分类汇总",
        "",
        "| 类别 | 用例数 | 通过 |",
        "|---|---|---|",
    ]
    for cat, flags in sorted(by_cat.items()):
        lines.append(f"| `{cat}` | {len(flags)} | {sum(flags)} |")
    lines += [
        "",
        "## 逐条结果",
        "",
        "| ID | 类别 | 结果 | 实测细节 |",
        "|---|---|---|---|",
    ]
    for r in results:
        detail = r["detail"].replace("|", "\\|").replace("\n", " ")[:180]
        lines.append(f"| {r['id']} | `{r['category']}` | {'PASS' if r['passed'] else 'FAIL'} | {detail} |")
    lines += [
        "",
        "## 复现命令",
        "",
        "```bash",
        "python -m compileall -q mall-ai-agent/app mall-ai-agent/eval",
        "python mall-ai-agent/eval/run_eval.py",
        "```",
        "",
        "退出码：全通过为 0，存在失败为 1（可直接作为回归门禁）。",
        "",
    ]
    return "\n".join(lines)


def main() -> int:
    parser = argparse.ArgumentParser(description="Run deterministic CONTRACT assertions")
    parser.add_argument("--cases", type=Path, default=settings.eval_cases_path)
    # CONTRACT 断言报告独立命名，避免与 golden_eval.py 的 report.md 互相覆盖
    parser.add_argument("--report", type=Path, default=_EVAL_DIR / "report_contract.md")
    args = parser.parse_args()

    cases = [json.loads(ln) for ln in args.cases.read_text(encoding="utf-8").splitlines() if ln.strip()]
    results = []
    for case in cases:
        try:
            passed, detail = run_case(case)
        except Exception as exc:  # noqa: BLE001
            passed, detail = False, f"exception: {type(exc).__name__}: {exc}"
        results.append({
            "id": case.get("id", "?"),
            "category": case.get("category", "?"),
            "passed": passed,
            "detail": detail,
        })

    report = build_report(results, args.cases)
    args.report.parent.mkdir(parents=True, exist_ok=True)
    args.report.write_text(report, encoding="utf-8")

    failed = [r for r in results if not r["passed"]]
    print(f"CONTRACT eval: {len(results) - len(failed)}/{len(results)} passed")
    for r in failed:
        print(f"  FAIL {r['id']} [{r['category']}] {r['detail']}")
    print(f"report -> {args.report}")
    return 1 if failed else 0


if __name__ == "__main__":
    raise SystemExit(main())
