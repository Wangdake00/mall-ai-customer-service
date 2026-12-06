# mall-swarm 商城 AI 客服（Agent）建设方案

> 版本 v1.3 ｜ 2026-12-07 ｜ 状态：产品评审已通过（有条件），进入开发准备
> 目标：在现有 `mall-swarm` 微服务商城上新增企业级 AI 客服能力，并形成可验证、可写入简历的工程成果。
>
> **v1.3 更新（产品闭环补齐，依据产品评审结论，结论已并入本文档）**：① 新增 2.1 产品闭环（入口 / 首轮 / 结束 / 评价）、2.2 身份模型（**匿名与会员双通道**，售前不强制登录）、2.3 转人工边界（MVP 用**留言工单**，不做实时坐席）；② 新增 5.5.2 转人工交接规范（五段式交接单 + bot-only 降级 + 频控）；③ 新增 6.10 卡片频控与入口；④ 第 9 章补 AI 生成内容标识（依据 2025-09-01 施行的《人工智能生成合成内容标识办法》）与内容审核链路；⑤ 第 11 章验收改为**三级验收**，删除本地不可测的 200 QPS / 99.9% 作为 P1/P2 关闭条件；⑥ 4.3 鉴权改动由"全量会员鉴权"改为双通道。
>
> **v1.2 更新（架构方向修正，重要）**：① 新增 3.5 节，逐个核实 4 个真实 **Java** 电商客服开源项目（含代码级证据），结论为「纯 Java 单栈即可完整实现，Python 非必需」；② **第 4 章推翻 v1.1 的「双服务为目标架构」**，改为推荐**纯 Java 单服务 `mall-ai`（Spring AI Alibaba 1.x + Graph）**，双服务降级为「暂缓的可选项」并写明推翻理由；③ 新增 4.1.1 版本兼容矩阵（**2.x 线要求 Boot 4.x，本项目不可用，只能走 1.x**）；④ 5.5 节 HITL 改为**应用层 PendingAction 状态机**，确认由状态强制而非模型记忆（依据 J3）；⑤ 第 9 章新增「工具执行真实性」防护，防模型口头声称已执行（依据 J1 踩坑实录）；⑥ 10.2 节新增 `tool_actually_invoked` 断言；⑦ 7.2 节新增 ES 7.17.3 与 Spring AI VectorStore 的适配风险。
>
> **v1.1 更新（保留）**：① 新增第 3 章「业界开源项目与官方指南调研」（GitHub API 核实 + 官方页面）；② 新增第 6 章「商品购买入口（Product Card）」完整设计，用户提到商品即可返回可点击的商品卡片；③ 补充对 `mall-app-web` 前端真实页面路径、深链格式与 `/product/search` 代码隐患的核实结论；④ 评估体系补充确定性 CONTRACT 断言与导购转化指标。

---

## 0. 事实边界（先说清楚，防止简历失真）

| 章节 | 性质 | 依据 |
|---|---|---|
| 第 1 章 | **已核实事实** | 2026-12-05/06 实读本地仓库源码 + GitHub 上 `macrozheng/mall-app-web` 前端源码 |
| 第 3.1 章 | **已核实事实** | 2026-12-05 公开招聘 JD 检索（链接见附录） |
| 第 3.2 / 3.3 章 | **已核实事实** | 2026-12-06 GitHub API 核实仓库存在、README、迁移 SQL、前端源码；官方指南原文 |
| 第 3.5 章 | **已核实事实（README + 代码检索）** | 2026-12-06 二次定向调研：4 个 Java 电商客服仓库的 README 全文 + 对 `zh-hanlabs/Alpha_Shop` 的 GitHub 代码检索（`ToolResult.java`、`OrderQueryTool.java` 等真实文件与片段）。**逐条标注了证据强度** |
| 第 4 章起 | **设计方案，尚未实现** | 本方案输出。⚠️ 4.1.1 的 Java 栈版本组合**尚未在本项目实测**，必须先按实施手册的「最小验证」跑通再定稿 |
| 全文所有 KPI 数字 | **验收目标值 / 示例阈值，不是实测结果** | 必须按第 10 章评估流程跑出实测值后才能写进简历 |

**使用规则**：代码未合并前，简历动词只能用「设计」；合并并产出 `eval/report.md` 后，将【目标值】替换为实测值，动词改为「实现 / 落地」。任何无法在报告中复现的数字都不要写进简历。这一原则与参考项目 OmniMerchant README 的「简历写法」章节一致：**不要把 Fixture 演示、未接通的渠道或商业成熟度写进简历**。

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
| `GET /mall-portal/product/search` | 商品搜索（keyword/brandId/productCategoryId/pageNum/pageSize/sort） | 白名单放行 |
| `GET /mall-portal/product/detail/{id}` | 商品详情（含品牌、SKU、可用券、阶梯价、满减） | 白名单放行 |
| `GET /mall-portal/member/coupon/listHistory` | 我的优惠券 | 会员 |
| `POST /mall-portal/returnApply/create` | 退货申请（**写操作**） | 会员 |
| `GET /mall-portal/cart/list`、`/home/content` | 购物车、首页内容 | 会员 / 白名单 |

### 1.3 可直接复用的知识数据

`document/sql/mall.sql`（本地已导入 76 张表）中：`cms_help` / `cms_help_category`（帮助中心 FAQ）、`pms_product`（商品属性）、`oms_order_return_reason`（退货原因）、`oms_order_setting`（订单时效）、`sms_coupon`（活动规则）、`oms_order` / `oms_order_item` / `oms_order_return_apply`（订单与售后事实）。

### 1.4 商品导购相关的真实代码事实（v1.1 新增核实）

| 事实 | 来源 |
|---|---|
| 前端为 uni-app，`src/pages.json` 注册 `pages/product/product`、`pages/product/list`、`pages/product/search` | `macrozheng/mall-app-web` `src/pages.json` |
| 商品详情深链统一为 `/pages/product/product?id=<id>`，在 `cart.vue`、`list.vue`、`index.vue`、`productCollection.vue`、`readHistory.vue` 等 5 处源码一致；`product.vue` 的 `onLoad(options)` 取 `options.id` | 同上，`src/pages/product/product.vue` |
| 「查看更多」深链 `/pages/product/list?keyword=<encodeURIComponent>`；分类页用 `?fid=&sid=` | 同上，`src/pages/product/search.vue`、`src/pages/category/category.vue` |
| ⚠️ 前端 `handleBuy()` 只弹出「暂时只支持从购物车下单！」，**立即购买未实现**；`handleAddToCart` 要求已登录且必须先选 SKU 规格 | 同上，`product.vue` |
| ⚠️ `/product/search` 实现只过滤 `deleteStatus=0`，用 `name LIKE %keyword%`，支持 `sort`（0 相关度/1 新品/2 销量/3 价格升/4 价格降）；**没有价格区间过滤，也没有过滤 `publishStatus` / `verifyStatus`** | `PmsPortalProductServiceImpl.java:45-69` |
| ⚠️ `/product/detail/{id}` 直接 `selectByPrimaryKey`，同样**不校验上架/审核状态** | `PmsPortalProductServiceImpl.java:83-126` |
| `PmsPortalProductDetail` 返回 `product` / `brand` / `skuStockList` / `couponList` / `productLadderList` / `productFullReductionList` | `PmsPortalProductDetail.java:16-32` |
| `pms_product` 可用字段：`id/name/pic/product_sn/price/promotionPrice/originalPrice/subTitle/stock/sale/publishStatus/verifyStatus/deleteStatus/brandId/brandName/productCategoryId/keywords/albumPics/serviceIds/promotionType` | `mall-mbg/.../PmsProduct.java`、`mall.sql` |
| `mall-search` 的 `EsProduct` 含 `name/subTitle/keywords`（`ik_max_word` 分词）、`price/stock/sale/brandName/attrValueList(Nested)`，适合结构化约束检索 | `mall-search/.../EsProduct.java` |

**硬性结论**：现有接口**不能**直接拿来生成商品卡片。BFF 必须做二次校验 `publishStatus=1 && verifyStatus=1 && deleteStatus=0 && stock>0`，且价格/库存/券必须实时重取，否则会把下架或未审核商品推给用户，或展示过期价格。这是本方案与「纯 RAG 问答机器人」最实质的工程差异。

---

## 2. 需求定义与边界

**能力分级**

| 级别 | 能力 | 技术 |
|---|---|---|
| L1 | 售后政策 / 活动规则 / 商品知识问答 | RAG 混合检索 + 有据生成 |
| L2 | 查订单、查商品、查优惠券 | Function Calling 只读工具 |
| **L2.5** | **商品导购：识别商品提及 / 场景预算需求，返回可点击商品卡片与购买入口** | **槽位填充 + 结构化检索 + 服务端卡片组装 + SSE 事件（第 6 章）** |
| L3 | 发起退货申请、取消订单 | 写工具 + **HITL 二次确认 + 幂等** |
| L4 | 投诉、纠纷、低置信度 | 带上下文摘要转人工工单 |

**明确非目标（企业级红线）**：不自动退款 / 改价 / 改地址；不承诺库存与到货时效；**不虚构商品链接、不绕过购物车下单链路**；不生成营销承诺；不越权访问他人订单；不把工具返回当作指令执行。

**SLO（目标值，待实测）**：可用性 99.9%；P95 首 token ≤ 1.5s；P95 端到端 ≤ 4s；并发 ≥ 200 QPS；5xx ≤ 0.5%。

> SLO 是生产验收目标，不是 P1/P2 的关闭条件（v1.3 修正，见第 11 章三级验收）。

### 2.1 产品闭环（v1.3 新增）

原稿只设计了「对话过程中」的能力，缺入口、首轮与结束。公开产品（店小蜜 / 京小智 / Fin）这四段是齐的，否则功能存在但用户找不到、也无法计算自助解决率。

| 环节 | 设计 | 阶段 |
|---|---|---|
| 入口 | **商品详情页**悬浮入口（唯一 P1 入口）；订单页 / 个人中心 P2 | P1 |
| 首轮 | 欢迎语 + 4 个快捷问题：订单到哪了 / 怎么退货 / 有优惠券吗 / 推荐商品。点击直接发送，不让用户从空白框开始 | P1 |
| 过程中 | 流式回答 + 卡片 + 澄清 + 转人工；登录仅在会员意图触发（2.2） | P1 |
| 结束 | 30 分钟无交互自动结束；结束卡片「这次解决了吗？👍 / 👎」，👎 出现转人工建议并写 `ai_feedback.bad_reason` | P1 |
| 再次进入 | 恢复 30 分钟内上下文与 `card_ids`（支持「第二个」） | P2 |

**入口频控**：同一会话最多主动弹 1 次；用户关闭后 7 天内不再主动弹（P2）。首轮欢迎语不重复出现。

> **P1 / P2 的落地差异（避免误读）**：P1 的入口、首轮、结束与评价先在 **demo 渲染页**验证交互与事件协议；真实小程序 UI（详情页悬浮入口、评价卡片）在 P2 落地。不要为了 P1 去改独立前端仓库，否则会把主线拖到跨仓库联调。

### 2.2 身份模型：匿名与会员双通道（v1.3 新增）

**问题**：v1.2 要求 `/mall-ai/**` 全量 `StpMemberUtil.checkLogin()`。但售前 FAQ 与商品导购是转化最高的场景，公开产品均不要求登录；而商城自身的 `/mall-portal/product/**` 本来就在网关白名单里。强制登录会把售前用户直接挡在 401。

| 通道 | 路径 | 可用能力 | 身份解析 |
|---|---|---|---|
| **匿名** | `/mall-ai/chat` | FAQ、商品搜索、商品详情 / 卡片（公开只读数据） | `StpMemberUtil.getLoginIdDefaultNull()`，可空 |
| **会员** | 同一入口，按意图判定 | 订单、优惠券、退货、地址 | 登录后同 `session_id` 绑定 `memberId` |

**规则**：

- 未登录命中会员意图 → SSE 返回 `login_required` 事件并保留本轮上下文，**不返回 401**；登录成功后重放该轮。
- 匿名通道按 IP / device 限流（建议 20 次/分钟），防止刷模型成本。
- 匿名只能拿公开字段；`memberId` 永远来自会话，不出现在工具入参里（5.3）。
- 网关白名单只放 `/mall-ai/chat`、`/mall-ai/demo/**`、`/mall-ai/actuator/health`，其余 `/mall-ai/**` 保持会员鉴权。

### 2.3 转人工边界：MVP 用留言工单（v1.3 新增）

**事实**：仓库内没有人工坐席 / 在线聊天实现，`mall-app-web` 也检索不到「客服」入口。因此「转人工」不能只发一个事件了事，否则用户被转到空处。

| 项 | MVP 设计 | 阶段 |
|---|---|---|
| 承接方式 | **留言工单**：`ai_handoff_ticket` 落库 + 邮件 / 企微 webhook 通知 + `ticket_id` 可查 | P1 |
| 交接单 | 五段式：用户诉求 / 已收集信息 / 系统查询结果 / 升级原因 / 建议下一步（存 `context_digest` JSON） | P1 |
| 无人在线 | bot-only 话术：「当前为非服务时间，已记录，工作时间回复」，**不假装转接成功** | P1 |
| 频控 | 同一会话不连续两次主动提供转人工；用户明确要求则立即转 | P1 |
| 实时坐席 | 接入真实客服系统（企微 / 第三方） | P3 |

**明确非目标（v1.3 补充）**：不做实时人工聊天、不做赔付、不做代下单。没有商家授权模型的能力一律不做。

---

## 3. 对标：岗位要求与业界方案（v1.1 新增调研）

### 3.1 岗位能力映射（来自真实 JD）

| JD 高频要求 | 本方案对应设计 | 可验证产物 |
|---|---|---|
| 意图理解 / 多轮对话状态跟踪 | Graph 显式状态机 + 槽位填充 + Redis checkpoint | 状态机图、多轮用例集 |
| 任务规划与 Function Calling / Tool Use | 8 个业务工具映射真实 portal 接口 | 工具契约表、调用日志 |
| RAG、精排与回复生成 | BM25 + 向量混合检索 + RRF + rerank + 引用溯源 | Recall@5、答案有据率 |
| ReAct / Plan-and-Execute / Multi-Agent | 状态机 `plan → execute → verify` 循环 | 编排代码、轨迹回放 |
| 离线评估 Rubric / LLM-as-Judge、A/B | 分层黄金集、确定性 CONTRACT 断言、三层评估、回归门禁 | `eval/report.md` |
| AgentOps（性能 / 成本 / 延迟监控） | 四层指标 + OTel + 看板 | 指标看板、成本表 |
| 记忆与 HITL | 短期 Redis / 长期 MySQL / 摘要压缩 / 转人工工单 | 会话表、工单表 |
| 大小模型协同路由、流式输出、缓存 | 小模型分类 + 大模型生成 + 语义缓存 + SSE | 命中率、首 token 延迟 |
| LangChain/LangGraph、FastAPI、MySQL/Redis、向量库、Docker/K8s | 主实现改用 **Spring AI Alibaba Graph**（等价编排能力）+ Java 单服务；Python 侧保留离线评估脚本。⚠️ **取舍提醒**：若目标 JD 硬性要求 Python/LangGraph 实操（3.5 节调研显示部分 JD 确实如此），需按 4.1 的 B 方案保留 Python 评估链路，并在面试中主动说明「为什么线上用 Java」 | 仓库代码、compose/K8s 清单 |

### 3.2 开源项目调研（GitHub API 逐个核实，2026-12-06）

| 项目 | 定位 / 技术 | 值得借鉴的点 | 许可证与可信度 |
|---|---|---|---|
| **`RyanCoreAI/spring-ai-crossborder-customer-service`（OmniMerchant）** | Java 21 / Spring Boot 4 / Spring AI 2 的全渠道电商客服；MIT，检索时 34 stars | 受控 Agent `Triage → Specialist → Safety Gate → Tool → Response → QA`；请求级工具白名单 + 执行前权限校验；**高风险退款/取消/改地址只生成内部审批单，LLM 不直接改外部系统**；BM25+Vector+RRF+邻居窗口+rerank+evidence level+citation；200 条 deterministic CONTRACT eval（tool precision/recall、citation coverage、poisoning block）、RAG eval（MRR/nDCG@K/no-answer）、轨迹回放；README 自带「简历写法」并明确禁止写无证据结论 | MIT，仓库与 README 已核实。**设计上首选参考，但版本不能照搬**：它用 Boot 4 + Spring AI 2，本项目 Boot 3.5.14 只能用 Spring AI Alibaba 1.x（见 4.1.1） |
| **`zhimaAi/chatwiki`** | Golang + Python / PostgreSQL16 + pgvector + zhparser 的开源 AI 客服平台 | **完整实现「商品库 → 商品卡片 → 购买链接」**：`chat_ai_goods_library`（goods_id/goods_name/category/brand/price/stock/**link**/**images**/description/qa/custom_info/switch_status）+ `chat_ai_goods_group` 分组；`goods_lib_recommend_switch` 开关与 `goods_lib_recommend_group_ids` **限定推荐范围**；导入模板字段 `card_path` / `card_title` / `card_image`；UpdateLog 明确「商品库支持回复商品卡片」「Agent 机器人支持查询商品库 tool」；`goods_name` 用 gin_bigm 模糊索引 | **ChatWiki Open Source License**（基于 Apache 2.0 附加限制：个人免费含商用，**企业商用需商业授权**，不得移除 logo）。仓库/迁移 SQL/前端代码均已核实。只借鉴设计，**不复用代码** |
| `anil-reddaboina/ecomm-product-assistant` | LangChain 0.3.27 + LangGraph 0.6.7 + FastAPI + AstraDB + RAGAS | Agentic RAG：`Assistant → Retriever → Grader → Generator/Rewriter`；MMR + contextual compression + score threshold；文档 metadata 保留 `product_id/title/rating/price`；RAGAS 评估 | README 声明 **Proprietary**，根目录未见 LICENSE。**只参考架构，不可复用代码** |
| `zsgfus-zjh0913/ecommerce-agent` | FastAPI + DeepSeek，服装电商客服 | Tool Use **上限 5 轮**、**SSE 流式**、**20 轮上下文窗口**、FAQ/订单/退货/商品推荐四类工具 | 根目录未见 LICENSE。借鉴具体工程参数 |
| `Zara-waqar/ai-fragrance-ecommerce-assistant` | MIT，n8n 工作流 JSON + Supabase 向量库 | 意图分流（商品检索 / 订单创建·更新·取消 / 付款截图视觉核验 / 语音转写），模块化低代码拼装 | MIT，仓库含 `AI-fragrance.json` 与 LICENSE。不采用 Instagram/Sheets 绑定 |
| `daniellopez882/Shopping-GPT` | MIT，Gemini + LangChain + Flask | **语义路由**（商品咨询 vs 闲聊）、NL2SQL 查库存、FAISS 政策 RAG、多轮记忆 | MIT，仓库含 LICENSE。**不采用 NL2SQL**（注入风险） |
| `prad69/EcommerceAgents` | 多 Agent（推荐/评论/描述/客服/分析）+ FastAPI + Pinecone/Weaviate + Redis/Celery | 多 Agent 拆分思路 | README 声明 MIT 但根目录未见 LICENSE，以 docs/roadmap 为主，P3 再评估 |
| `xibeiwind862/supportflow-agent`、`Laleylaa/pc-ecommerce-agent` | LangGraph+RAG+FastAPI 售后客服 / Strands Agents+FastAPI+React 导购（后者 MIT） | 佐证「Python + FastAPI + 状态机」是电商 Agent 主流形态 | 仓库已核实存在 |
| `labring/FastGPT`、`langgenius/dify` | 通用 LLM 应用平台（官方仓库） | 工作流编排、知识库混合检索、自定义工具（OpenAPI schema 导入）范式 | 官方开源仓库已核实，非商城专用 |

### 3.3 官方指南与行业做法

| 来源 | 关键做法 | 本方案取舍 |
|---|---|---|
| **FastGPT 官方《电商与零售 AI 客服》指南**（更新 2026-09-28） | 四段工作流：问题分类 → 知识库检索回复 → 工单信息提取与流转 → 结果确认；知识库按业务模块拆分（售前/售后/门店），切分 **500–1000 字符**；**每周**同步一次业务政策/商品信息；验收取**近 30 天**样本、每类场景 **≥50 条**，指标为分类准确率 / 引用准确率 / 工单提取准确率 / 转人工率；踩坑：召回条数过多拖慢响应、未配置转人工条件、多渠道口径冲突 | **采纳**：评估集分层抽样、每周知识更新、知识库按模块拆分。本方案 300–500 token 与之量级一致（中文约 1 字符 ≈ 0.6–1 token） |
| **腾讯云开发者社区《搜索框正在变成对话框》**（2026-11-06） | Amazon **Rufus**、Shopify **Sidekick**；AI 导购三步 = ① 意图解析（拆成场景/预算上限/人数/材质/排除项约束）→ ② 带约束候选检索 → ③ 生成「有结论、有理由、有引用」的回复 + **可点击的商品入口**；商品属性必须结构化才能被大模型读得懂 | **采纳**：槽位约束 + 结构化属性 + 卡片 + 推荐理由，写进第 6 章 |
| **百度智能云《基于大模型的智能导购助手》** | 槽位填充（品牌/价格/功能）、结构化 Prompt（「推荐 3 款，按匹配度排序，每款含名称、价格、链接」）、商品知识图谱（Neo4j） | 采纳结构化输出；知识图谱列 P3 |
| **Dify 自定义工具教程** | 从 FastAPI `openapi.json` 导入工具 schema 自动生成 Function Calling 定义；决策规则「未指定信息先列类别」「检索未命中或信心不足不臆测」「政策 + 库存组合问题先 RAG 再调工具」 | **采纳**：BFF 工具契约由 OpenAPI 生成、组合意图固定处理顺序 |
| **ChatWiki 官方博客（商品推荐）** | 商品库字段（ID/名称/类目/品牌/售价/库存/购买链接/实拍图/卖点/分组）；Agent「从商品库推荐商品」Skill；可限定推荐分组；输出文本商品信息或可视化**商品名片**，附带购买链接 | **采纳交互形态**，字段改为实时接口来源（见 6.4） |
| 行业文章《电商导购 AI：从「你好在吗」到「帮我下单」》（怡途科技，二手博客，未独立核实） | 进店冷启动把当前商品页 / 加购车 SKU / 近 3 分钟浏览注入 system prompt；2–3 轮槽位澄清；**主推 1 款 + 备选 2 款**；价格异议调优惠券工具、发货异议调物流工具；一键生成带券购物链接 | 采纳「上下文注入」与「1+2 推荐结构」，**明确标注为行业文章而非权威** |
| 商业产品宣传文中的「转化效率翻倍」等数字 | — | **不采纳**：无样本量、无口径、无对照组 |

### 3.4 借鉴结论与不采纳项（权衡）

| 决策 | 理由 |
|---|---|
| **采纳**：受控 Agent + 请求级工具白名单 + citation + 确定性 CONTRACT eval（OmniMerchant） | 可直接补齐「企业级」最缺的治理与可验证性，且是 Java 栈，改造成本低 |
| **采纳**：商品卡片三要素 `card_path/card_title/card_image` + 推荐范围开关（ChatWiki） | 已被开源实现验证过的交互范式，用户要的「购买入口」正是 `card_path` |
| **改造**：ChatWiki 的「独立商品库」→ 本方案改为「实时接口 + `pms_product` 主数据」 | 商城已有真实商品主数据、SKU、优惠券；再维护一份人工商品库会造成**价格/库存/上下架双写不一致**，这正是客服幻觉的主要来源 |
| **改造**：FastGPT / Dify 的可视化工作流 → Graph 代码化（Alibaba Graph，非低代码） | 需要版本控制、单元测试、回归门禁与轨迹回放，低代码不满足工程可验证性 |
| **不采纳**：NL2SQL 查库存 | 注入风险高；本方案用参数化工具 + 参数白名单（与第 9 章安全约束一致） |
| **不采纳**：Proprietary / 企业商用受限的项目代码 | 许可证风险；只参考架构与交互 |
| **不采纳**：营销类转化数字、未接通渠道的「已实现」表述 | 简历与方案都必须可复现 |

### 3.5 Java 电商客服开源项目定向调研（v1.2 新增，架构方向的直接依据）

3.2 节调研的项目多为 Python / LangGraph 栈。为回答「**Java 项目里加 AI 客服是否必须引入 Python**」，2026-12-06 做了第二轮**定向调研：只找 Java 技术栈的电商客服项目**，并逐个核实 README 与实际代码。

| # | 仓库 | 技术栈（作者自述） | 有 Python 吗 | 证据强度 |
|---|---|---|---|---|
| J1 | `zh-hanlabs/Alpha_Shop`（ShopAgent） | JDK 17 · Spring Boot 3.5.x · Spring AI 1.1.x · **Spring AI Alibaba 1.1.x** · MyBatis-Plus · Redis/Redisson · Caffeine · 原生单页前端（无前端构建链） | **无** | **强**：README 全文 + GitHub 代码检索，已命中 `src/main/java/com/shopagent/` 下真实类 |
| J2 | `ZHaXing1999/MallAgents` | Java 17 · Spring Boot 3.5 · Spring AI 1.0 · Spring Security 6(JWT) · MyBatis-Plus · Milvus · Redis Stream · Vue 3 | **无** | 中：README 全文；**LICENSE 存在冲突，见下方⚠️** |
| J3 | `chanfool21/CustomerOrderSupportAgent` | Java 21 · Spring Boot · PostgreSQL · **手写 agent loop，不用 Agent 框架** | **无** | **强**：README 全文，含完整 agent loop 伪码与类职责 |
| J4 | `byff166-design/ai-customer-service-agent` | Java 17 · Spring Boot · **LangChain4j Function Calling** | **无** | 中：仓库元信息 + 描述，未读源码 |

**代码级证据（J1，GitHub 代码检索实际命中）**：

```java
// src/main/java/com/shopagent/tools/support/ToolResult.java
public record ToolResult(int code, String msg, Object data) {
    public static ToolResult ok(Object data) {
        return new ToolResult(CODE_SUCCESS, "success", data);
```

```java
// src/main/java/com/shopagent/tools/query/OrderQueryTool.java
@Tool(description = "...用户没给订单号但提到「我的订单」时，先用 recentOrders 查最近订单。")
public ToolResult queryOrder(
    @ToolParam(description = "订单号，纯数字，例如 10001") String orderId,
    ToolContext toolContext) {
```

`@Tool` / `@ToolParam` 为 Spring AI 注解，`ToolContext` 用于注入服务端身份。**「Java 里做 Function Calling + 工具白名单」有直接可复用的实现范式，不需要 Python。**

**四个项目交叉出现的共性设计**（不是单篇博客的结论，是多个独立实现反复出现）：

| 共性设计 | J1 | J2 | J3 |
|---|---|---|---|
| 工具层统一返回结构，异常在工具内消化、**绝不抛给模型** | `ToolResult{code,msg,data}` | 工具层封装 | 领域异常转安全结果 |
| 身份从服务端上下文注入，**不信任模型传参** | `ToolContext` 注入 userId | JWT 会话 | `AgentContext.customerId` |
| 业务规则与授权**写在代码里，不写在 prompt 里** | AGENTS.md 明文 | RBAC + 敏感词 | 原话：「LLM 决定调哪个工具，Java 服务决定什么被允许」 |
| 「他人资源」与「不存在」返回**同一话术** | 安全表格明确 | 权限分级 | 归属失败统一回 `not found for your account` |
| 写操作二次确认 + SSE 流式 + 工具过程可视化 | 复述确认 + 5 类事件 | 强制确认 + 11 类 SSE 事件 | **`PendingAction` 状态机** |

**三条已并入本方案的改进**：

1. **确认要用状态机，不能靠模型记忆**（J3）：首次调用校验可行性后落一条 `PendingAction` 并返回 `confirmation_required`；后续必须带 `confirmed=true` 且**匹配到既有 PendingAction** 才真正执行。原话：「confirmation is enforced by **state**, not by trusting the LLM to remember」。→ 并入 5.5.1。
2. **模型会「口头执行」**（J1 踩坑实录）：用户说「确认退款」，模型返回带订单号、金额、「退款处理中」的完整成功话术，但 `toolCalls={}`、审计表零新增、订单状态未变。**幂等 / 锁 / 状态机全部拦不住——请求根本没进闸。** → 并入第 9 章第 9 条与 10.2 节断言。
3. **框架不是必需**（J3）：其 agent loop 就是一个显式 `while` 循环 + 最大轮次兜底，作者把 Spring AI 版本列为 deferred。说明**决定成败的是工具层安全边界，不是框架或语言**。

**不能照搬的地方**：

| 差异 | 说明 |
|---|---|
| J1/J2/J3 均为**从零建的单体** | 它们可在 `@Tool` 里直接注入 Mapper 查库；本项目工具必须走 `/mall-portal` HTTP 接口，并先在网关补 `/mall-ai/**` 鉴权 |
| 均**没有**既有微服务治理 | 本项目需复用 Nacos / Gateway / Sa-Token / Actuator，接入成本与它们不同 |
| ⚠️ J2 的 LICENSE 冲突 | 仓库 README 写 MIT，第三方项目页标 Non-Commercial Use。**使用前须以仓库 LICENSE 文件为准，本方案仅借鉴设计不复用代码** |
| J1 的克制值得学 | AGENTS.md 明确禁令：禁止微服务拆分、多 Agent 编排框架、A2A、独立 MQ，理由「无任务编号支撑的抽象不做」——这是它 8 周能收工的原因之一 |

**结论**：Java 栈做电商 AI 客服有多个真实实现，**纯 Java 单服务是主流选法，引入 Python 属少数派**。该结论直接支撑 4.1 节的架构修正。

---

## 4. 总体架构与选型

### 4.1 服务形态横向对比（v1.2 修正结论）

> **v1.2 推翻了 v1.1 的推荐。** v1.1 推荐「C. Java BFF + Python Agent 双服务」，理由是「Python AI 生态最全」。该理由是**通用判断，未核算本项目的边际成本**；3.5 节定向调研也显示 Java 单栈才是主流做法。修正如下。

| 方案 | 优点 | 代价 / 短板 | 结论 |
|---|---|---|---|
| **A. 纯 Java 单服务 `mall-ai`（Spring AI Alibaba 1.x + Graph）** | 直接复用 Sa-Token / Nacos / Gateway / Actuator / OpenFeign，**零跨语言治理**；一套部署与日志；Graph 已内置 HITL、checkpoint、多智能体编排 | 评测工具链弱于 Python（RAGAS / LangSmith 无 Java 等价物）；新模型 SDK 上线滞后 | **推荐** |
| **B. Java 主干 + Python 仅离线评估** | 具备 A 的全部优点；Python 侧承担黄金集评估与契约交叉验证，两种技术栈都留下可复现产物 | 需维护两份契约用例（收益正是独立交叉验证） | **次选 / 与 A 并行** |
| **C. Java BFF + Python Agent 双服务** | 故障域隔离、推理侧可独立扩缩容 | 鉴权透传、Nacos 注册、链路追踪、错误码映射全要自建，**这部分代码不产生业务价值**；多一跳延迟；两套运维 | **暂缓**（仅当出现模型微调 / GPU 侧需求时再评估） |

**修正后的推荐：A 为目标架构，B 作为并行做法。**

理由按本项目实况，不是通用判断：

1. **边际成本**：mall-swarm 已有 Sa-Token / Nacos / Gateway / Feign。走 Java 是**增量开发**；走 Python 要新建一套鉴权透传与服务注册，纯属胶水代码。
2. **能力覆盖**：状态机、工具调用、RAG、HITL 二审、SSE 这几项需求，Spring AI Alibaba Graph 均有对应实现（见 7.3 逐项对照）。
3. **单栈可验证**：一套部署即可跑通「鉴权 → 路由 → 工具 → 卡片」，验收链路更短，简历证据更容易复现。
4. **业界依据**：3.5 节四个 Java 项目均未引入 Python。

**已交付的 Python 骨架 `mall-ai-agent/` 不废弃**，角色调整为**离线评估基线 + 契约参考实现**（详见实施手册第 1 章）：不承载线上流量，仅用于独立验证 Java 实现是否偏离契约。两种技术栈都有产物，但线上只有一套服务。

#### 4.1.1 版本兼容矩阵（⚠️ 必须先验证再动手）

| 组件 | 本项目现状 | 可选版本线 | 兼容性判断 |
|---|---|---|---|
| Spring Boot | **3.5.14** | 3.5.x | 基线 |
| Spring AI | 未引入 | 1.1.8（对齐 Boot 3.5.15）/ 1.0.9 | 1.1.x 与 3.5 minor 线一致 |
| Spring AI Alibaba | 未引入 | **1.1.2.2**（对齐 Spring AI 1.1.2 + Boot 3.5.8；Extensions 1.1.2.3 对齐 3.5.10）<br>2.1.x（要求 **Boot 4.1 / 4.2**） | **只能走 1.x 线**，2.x 线本项目的 Boot 版本不满足 |
| JDK | 17 | 17+ | 满足 |

**两条硬约束**：

- **不要混写版本**：用 BOM 统一管理依赖，不要再手动指定 Spring AI 版本，避免 BOM 与显式版本冲突。
- ~~**未实测项**~~ → **已实测（2026-12-07）**：Boot 3.5.14 + Spring AI 1.1.2 + Alibaba 1.1.2.3 在本机跑通（启动 / `ChatClient` 返回非空 / `@Tool` 真被调用）。**修正**：`spring-ai-alibaba-bom 1.1.2.2` 只管 Graph / agent-framework 等主线，`spring-ai-alibaba-starter-dashscope` 由 **`spring-ai-alibaba-extensions-bom 1.1.2.3`** 管，**两个 BOM 都要引**；只引前者会报 `dependencies.dependency.version ... is missing`。细节见实施手册事实 #9 与 Step 1.5。

### 4.2 架构图（v1.2：单服务版）

```mermaid
flowchart LR
    U[商城 App / Web] -->|HTTPS + Bearer Token| GW[Spring Cloud Gateway :8201]
    GW -->|Sa-Token 会员鉴权 + 限流| AI[mall-ai<br/>Java / Spring Boot 3.5<br/>Spring AI Alibaba Graph]
    AI -->|Chat / Embedding| LLM[(LLM 供应商<br/>主 + 备)]
    AI -->|混合检索| VDB[(ES 7.17.3<br/>BM25 + script_score)]
    AI -->|OpenFeign 只读工具| P[mall-portal<br/>订单 / 商品 / 售后]
    AI -->|OpenFeign| S[mall-search<br/>ES 商品检索]
    AI -->|卡片组装 / 上架校验| PC[ProductCardAssembler]
    PC -->|product_card 事件| U
    AI -->|会话 / 限流 / 语义缓存| R[(Redis 7)]
    AI -->|会话 / 审计 / PendingAction / 埋点| M[(MySQL 5.7)]
    AI -->|异步审计 / 知识失效| Q[(RabbitMQ)]
    AI -.->|Actuator / OTel| O[Spring Boot Admin + ELK + AgentOps 看板]
    PY[mall-ai-agent<br/>Python 离线评估基线] -.->|仅离线：契约交叉验证| AI
```

> 与 v1.1 架构图的差异：**去掉了 BFF 与 Python Agent 之间那条热路径**。v1.1 是 `GW → BFF → Python Agent`（每次对话跨语言一次），v1.2 是 `GW → mall-ai`（同进程内完成编排与工具调用）。Python 只剩一条**离线虚线**，不承载线上流量。
>
> 术语说明：`mall-ai` 同时承担 **BFF 职责**（鉴权、限流、卡片组装、SSE 对外）与 **Agent 编排职责**（Graph 状态机、工具调用）。下文出现的「BFF」「服务端」均指这个单服务，不存在独立的 Agent 进程。

### 4.3 后续接入改动清单（精确到文件，本阶段不改代码）

| 文件 | 改动 |
|---|---|
| `pom.xml`（根） | `<modules>` 增加 `mall-ai`；`<dependencyManagement>` 引入 `spring-ai-alibaba-bom 1.1.2.2` **与** `spring-ai-alibaba-extensions-bom 1.1.2.3`（前者管 Graph、后者管 dashscope starter；**勿再显式指定 Spring AI 版本**，见 4.1.1 与实施手册事实 #9） |
| `mall-gateway/src/main/resources/application.yml` | 新增路由 `id: mall-ai` / `uri: lb://mall-ai` / `Path=/mall-ai/**` / `StripPrefix=1`；白名单放 `/mall-ai/chat`、`/mall-ai/demo/**`、`/mall-ai/actuator/health` 三条（**不要只放 health**，否则售前游客被 401） |
| `SaTokenConfig.java` | **双通道鉴权**（v1.3 修正）：`/mall-ai/chat`、`/mall-ai/demo/**`、`/mall-ai/actuator/health` 进白名单（匿名可用）；其余 `/mall-ai/**` 用 `SaRouter.match("/mall-ai/**", r -> StpMemberUtil.checkLogin())`。**不要**对整段 `/mall-ai/**` 强制登录，否则售前游客被 401 挡死（2.2） |
| `config/ai/mall-ai-dev.yaml` / `-prod.yaml`（新增） | 模型密钥、超时、特性开关、限流阈值、**商品推荐范围与卡片开关**（Nacos 动态刷新） |
| `mall-ai/`（新增，**Java 单服务**） | Graph 编排、RAG、模型路由、**8 个 `@Tool`（P1 先做 4 个只读，见 11.2）**、`ProductCardAssembler`（上架校验 + 实时字段组装）、SSE、**`PendingAction` 确认状态机（P2）**、限流熔断、审计 |
| `mall-ai-agent/`（已存在，Python） | **不接入线上链路**；定位为离线评估基线与契约参考实现，`eval/` 断言用于交叉验证 Java 实现是否偏离契约 |
| `mall-app-web`（**独立前端仓库**） | 新增 `product-card` 组件渲染 SSE 事件；深链跳转 `/pages/product/product?id=`；卡片曝光/点击/加购埋点上报 |
| `docker-compose-local.yml` | 增加独立 Redis DB；ES 仍走 `mall-search` 既有依赖 |
| `document/sql/mall_ai.sql`（新增） | 第 8 章 DDL（含 `ai_product_card_event`、`ai_pending_action`），仅增量、可回退 |
| `document/docker/docker-compose-app.yml`、`document/k8s/mall-ai-*.yaml`（新增） | 部署与扩缩容清单 |

---

## 5. 核心链路设计

### 5.1 编排状态机（v1.2：Java 侧用 Spring AI Alibaba Graph 落地）

节点序列与语言无关，图本身是设计资产：

```
guard(输入安全/PII) → intent_router → slot_fill → retrieve → rerank
   → tool_plan → tool_execute(只读) → [product_guide? → render_cards] → generate → verify → respond
                                      ↘ 低置信/写操作/投诉/异常 → handoff
```

**Java 侧的落地对应**（Spring AI Alibaba Graph，其设计源自 LangGraph）：

| 设计要素 | Java 实现 |
|---|---|
| 图定义与条件边 | Graph `StateGraph` + 条件路由（等价 LangGraph 的 `addConditionalEdges`） |
| 状态对象 | 一个 `AgentState` POJO（字段见下），随图传递 |
| 节点 | 每个节点一个 `@Component` 实现，`apply(AgentState)` 返回新状态 |
| HITL 挂起与恢复 | Graph 的 human-in-the-loop 能力 + 本方案的 `PendingAction`（见 5.5.1） |
| checkpoint / 断点续跑 | Graph state snapshot + Redis 快照，人工接管后可恢复 |
| 可视化与评审 | Graph 支持导出 Mermaid / PlantUML，直接贴进项目文档 |

- 状态对象：`session_id / member_id(服务端注入) / intent / slots / messages / retrieved_docs / tool_trace / card_ids / confidence / budget / handoff_reason / pending_action_id`
- 循环上限：单轮最多 3 次工具调用（参考 `ecommerce-agent` 的 5 轮上限，本方案更保守；J2 用 8 轮）；节点级超时与指数退避；超 token 预算强制转人工
- 首 token 优化：意图分类与检索并行；SSE 流式输出（WebFlux `Flux<ServerSentEvent>`）；断线用 `Last-Event-ID` 续传
- Checkpoint：Redis 快照 + MySQL 持久化，支持人工接管后恢复上下文

### 5.2 意图路由与大小模型协同

- 意图扩展为 7 类：`FAQ政策 / 订单查询 / 商品参数问答 / 商品导购 / 售后办理 / 闲聊 / 投诉转人工`。**商品参数问答只答参数、不推卡片**，避免骚扰
- 小模型（或规则 + 向量分类）负责：意图分类、槽位抽取、拒答判定、历史摘要压缩；大模型负责：工具规划与最终生成
- 置信度 < 0.7 → 澄清追问，不猜；语义缓存（Redis + embedding 相似度 ≥ 0.92）命中直接复用答案，**但含商品卡片的回答不缓存**（价格会变）

### 5.3 工具契约（映射到真实接口，v1.1 调整为 8 个）

| Tool | 真实后端接口 | 读写 | 关键防护 |
|---|---|---|---|
| `queryMyOrders(status,pageNum,pageSize)` | `GET /mall-portal/order/list` | 读 | memberId 服务端注入 |
| `queryOrderDetail(orderId)` | `GET /mall-portal/order/detail/{orderId}` | 读 | 复用 `OmsPortalOrderServiceImpl:340,411` 归属校验 |
| `searchProducts(keyword,brandId,categoryId,priceMax,sort,limit)` | `GET /mall-portal/product/search`（P2 可切 `mall-search` ES） | 读 | 参数白名单 + **BFF 二次过滤上架/审核/库存** + 价格区间后过滤 |
| `getProductCardData(productId)` | `GET /mall-portal/product/detail/{id}` | 读 | 只取公开字段；校验 `publishStatus/verifyStatus/deleteStatus/stock`；取实时 `couponList` |
| `renderProductCards(productIds[], reason)` | **BFF 本地组装（不调外部接口）** | 只读 | **LLM 只传 ID 列表 + 理由**；标题/价格/图片/链接由服务端生成，模型不得生成 URL、价格、库存数字 |
| `queryMyCoupons()` | `GET /mall-portal/member/coupon/listHistory` | 读 | memberId 服务端注入 |
| `createReturnApply(...)` | `POST /mall-portal/returnApply/create` | **写** | HITL 二次确认令牌 + 幂等键 + 参数白名单 + 审计 |
| `queryHelpCenter(categoryId)` | `cms_help` / 帮助中心接口 | 读 | 知识库版本标记 |

**安全约束**：`memberId` 只能来自 Sa-Token 会话（与 `getCurrentMember()` 同源），**禁止由 LLM 传入**；工具层禁止拼接 SQL/URL；每次调用写 `ai_tool_call_log`（入参脱敏、耗时、结果码、request_id）。工具 schema 由 BFF 的 OpenAPI 自动生成（借鉴 Dify），避免手写 JSON Schema 与实现漂移。

### 5.4 RAG 知识库

- **数据源**：`cms_help` + `cms_help_category`（FAQ）、`pms_product`（商品公开字段）、`oms_order_return_reason`、`oms_order_setting`、`sms_coupon`、售后政策/运费文档
- **商品结构化（v1.1 强化，对应腾讯云「属性要结构化」）**：把 `name / subTitle / keywords / brandName / productCategoryName / price 区间 / attrValueList / serviceIds` 作为 chunk metadata，检索时支持按类目/品牌/价格过滤；禁止把 `detailHtml` 原始富文本整段塞进向量库
- **同步**：定时增量 + binlog/Canal 或 RabbitMQ 失效消息；**每周一次全量业务规则复核**（FastGPT 官方建议）；文档版本化、后台审核发布、可回滚
- **切分**：语义段落 300–500 token、重叠 50；表格转 Markdown 保留结构
- **检索**：ES 7.17.3 BM25 + 向量 `script_score(cosineSimilarity)` → RRF 融合 → `bge-reranker-v2` 精排 Top5；借鉴 `ecomm-product-assistant` 增加**文档相关性打分 + 查询改写**（Grader / Rewriter 节点）
- **生成约束**：答案必须带 `doc_id` 引用；无命中或低于相似度阈值 → 拒答并转人工；价格 / 库存 / 时效一律以工具实时结果为准并标注时间点

### 5.5 多轮记忆与 HITL

- 短期：Redis，会话 30min 滑动 TTL，存状态机快照、槽位与上轮 `card_ids`（支持「第二个」这类指代）
- 长期：MySQL 会话/消息表；超过 8 轮或 4k token 触发摘要压缩；`ecommerce-agent` 用 20 轮窗口，本方案以摘要压缩替代固定轮数
- 转人工触发：低置信度、用户显式要求、写操作、投诉、连续 2 次未解决、模型异常
- 工单携带：上下文摘要 + 引用文档 + 工具轨迹 + **已展示过的商品卡片**，避免用户复述

#### 5.5.1 写操作确认：PendingAction 状态机（v1.2 新增，依据 J3）

v1.1 只写了「HITL 二次确认」，没有说清**确认由谁保证**。若依赖模型「记住上一轮用户同意了」，则模型完全可以跳过确认直接执行，或在确认环节产生幻觉。改用**应用层状态机**强制：

```
第 1 次调用 createReturnApply(...)
  ├─ 校验：订单归属 / 是否满足退货条件 / 参数白名单
  ├─ 生成 pending_action_id，落库 ai_pending_action
  │    {member_id, tool_name, args_hash, status=WAIT_CONFIRM, expire_at=now+10min}
  └─ 返回 confirmation_required（不执行！）

用户回复「确认」
  └─ 模型再次调用 createReturnApply(..., confirmed=true, pending_action_id="pa_xxx")
       ├─ 服务端校验：该 pa 存在 && 未过期 && status=WAIT_CONFIRM
       ├─ 校验 args_hash 与原请求一致（防模型偷换参数）
       ├─ 幂等键 = sha256(member_id + tool + args + session + 用户指令摘要)
       ├─ status → EXECUTED，写审计
       └─ 执行

任一校验失败
  └─ 拒绝执行，返回明确原因，要求重新发起
```

**关键点**：

- `pending_action_id` 由**服务端生成并下发**，模型只能回传，不能伪造——不存在的 ID 一律拒绝。
- `args_hash` 防「用户确认的是 A 商品/100 元，模型却拿这个确认去执行 B 商品/500 元」。
- 确认有效期 10 分钟，过期作废；同一 `pending_action_id` 只能执行一次（幂等）。
- 这与 J3 的做法一致，其原话：**「confirmation is enforced by state, not by trusting the LLM to remember」**。

#### 5.5.2 转人工交接规范（v1.3 新增，依据 Intercom Fin 官方文档）

原稿只写了「触发条件」和「工单携带摘要」，没有定义交接单结构，也没有处理"没人在线"的情况。补齐如下：

**升级触发（按优先级）**：

| 触发 | 行为 |
|---|---|
| 用户明确要求转人工 | **立即转**，不先尝试说服用户 |
| 同一问题连续 2 次未解决（或用户连续 2 次说「没解决」） | **主动提供**转人工，用户确认后转 |
| 投诉 / 情绪激烈 / 涉及法律或赔付 | 立即转，并要求填写诉求摘要 |
| 低置信度、检索无命中、模型异常 | 说明原因后提供转人工 |
| 写操作（退货申请） | 先走 `PendingAction` 确认；失败或用户放弃时提供转人工 |

**频控**：同一会话不连续两次主动提供转人工；用户明确要求不受此限。这与 Fin 的默认行为一致，避免"每轮都在劝你转人工"。

**交接单五段式**（`ai_handoff_ticket.context_digest` 存 JSON，人工可直接读）：

```json
{
  "user_request": "用户想要什么，一句话",
  "collected": {"order_id": "...", "product_id": 27, "slots": {"预算": "500"}},
  "system_findings": [{"tool": "queryOrderDetail", "code": 0, "summary": "已发货，预计 2 天后送达"}],
  "escalation_reason": "用户连续 2 次表示未解决",
  "recommended_next_step": "核对物流异常后可发起补发或退款协商"
}
```

**bot-only 降级**：无人在线（非服务时间 / 未接入坐席）时，明确告知「已记录，工作时间回复」并给出 `ticket_id`，**不得**输出「正在为您转接人工」这类假装成功的话术。

**验收**：工单可查、通知可达、前端有「已受理」状态；伪造 `ticket_id` 不能查他人工单；连续两轮不重复主动提供转人工。

### 5.6 降级与高可用

| 故障 | 降级策略 |
|---|---|
| 主模型超时 / 5xx | 切备用供应商 → 再失败退 FAQ 精确匹配 / 关键词机器人 → 转人工 |
| 向量库不可用 | 只用 BM25；仍不可用则只用 FAQ 精确匹配 |
| 业务接口不可用 | 明确告知"暂时无法查询"，**禁止编造订单状态或商品价格** |
| 商品详情接口不可用 | **不渲染卡片**，只给纯文本「暂时无法获取商品信息」；绝不使用缓存里的旧价格 |
| 流量突增 | 网关 + BFF 双层令牌桶（会员级 10 次/分钟）、熔断、隔离线程池、超时预算 |
| 重复提交 | 幂等键 + 重试退避；SSE 断线续传 |

---

## 6. 商品购买入口（Product Card）功能设计（v1.1 新增，重点）

> 目标：**用户一旦提到某个商品（或描述出购买需求），客服不只回答文字，而是直接给出可点击、可下单的商品卡片**。参考 ChatWiki 已开源的「商品库 + 商品卡片 + 推荐 Skill」，但改为复用 mall-swarm 实时商品主数据。

### 6.1 交互样例

```
用户：有没有适合露营、500 以内、两个人用的防风帐篷？
AI  ：[文本] 按「双人 / 防风 / 预算 ≤500」筛了 3 款，主推下面第 1 款，
      它是双人帐且当前有可用券；另外两款分别更轻、更便宜。
      [product_card × 3]  主推 1 + 备选 2，每张含图片、实时价、券标签、
                          「查看商品」按钮、一句差异化理由、免责声明
用户：点第 1 张 → /pages/product/product?id=27 → 选规格 → 加购 → 购物车下单

用户：这个洗面奶适合我吗？           （从商品页进客服，带 current_product_id=27）
AI  ：[文本] 针对该商品回答肤质适配 + [product_card × 1] 该商品卡片
```

### 6.2 触发与识别

| 触发类型 | 识别方式 | 处理 |
|---|---|---|
| 显式商品提及 | 商品名 / 货号 `productSn` / 品牌 + 品类词，词典 + NER + 向量 | 直接命中 → 取详情 → 出卡片 |
| 隐式购买需求 | 槽位：场景 / 预算上限 / 人数 / 材质 / 品牌偏好 / 排除项 | 槽位不足先 2–3 轮澄清（借鉴行业文章）；齐了再检索 |
| 上下文指代（「这个」「刚才那款」） | 客服入口注入 `current_product_id` / Referer 商品页 / 加购车 SKU / 会话内 `card_ids` | system prompt 注入上下文，解析指代后出对应卡片 |

置信度低于 0.7 或命中的商品状态不合法 → 不出卡片，走澄清或纯文本回答。

### 6.3 候选检索：两条真实路径对比

| 路径 | 真实能力 | 缺失能力 | 结论 |
|---|---|---|---|
| **P1：`/mall-portal/product/search`** | `name LIKE %keyword%`、brandId、productCategoryId、sort（相关度/新品/销量/价格升/降） | 无中文分词、无价格区间、**不过滤上架/审核状态** | BFF 拉候选后**后置过滤** `priceMax` 与商品状态，取 Top3；实现最快，适合 P1 |
| **P2：`mall-search` ES（`EsProduct`）** | `ik_max_word` 中文分词、keywords、Nested 属性、price/stock/sale 结构化字段 | 需保证 ES 索引与 MySQL 商品状态同步 | 预算/属性/场景类复杂需求走这条，支持结构化约束召回 |

**不论哪条路径，BFF 的 `ProductCardAssembler` 都必须做**：

```
filter: publishStatus == 1 && verifyStatus == 1 && deleteStatus == 0 && stock > 0
refetch: price / promotionPrice / originalPrice / couponList / stock  ← 实时，不用检索快照
rank: 相关度 → 约束匹配 → 销量/价格 → 同品牌去重（最多 1 个）→ Top3
```

这一步直接修复 1.4 节核实的真实代码隐患，也是「卡片不会推荐下架商品 / 不会展示过期价格」的保证。

### 6.4 卡片数据结构与字段来源

```json
{
  "type": "product_card",
  "cards": [
    {
      "product_id": 27,
      "title": "...",
      "sub_title": "...",
      "image": "https://.../pic.jpg",
      "price": "299.00",
      "original_price": "399.00",
      "tags": ["可用券", "无忧退货"],
      "coupon_hint": "满200减20",
      "stock_hint": "有货",
      "deeplink": "/pages/product/product?id=27",
      "h5_url": ".../#/pages/product/product?id=27",
      "cta": "查看商品",
      "reason": "符合双人 / 防风 / 预算≤500 约束",
      "source": "pms_product:27@<timestamp>",
      "disclaimer": "价格与库存以商品详情页为准"
    }
  ],
  "layout": "primary_1_plus_alternatives_2",
  "trace": { "request_id": "...", "tool_call_id": "...", "retrieved_at": "..." }
}
```

| 字段 | 真实来源 | 是否允许 LLM 生成 |
|---|---|---|
| `title` / `sub_title` / `image` | `pms_product.name / subTitle / pic`（或 `albumPics` 首图） | ❌ 服务端 |
| `price` / `original_price` / `coupon_hint` / `stock_hint` | 实时 `/product/detail` 的 `price / originalPrice / couponList / stock` | ❌ 服务端 |
| `deeplink` / `h5_url` | 服务端按 `product_id` 白名单拼装 | ❌ 服务端 |
| `tags` | `serviceIds`（1 无忧退货 / 2 快速退款 / 3 免费包邮）+ `couponList` | ❌ 服务端 |
| `reason` | 模型基于**结构化槽位与检索命中字段**生成，需带归因 | ✅ 仅此字段 |
| `product_id` 列表 | 模型工具调用参数 | ✅ 仅 ID |

**核心原则**（借鉴 OmniMerchant）：**模型只提出请求，应用负责执行与组装**。卡片的价格、链接、图片、库存一律不由模型生成，从机制上杜绝「编造商品链接 / 幻觉价格」。ChatWiki 的 `card_path / card_title / card_image` 三要素在此映射为 `deeplink / title / image`，但数据来源从人工商品库改为实时主数据。

### 6.5 SSE 事件协议

```
event: message        data: {"delta": "按「双人/防风/预算≤500」筛了 3 款…"}
event: product_card   data: {"cards":[...], "layout":"...", "trace":{...}}
event: clarification  data: {"missing_slots":["预算","场景"]}
event: login_required data: {"reason":"order_query","resume_token":"..."}   ← v1.3
event: handoff        data: {"ticket_id":"tk_...", "eta":"工作日 2 小时内", "query_url":"/mall-ai/handoff/tk_..."}
event: done           data: {"usage":{"tokens":...}, "request_id":"...", "ai_generated":true}
```

- 前端按 `event.type` 渲染：文本流式追加、卡片插入消息流；卡片与文本可交错
- 每张卡片带 `request_id` + `product_id` + `position`，与埋点、审计、轨迹回放关联
- 断线用 `Last-Event-ID` 续传；事件序列可回放（OmniMerchant 轨迹回放思路）

### 6.6 深链与前端改造（基于已核实的前端源码）

| 场景 | 真实路径 | 核实来源 |
|---|---|---|
| 打开商品详情 | `/pages/product/product?id=<product_id>` | `cart.vue` / `list.vue` / `index.vue` / `productCollection.vue` / `readHistory.vue`，`onLoad(options.id)` |
| 查看更多同类 | `/pages/product/list?keyword=<encodeURIComponent>` | `src/pages/product/search.vue` |
| 分类浏览 | `/pages/product/list?fid=<>&sid=<>` | `src/pages/category/category.vue` |
| H5 端 | `#/pages/product/product?id=<id>`（hash 路由） | **待按前端实际部署确认** |

⚠️ **真实边界**：前端 `handleBuy()` 提示「暂时只支持从购物车下单！」，即**立即购买未实现**；`handleAddToCart` 还要求登录且先选 SKU。因此：
- 卡片主 CTA 写「查看商品」/「去加购」，**不写「立即购买」**，避免点击后无响应；
- 完整下单链路为：卡片 → 详情页 → 选规格 → 加购 → 购物车 → 下单；
- 「一键加购」（需解析 SKU、处理未登录）列为 **P3**，且必须走 HITL 二次确认，不允许 LLM 直接写购物车。

前端改动落在独立仓库 `mall-app-web`：新增 `product-card` 组件、深链跳转、四类埋点上报；不改动现有商品详情页业务逻辑。

### 6.7 防幻觉与合规

1. **状态拦截 100%**：下架 / 未审核 / 已删除 / 无货商品不得出现在卡片（对应 1.4 的代码隐患）。
2. **字段准确率 100%**：价格、券、图片、链接均由服务端实时组装，可用确定性断言逐条校验。
3. **不承诺**：不显示具体库存数字（只「有货/无货」）、不写到货时效、不使用「最低价 / 全网最便宜」等绝对化用语（广告法风险）。
4. **固定免责声明**：`价格与库存以商品详情页为准`，随卡片下发，不由模型改写。
5. **推荐范围可配置**：借鉴 ChatWiki `goods_lib_recommend_group_ids`，用 Nacos 动态配置可推荐类目/品牌白名单、排除清单与总开关，灰度期可一键关闭导购。
6. **深链安全**：`product_id` 白名单校验，禁止模型输出任意 URL，防开放重定向。

### 6.8 消歧与多轮

- 命中 1 个 → 直接 1 张卡片；命中 2–5 个 → **主推 1 + 备选 2 + 一句差异化理由**（借鉴行业文章）；0 个 → 不编造，给「换个说法 / 放宽预算 / 查看更多」或转人工
- 用户说「第二个」「就它吧」→ 用会话内 `card_ids` 解析指代，进入详情或加购引导
- 同一会话内已曝光商品不重复推荐（去重），避免刷屏

### 6.9 转化埋点与 A/B

| 事件 | 触发 | 关键字段 |
|---|---|---|
| `card_impression` | 卡片进入可视区 | request_id, session_id, product_id, position, layout |
| `card_click` | 点击 CTA / 图片 | 同上 + deeplink |
| `add_to_cart` | 详情页加购成功 | 同上 + sku_id |
| `order_paid` | 订单支付成功（按 session 归因，需业务确认口径） | 同上 + order_id |

**A/B 设计**：实验组 = 文本 + 商品卡片，对照组 = 纯文本答案（仅给商品名与搜索建议）；按会话维度分流，指标为卡片 CTR、加购转化率、导购会话占比、自助解决率。所有转化率数字都是**待实测目标值**，不使用商业宣传文中的「翻倍」类表述。

### 6.10 卡片频控与入口（v1.3 新增）

卡片是"推荐"而不是"广告"，必须有节制，否则用户会关闭入口：

| 规则 | 值 | 原因 |
|---|---|---|
| 单次最多卡片数 | P1：1 张；P2：3 张（主推 1 + 备选 2） | 移动端一屏可见，避免刷屏 |
| 单会话主动出卡次数 | ≤ 3 次 | 超过后只在用户明确问商品时出卡 |
| 连续推荐去重 | 同一商品 2 轮内不重复 | 已看过的不再推 |
| 用户拒绝 | 用户说「不要推荐 / 别打广告」→ 本会话停止卡片 | 尊重用户意愿 |
| 无理由不出卡 | `reason` 为空或含虚构字段 → 丢弃该卡 | 没有理由的推荐等于广告 |
| 文本与卡片一致 | 文本说「主推第 1 款」时，卡片顺序必须固定，不得二次排序 | 避免文案与卡片对不上 |
| 缓存 | 含卡片的回答**不进语义缓存** | 价格与库存会变 |

入口与卡片的关系：P1 只在商品详情页入口出卡；卡片点击跳 `/pages/product/product?id=`，**不在一张卡上同时放"加购"和"查看"两个主按钮**（前端 `handleBuy()` 未实现立即购买，事实见 1.4）。

---

## 7. 模型与组件选型（横向对比 + 权衡）

### 7.1 模型分层

| 用途 | 候选 | 对比维度 | 推荐 |
|---|---|---|---|
| 意图 / 槽位 / 拒答 / 摘要 | qwen-flash 类轻量模型；本地 Qwen3-0.6B~4B；规则+向量分类 | 延迟最低、成本最低；中文效果足够 | 轻量模型 + 规则兜底 |
| 生成 / 工具规划 | qwen-plus、DeepSeek-V3、GPT-4o-mini 类、自部署 Qwen3-8B(vLLM) | 中文客服效果 / 首 token / 单价 / 数据合规 / 运维成本 | 云端中模型为主，本地 vLLM 为备 |
| Embedding | text-embedding-v3、bge-m3 | 中文召回 / 维度 / 成本 | 中文优先，与生成同供应商便于计费 |
| Rerank | bge-reranker-v2、Cohere Rerank | 精排增益 / 延迟 | 开源自部署 |
| LLM-as-Judge | **与生成模型不同族**的强模型 | 避免自评偏好 | 异族模型 + 人工抽检 |

> 模型型号与单价迭代很快，方案不写死价格。落地前用 200 条黄金集做「效果 × 成本 × 延迟」实测矩阵再定选型；与既有 DashScope / qwen 技术栈保持连贯。

**组合结论**：小模型路由 + 中模型生成 + 独立 rerank/embedding + 备用供应商 fallback；配合语义缓存，目标是单次会话推理成本较「全量走大模型」下降 ≥ 40%（口径见 7.4）。注意含商品卡片的回答不进入语义缓存。

### 7.2 向量库选型

| 方案 | 优点 | 短板 | 结论 |
|---|---|---|---|
| 复用 ES 7.17.3 | 0 新增组件；BM25 + `script_score` 混合检索即可验证；且 `mall-search` 已有 `ik_max_word` 中文分词 | 7.17 无原生 `_knn`，大数据量性能弱；与商品索引争资源 | **P1 用它** |
| Qdrant | 轻量 Docker、过滤检索好、独立故障域 | 多一套运维 | **P2 推荐** |
| Milvus | 分布式、企业级扩展 | 运维重，小数据量过剩 | 千万级 chunk 后再评估 |
| pgvector (PostgreSQL 17) | 事务友好、与既有 PG 经验连贯；ChatWiki 亦用 pgvector + zhparser | 向量检索性能与生态弱于专用库 | 备选 |

**⚠️ v1.2 新增风险：Spring AI 的 ES VectorStore 可能不适配 7.17.3。**

Spring AI 官方的 Elasticsearch `VectorStore` starter 通常对齐 **ES 8.x 的 Java client**，而本项目 `mall-search` 锁的是 **7.17.3**（无原生 `_knn`）。两者存在版本断层，不能假定「引入 Spring AI 就能直接复用现有 ES」。

三条应对路径，按代价从低到高：

1. **P1 不引入 Spring AI VectorStore**：RAG 检索直接用 `mall-search` 已有的 BM25（`ik_max_word`）+ 自写 `script_score(cosineSimilarity)`，Spring AI 只负责 Chat 与 Tool。**推荐先走这条**，能规避整个适配问题。
2. 自实现 Spring AI `VectorStore` 接口的 ES 7.17 适配器：收益是可复用 Spring AI 的 RAG Advisor 抽象，代价是要维护一份自研适配代码。
3. 升级 ES 到 8.x：影响面最大，会波及 `mall-search` 现有的商品索引与查询 DSL，**不在本方案范围内**。

结论：**向量检索与 Agent 框架解耦**——不必为了「用 Spring AI」而强行让 Spring AI 接管检索层。

### 7.3 Agent 框架（v1.2 重写：结论从 LangGraph 改为 Spring AI Alibaba Graph）

| 框架 | 状态可控性 | HITL / checkpoint | 与本项目融合 | 结论 |
|---|---|---|---|---|
| **Spring AI Alibaba 1.1.2.2 Graph** | 显式 DAG 图 + 条件路由 + 状态快照 | **原生支持** HITL 挂起/恢复、state snapshot、断点续跑；可导出 Mermaid/PlantUML | **最好**：Spring 原生 Bean、可复用 Sa-Token/Nacos/Actuator，零跨语言 | **推荐**（4.1.1 版本约束：只能走 1.x 线） |
| Spring AI 原生（无 Graph） | Advisors 链式，复杂状态机需自研 | 一般 | 好 | **P0 最小验证先用它**（一次 Chat + 一个 `@Tool`），跑通再上 Graph |
| 自研 `while` 循环（J3 做法） | 完全可控，代码量最小 | 需自己实现 checkpoint | 好 | 备选：若 Graph 的抽象成本高于收益，退化为显式循环 |
| LangGraph（Python） | 显式图 + `interrupt` | 最成熟 | **需跨语言契约** | 仅在方案 C 双服务时使用，当前不选 |

**能力覆盖对照（回应「Java 能不能替代 LangGraph」）**：

| 原以为要靠 Python | Java 侧对应 |
|---|---|
| LangGraph 状态机 / 条件边 / checkpoint | Alibaba Graph `StateGraph` + 状态快照 |
| ReAct / Supervisor / Handoff / 子 Agent | Agent Framework 内置 ReactAgent、Supervisor、Routing、Handoffs |
| HITL `interrupt` 挂起恢复 | Graph 原生 HITL + 本方案 `PendingAction` |
| Function Calling / 工具白名单 | Spring AI `@Tool` / `@ToolParam`（J1 已验证可用） |
| RAG 检索 + 重排 | Spring AI `VectorStore` + `Advisor`（**但 ES 7.17 适配见 7.2 风险，P1 建议绕开**） |
| SSE 流式 | Spring WebFlux `Flux<ServerSentEvent>`，网关本就是 WebFlux |

**Java 侧确实弱的地方（不粉饰）**：评测生态（RAGAS / DeepEval / LangSmith / promptfoo 基本都在 Python）、新模型 SDK 上线滞后、微调与 GPU 侧。本方案用「B 方案并行」弥补——离线评估仍可跑 Python，只是不进线上链路。

### 7.4 成本模型（估算公式，非实测）

```
月推理成本 ≈ 日会话数 × 人均轮次 × [输入token×单价_in + 输出token×单价_out] × (1 - 语义缓存命中率)
           + 备用模型切换溢价 + 向量库/存储成本
收益侧   ≈ 转人工工单数下降 × 单工单人工成本 + 导购带来的加购转化增量
```

示例参数（**待替换**）：日 1000 会话 × 3 轮 × (1.2k 输入 + 0.3k 输出) token、缓存命中率 25%。所有单价需从供应商当期价目表填入，`eval/report.md` 输出「每会话成本」与「相对基线下降比例」，不写编造金额。

---

## 8. 数据模型（新增 DDL 要点）

| 表 | 关键字段 | 用途 | 保留期 |
|---|---|---|---|
| `ai_session` | session_id, member_id, channel, status, summary, created_at | 会话主表 / 转人工恢复 | 180 天 |
| `ai_message` | msg_id, session_id, role, content(脱敏), doc_refs, tokens, latency_ms | 消息与引用溯源 | 180 天 |
| `ai_tool_call_log` | call_id, tool_name, args(脱敏), result_code, cost_ms, request_id, **invoked(实际是否执行)**, **claimed_success(话术是否声称成功)** | 工具审计 / 越权追溯 / **口头执行检测** | 365 天 |
| **`ai_pending_action`**（v1.2 新增） | pending_action_id, member_id, tool_name, args_hash, status(WAIT_CONFIRM/EXECUTED/EXPIRED/CANCELLED), expire_at, executed_at | **写操作二次确认状态机**（5.5.1） | 90 天 |
| `ai_kb_document` / `ai_kb_chunk` | doc_id, source_table, version, chunk_text, embedding_id, publish_status | 知识库版本与回滚 | 随发布版本 |
| **`ai_product_card_event`**（v1.1 新增） | event_id, session_id, msg_id, request_id, product_id, position, event_type(impression/click/add_to_cart/order_paid), deeplink, created_at | 卡片转化埋点 / A/B 归因 | 365 天 |
| `ai_eval_case` / `ai_eval_run` | case_id, intent, expected_tool, rubric, judge_score, regression_delta | 评估集与回归记录 | 长期 |
| `ai_handoff_ticket` | ticket_id, session_id, reason, context_digest, card_ids, assignee, csat | 转人工闭环 | 365 天 |
| `ai_feedback` | msg_id, rating, bad_reason | 反馈回流黄金集 | 长期 |

要求：按 `member_id` 索引与分区；手机号/地址掩码或加密；审计日志只增不改；支持按会员维度删除（合规）。**不新建商品库表**——商品字段一律实时取自 `pms_product` 与详情接口，避免双写不一致。

---

## 9. 安全与合规（企业级红线）

1. **认证**：`/mall-ai/**` 必须纳入 Sa-Token 会员鉴权（对应 `SaTokenConfig.java` 改动），白名单只留健康检查。
2. **越权**：memberId 服务端注入 + 订单归属校验 + 工具参数白名单；禁止 LLM 生成 SQL / URL / 任意 memberId。
3. **Prompt 注入**：用户输入与检索内容用隔离标记包裹；工具输出按数据处理、不当指令；检测「忽略上文 / 输出系统提示 / 查别人订单」类攻击；**知识库文档投毒扫描**（借鉴 OmniMerchant poisoning block）。
4. **数据**：PII 脱敏后再送模型；日志脱敏；确认供应商「数据不用于训练」条款；密钥放 Nacos / 环境变量。⚠️ 现有 `start-local.sh`、`config/*-dev.yaml` 中 `root/root` 为本地开发默认值，**生产必须改为环境变量注入**。
5. **内容**：敏感词与合规审核；价格、赔付、时效类话术模板化，禁止模型自由发挥；答案带引用可追溯。
6. **商品卡片专项**（v1.1 新增）：下架/未审核/无货拦截、价格实时、卡片字段服务端组装、禁止绝对化用语、固定免责声明、推荐范围开关、`product_id` 白名单防开放重定向。
7. **审计**：`request_id` 贯穿 Gateway → `mall-ai`（Graph 节点）→ 工具 → LLM → 卡片埋点，日志入 ELK，定义保留与删除策略；支持轨迹回放。
8. **可用性**：供应商 fallback、数据出境评估、特性开关一键关闭 AI 入口与导购能力。
9. **工具执行真实性（v1.2 新增，依据 J1 踩坑实录）**：模型可能在**没有调用任何工具**的情况下，输出带订单号、金额、「已退款 / 处理中」的完整成功话术。此时 HTTP 200、token 正常、日志无异常，但 `toolCalls` 为空、审计表零记录、业务数据未变——**幂等、分布式锁、状态机全部拦不住，因为请求根本没进闸**。
   - **判定准则：以数据库那一行为准，模型话术只能当 UI 文案。**
   - 三条硬措施：① 所有「成功」类话术必须由**工具返回结果渲染**，不允许模型自由生成结果段落；② 写操作完成后由服务端回查业务表，状态未变则不返回成功；③ 响应中携带 `tool_invoked: true/false` 与 `tool_call_ids`，前端和监控可据此判定。
   - 监控告警：`final_answer_claims_success && tool_invoked == false` 直接触发告警，这是高优先级缺陷而非体验问题。
10. **AI 生成内容标识（v1.3 新增，合规必做）**：依据 2025-09-01 施行的《人工智能生成合成内容标识办法》（国信办通字〔2025〕2 号）：
    - **显式标识**：AI 回答气泡固定展示「内容由 AI 生成，仅供参考」；用户复制 / 导出回答时，在文本末尾追加同一句标识（对应办法第四条对下载、复制、导出的要求）。
    - **隐式标识**：`ai_message` 落 `ai_generated=true`、模型名与生成时间；导出文件时写入元数据。
    - **用户协议**：说明标识的样式与位置（办法第八条）。
    - 注意：这不是"建议"，是上线合规项；小程序审核也可能要求说明 AI 生成能力。
11. **内容审核链路（v1.3 新增）**：模型输出与用户输入双向过审——接入内容安全服务（或至少本地敏感词 + 规则），命中则拒答 / 转人工并记审计；商品文案中的绝对化用语（最低价、全网最便宜）与承诺性时效（明天必到）由模板校验拦截，不交给模型自觉。
    - 与第 9 条第 5 项的区别：第 5 项是"内容策略"，本条是"技术拦截点"，必须有代码落点。

---

## 10. 可观测性、评估与量化验收（简历数字的唯一来源）

### 10.1 指标分层

| 类别 | 指标 | 采集方式 | 目标值（待实测） |
|---|---|---|---|
| 工程 | P95 首 token / P95 端到端 / 可用性 / 5xx / 工具成功率 | OTel + Actuator + 网关日志 | ≤1.5s / ≤4s / 99.9% / ≤0.5% / ≥98% |
| 效果 | 意图准确率 / Recall@5 / 答案有据率 / 幻觉率 / 任务完成率 / 多轮状态保持率 | 离线评估 + 线上抽样 | ≥92% / ≥90% / ≥95% / ≤2% / ≥85% / ≥90% |
| 评估 | tool precision/recall、citation coverage、poisoning block、no-answer 正确率、MRR / nDCG@K | 确定性 CONTRACT 断言 + RAG eval | 借鉴 OmniMerchant 指标集，阈值由基线标定 |
| 成本 | 单次会话 token / 语义缓存命中率 / 单次会话成本 / 备用切换率 | token 计费对账 | 缓存命中 ≥25%、成本下降 ≥40% |
| **导购（v1.1）** | **卡片字段准确率 / 下架商品拦截率 / 指代消歧准确率 / 卡片 CTR / 加购转化率** | 规则断言 + `ai_product_card_event` 埋点 A/B | **100% / 100% / ≥90% / 由业务基线标定 / 由业务基线标定** |
| 业务 | 自助解决率 / 转人工率 / 平均处理时长 / CSAT / 人工工单下降 | A/B 对照 + 工单系统 | ≥70% / ≤20% / 下降 ≥30% / ≥4.2 |

> 导购转化率**不预设具体数字**：需先跑对照组拿到基线再标定目标，避免把营销文案写成 KPI。

### 10.2 离线评估（Eval）

- **分层黄金集 ≥ 200 条**（借鉴 FastGPT 官方验收口径）：取近 30 天客服问题样本，按 `售前商品 / 订单售后 / 政策规则 / 商品导购 / 安全边界` 五类，**每类 ≥50 条**；含 `cms_help` 真实 FAQ、脱敏历史工单（若有）、人工构造边界用例（越权、注入、拒答、多轮、工具失败、下架商品、指代消歧）
- **四层评估**：① **确定性 CONTRACT 断言**（不依赖模型 key 也能跑：工具名/参数、memberId 不被传入、卡片字段来源、下架过滤、必带引用、深链格式、**`tool_actually_invoked`——声明成功必须真有工具调用**、**`pending_action_binding`——确认必须匹配既有 PendingAction 与 args_hash**）② 规则断言 ③ Rubric 评分（有据性、完整性、语气）④ LLM-as-Judge（异族模型 + 人工抽检校准）
- **回归门禁**：Prompt / 模型 / 知识库 / 工具契约 / 卡片 schema 任一变更跑全量，核心指标下降 > 2pp 阻断合并
- **每周知识库复核**：同步最新商品、活动、售后规则（FastGPT 官方建议）
- **在线**：按会话维度灰度 5% → 20% → 100%，指标看板 + 点赞/点踩回流黄金集；轨迹回放定位失败链路

### 10.3 写入简历前必须产出的证据

```
eval/golden_set.jsonl      # 分层评估集
eval/contract_cases.jsonl  # 确定性断言用例（工具/卡片/安全）
eval/run_eval.py           # 可复跑的评估脚本
eval/report.md             # 指标报告（含口径、样本量、模型版本、日期）
docs/benchmark.md          # k6/JMeter 压测报告 + 成本对账表
docs/product-card-ab.md    # 商品卡片 A/B 对照报告（CTR / 加购转化）
```

简历只写能在上述文件中复现的数字。

---

## 11. 实施路线与验收分级

| 阶段 | 交付 | 验收（关闭条件） |
|---|---|---|
| **P0 最小验证** ✅ 2026-12-07 通过 | 仓库外临时 demo：Boot 3.5.14 + Spring AI 1.1.2 + Alibaba 1.1.2.3，`ChatClient` 返回非空 + `@Tool` 真被调用（实测见实施手册 Step 1.5） | 三条已全中；Graph 与 WebFlux/SSE 仍未验，留 T2/T5 首日补验 |
| **P1 最小可用** | `mall-ai` 模块 + **双通道鉴权** + **4 个只读工具** + FAQ BM25 + Graph/SSE + **1 张卡片** + **demo 渲染页** + 13 条断言 + **留言工单最小闭环** | L1 功能验收全过（见下表）；不含 200 QPS / 99.9% |
| **P2 企业级（简历主线）** | 网关路由 + 鉴权上线、8 工具、1+2 卡片、ES 混合检索、200+ 黄金集、小程序组件与埋点 A/B、限流熔断、审计看板 | L2 质量验收达标；L3 指标标"未验证"直到灰度跑出 |
| **P3 进阶** | 实时坐席对接、一键加购、多智能体、知识自动更新、个性化推荐、模型蒸馏/SFT | 自助解决率 ≥70%（灰度 A/B） |

### 11.1 三级验收（v1.3 修正）

原稿把「第 10 章全部 SLO」作为 P2 关闭条件，其中 200 QPS、99.9% 可用性在本地单机**不可验证**，会导致验收永远关不掉。改为三级：

| 级别 | 阶段 | 可测内容 | 环境要求 |
|---|---|---|---|
| **L1 功能验收** | P1 | 双通道鉴权（匿名可问 FAQ、会员意图返回 `login_required`）、4 个工具参数白名单、memberId 不可篡改、卡片字段来源、下架/无货/过期券拦截、深链格式、拒答、工单可查、AI 标识存在 | 本地，**不需要模型 key** |
| **L2 质量验收** | P2 | 意图准确率、答案有据率、Recall@5、幻觉率、工具 precision/recall | 真实模型 + 200 条黄金集 |
| **L3 生产验收** | 灰度 | P95 首 token / 端到端、可用性、5xx、卡片 CTR、加购转化、自助解决率、转人工率 | 压测 + A/B，缺一不可 |

**规则**：每项验收必须写「命令 / 数据源 / 环境」；测不了的写「未验证」，**禁止写「达标」**。简历数字只能来自 L2 / L3 的实测产物。

### 11.2 P1 范围冻结（v1.3）

P1 只做一条最短链路：**详情页入口 → 匿名提问 → FAQ 或商品卡片 → 深链**。

- **做**：4 个只读工具（`queryMyOrders`、`queryOrderDetail`、`searchProducts`、`getProductCardData`）、1 张卡片、FAQ BM25、Graph 或 `while` 兜底、SSE、demo 页、13 条断言、留言工单。
- **不做（P2/P3）**：`queryMyCoupons`、`createReturnApply`、`queryHelpCenter` 独立工具、`renderProductCards` 独立工具、1+2 卡片、ES / rerank、小程序组件、A/B 埋点、一键加购。

理由：3.5 节 J1 的 8 周收工靠的是克制；一次铺开 8 个工具会把 P1 拖成"永远差一点"。

**回滚**：网关路由开关 + Nacos 特性开关一键切回人工/关键词机器人，或单独关闭商品卡片只保留纯文本；DDL 仅增量、可回退；知识库按版本回滚。

---

## 12. 简历可用表述（精简 6 条）

> 当前为方案阶段，动词用「设计」；代码合并并产出 `eval/report.md` 后替换【目标值】为实测值。每条均带量化指标与测量口径。

1. 设计商城 AI 客服 Agent：基于 **Spring AI Alibaba Graph** 显式状态机编排「意图识别 → 混合检索 RAG → Function Calling → 有据生成 → HITL 转人工」，以 **Java 单服务**接入 Spring Cloud Gateway + Sa-Token 会员鉴权（零跨语言调用），覆盖 7 类客服意图与 8 个映射 `mall-portal` 真实接口的业务工具。
2. **设计对话式导购与商品卡片**：识别商品提及与场景/预算约束，实时调用 `/product/search` + `/product/detail` 组装含深链 `/pages/product/product?id=` 的卡片，价格/图片/链接均由服务端生成；目标下架商品拦截率 100%、卡片字段准确率 100%（口径：50 条确定性断言用例 + 埋点 A/B）。
3. 设计大小模型分层路由 + 语义缓存 + 备用供应商 fallback，目标单次会话推理成本下降 ≥40%、P95 首 token ≤1.5s（口径：`eval/report.md` 压测与 token 计费对账）。
4. 搭建离线评估体系：200+ 条分层黄金集 + 确定性 CONTRACT 断言 / Rubric / LLM-as-Judge，回归门禁核心指标下降 >2pp 阻断合并，目标答案有据率 ≥95%、幻觉率 ≤2%。
5. 设计越权与注入防护：memberId 服务端注入 + 订单归属校验 + 工具参数白名单 + PII 脱敏 + 全链路 request_id 审计；写操作用 **PendingAction 状态机**强制二次确认（服务端签发 `pending_action_id` + 校验 `args_hash`，不信任模型记忆），目标 50 条安全用例拦截率 100%、「声明成功但未实际调用工具」用例 0 例。
6. 规划灰度 5%→20%→100% 上线与 AgentOps 看板，目标自助解决率 ≥70%、转人工率 ≤20%、人工工单量下降 ≥30%（口径：线上 A/B 对照）。

---

## 13. 附录：事实来源与待确认项

**本地仓库实读**：`pom.xml`、`README.md`、`mall-gateway/src/main/resources/application.yml`、`SaTokenConfig.java`、`IgnoreUrlsConfig.java`、`mall-portal/controller/*`、`PmsPortalProductController.java`、`PmsPortalProductServiceImpl.java`、`PmsPortalProductDetail.java`、`OmsPortalOrderServiceImpl.java`、`mall-mbg/.../PmsProduct.java`、`mall-search/.../EsProduct.java`、`document/sql/mall.sql`、`docker-compose-local.yml`、`local-setup.md`、`start-local.sh`。

**前端仓库实读（GitHub，`macrozheng/mall-app-web`）**：`src/pages.json`、`src/pages/product/product.vue`、`src/pages/product/search.vue`、`src/pages/category/category.vue`、`src/pages/cart/cart.vue`、`src/pages/index/index.vue`、`src/pages/user/productCollection.vue`、`src/pages/user/readHistory.vue`。

**开源项目（GitHub API 核实，2026-12-06）**：
- OmniMerchant（MIT，34 stars）：https://github.com/RyanCoreAI/spring-ai-crossborder-customer-service
- ChatWiki（ChatWiki Open Source License，企业商用需授权）：https://github.com/zhimaAi/chatwiki ｜ 商品库迁移 SQL：`internal/app/chatwiki/data/migrations/202606221500_create_goods_lib_tables.sql`
- E-commerce Product Assistant（README 声明 Proprietary）：https://github.com/anil-reddaboina/ecomm-product-assistant
- ecommerce-agent（Tool Use 5 轮 / SSE / 20 轮记忆）：https://github.com/zsgfus-zjh0913/ecommerce-agent
- ai-fragrance-ecommerce-assistant（MIT，n8n）：https://github.com/Zara-waqar/ai-fragrance-ecommerce-assistant
- Shopping-GPT（MIT）：https://github.com/daniellopez882/Shopping-GPT
- EcommerceAgents：https://github.com/prad69/EcommerceAgents ｜ supportflow-agent：https://github.com/xibeiwind862/supportflow-agent ｜ pc-ecommerce-agent：https://github.com/Laleylaa/pc-ecommerce-agent
- FastGPT：https://github.com/labring/FastGPT ｜ Dify：https://github.com/langgenius/dify

**Java 电商客服项目（v1.2 定向调研，2026-12-06，详见 3.5 节）**：
- J1 ShopAgent / Alpha_Shop（JDK 17 + Boot 3.5.x + Spring AI 1.1.x + Spring AI Alibaba 1.1.x）：https://github.com/zh-hanlabs/Alpha_Shop ｜ 代码级证据：`src/main/java/com/shopagent/tools/support/ToolResult.java`、`src/main/java/com/shopagent/tools/query/OrderQueryTool.java`、`src/main/java/com/shopagent/infra/guard/TradeGuard.java`
- J2 MallAgents（Java 17 + Boot 3.5 + Spring AI 1.0 + Milvus）：https://github.com/ZHaXing1999/MallAgents ⚠️ README 写 MIT 但第三方页标 Non-Commercial，使用前须核 LICENSE
- J3 CustomerOrderSupportAgent（Java 21 + 手写 agent loop + PendingAction 确认）：https://github.com/chanfool21/CustomerOrderSupportAgent
- J4 ai-customer-service-agent（Java 17 + LangChain4j）：https://github.com/byff166-design/ai-customer-service-agent

**Spring AI / Alibaba 版本依据（2026-12-06 核实）**：
- Spring AI Alibaba 版本与依赖矩阵（1.x 对齐 Boot 3.5.8/3.5.10；2.x 要求 Boot 4.1/4.2）：https://java2ai.com/docs/versions
- Spring AI Alibaba 1.1.2.2 发布说明（Graph / 多智能体 / AgentScope）：https://java2ai.com/docs/1.x/release-highlights
- Spring AI 1.1.8 / 1.0.9 发布公告（对齐 Boot 3.5.15）：https://spring.io/blog/2026/06/12/spring-ai-1-1-8-1-0-9-avaialble-now

**官方指南与行业资料**：
- Intercom Fin 官方文档（升级触发、交接单、bot-only、不连续两次提供转人工）：https://www.intercom.com/help/en/articles/12396892-manage-fin-ai-agent-s-escalation-guidance-and-rules 、https://www.intercom.com/learning-center/ai-human-collaboration-procedures-handoffs
- 《人工智能生成合成内容标识办法》（2025-09-01 施行）：https://www.gov.cn/zhengce/zhengceku/202503/content_7014286.htm
- 阿里 AI 店小蜜发布报道（转人工率、满意度、售前售后一体；媒体披露，未独立验证）：https://sztqb.sznews.com/PC/content/202605/14/content_3447162.html
- 京东京小智 5.0 报道（售前转化、思维链、快慢思考；媒体披露，未独立验证）：https://www.bjnews.com.cn/detail/1778550451189667.html
- FastGPT《电商与零售的 AI 客服》（更新 2026-09-28）：https://fastgpt.cn/guide/ai-customer-service-retail
- 腾讯云开发者社区《搜索框正在变成对话框》（2026-11-06）：https://cloud.tencent.com/developer/article/2777350
- 百度智能云《基于大模型的智能导购助手系统架构与实践》：https://cloud.baidu.com/article/5514423
- Dify 自定义工具 / Agent 教程：https://andy6804tw.github.io/crazyai-llm/dify-tutorial/agent-tutorial
- 使用 Dify 构建电商客服机器人：https://kdniao.csdn.net/6afbd12040858c2d881c08a3.html
- ChatWiki 商品库与商品卡片（商业产品官方博客）：https://xiaokefu.com.cn/blog/54732.html 、https://xiaokefu.com.cn/blog/50635.html
- 《电商导购 AI：从「你好在吗」到「帮我下单」的完整链路》（行业文章，二手来源，未独立核实）：https://www.yitukeji.cn/blog/ecommerce-ai-shopping-guide-agent-2026

**JD 检索（2026-12-05）**：
- 小红书 REDstar 智能客服算法工程师（LLM Agent 方向）：https://campus.niuqizp.com/job-vUl5aNt5t.html 、https://jinliqiuzhi.com/jobs/551696
- AI 方向工程师 / Agent 开发工程师（V2EX）：https://global.v2ex.co/t/1217172
- AI 智能体开发工程师（猎聘）：https://m.liepin.com/job/1983827481.shtml
- AI Agent Engineer（BeBee）：https://bebee.com/hk/jobs/ai-agent-engineer-queer-plus-technology-limited--t7xk-842174312

**待确认（不写进简历）**：H5 端深链的实际 hash 路由格式；是否允许改造独立前端仓库 `mall-app-web`；`mall-search` 的 ES 索引与 MySQL 商品状态同步机制；商品推荐范围是否需要运营后台配置；小程序端深链是否需要在小程序后台配置；真实客服工单意图分布与峰值 QPS；模型当期报价与合规条款；是否存在可脱敏的历史工单语料；企业是否允许数据出域；**工单通知渠道（邮件 / 企微 webhook）与人工响应 SLA**；**客服入口在详情页的具体位置与视觉样式**；**正式 FAQ 语料的 owner 与审核流程**。
