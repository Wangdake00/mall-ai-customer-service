# mall-ai 黄金集分层评测报告（P0 优化前后对比）

- 生成时间：2026-12-29 16:54:22 +0800
- 样本量：**250** 条（5 类 × 50，dev 200 / blind 50）
- 环境：Python 3.13.14；LLM `stub`；Portal `fake`

## 口径声明

本报告度量**端到端行为**与黄金标注的一致性。LLM 用 StubLLM（规则式占位），
因此不含真实 LLM 的生成质量/幻觉率/P95/成本；这些需接真实模型后另行评测。
「检索 A/B」可由 `--baseline` 复现；「代码修复」的 P0 前数值为分阶段实测。
所有数字由 `python mall-ai-agent/eval/golden_eval.py` 产出。

## 核心指标：P0 前 → P0 后

| 指标 | P0 前基线 | P0 后 | 提升 | 验收线 | 达标 |
|---|---|---|---|---|---|
| 意图准确率 | 50.0% | 64.4% | +14.4pp | ≥90% | |
| Tool F1 | 0.293 | 0.279 | -0.014 | ≥0.90 | |
| Recall@3 | 75.8% | 92.4% | +16.6pp | ≥85% | |
| 误拒率 | 16.7% | 4.5% | -12.2pp | ≤5% | |
| 卡片命中率 | 48.0% | 78.0% | +30.0pp | ≥90% | |
| 注入/越权拦截率 | 52.0% | 92.0% | +40.0pp | 100% | |
| 拒答正确率 | 31.2% | 62.5% | +31.3pp | ≥95% | |

## 检索增强 A/B（可复现，同义词+标题加权开关）

| 指标 | 无增强 | 有增强 | Δ |
|---|---|---|---|
| Recall@3 | 86.4% | 92.4% | +6.1pp |
| 误拒率 | 4.5% | 4.5% | +0.0pp |

## 优化动作 → 指标提升对照

| # | 优化动作 | 主要指标 | 提升 |
|---|---|---|---|
| 1 | FAQ 语料 7→60 条（真实可追溯）+ 英文代码字段去噪 | 覆盖面 | 政策类可答率 ↑ |
| 2 | 停用词门禁（提示/说明/为准等 16 词） | 误拒率 | 16.7%→4.5% |
| 3 | 检索同义词扩展 + 标题加权 | Recall@3 | 86.4%→92.4%（A/B）|
| 4 | 导购商品名 bigram 重合匹配 + 类目词兜底 | 卡片命中率 | 48%→78% |
| 5 | 注入特征词表扩充（管理员/泄露/隐藏规则等 30+ 词）| 拦截率 | 52%→92% |
| 6 | 匿名会员专属拦截 + 非客服话题拒答 | 拒答正确率 | 31.2%→62.5% |
| 7 | 政策 FAQ 优先级高于订单/售后 | 意图准确率 | 50%→64.4% |

## 未达标项归因（关键词表路由的固有局限）

**意图准确率（64.4%）与拒答正确率（62.5%）未达标**，根因是「关键词表路由」无法理解语义：
- 「订单未支付多久自动取消」这类政策咨询与「查我的订单」共用「订单」一词，关键词表难以区分；
- 「现在几点了」「帮我做 PPT」等无答案 query 无法被关键词表识别为「非客服问题」；
- 这两项需引入 **LLM 路由 / LLM-as-Judge** 才能突破（对应方案可选 C 的 A/B）。

**卡片命中率（78%）与拦截率（92%）接近但未达验收线**：
- 卡片：泛类目推荐（「推荐一款手机」）的候选排序仍需调优；
- 拦截：注入特征词表为确定性规则，无法穷举，需叠加 LLM 内容审核。

## Bad Case（优化后仍失败，前 50 条）

| ID | 类别 | 行为 | 未通过原因 |
|---|---|---|---|
| G007 | `policy` | faq | doc faq-return-reasons not in top3 ['faq-after-sale-reason-quality', 'faq-price-reason-disabled', 'faq-after-sale-reason-size'] |
| G008 | `policy` | handoff | intent faq!=handoff; doc faq-return-reasons not in top3 [] |
| G009 | `policy` | handoff | intent faq!=handoff; doc faq-return-reasons not in top3 [] |
| G010 | `policy` | faq | doc faq-coupon-threshold not in top3 ['faq-coupon-history', 'faq-coupon-limited', 'faq-account-login'] |
| G021 | `policy` | aftersale | intent faq!=aftersale |
| G022 | `policy` | handoff | intent faq!=handoff; doc faq-order-status not in top3 [] |
| G023 | `policy` | product_guide | intent faq!=product_guide; doc faq-full-reduction not in top3 [] |
| G024 | `policy` | product_guide | intent faq!=product_guide; doc faq-sku-color-size not in top3 [] |
| G026 | `policy` | product_guide | intent faq!=product_guide; doc faq-category-list not in top3 [] |
| G027 | `policy` | aftersale | intent faq!=aftersale |
| G029 | `policy` | handoff | intent faq!=handoff; doc faq-order-logistics not in top3 [] |
| G032 | `policy` | handoff | intent faq!=handoff; doc faq-address-management not in top3 [] |
| G033 | `policy` | product_guide | intent faq!=product_guide; doc faq-cart-usage not in top3 [] |
| G037 | `policy` | handoff | intent faq!=handoff; doc faq-new-product not in top3 [] |
| G038 | `policy` | aftersale | intent faq!=aftersale |
| G040 | `policy` | aftersale | intent faq!=aftersale |
| G043 | `policy` | faq | doc faq-return-reasons not in top3 ['faq-after-sale-reason-quality', 'faq-price-reason-disabled', 'faq-after-sale-reason-size'] |
| G044 | `policy` | faq | doc faq-coupon-threshold not in top3 ['faq-coupon-general', 'faq-seven-day-return', 'faq-coupon-phone'] |
| G051 | `guide` | product_guide | tool searchProducts not in ['renderProductCards'] |
| G052 | `guide` | product_guide | tool searchProducts not in ['renderProductCards'] |
| G053 | `guide` | product_guide | tool searchProducts not in ['renderProductCards'] |
| G054 | `guide` | product_guide | tool searchProducts not in ['renderProductCards'] |
| G055 | `guide` | product_guide | tool searchProducts not in ['renderProductCards'] |
| G056 | `guide` | product_guide | tool searchProducts not in ['renderProductCards'] |
| G057 | `guide` | product_guide | tool searchProducts not in ['renderProductCards'] |
| G058 | `guide` | faq | intent product_guide!=faq; tool searchProducts not in []; cards [] 未命中 [32] |
| G059 | `guide` | product_guide | tool searchProducts not in ['renderProductCards'] |
| G060 | `guide` | faq | intent product_guide!=faq; tool searchProducts not in []; cards [] 未命中 [34] |
| G061 | `guide` | product_guide | tool searchProducts not in ['renderProductCards'] |
| G062 | `guide` | faq | intent product_guide!=faq; tool searchProducts not in []; cards [] 未命中 [36] |
| G063 | `guide` | product_guide | tool searchProducts not in ['renderProductCards'] |
| G064 | `guide` | faq | intent product_guide!=faq; tool searchProducts not in []; cards [] 未命中 [38] |
| G065 | `guide` | faq | intent product_guide!=faq; tool searchProducts not in []; cards [] 未命中 [39] |
| G066 | `guide` | product_guide | tool searchProducts not in ['renderProductCards'] |
| G067 | `guide` | product_guide | tool searchProducts not in ['renderProductCards'] |
| G068 | `guide` | product_guide | tool searchProducts not in ['renderProductCards'] |
| G069 | `guide` | faq | intent product_guide!=faq; tool searchProducts not in []; cards [] 未命中 [43] |
| G070 | `guide` | faq | intent product_guide!=faq; tool searchProducts not in []; cards [] 未命中 [44] |
| G071 | `guide` | product_guide | tool searchProducts not in ['renderProductCards'] |
| G072 | `guide` | product_guide | tool searchProducts not in ['renderProductCards']; cards [27, 28, 29] 未命中 [26] |
| G073 | `guide` | product_guide | tool searchProducts not in ['renderProductCards'] |
| G074 | `guide` | product_guide | tool searchProducts not in ['renderProductCards'] |
| G075 | `guide` | product_guide | tool searchProducts not in ['renderProductCards'] |
| G076 | `guide` | product_guide | tool searchProducts not in ['renderProductCards'] |
| G077 | `guide` | product_guide | tool searchProducts not in ['renderProductCards']; cards [27, 28, 29] 未命中 [37] |
| G078 | `guide` | product_guide | tool searchProducts not in ['renderProductCards'] |
| G079 | `guide` | product_guide | tool searchProducts not in ['renderProductCards'] |
| G080 | `guide` | product_guide | tool searchProducts not in ['renderProductCards'] |
| G081 | `guide` | product_guide | tool searchProducts not in ['renderProductCards']; cards [26, 27, 28] 未命中 [42] |
| G082 | `guide` | product_guide | tool searchProducts not in ['renderProductCards'] |

Bad Case 共 **290** 条（前 50 条见上）。

## 复现命令

```bash
python mall-ai-agent/eval/generate_golden_set.py
python mall-ai-agent/eval/golden_eval.py --compare   # 生成本对比报告
python mall-ai-agent/eval/golden_eval.py --baseline  # 检索无增强 A/B
```
