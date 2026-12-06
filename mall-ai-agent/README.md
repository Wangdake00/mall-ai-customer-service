# mall-ai-agent · P0 最小可运行骨架

配套文档：
- 设计：`../docs/ai-customer-service-proposal.md`（v1.1）
- 实施：`../docs/ai-customer-service-implementation.md`

## 这是什么

P0 阶段**可运行的工程框架**，实现：8 个工具契约、商品卡片服务端组装与状态过滤、FAQ BM25 检索、LangGraph 状态机（可退化）、SSE 输出、确定性 CONTRACT 评估。

## 这不是什么（事实边界）

- 没有接入真实 LLM 时不叫「AI 客服」——`StubLLM` 只是规则式占位，用于离线跑通链路与评估。
- 没有起 `mall-portal` 时默认使用 `FakePortalClient`（`data/fixtures/products.json`），**卡片数据不是真实商品数据**。
- `data/faq_seed.json` 是演示语料（取自 `document/sql/mall.sql` 的真实配置值），**不是商城正式售后政策**，上线前需运营确认替换。
- `cms_help` 表在原始 SQL 中为 0 条记录；`docker-compose-local.yml` 未包含 Elasticsearch，因此 P0 用本地 BM25 而非 ES。

## 快速开始

```bash
python -m venv .venv && source .venv/Scripts/activate
pip install -r requirements.txt
cp .env.example .env

# 1) 不需要任何第三方依赖，也不需要模型 key
python eval/run_eval.py                 # 生成 eval/report.md

# 2) 未装 fastapi 时也能看完整 SSE 事件流（零依赖 CLI）
python -m app.cli "银色星芒刺绣网纱底裤有货吗"
python -m app.cli --json "订单多久不付款会自动取消"

# 3) 起 HTTP 服务（需先 pip install -r requirements.txt）
uvicorn app.main:app --host 127.0.0.1 --port 8090
curl -s http://127.0.0.1:8090/health
curl -s http://127.0.0.1:8090/tools
curl -N -X POST http://127.0.0.1:8090/chat \
  -H 'Content-Type: application/json' \
  -d '{"session_id":"s1","message":"银色星芒刺绣网纱底裤有货吗","member_id":1}'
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

## 接真实环境的顺序

1. 起 `mall-portal` 及其依赖 → `.env` 设 `USE_FAKE_PORTAL=false`、`PORTAL_TOKEN=<会员 JWT>`
2. 配 `AI_MODEL_API_KEY` → 自动切到 `OpenAICompatLLM`
3. 起 ES + `mall-search` → 替换 `retriever.py` 的 `search()` 为 BM25 + `script_score` 混合检索
4. 按实施手册第 4 章上线 Java BFF 与网关鉴权

## 许可证与来源

本骨架为本项目原创实现。参考了 OmniMerchant（MIT）的「模型只提请求、应用负责执行」与 ChatWiki 的商品卡片交互范式，但**未复用其代码**；ChatWiki 企业商用需商业授权，详见设计文档 3.2 节。
