# mall-ai-agent · 离线评估基线（不接线上流量）

> **定位**：线上 AI 客服由 **Java 单服务 `mall-ai`** 承载（Spring AI Alibaba Graph）。本目录**不接入线上链路**，只做两件事：① 提供 13 条确定性 CONTRACT 断言的**回归基准**；② 作为 Java 实现的**契约参考**——Java 侧跑出不一致的结果，就说明 Java 实现有偏差。

配套文档：
- 设计：`../docs/ai-customer-service-proposal.md`（v1.3）
- 执行方案：`../docs/ai-customer-service-implementation.md`（本目录的后续处理见其 Step 9）

## 这是什么

P0 阶段**可运行的工程框架**，实现：8 个工具契约（P1 线上只用其中 4 个只读工具）、商品卡片服务端组装与状态过滤、FAQ BM25 检索、顺序编排（LangGraph 可选）、SSE 事件、确定性 CONTRACT 评估。

## 这不是什么（事实边界）

- 没有接入真实 LLM 时不叫「AI 客服」——`StubLLM` 只是规则式占位，用于离线跑通链路与评估。
- 没有起 `mall-portal` 时默认使用 `FakePortalClient`（`data/fixtures/products.json`），**卡片数据不是真实商品数据**。
- `data/faq_seed.json` 是演示语料（取自 `document/sql/mall.sql` 的真实配置值），**不是商城正式售后政策**，上线前需运营确认替换。
- `cms_help` 表在原始 SQL 中为 0 条记录；`docker-compose-local.yml` 未包含 Elasticsearch，因此 P0 用本地 BM25 而非 ES。

## 快速开始

```bash
# 评估与 CLI 都不需要第三方依赖、不需要模型 key
python eval/run_eval.py                 # 生成 eval/report.md
python -m app.cli "银色星芒刺绣网纱底裤有货吗"
python -m app.cli --json "订单多久不付款会自动取消"

# 可选：起 HTTP 演示服务（需 pip install -r requirements.txt；线上不使用这条路径）
python -m venv .venv && source .venv/Scripts/activate
pip install -r requirements.txt
uvicorn app.main:app --host 127.0.0.1 --port 8090
curl -s http://127.0.0.1:8090/health
```

## 目录约定

```
app/
  config.py schemas.py contracts.py guard.py      # 零第三方依赖的纯函数层
  portal_client.py assembler.py retriever.py      # 零第三方依赖
  state.py llm.py                                # 零第三方依赖
  workflow.py main.py                            # 依赖 langgraph / fastapi，缺失时优雅降级
data/faq_seed.json        # 演示 FAQ 语料
data/fixtures/products.json  # 离线联调商品 fixture（含下架/无货/未审核/过期券负例）
eval/contract_cases.jsonl # 确定性断言用例
eval/run_eval.py          # 产出 eval/report.md
```

**分层理由**：`eval/run_eval.py` 只导入纯函数层，因此在未装 `fastapi` / `langgraph`、没有模型 key、没有起商城服务的机器上也能跑出第一份可复现报告。这是回归门禁能落地的前提。

## 后续处理（与执行方案 Step 9 一致）

1. **保留**：`eval/contract_cases.jsonl`、`eval/run_eval.py`、`data/faq_seed.json`、`app/assembler.py`、`app/retriever.py`、`app/contracts.py`、`app/guard.py` —— 它们是 Java 实现的行为基准。
2. **不保留**：`requirements.txt` 中的 `fastapi` / `uvicorn` / `langgraph`、本地 `.env` —— Java 上线后不再需要。
3. **何时可整目录删除**：Java 侧 13 条 JUnit 断言全过、且与 Python 结论逐条一致之后。**在此之前不要删**，否则回归基线就没了。
4. **永远不要把本目录接进 Java 的请求链路**。双服务看起来「更架构」，在此项目只会增加故障面而不增加能力（设计 4.1）。

## 许可证与来源

本骨架为本项目原创实现。参考了 OmniMerchant（MIT）的「模型只提请求、应用负责执行」与 ChatWiki 的商品卡片交互范式，但**未复用其代码**；ChatWiki 企业商用需商业授权，详见设计文档 3.2 节。
