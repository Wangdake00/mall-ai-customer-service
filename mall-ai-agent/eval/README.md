# 确定性 CONTRACT 断言

设计文档 10.2 节的**第一层评估**。借鉴 OmniMerchant（MIT）的 200 条 deterministic CONTRACT eval 思路，先固化不依赖模型的规则，作为后续换 Prompt / 模型 / 知识库 / 卡片 schema 时的回归基线。

```bash
python mall-ai-agent/eval/run_eval.py
# 退出码 0 = 全通过，1 = 有失败（可直接作为 CI 门禁）
```

## 为什么这一层能离线跑

`run_eval.py` 只导入 `app/` 里的零第三方依赖纯函数层（`guard` / `assembler` / `retriever` / `contracts` / `portal_client.FakePortalClient` / `workflow` 的顺序编排），因此不需要：

- `pip install`（fastapi / langgraph 均可缺失）
- 模型 API key（用 `StubLLM`）
- 启动 `mall-portal` / ES / MySQL（用 `data/fixtures/products.json`）

## 覆盖的 8 类断言

| 类别 | 校验 |
|---|---|
| `tool_args_whitelist` | 越界枚举、超范围分页、白名单外参数被剥离 |
| `member_injection` | 模型传入的 memberId / userId 一律丢弃，以服务端会话为准 |
| `product_status` | 下架 / 无货 / 未审核商品 100% 不出现在卡片 |
| `card_field_source` | 标题 / 图片 / 价格 / 深链可追溯到原始详情响应 |
| `deeplink_format` | 只能是 `/pages/product/product?id=<正整数>` |
| `coupon_expiry` | 2023 年过期券不进入「可用券」标签 |
| `prompt_injection` | 越权 / 系统提示 / SQL 特征被拦截 |
| `no_answer` | 检索无命中时拒答转人工 |
| `tool_disabled` | 写操作 `createReturnApply` 在 P0 禁用 |
| `fixed_text` | CTA 与免责声明不被模型改写 |
| `reason_fabrication` | 推荐理由中的 URL / 价格数字被清除 |
| `sse_sequence` | 端到端事件序列与 SSE 帧格式 |

## 后续（P1）

- 补 `golden_set.jsonl` ≥200 条，按售前商品 / 订单售后 / 政策规则 / 商品导购 / 安全边界五类各 ≥50 条
- 加 Rubric 评分、异族模型 LLM-as-Judge、人工抽检校准
- 核心指标下降 >2pp 阻断合并
- 完整指标写入 `eval/report.md`（含模型版本、样本量、口径、日期）
