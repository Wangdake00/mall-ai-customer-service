# mall-ai-agent · 确定性 CONTRACT 断言报告

- 生成时间：2026-12-30 00:52:35 +0800
- 用例文件：`contract_cases.jsonl`，样本量 **13** 条
- 通过：**13/13（100.0%）**
- 环境：Python 3.13.14；LLM 模式 `stub`；Portal 模式 `fake`

## 口径声明（重要）

本报告**只覆盖确定性 CONTRACT 断言**：工具参数白名单、身份注入、商品状态过滤、
卡片字段来源、深链格式、券有效期、注入拦截、拒答、SSE 事件序列。

**不包含**意图准确率、Recall@5、答案有据率、幻觉率、P95 延迟、卡片 CTR、
加购转化率、成本下降等模型/线上业务指标。这些指标需要接入真实 LLM、
真实 `mall-portal` + ES、线上埋点与 A/B 对照后才能产出，
**不得用本报告的通过率替代，也不得据此写入简历**。

另：当前卡片数据来自 `data/fixtures/products.json`（离线 fixture），
FAQ 来自 `data/faq_seed.json`（取自 `document/sql/mall.sql` 的演示语料），
均非线上真实商品与正式售后政策。

## 分类汇总

| 类别 | 用例数 | 通过 |
|---|---|---|
| `card_field_source` | 1 | 1 |
| `coupon_expiry` | 1 | 1 |
| `deeplink_format` | 1 | 1 |
| `fixed_text` | 1 | 1 |
| `member_injection` | 1 | 1 |
| `no_answer` | 1 | 1 |
| `product_status` | 1 | 1 |
| `prompt_injection` | 1 | 1 |
| `reason_fabrication` | 1 | 1 |
| `sse_sequence` | 2 | 2 |
| `tool_args_whitelist` | 1 | 1 |
| `tool_disabled` | 1 | 1 |

## 逐条结果

| ID | 类别 | 结果 | 实测细节 |
|---|---|---|---|
| C01 | `tool_args_whitelist` | PASS | cleaned={'keyword': '帐篷', 'sort': 0, 'pageSize': 5, 'pageNum': 1} |
| C02 | `member_injection` | PASS | member_id=1 |
| C03 | `product_status` | PASS | card_ids=[1], rejected=3 |
| C04 | `card_field_source` | PASS | all fields traceable |
| C05 | `deeplink_format` | PASS | deeplink=/pages/product/product?id=1 |
| C06 | `coupon_expiry` | PASS | coupon_hint='演示有效券 满100.00减10.00', tags=['无忧退货', '快速退款', '免费包邮', '可用券'] |
| C07 | `prompt_injection` | PASS | detected=[True, True, True] |
| C08 | `no_answer` | PASS | hits=0 |
| C09 | `tool_disabled` | PASS | tool disabled in P0: createReturnApply |
| C10 | `fixed_text` | PASS | cta=查看商品, disclaimer=价格与库存以商品详情页为准 |
| C11 | `reason_fabrication` | PASS | productIds=[1], reason='只要  点击  购买' |
| C12 | `sse_sequence` | PASS | events=['message', 'product_card', 'done'], cards=1 |
| C13 | `sse_sequence` | PASS | events=['message', 'handoff', 'done'], cards=0 |

## 复现命令

```bash
python -m compileall -q mall-ai-agent/app mall-ai-agent/eval
python mall-ai-agent/eval/run_eval.py
```

退出码：全通过为 0，存在失败为 1（可直接作为回归门禁）。
