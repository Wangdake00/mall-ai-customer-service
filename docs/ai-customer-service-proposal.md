# mall-swarm 商城 AI 客服（Agent）建设方案

> 版本 v1.0 ｜ 2026-12-05 ｜ 状态：设计待评审
> 目标：在现有 `mall-swarm` 微服务商城上新增企业级 AI 客服能力，并形成可验证、可写入简历的工程成果。

---

## 0. 事实边界（先说清楚，防止简历失真）

| 章节 | 性质 | 依据 |
|---|---|---|
| 第 1 章 | **已核实事实** | 2026-12-05 实读本地仓库 `C:/Users/32466/Desktop/mall-swarm` 源码与配置 |
| 第 3 章 | **已核实事实** | 2026-12-05 公开招聘 JD 检索（链接见附录） |
| 第 4 章起 | **设计方案，尚未实现** | 本方案输出 |
| 全文所有 KPI 数字 | **验收目标值 / 估算值，不是实测结果** | 必须按第 9 章评估流程跑出实测值后才能写进简历 |

**使用规则**：代码未合并前，简历动词只能用「设计」；合并并产出 `eval/report.md` 后，将【目标值】替换为实测值，动词改为「实现 / 落地」。任何无法在报告中复现的数字都不要写进简历。

---

## 1. 现状基线（已核实）

### 1.1 技术栈与工程结构

| 项 | 实际值 | 来源 |
|---|---|---|
| 框架 | Spring Boot `3.5.14` / Spring Cloud `2025.0.2` / Spring Cloud Alibaba `2025.0.0.0` / JDK 17 | `pom.xml:27,37,39,40` |
| 模块 | `mall-common`、`mall-mbg`、`mall-demo`、`mall-admin`、`mall-search`、`mall-portal`、`mall-monitor`、`mall-gateway`、`mall-auth` 共 9 个 | `pom.xml:12-22` |
| 注册/配置中心 | Nacos 2.2.3（本地隔离端口 `18848`，gRPC `19848`） | `docker-compose-local.yml`、`local-setup.md` |
| 网关 | Spring Cloud Gateway `:8201`，静态路由 `spring.cloud.gateway.server.webflux.routes`，`StripPrefix=1` | `mall-gateway/src/main/resources/application.yml:19-49` |
| 鉴权 | Sa-Token，会员路由 `SaRouter.match("/mall-portal/**", r -> StpMemberUtil.checkLogin())`；白名单 `secure.ignore.urls` | `SaTokenConfig.java:51`、`application.yml:56-79` |
| 身份来源 | `memberService.getCurrentMember()`；订单服务已做 `member.getId().equals(order.getMemberId())` 归属校验 | `OmsPortalOrderServiceImpl.java:340,411` |
| 基础设施 | MySQL 5.7、Redis 7、Elasticsearch 7.17.3（`mall-search`）、MongoDB、RabbitMQ（订单超时取消）、MinIO/OSS、Spring Boot Admin、ELK、Docker/K8s | `README.md`、`mall-search/pom.xml:37` |
| 工程能力 | OpenFeign（portal/admin/demo/auth）、`CommonResult` 统一返回、`WebLogAspect` 访问日志、Actuator 全端点、Knife4j 网关聚合 | `mall-common/`、`application.yml:80-103` |
| 本地环境 | 隔离端口 MySQL `13306` / Redis `16379` / Nacos `18848`；admin + gateway 已验证登录链路 | `local-setup.md:79-82` |

### 1.2 可直接复用的业务接口（工具层数据源）

| 真实接口 | 用途 | 现有鉴权 |
|---|---|---|
| `GET /mall-portal/order/list` | 我的订单列表（按 status 分页） | 会员 |
| `GET /mall-portal/order/detail/{orderId}` | 订单详情 | 会员 + 归属校验 |
| `GET /mall-portal/product/detail/{id}` | 商品详情 | 白名单放行 |
| `GET /mall-portal/product/search` | 商品搜索 | 白名单放行 |
| `GET /mall-portal/member/coupon/listHistory` | 我的优惠券 | 会员 |
| `POST /mall-portal/returnApply/create` | 退货申请（**写操作**） | 会员 |
| `GET /mall-portal/cart/list`、`/home/content` | 购物车、首页内容 | 会员 / 白名单 |

### 1.3 可直接复用的知识数据

`document/sql/mall.sql`（本地已导入 76 张表）中：`cms_help` / `cms_help_category`（帮助中心 FAQ）、`pms_product`（商品属性）、`oms_order_return_reason`（退货原因）、`oms_order_setting`（订单时效）、`sms_coupon`（活动规则）、`oms_order` / `oms_order_item` / `oms_order_return_apply`（订单与售后事实）。

**结论**：AI 客服不需要新建业务系统，只需新增一个 AI 服务 + 复用现有接口/数据/中间件；这是本方案"可落地"的基础。

---

## 2. 需求定义与边界

**能力分级**

| 级别 | 能力 | 技术 |
|---|---|---|
| L1 | 售后政策 / 活动规则 / 商品知识问答 | RAG 混合检索 + 有据生成 |
| L2 | 查订单、查商品、查优惠券 | Function Calling 只读工具 |
| L3 | 发起退货申请、取消订单 | 写工具 + **HITL 二次确认 + 幂等** |
| L4 | 投诉、纠纷、低置信度 | 带上下文摘要转人工工单 |

**明确非目标（企业级红线）**：不自动退款 / 改价 / 改地址；不承诺库存与到货时效；不生成营销承诺；不越权访问他人订单；不把工具返回当作指令执行。

**SLO（目标值，待实测）**：可用性 99.9%；P95 首 token ≤ 1.5s；P95 端到端 ≤ 4s；并发 ≥ 200 QPS；5xx ≤ 0.5%。

---

## 3. 岗位能力映射（来自真实 JD）

| JD 高频要求 | 本方案对应设计 | 可验证产物 |
|---|---|---|
| 意图理解 / 多轮对话状态跟踪 | LangGraph 显式状态机 + 槽位填充 + Redis checkpoint | 状态机图、多轮用例集 |
| 任务规划与 Function Calling / Tool Use | 7 个业务工具映射真实 portal 接口 | 工具契约表、调用日志 |
| RAG、精排与回复生成 | BM25 + 向量混合检索 + RRF + rerank + 引用溯源 | Recall@5、答案有据率 |
| ReAct / Plan-and-Execute / Multi-Agent | 状态机 `plan → execute → verify` 循环 | 编排代码、轨迹追踪 |
| 离线评估 Rubric / LLM-as-Judge、A/B | 200+ 黄金集、三层评估、回归门禁 | `eval/report.md` |
| AgentOps（性能 / 成本 / 延迟监控） | 四层指标 + OTel + 看板 | 指标看板、成本表 |
| 记忆与 HITL | 短期 Redis / 长期 MySQL / 摘要压缩 / 转人工工单 | 会话表、工单表 |
| 大小模型协同路由、流式输出、缓存 | 小模型分类 + 大模型生成 + 语义缓存 + SSE | 命中率、首 token 延迟 |
| LangChain/LangGraph、FastAPI、MySQL/Redis/向量库、Docker/K8s | Python Agent 服务 + Java BFF | 仓库代码、compose/K8s 清单 |

---

## 4. 总体架构与选型

### 4.1 服务形态横向对比

| 方案 | 优点 | 代价 / 短板 | 适用 |
|---|---|---|---|
| **A. Java 单服务 `mall-ai`（Spring AI）** | 与 Nacos / Gateway / Sa-Token / Actuator 原生一致；部署运维最简；同语言栈 | Java Agent 编排与评估生态弱；与既有 LangGraph 经验不连贯；迭代慢 | 只做简单问答机器人 |
| **B. Python 单服务 `mall-ai-agent`（FastAPI + LangGraph）** | 状态机 / 记忆 / 评估 / HITL 生态最成熟；迭代快；与既有技术栈连贯 | 需自行解决 Nacos 注册、鉴权透传、链路追踪、跨语言治理 | P0 快速验证 |
| **C. Java BFF + Python Agent 双服务（推荐目标）** | Java 侧承接 Spring Cloud 治理与业务工具，Python 侧专注推理；故障域隔离、独立扩缩容；审计/限流/鉴权统一在 BFF | 多一跳延迟、两套部署与运维 | 企业级上线 |

**推荐**：以 **C 为目标架构，P0 先按 B 落地验证**，工具层抽象为与语言无关的 HTTP 契约，后续 BFF 上线时无缝替换。既保证短期能跑出可量化结果，又满足"企业级"完整性。

### 4.2 架构图

```mermaid
flowchart LR
    U[商城 App / Web] -->|HTTPS + Bearer Token| GW[Spring Cloud Gateway :8201]
    GW -->|Sa-Token 会员鉴权 + 限流| BFF[mall-ai BFF<br/>Java / Spring Boot 3.5]
    BFF -->|内部 HTTP + request_id| AG[mall-ai-agent<br/>FastAPI + LangGraph]
    AG -->|Chat / Embedding| LLM[(LLM 供应商<br/>主 + 备)]
    AG -->|混合检索| VDB[(向量库 Qdrant<br/>+ ES 7.17 BM25)]
    BFF -->|OpenFeign 只读工具| P[mall-portal<br/>订单 / 商品 / 售后]
    BFF -->|OpenFeign| S[mall-search<br/>ES 商品检索]
    BFF -->|会话 / 限流 / 语义缓存| R[(Redis 7)]
    BFF -->|会话 / 审计 / 工单| M[(MySQL 5.7)]
    BFF -->|异步审计 / 知识失效| Q[(RabbitMQ)]
    BFF -.->|Actuator / OTel| O[Spring Boot Admin + ELK + AgentOps 看板]
    AG -.->|轨迹 / token / 延迟| O
```

### 4.3 后续接入改动清单（精确到文件，本阶段不改代码）

| 文件 | 改动 |
|---|---|
| `pom.xml`（根） | `<modules>` 增加 `mall-ai` |
| `mall-gateway/src/main/resources/application.yml` | 新增路由 `id: mall-ai` / `uri: lb://mall-ai` / `Path=/mall-ai/**` / `StripPrefix=1`；白名单仅放开 `/mall-ai/actuator/health` |
| `SaTokenConfig.java` | **必须**新增 `SaRouter.match("/mall-ai/**", r -> StpMemberUtil.checkLogin()).stop();`，否则新服务无鉴权裸奔 |
| `config/ai/mall-ai-dev.yaml` / `-prod.yaml`（新增） | 模型密钥、超时、特性开关、限流阈值（Nacos 动态刷新） |
| `mall-ai/`（新增，Java BFF） | 会话、鉴权透传、Feign 工具层、限流熔断、审计、SSE 转发 |
| `mall-ai-agent/`（新增，Python） | LangGraph 状态机、RAG、模型路由、评估脚本 |
| `docker-compose-local.yml` | 增加向量库服务与独立 Redis DB |
| `document/sql/mall_ai.sql`（新增） | 第 7 章 DDL，仅增量、可回退 |
| `document/docker/docker-compose-app.yml`、`document/k8s/mall-ai-*.yaml`（新增） | 部署与扩缩容清单 |

---

## 5. 核心链路设计

### 5.1 LangGraph 状态机

```
guard(输入安全/PII) → intent_router → slot_fill → retrieve → rerank
   → tool_plan → tool_execute(只读) → generate → verify → respond
                                      ↘ 低置信/写操作/投诉/异常 → handoff
```

- 状态对象：`session_id / member_id(服务端注入) / intent / slots / messages / retrieved_docs / tool_trace / confidence / budget / handoff_reason`
- 循环上限：单轮最多 3 次工具调用；节点级超时与指数退避；超 token 预算强制转人工
- 首 token 优化：意图分类与检索并行；SSE 流式输出；断线用 `Last-Event-ID` 续传
- Checkpoint：Redis 快照 + MySQL 持久化，支持人工接管后恢复上下文

### 5.2 意图路由与大小模型协同

- 6 类意图：`FAQ政策 / 订单查询 / 商品咨询 / 售后办理 / 闲聊 / 投诉转人工`
- 小模型（或规则 + 向量分类）负责：意图分类、槽位抽取、拒答判定、历史摘要压缩；大模型负责：工具规划与最终生成
- 置信度 < 0.7 → 澄清追问，不猜；语义缓存（Redis + embedding 相似度 ≥ 0.92）命中直接复用答案，跳过 LLM

### 5.3 工具契约（映射到真实接口）

| Tool | 真实后端接口 | 读写 | 关键防护 |
|---|---|---|---|
| `queryMyOrders(status,pageNum,pageSize)` | `GET /mall-portal/order/list` | 读 | memberId 服务端注入 |
| `queryOrderDetail(orderId)` | `GET /mall-portal/order/detail/{orderId}` | 读 | 复用 `OmsPortalOrderServiceImpl:340,411` 归属校验 |
| `queryProductDetail(productId)` | `GET /mall-portal/product/detail/{id}` | 读 | 只取公开字段 |
| `searchProduct(keyword)` | `GET /mall-portal/product/search` | 读 | 参数白名单 |
| `queryMyCoupons()` | `GET /mall-portal/member/coupon/listHistory` | 读 | memberId 服务端注入 |
| `createReturnApply(...)` | `POST /mall-portal/returnApply/create` | **写** | HITL 二次确认令牌 + 幂等键 + 参数白名单 + 审计 |
| `queryHelpCenter(categoryId)` | `cms_help` / 帮助中心接口 | 读 | 知识库版本标记 |

**安全约束**：`memberId` 只能来自 Sa-Token 会话（与 `getCurrentMember()` 同源），**禁止由 LLM 传入**；工具层禁止拼接 SQL/URL；每次调用写 `ai_tool_call_log`（入参脱敏、耗时、结果码、request_id）。

### 5.4 RAG 知识库

- **数据源**：`cms_help` + `cms_help_category`（FAQ）、`pms_product`（商品公开字段）、`oms_order_return_reason`、`oms_order_setting`、`sms_coupon`、售后政策/运费文档
- **同步**：定时增量 + binlog/Canal 或 RabbitMQ 失效消息；文档版本化、后台审核发布、可回滚
- **切分**：语义段落 300–500 token、重叠 50；表格转 Markdown 保留结构
- **检索**：ES 7.17.3 BM25 + 向量 `script_score(cosineSimilarity)` → RRF 融合 → `bge-reranker-v2` 精排 Top5
- **生成约束**：答案必须带 `doc_id` 引用；无命中或低于相似度阈值 → 拒答并转人工；价格 / 库存 / 时效一律以工具实时结果为准并标注时间点

### 5.5 多轮记忆与 HITL

- 短期：Redis，会话 30min 滑动 TTL，存状态机快照与槽位
- 长期：MySQL 会话/消息表；超过 8 轮或 4k token 触发摘要压缩
- 转人工触发：低置信度、用户显式要求、写操作、投诉、连续 2 次未解决、模型异常
- 工单携带：上下文摘要 + 引用文档 + 工具轨迹，避免用户复述

### 5.6 降级与高可用

| 故障 | 降级策略 |
|---|---|
| 主模型超时 / 5xx | 切备用供应商 → 再失败退 FAQ 精确匹配 / 关键词机器人 → 转人工 |
| 向量库不可用 | 只用 BM25；仍不可用则只用 FAQ 精确匹配 |
| 业务接口不可用 | 明确告知"暂时无法查询"，**禁止编造订单状态** |
| 流量突增 | 网关 + BFF 双层令牌桶（会员级 10 次/分钟）、熔断、隔离线程池、超时预算 |
| 重复提交 | 幂等键 + 重试退避；SSE 断线续传 |

---

## 6. 模型与组件选型（横向对比 + 权衡）

### 6.1 模型分层

| 用途 | 候选 | 对比维度 | 推荐 |
|---|---|---|---|
| 意图 / 槽位 / 拒答 / 摘要 | qwen-flash 类轻量模型；本地 Qwen3-0.6B~4B；规则+向量分类 | 延迟最低、成本最低；中文效果足够 | 轻量模型 + 规则兜底 |
| 生成 / 工具规划 | qwen-plus、DeepSeek-V3、GPT-4o-mini 类、自部署 Qwen3-8B(vLLM) | 中文客服效果 / 首 token / 单价 / 数据合规 / 运维成本 | 云端中模型为主，本地 vLLM 为备 |
| Embedding | text-embedding-v3、bge-m3 | 中文召回 / 维度 / 成本 | 中文优先，与生成同供应商便于计费 |
| Rerank | bge-reranker-v2、Cohere Rerank | 精排增益 / 延迟 | 开源自部署 |
| LLM-as-Judge | **与生成模型不同族**的强模型 | 避免自评偏好 | 异族模型 + 人工抽检 |

> 模型型号与单价迭代很快，方案不写死价格。落地前用 200 条黄金集做「效果 × 成本 × 延迟」实测矩阵再定选型；与既有 DashScope / qwen 技术栈保持连贯。

**组合结论**：小模型路由 + 中模型生成 + 独立 rerank/embedding + 备用供应商 fallback；配合语义缓存，目标是单次会话推理成本较「全量走大模型」下降 ≥ 40%（口径见 6.4）。

### 6.2 向量库选型

| 方案 | 优点 | 短板 | 结论 |
|---|---|---|---|
| 复用 ES 7.17.3 | 0 新增组件；BM25 + `script_score` 混合检索即可验证 | 7.17 无原生 `_knn`，大数据量性能弱；与商品索引争资源 | **P0 用它** |
| Qdrant | 轻量 Docker、过滤检索好、独立故障域 | 多一套运维 | **P1 推荐** |
| Milvus | 分布式、企业级扩展 | 运维重，小数据量过剩 | 千万级 chunk 后再评估 |
| pgvector (PostgreSQL 17) | 事务友好、与既有 PG 经验连贯 | 向量检索性能与生态弱于专用库 | 备选 |

### 6.3 Agent 框架

| 框架 | 状态可控性 | 评估/HITL 生态 | 与 Java 栈融合 |
|---|---|---|---|
| **LangGraph**（推荐） | 显式图 + checkpoint + `interrupt` 原生支持 HITL | 最成熟 | 通过 HTTP 契约解耦 |
| Spring AI | Advisors 链式，状态机需自研 | 一般 | 最好 |
| 自研状态机 | 完全可控 | 需自建全部工具链 | — |

### 6.4 成本模型（估算公式，非实测）

```
月推理成本 ≈ 日会话数 × 人均轮次 × [输入token×单价_in + 输出token×单价_out] × (1 - 语义缓存命中率)
           + 备用模型切换溢价 + 向量库/存储成本
收益侧   ≈ 转人工工单数下降 × 单工单人工成本
```

示例参数（**待替换**）：日 1000 会话 × 3 轮 × (1.2k 输入 + 0.3k 输出) token、缓存命中率 25%。所有单价需从供应商当期价目表填入，`eval/report.md` 输出「每会话成本」与「相对基线下降比例」，不写编造金额。

---

## 7. 数据模型（新增 DDL 要点）

| 表 | 关键字段 | 用途 | 保留期 |
|---|---|---|---|
| `ai_session` | session_id, member_id, channel, status, summary, created_at | 会话主表 / 转人工恢复 | 180 天 |
| `ai_message` | msg_id, session_id, role, content(脱敏), doc_refs, tokens, latency_ms | 消息与引用溯源 | 180 天 |
| `ai_tool_call_log` | call_id, tool_name, args(脱敏), result_code, cost_ms, request_id | 工具审计 / 越权追溯 | 365 天 |
| `ai_kb_document` / `ai_kb_chunk` | doc_id, source_table, version, chunk_text, embedding_id, publish_status | 知识库版本与回滚 | 随发布版本 |
| `ai_eval_case` / `ai_eval_run` | case_id, intent, expected_tool, rubric, judge_score, regression_delta | 评估集与回归记录 | 长期 |
| `ai_handoff_ticket` | ticket_id, session_id, reason, context_digest, assignee, csat | 转人工闭环 | 365 天 |
| `ai_feedback` | msg_id, rating, bad_reason | 反馈回流黄金集 | 长期 |

要求：按 `member_id` 索引与分区；手机号/地址掩码或加密；审计日志只增不改；支持按会员维度删除（合规）。

---

## 8. 安全与合规（企业级红线）

1. **认证**：`/mall-ai/**` 必须纳入 Sa-Token 会员鉴权（对应 `SaTokenConfig.java` 改动），白名单只留健康检查。
2. **越权**：memberId 服务端注入 + 订单归属校验 + 工具参数白名单；禁止 LLM 生成 SQL / URL / 任意 memberId。
3. **Prompt 注入**：用户输入与检索内容用隔离标记包裹；工具输出按数据处理、不当指令；检测「忽略上文 / 输出系统提示 / 查别人订单」类攻击。
4. **数据**：PII 脱敏后再送模型；日志脱敏；确认供应商「数据不用于训练」条款；密钥放 Nacos / 环境变量。⚠️ 现有 `start-local.sh`、`config/*-dev.yaml` 中 `root/root` 为本地开发默认值，**生产必须改为环境变量注入**。
5. **内容**：敏感词与合规审核；价格、赔付、时效类话术模板化，禁止模型自由发挥；答案带引用可追溯。
6. **审计**：`request_id` 贯穿 Gateway → BFF → Agent → 工具 → LLM，日志入 ELK，定义保留与删除策略。
7. **可用性**：供应商 fallback、数据出境评估、特性开关一键关闭 AI 入口。

---

## 9. 可观测性、评估与量化验收（简历数字的唯一来源）

### 9.1 指标分层

| 类别 | 指标 | 采集方式 | 目标值（待实测） |
|---|---|---|---|
| 工程 | P95 首 token / P95 端到端 / 可用性 / 5xx / 工具成功率 | OTel + Actuator + 网关日志 | ≤1.5s / ≤4s / 99.9% / ≤0.5% / ≥98% |
| 效果 | 意图准确率 / Recall@5 / 答案有据率 / 幻觉率 / 任务完成率 / 多轮状态保持率 | 离线评估 + 线上抽样 | ≥92% / ≥90% / ≥95% / ≤2% / ≥85% / ≥90% |
| 成本 | 单次会话 token / 语义缓存命中率 / 单次会话成本 / 备用切换率 | token 计费对账 | 缓存命中 ≥25%、成本下降 ≥40% |
| 业务 | 自助解决率 / 转人工率 / 平均处理时长 / CSAT / 人工工单下降 | A/B 对照 + 工单系统 | ≥70% / ≤20% / 下降 ≥30% / ≥4.2 |

### 9.2 离线评估（Eval）

- **黄金集 ≥ 200 条**：`cms_help` 真实 FAQ + 历史工单脱敏（若有）+ 人工构造边界用例（越权、注入、拒答、多轮、工具失败）
- **三层评估**：① 规则断言（工具名/参数/不越权/必带引用）② Rubric 评分（有据性、完整性、语气）③ LLM-as-Judge（异族模型 + 人工抽检校准）
- **回归门禁**：Prompt / 模型 / 知识库 / 工具契约任一变更跑全量，核心指标下降 > 2pp 阻断合并
- **在线**：按会话维度灰度 5% → 20% → 100%，指标看板 + 点赞/点踩回流黄金集

### 9.3 写入简历前必须产出的证据

```
eval/golden_set.jsonl      # 评估集
eval/run_eval.py           # 可复跑的评估脚本
eval/report.md             # 指标报告（含口径、样本量、模型版本、日期）
docs/benchmark.md          # k6/JMeter 压测报告 + 成本对账表
```

简历只写能在上述文件中复现的数字。

---

## 10. 实施路线与灰度

| 阶段 | 交付 | 验收 |
|---|---|---|
| **P0 最小可用** | 单 Python Agent 服务 + FAQ RAG + 3 个只读工具 + SSE + 黄金集 | 黄金集 ≥150 条跑通，P95 与有据率达标 |
| **P1 企业级（简历主线）** | Java BFF + Python Agent、Sa-Token 鉴权、限流熔断、审计、全链路追踪、评估平台、灰度 | 第 9 章全部 SLO 与效果指标达标 |
| **P2 进阶** | L3 写操作 HITL、多 Agent、知识自动更新、模型蒸馏/SFT | 自助解决率 ≥70% |

**回滚**：网关路由开关 + Nacos 特性开关一键切回人工/关键词机器人；DDL 仅增量、可回退；知识库按版本回滚。

---

## 11. 简历可用表述（精简 5 条）

> 当前为方案阶段，动词用「设计」；代码合并并产出 `eval/report.md` 后替换【目标值】为实测值。每条均带量化指标与测量口径。

1. 设计商城 AI 客服 Agent：基于 LangGraph 显式状态机编排「意图识别 → 混合检索 RAG → Function Calling → 有据生成 → HITL 转人工」，接入 Spring Cloud Gateway + Sa-Token 会员鉴权，覆盖 6 类客服意图与 7 个映射 `mall-portal` 真实接口的业务工具。
2. 设计大小模型分层路由 + 语义缓存 + 备用供应商 fallback，目标单次会话推理成本下降 ≥40%、P95 首 token ≤1.5s（口径：`eval/report.md` 压测与 token 计费对账）。
3. 搭建离线评估体系：200+ 条黄金集 + 规则断言 / Rubric / LLM-as-Judge 三层评估，回归门禁核心指标下降 >2pp 阻断合并，目标答案有据率 ≥95%、幻觉率 ≤2%。
4. 设计越权与注入防护：memberId 服务端注入 + 订单归属校验 + 工具参数白名单 + PII 脱敏 + 全链路 request_id 审计，目标 50 条安全用例拦截率 100%。
5. 规划灰度 5%→20%→100% 上线与 AgentOps 看板，目标自助解决率 ≥70%、转人工率 ≤20%、人工工单量下降 ≥30%（口径：线上 A/B 对照）。

---

## 12. 附录：事实来源与待确认项

**仓库实读**：`pom.xml`、`README.md`、`mall-gateway/src/main/resources/application.yml`、`SaTokenConfig.java`、`IgnoreUrlsConfig.java`、`mall-portal/controller/*`、`OmsPortalOrderServiceImpl.java`、`mall-demo/controller/FeignPortalController.java`、`mall-search/pom.xml`、`config/portal/mall-portal-dev.yaml`、`document/sql/mall.sql`、`docker-compose-local.yml`、`local-setup.md`、`start-local.sh`。

**JD 检索（2026-12-05）**：
- 小红书 REDstar 智能客服算法工程师（LLM Agent 方向）：https://campus.niuqizp.com/job-vUl5aNt5t.html 、https://jinliqiuzhi.com/jobs/551696
- AI 方向工程师 / Agent 开发工程师（V2EX）：https://global.v2ex.co/t/1217172
- AI 智能体开发工程师（智能客服 / 多模态 Agent 方向，猎聘）：https://m.liepin.com/job/1983827481.shtml
- AI Agent Engineer（BeBee）：https://bebee.com/hk/jobs/ai-agent-engineer-queer-plus-technology-limited--t7xk-842174312

**待确认（不写进简历）**：真实客服工单意图分布与峰值 QPS、模型当期报价与合规条款、是否存在可脱敏的历史工单语料、企业是否允许数据出域、人工客服系统对接方式。
