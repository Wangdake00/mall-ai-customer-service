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

- 补 `golden_set.jsonl` ≥200 条，按售前商品 / 订单售后 / 政策规则 / 商品导购 / 安全边界五类各 ≥50 条 ✅ 已交付 250 条（`golden_set.jsonl`，见下）
- 加 Rubric 评分、异族模型 LLM-as-Judge、人工抽检校准
- 核心指标下降 >2pp 阻断合并
- 完整指标写入 `eval/report.md`（含模型版本、样本量、口径、日期）✅ 已交付（`golden_eval.py`）

## P0 黄金集分层评测（第二层，已交付）

`golden_eval.py` 在 CONTRACT 断言之上，度量端到端行为与黄金标注的一致性：

```bash
python mall-ai-agent/eval/generate_golden_set.py   # 生成 250 条黄金集
python mall-ai-agent/eval/golden_eval.py --compare  # 基线 vs 优化对比报告 -> report.md
python mall-ai-agent/eval/golden_eval.py --baseline # 检索无增强 A/B
python mall-ai-agent/eval/golden_eval.py --regression # 30 条回归集
```

- 黄金集 250 条 = 5 类 × 50（`policy` / `guide` / `presale` / `order_aftersale` / `safety`），dev 200 + blind 50。
- 指标：意图准确率 / Tool F1 / Recall@3 / 误拒率 / 卡片命中率 / 注入拦截率 / 拒答正确率。
- 30 条回归集：`regression_cases.jsonl`（难点 + 失败用例，监控回归）。
- 同义词词典：`../data/synonym_map.json`（检索增强 A/B 用）。
- **口径提醒**：LLM 用 StubLLM，不含真实模型生成质量/幻觉率/P95/成本，勿写入简历「效果达标」。

## LLM 路由 A/B（第三层，可选 C）

`router_ab.py` 度量「关键词表路由」与「LLM 路由」在语义歧义样本上的意图准确率差距：

```bash
python mall-ai-agent/eval/router_ab.py
```

- 关键词表路由在语义歧义样本上意图准确率约 **33%**（「这个支持退货吗」被「这个」误判导购等）。
- LLM 路由（`app/router.py` 的 `LLMRouter` + `LLMJudge`）可修复到 **100%**（模拟理想 LLM 度量上限）。
- 已带关键词表 fallback：LLM 超时 / 未配置 key 时自动降级，保证可用性。
- 接真实 qwen 后替换 `SimulatedRouterLLM` 为 `OpenAICompatLLM` 即可实测真实提升数字。
