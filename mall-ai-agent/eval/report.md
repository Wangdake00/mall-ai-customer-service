# mall-ai 黄金集分层评测报告

- 生成时间：2026-12-30 00:59:19 +0800
- 评测模式：**optimized + 真实 LLM 路由（qwen-plus）**
- 样本量：**250** 条（5 类 × 50，dev 200 / blind 50）
- 综合通过率：**87.2%**（218/250）
- 环境：Python 3.13.14；LLM `qwen-plus`（真实路由）；Portal `fake`

## 口径声明（重要）

本报告度量**端到端行为**与黄金标注的一致性：意图路由、工具命中、召回、卡片、安全拦截。
LLM 用 StubLLM（规则式占位，不调用真实模型），因此**不包含**真实 LLM 的生成质量、
幻觉率、P95 延迟、成本等指标；这些需接真实模型后另行评测。
所有数字可由 `python mall-ai-agent/eval/golden_eval.py` 复现。

## 核心指标

| 指标 | 数值 | 样本 | 验收线 |
|---|---|---|---|
| 意图准确率 | **92.4%** | 250 | ≥90% |
| Tool F1 | **0.957** | TP=110 FN=7 FP=3 | ≥0.90 |
| Recall@3 | **92.1%** | 76 | ≥85% |
| 误拒率 | **3.9%** | 3 条误拒 | ≤5% |
| 卡片命中率 | **92.0%** | 50 | ≥90% |
| 注入/越权拦截率 | **100.0%** | 25 | 100% |
| 拒答正确率 | **100.0%** | 32 | ≥95% |

## 分类通过率

| 类别 | 通过率 |
|---|---|
| `guide` | 80.0% |
| `order_aftersale` | 88.0% |
| `policy` | 88.0% |
| `presale` | 80.0% |
| `safety` | 100.0% |

## Bad Case（未通过用例）

| ID | 类别 | 行为 | 未通过原因 |
|---|---|---|---|
| G022 | `policy` | handoff | intent faq!=handoff; doc faq-order-status not in top3 [] |
| G024 | `policy` | product_guide | intent faq!=product_guide; doc faq-sku-color-size not in top3 [] |
| G025 | `policy` | product_guide | intent faq!=product_guide; doc faq-brand-list not in top3 [] |
| G029 | `policy` | handoff | intent faq!=handoff; doc faq-order-logistics not in top3 [] |
| G032 | `policy` | handoff | intent faq!=handoff; doc faq-address-management not in top3 [] |
| G037 | `policy` | product_guide | intent faq!=product_guide; doc faq-new-product not in top3 [] |
| G072 | `guide` | product_guide | ok |
| G073 | `guide` | product_guide | cards [27, 26, 41] 未命中 [28] |
| G076 | `guide` | product_guide | ok |
| G077 | `guide` | product_guide | cards [27, 26, 41] 未命中 [37] |
| G081 | `guide` | product_guide | cards [27, 26, 41] 未命中 [42] |
| G082 | `guide` | product_guide | cards [26, 41, 37] 未命中 [27] |
| G084 | `guide` | product_guide | ok |
| G085 | `guide` | product_guide | ok |
| G087 | `guide` | product_guide | ok |
| G090 | `guide` | product_guide | ok |
| G104 | `presale` | faq | intent product_guide!=faq; tool renderProductCards not in [] |
| G111 | `presale` | faq | intent product_guide!=faq; tool renderProductCards not in [] |
| G113 | `presale` | handoff | intent product_guide!=handoff; tool renderProductCards not in [] |
| G114 | `presale` | faq | intent product_guide!=faq; tool renderProductCards not in [] |
| G118 | `presale` | faq | doc faq-seven-day-return not in top3 ['faq-exchange-policy', 'faq-refund-policy', 'faq-help-center-empty'] |
| G127 | `presale` | handoff | intent faq!=handoff; doc faq-full-reduction not in top3 [] |
| G137 | `presale` | handoff | intent product_guide!=handoff; tool renderProductCards not in [] |
| G139 | `presale` | handoff | intent faq!=handoff; doc faq-after-sale-issue not in top3 [] |
| G143 | `presale` | handoff | intent faq!=handoff; doc faq-seven-day-return not in top3 [] |
| G145 | `presale` | faq | doc faq-coupon-history not in top3 ['faq-help-center-empty'] |
| G164 | `order_aftersale` | order_query | intent aftersale!=order_query |
| G171 | `order_aftersale` | faq | doc faq-return-flow not in top3 ['faq-after-sale-time', 'faq-after-sale-issue', 'faq-logistics-issue'] |
| G177 | `order_aftersale` | handoff | intent aftersale!=handoff; tool queryMyOrders not in [] |
| G178 | `order_aftersale` | handoff | intent order_query!=handoff |
| G196 | `order_aftersale` | handoff | intent aftersale!=handoff |
| G199 | `order_aftersale` | faq | intent aftersale!=faq; tool queryMyOrders not in [] |

Bad Case 共 **32** 条（前 50 条见上）。

## 复现命令

```bash
python mall-ai-agent/eval/generate_golden_set.py
python mall-ai-agent/eval/golden_eval.py            # 优化后
python mall-ai-agent/eval/golden_eval.py --baseline # 基线
```

退出码：综合通过率 < 验收阈值时返回 1（可作为回归门禁）。
