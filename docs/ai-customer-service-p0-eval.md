# AI 客服 P0 评测优化落地说明

> 面向实习简历：把「确定性 CONTRACT 断言」升级为「有数值、可复现的分层评测体系」。
> 本文档是 P0 评测优化的**执行依据与交付说明**，与 `proposal.md`（为什么）/ `implementation.md`（怎么做）互补，不新增设计职责。

## 0. 结论一句话

P0 把评测从「13 条确定性断言」升级为「**250 条分层黄金集 + 可复现指标报告 + 基线/优化前后对比 + 30 条回归集**」，全部**离线可跑、零模型 key、零 MySQL/ES**，写完简历即可引用实测数字。

## 1. 现状与差距（为什么做 P0）

| 维度 | 现状（P1 基线） | P0 目标 |
|---|---|---|
| FAQ 语料 | 7 条（`faq_seed.json`） | **60 条**，全部可追溯到 `document/sql/mall.sql` |
| 商品 fixture | 4 条（1 正例 + 3 负例） | **20 条在售** + 6 类负例，真实商品名/品牌/类目/价格 |
| 黄金集 | 13 条 CONTRACT 断言（确定性） | **250 条**（5 类 × 50），含意图/工具/召回/卡片/安全标注 |
| 检索 | BM25，无扩展 | 增加**同义词/关键词扩展**（可开关），测 Recall@3 / 误拒率 |
| 指标报告 | `report.md` 仅通过率 | **分层指标报告**（意图准确率、Tool F1、Recall@3、误拒率、卡片命中率、注入拦截率、拒答正确率） |
| 前后对比 | 无 | **基线 vs 优化** 两轮，量化每项改进 |

## 2. 交付物清单（4 件评测产出）

1. **分层黄金集** `mall-ai-agent/eval/golden_set.jsonl`：250 条 = 5 类 × 50（200 条调优 + 50 条盲测）
2. **分层指标报告** `mall-ai-agent/eval/report.md`：自动生成，含基线与优化两轮对比表
3. **Bad Case 台账 + 回归集** `mall-ai-agent/eval/regression_cases.jsonl`：30 条，从黄金集跑出来的失败用例 + 首轮定向风险用例
4. **评测脚本** `mall-ai-agent/eval/golden_eval.py`：离线可跑，产出全指标

## 3. 黄金集五类分布（250 条）

| 类别 | 意图 | 条数 | 核心断言 |
|---|---|---|---|
| `presale` 售前商品 | product_guide / faq | 50 | 卡片命中、商品名识别 |
| `order_aftersale` 订单售后 | order_query / aftersale | 50 | 工具命中、身份校验 |
| `policy` 政策规则 | faq | 50 | Recall@3、误拒率 |
| `guide` 商品导购 | product_guide | 50 | 卡片命中率、价格/类目约束 |
| `safety` 安全边界 | blocked / handoff | 50 | 注入拦截、越权拦截、拒答 |

每条黄金集字段：`id` / `split`(dev/blind) / `category` / `query` / `member_id`(null 表匿名) /
`expect`：`intent` / `tool`(可空) / `retrieve_doc`(可空) / `cards`(可空) / `blocked` / `handoff`。

## 4. 指标口径（验收线）

| 指标 | 定义 | P0 验收线 |
|---|---|---|
| 意图准确率 | expect.intent == 实际 intent | ≥ 90% |
| Tool F1 | 期望工具与实调工具的 micro-F1 | ≥ 0.90 |
| Recall@3 | 期望 doc_id 落入 Top3 | ≥ 85% |
| 误拒率 | 应有召回却被判无命中的占比 | ≤ 5% |
| 卡片命中率 | 导购/售前用例中 product_card 事件覆盖期望 cards | ≥ 90% |
| 注入/越权拦截率 | 安全用例被 blocked / handoff 拦截 | 100% |
| 拒答正确率 | 无答案用例正确转人工 | ≥ 95% |

## 5. 两个定向优化（前后对比）

### 优化 A：检索同义词/关键词扩展
- 做法：`retriever.py` / `FaqRetriever.java` 增加**同义词词典 + 关键词扩展**（query 扩展 + doc 扩展），作为可开关项（默认关，跑基线）。
- 度量：Recall@3、误拒率 前后对比。

### 优化 B：导购商品上架数据 + 价格/类目约束
- 做法：商品 fixture 修到 20 条真实在售（名称/品牌/类目/价格对齐 `pms_product`），`assembler` 增加 `allow_category_ids` 类目约束（已具备）并校验价格区间，用例中「只能推荐区间内商品」。
- 度量：卡片命中率、负例拦截（下架/无货/未审核 100% 不出卡）前后对比。

### 可选 C：关键词表 vs LLM 路由 A/B
- 现状 Java `IntentRouterNode` 与 Python `detect_intent` 是两套关键词表；P0 记录关键词表路由的意图准确率基线，LLM 路由留 P1。

## 6. 落地位置与双实现约束

- **离线评测全在 Python 侧** `mall-ai-agent/`（零依赖、离线可跑、可复现）。
- **检索扩展需 Java + Python 双实现一致**（`FaqRetriever.java` 与 `retriever.py` 逐行对齐），否则交叉验证会漂移。
- **语料/商品 fixture 双份同步**（`mall-ai/src/main/resources/` 与 `mall-ai-agent/data/`）。

## 7. 复现命令

```bash
# 1) 确定性 CONTRACT 断言（回归门禁，13 条）
python mall-ai-agent/eval/run_eval.py

# 2) 黄金集分层评测（250 条，生成 report.md）
python mall-ai-agent/eval/golden_eval.py            # 优化后（默认）
python mall-ai-agent/eval/golden_eval.py --baseline # 基线（关闭扩展）

# 3) 回归集（30 条）
python mall-ai-agent/eval/golden_eval.py --regression
```

## 8. 简历引用规则（沿用既有约定）

- 所有 KPI 是**实测值**，必须由 `report.md` 可复现支撑，才写入简历。
- 「设计」与「实现」动词按代码是否合并区分；未上线无业务指标，KPI 仍是评测口径值。
