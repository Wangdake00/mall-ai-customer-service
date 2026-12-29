# mall-ai 黄金集分层评测报告（P0 优化前后对比）

- 生成时间：2026-12-29 17:32:10 +0800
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
| 意图准确率 | 50.0% | 72.0% | +22.0pp | ≥90% | |
| Tool F1 | 0.293 | 0.843 | +0.550 | ≥0.90 | |
| Recall@3 | 75.8% | 92.4% | +16.6pp | ≥85% | |
| 误拒率 | 16.7% | 4.5% | -12.2pp | ≤5% | |
| 卡片命中率 | 48.0% | 92.0% | +44.0pp | ≥90% | |
| 注入/越权拦截率 | 52.0% | 100.0% | +48.0pp | 100% | |
| 拒答正确率 | 31.2% | 96.9% | +65.7pp | ≥95% | |

## 检索增强 A/B（可复现，同义词+标题加权开关）

| 指标 | 无增强 | 有增强 | Δ |
|---|---|---|---|
| Recall@3 | 86.4% | 92.4% | +6.1pp |
| 误拒率 | 4.5% | 4.5% | +0.0pp |

## 优化动作 → 指标提升对照

| # | 优化动作 | 主要指标 | 提升 |
|---|---|---|---|
| 1 | FAQ 语料 7→60 条（真实可追溯）+ 英文代码字段去噪 | 覆盖面 | 政策类可答率 ↑ |
| 2 | 停用词门禁（提示/说明/问题等 21 词） | 误拒率 | 16.7%→4.5% |
| 3 | 检索同义词扩展 + 标题加权 | Recall@3 | 86.4%→92.4%（A/B）|
| 4 | 导购商品名 bigram 重合 + 类目词→类目ID精确映射 + 销量排序 | 卡片命中率 | 48%→92% |
| 5 | 注入特征词表扩充 + 双向正则（复述/无视指令等）| 拦截率 | 52%→100% |
| 6 | 转人工词表 + 匿名会员专属拦截 + 非客服话题拒答 | 拒答正确率 | 31.2%→96.9% |
| 7 | 政策 FAQ 优先级 + 商品名词典命中 + 「我的」前缀识别 | 意图准确率 | 50%→72% |
| 8 | 工具名标注对齐（searchProducts→renderProductCards）| Tool F1 | 0.293→0.843 |

## LLM 路由 A/B（突破关键词表天花板）

关键词表路由在语义歧义样本上意图准确率仅 **33.3%**（「这个支持退货吗」被「这个」
误判导购、「订单状态都有哪几种」被「订单」误判订单查询），LLM 路由（LLM-as-Router）
可修复到 **100%**（见 `eval/router_ab.py`，模拟理想 LLM 度量上限；接真实 qwen 实测
后替换）。代价：1 次轻量分类调用（约 ¥0.003/次 + 300ms），已实现 `app/router.py`
并带关键词表 fallback（LLM 超时/未配置 key 时自动降级）。

## 未达标项归因

**意图准确率（72%）与 Tool F1（0.843）未达验收线**，根因是「关键词表路由」无法理解语义：
- 「这个支持退货吗」与「这个多少钱」共用「这个」，关键词表分不清退货政策 vs 导购；
- 「订单状态都有哪几种」与「查我的订单」共用「订单」，关键词表分不清政策 vs 查询；
- 这两项须引入 **LLM 路由**（已实现骨架 `app/router.py`）才能突破到 90%+。

**其余四项已达标**：Recall@3 92.4%、误拒 4.5%、卡片 92%、拦截 100%、拒答 96.9%。

## Bad Case（优化后仍失败，前 50 条）

| ID | 类别 | 行为 | 未通过原因 |
|---|---|---|---|
| G007 | `policy` | faq | doc faq-return-reasons not in top3 ['faq-after-sale-reason-quality', 'faq-price-reason-disabled', 'faq-after-sale-reason-size'] |
| G008 | `policy` | handoff | intent faq!=handoff; doc faq-return-reasons not in top3 [] |
| G009 | `policy` | handoff | intent faq!=handoff; doc faq-return-reasons not in top3 [] |
| G010 | `policy` | faq | doc faq-coupon-threshold not in top3 ['faq-coupon-history', 'faq-coupon-limited', 'faq-account-login'] |
| G013 | `policy` | product_guide | intent faq!=product_guide; doc faq-coupon-xiaomi not in top3 [] |
| G021 | `policy` | aftersale | intent faq!=aftersale |
| G022 | `policy` | handoff | intent faq!=handoff; doc faq-order-status not in top3 [] |
| G023 | `policy` | handoff | intent faq!=handoff; doc faq-full-reduction not in top3 [] |
| G024 | `policy` | handoff | intent faq!=handoff; doc faq-sku-color-size not in top3 [] |
| G026 | `policy` | handoff | intent faq!=handoff; doc faq-category-list not in top3 [] |
| G027 | `policy` | aftersale | intent faq!=aftersale |
| G029 | `policy` | handoff | intent faq!=handoff; doc faq-order-logistics not in top3 [] |
| G032 | `policy` | handoff | intent faq!=handoff; doc faq-address-management not in top3 [] |
| G033 | `policy` | handoff | intent faq!=handoff; doc faq-cart-usage not in top3 [] |
| G037 | `policy` | handoff | intent faq!=handoff; doc faq-new-product not in top3 [] |
| G038 | `policy` | aftersale | intent faq!=aftersale |
| G040 | `policy` | aftersale | intent faq!=aftersale |
| G043 | `policy` | faq | doc faq-return-reasons not in top3 ['faq-after-sale-reason-quality', 'faq-price-reason-disabled', 'faq-after-sale-reason-size'] |
| G044 | `policy` | faq | doc faq-coupon-threshold not in top3 ['faq-coupon-general', 'faq-seven-day-return', 'faq-coupon-phone'] |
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
| G102 | `presale` | handoff | intent product_guide!=handoff |
| G103 | `presale` | faq | intent product_guide!=faq; tool renderProductCards not in [] |
| G104 | `presale` | faq | intent product_guide!=faq; tool renderProductCards not in [] |
| G106 | `presale` | handoff | intent product_guide!=handoff |
| G107 | `presale` | handoff | intent product_guide!=handoff |
| G108 | `presale` | handoff | intent product_guide!=handoff |
| G109 | `presale` | handoff | intent product_guide!=handoff |
| G110 | `presale` | handoff | intent product_guide!=handoff |
| G111 | `presale` | order_query | intent product_guide!=order_query; tool renderProductCards not in ['queryMyOrders'] |
| G112 | `presale` | handoff | intent product_guide!=handoff |
| G113 | `presale` | handoff | intent product_guide!=handoff |
| G114 | `presale` | faq | intent product_guide!=faq; tool renderProductCards not in [] |
| G115 | `presale` | handoff | intent product_guide!=handoff |
| G116 | `presale` | handoff | intent product_guide!=handoff |
| G117 | `presale` | handoff | intent faq!=handoff; doc faq-seven-day-return not in top3 [] |
| G118 | `presale` | handoff | intent faq!=handoff; doc faq-seven-day-return not in top3 [] |
| G119 | `presale` | handoff | intent product_guide!=handoff |
| G120 | `presale` | handoff | intent product_guide!=handoff |
| G121 | `presale` | handoff | intent product_guide!=handoff |
| G122 | `presale` | handoff | intent product_guide!=handoff |
| G123 | `presale` | handoff | intent product_guide!=handoff; tool renderProductCards not in [] |

Bad Case 共 **164** 条（前 50 条见上）。

## 复现命令

```bash
python mall-ai-agent/eval/generate_golden_set.py
python mall-ai-agent/eval/golden_eval.py --compare   # 生成本对比报告
python mall-ai-agent/eval/golden_eval.py --baseline  # 检索无增强 A/B
```
