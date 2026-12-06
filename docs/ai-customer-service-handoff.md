# AI 客服项目 · 跨平台交接说明

> 生成于 2026-12-07，**同日晚更新：P0 最小验证已通过**。用途：换到新平台（新的 AI 编程助手 / 另一台机器）后，读完本文件即可无缝续接，无需重新口述上下文。

## 1. 项目定位（一句话）

在 `mall-swarm`（Spring Boot 3.5.14 / Spring Cloud 2025 / JDK 17 微服务商城）上新增**企业级 AI 客服**，最终目标架构是 **Java 单服务 `mall-ai`（Spring AI Alibaba 1.x + Graph）**，用于写进个人简历。当前进度：**设计已完成并通过产品评审，开发尚未开始，正进行 P0 版本验证**。

## 2. 仓库与两份方案路径

- 仓库根目录：`C:\Users\32466\Desktop\mall-swarm`
- Git 分支：`feature/ai-customer-service`（工作区干净，最新提交 `e23c784`）

| 文档 | 绝对路径 | 版本 | 定位 |
|---|---|---|---|
| 设计方案 | `docs/ai-customer-service-proposal.md` | **v1.3**（879 行） | 回答「为什么这样选」——架构选型、横向对比、安全、评估 |
| 执行方案 | `docs/ai-customer-service-implementation.md` | **v1.3**（970 行） | 回答「怎么做」——**唯一执行入口**，开头有「执行方案总览」 |

> 注：`docs/ai-customer-service-review.md` 已删除，结论全部并入上面两份，不要再找第三份。

## 3. 执行方案核心

**目标**：新增 Java 单服务 `mall-ai`，用户在商品详情页**匿名**提问 → 得到 FAQ 答案或一张可点击商品卡片（深链 `/pages/product/product?id=`）。

**四阶段 + 关闭条件**：

| 阶段 | 做什么 | 关闭条件 |
|---|---|---|
| **P0 最小验证**（✅ 2026-12-07 通过） | 仓库外临时 demo 验证版本兼容 | ① 启动成功 ② Chat 返回非空 ③ `@Tool` 真被调用，三条全中才继续 |
| **P1 最小可用**（进行中：T2 ✅ T3 ✅ T4 ✅ → T5） | `mall-ai` 模块 + 双通道鉴权 + 4 个只读工具 + 1 张卡 + demo 页 + BM25 + Graph/SSE + 13 条 JUnit + 留言工单 | L1 功能验收全过（本地、不需模型 key） |
| **P2 企业级**（简历主线） | 8 工具、1+2 卡、ES 混合检索、小程序组件与埋点 A/B、200+ 黄金集 | L2 质量验收（需真实模型+黄金集） |
| **P3 进阶** | `PendingAction` 写操作、一键加购、多智能体 | L3 生产验收（需灰度 A/B） |

**任务序列（按依赖，勿跳步）**：T1 版本验证 → T2 建模块+双通道鉴权 → T3 四个只读工具 → T4 卡片组装+demo 页 → T5 BM25+Graph+SSE → T6 JUnit 13 条+Python 交叉 → T7 留言工单闭环。

**三条硬准入**：① P0 验证通过 ✅（2026-12-07）② 模型供应商与 key ✅（DashScope `qwen-plus` 实测通；`mall-ai` 另配专属 key）③ FAQ 语料 owner + 工单通知渠道 ⬜ 仍待你确认（不阻塞建表与工具层）。

## 4. 关键决策与事实（避免重复踩坑）

1. **架构已定：纯 Java 单服务，不用 Python 上线。** 依据是核实了 4 个真实 Java 电商客服项目（Alpha_Shop / MallAgents / CustomerOrderSupportAgent / ai-customer-service-agent）**均未用 Python**。`mall-ai-agent/`（Python）降为**离线评估基线 + 契约参考**，不接线上流量。

2. **版本硬约束（最重要，已实测修正）**：Spring AI Alibaba **2.x 线要求 Boot 4.1/4.2**，本项目 Boot 3.5.14 只能走 **1.x 线**。**必须同时引两个 BOM**：`spring-ai-alibaba-bom 1.1.2.2`（管 Graph / agent-framework）+ `spring-ai-alibaba-extensions-bom 1.1.2.3`（管 `spring-ai-alibaba-starter-dashscope`，**只引前者会直接报 `version is missing`**）。Spring AI 核心由传递依赖锁在 `1.1.2`，**不要显式写版本**。

3. **6 个已修复的产品缺口**（评审时发现，已全部写进 v1.3）：双通道鉴权（售前匿名不能被 401）、转人工改留言工单（仓库无人工坐席）、入口/首轮/结束评价、demo 渲染页、三级验收、AI 生成内容标识（2025-09-01《标识办法》已施行）。

4. **P1 范围冻结**：只做 4 个只读工具（订单列表/详情、商品搜索/详情）+ 1 张卡 + demo 页。其余 4 工具、1+2 卡、ES、埋点移 P2。

## 5. 当前卡点与下一步

**P0 最小验证：✅ 已全部通过（2026-12-07 01:02，实测三条全中）**：

| # | 通过标准 | 实测证据 |
|---|---|---|
| ① | 应用能启动 | `Started ProbeApplication in 3.279 seconds`；Tomcat 10.1.54 起在 8099；激活 profile `local` |
| ② | Chat 返回非空 | `GET /probe/chat?q=帮我查订单10001的状态` → 「订单号 10001 的状态是：已发货（DELIVERED）。」，HTTP 200，**2.78s** |
| ③ | `@Tool` 真被调用 | 同一轮后 `GET /probe/tool-count` = **1**（0 → 1） |

**实测版本组合**（已回填执行方案事实 #9）：JDK **21.0.11** 运行时（`release 17`）× Spring Boot **3.5.14** × Spring AI **1.1.2** × Spring AI Alibaba **1.1.2.3** × `qwen-plus`。

探针项目（两个都在仓库外，**未污染主仓库 pom**）：
- `C:\Users\32466\AppData\Local\Temp\ai-p0-probe\`：首版，import 三个 BOM（含显式 `spring-ai-bom 1.1.2`），已通过；
- `C:\Users\32466\AppData\Local\Temp\ai-p0-probe-min\`：**最小写法**，只 import `spring-ai-alibaba-bom 1.1.2.2` + `spring-ai-alibaba-extensions-bom 1.1.2.3`，同样通过 —— **`mall-ai` 的 pom 照这份抄**。

> P0 期间发现并修掉的一个真问题（写进事实 #9）：**只引 `spring-ai-alibaba-bom 1.1.2.2` 会 POM 解析失败**（`'dependencies.dependency.version' for com.alibaba.cloud.ai:spring-ai-alibaba-starter-dashscope:jar is missing`），因为 starter 归 extensions 线管。这条坑若留到 T2 才踩，会白搭半天。

**下一步 = T5（Graph 编排 + BM25 检索 + 增量 SSE）**，按执行方案 Step 5 / Step 6：

```bash
cd C:\Users\32466\Desktop\mall-swarm
# 已在 feature/ai-customer-service 分支
# 1) kb/FaqRetriever：复刻 mall-ai-agent/app/retriever.py 的 bigram BM25（必须同算法，T6 才能交叉验证）
#    + 保留「至少一个 ≥2 字词命中」硬门槛（否则复现单字误召回）
# 2) agent/AgentState + AiGraphConfig：guard → router → retrieve → tool → generate → verify
#    Graph 已用 GraphSmokeTest 验证可用；节点顺序见设计 5.1
# 3) SSE 从一次性 message 改为 message_delta 增量；事件名/字段保持 T4 契约不变，前端不用改
# 4) 检索无命中 → handoff（T7 接工单），不编造答案
mvn -pl mall-ai -am package -Ddocker.skip=true
```

### 5.1 T4 已交付（2026-12-07，卡片 + SSE + demo 页）

| 项 | 结果 |
|---|---|
| 单测 | 卡片 9 + 商品工具 10 + 订单工具 9 + Graph 1 = **29/29 PASS** |
| SSE | `POST /chat/stream`：`message` → `product_card` → `done`；匿名问订单 → `login_required` → `done` |
| 卡片 | `price=169.00`（促销价）/ `originalPrice=249.00` / 标签 `无忧退货,免费包邮` / 可用券 `满50减5`（过期券被过滤）/ `deeplink=/pages/product/product?id=1` |
| demo 页 | `http://localhost:8088/demo/chat.html` 渲染出气泡 + 卡片 + AI 标识；加 `?q=有没有蓝牙耳机推荐` 自动发问（截图/演示用） |
| JSON 兼容 | `POST /chat` 同一业务逻辑，`data.cards[]` 直接返回卡片 |

**T4 的两个关键决定**：
1. **出卡是服务端确定性行为**：模型经常只调 `searchProducts` 就宣称「已为你推荐」（事实 #14），所以搜索时服务端直接为首条结果出卡，不依赖模型自觉；`getProductCardData` 保留给「用户点名商品」。
2. **库存不下发具体数字**：模型会把 `stock=50` 原样说给用户，且库存可被爬取；搜索与卡片只给「有货 / 无货」。

### 5.2 T3 已交付（2026-12-07，工具层可用）

**4 个只读工具全部落地并实测**，单测 **17/17 PASS**（订单 9 + 商品 7 + Graph 1）。

| 场景 | 结果 |
|---|---|
| 已登录问「我的订单到哪了」 | 模型调 `queryMyOrders`→`queryOrderDetail`，回答含 `SN20261207001` / 顺丰速运 / `SF1234567890` |
| 匿名问「帮我查我的订单」 | `event=login_required`（200），**未调 portal** |
| 匿名问「有没有蓝牙耳机推荐」 | 调 `searchProducts(sort=2)`，答 **169 元**（促销价），下架商品与过期券都被过滤 |
| 问「订单1001的收货人和手机号」 | 回答 **张\*\*** / **138\*\*\*\*5678**（脱敏生效） |
| 桩 portal 日志 | 会员接口带 `Bearer`，商品接口不带 —— 双通道透传符合预期 |

**T3 新增的三条硬约束（后续别推翻）**：
1. **工具身份走 Spring AI `ToolContext`，不走 ThreadLocal**——实测工具执行线程 ≠ 请求线程（事实 #12）；
2. **memberId 永不出现在工具签名里**——防提示词注入越权，是结构性保证不是 prompt 约束；
3. **工具永不抛异常**——上游失败一律翻译成 `ToolResult`（`4001/4004/4010/4030/5001`），否则一次 500 就让整轮对话崩掉。

**本机联调姿势**：`ai.portal.base-url` 指向桩服务（`mall-ai/dev/stub-portal.ps1`，须以 UTF-8 **BOM** 保存，否则 PS 5.1 读成乱码、JSON 坏掉），即可在不启 MySQL/Nacos/portal 的情况下跑通「模型 → 工具 → HTTP → 回答」。

**日志安全（T3 顺手修掉）**：`mall-common` 的 logback 把 root 设成 DEBUG，会把 **api-key 和用户 token** 打进日志（事实 #13）。`mall-ai/application.yml` 已把 `root` 压到 `info`、`org.apache.hc/org.apache.http` 压到 `warn`。

### 5.1 T2 已交付（2026-12-07，可放心在此基础上继续）

**`mall-ai` 模块已建，端口 8088**，`local` profile 下不依赖 Nacos/MySQL/Redis 即可启动。

| 检查 | 结果 |
|---|---|
| 构建 | `mvn -pl mall-ai -am package -Ddocker.skip=true` → BUILD SUCCESS |
| 启动 | `Started MallAiApplication in 8.517 seconds`；`Tomcat ... 8088`；profile `local` |
| 匿名 `/chat`（FAQ 类） | 200，`event=message`，真实 `qwen-plus` 回答，带 `aiDisclosure` |
| 匿名 `/chat`（「帮我查订单10001」） | 200，`event=login_required`（**不是 401**），无订单数据 |
| 已登录 `/chat`（同秘钥签发 JWT） | 200，`event=message`，`login=true` |
| `/session/me` 匿名 / 有效 / 篡改 | `login_required` / `member_ok(memberId=10001)` / `login_required` |
| Graph 冒烟 | `GraphSmokeTest` 1/1（`StateGraph` 编译+执行通过，P0 遗留项已消） |

**T2 的三个关键决定（后续别推翻）**：
1. **两个 BOM 放 `mall-ai/pom.xml`，不放根 pom**——避免 9 个无关模块继承 AI 技术栈版本；
2. **Servlet 栈 + `SseEmitter`**——`mall-common` 自带 `spring-boot-starter-web`，加 webflux 不会切换栈（事实 #11）；
3. **`MemberAuth` 只验签 JWT、不查 Redis 会话**——它只回答「token 是否 portal 签发且未过期」，**不能当数据授权**；T3 调 portal 时透传用户 token，由 portal 做最终校验。

**未完成的一小步**：网关运行态未验（`/mall-ai/**` 路由、白名单 3 条、`SaRouter` 双通道规则都已写、编译通过，但本机 Docker 未启动 → 无 Nacos/Redis）。起容器后按执行方案 4.2/4.3 复验即可，属 P2 首日任务。

## 6. API Key 注入方式（按项目区分，推荐 `application-local.yml`）

**核心结论：不同项目用不同 key，采用 Spring profile 分层配置，key 写进各项目自己的 `application-local.yml`（不进 git），而非全局系统环境变量。**

| 方式 | 作用域 | 是否区分项目 | 适用场景 |
|---|---|---|---|
| **`application-local.yml`（推荐）** | 单个项目/模块 | ✅ 每个项目独立 key | 探针、`mall-ai` 各写各的 key |
| 临时环境变量 | 当前终端 | ✅ 每次手动设 | 快速临时调试 |
| 系统环境变量 | 全局 | ❌ 所有项目共用一个 key | 不推荐（你要求区分项目） |
| JVM 启动参数 | 单次运行 | ✅ 每次指定 | 不落盘的一次性启动 |

**推荐做法（每个项目一把锁配一把钥匙）**：

1. 在项目 `src/main/resources/` 下新建 `application-local.yml`，写入该项目专属 key：
   ```yaml
   spring:
     ai:
       dashscope:
         api-key: sk-你的项目专属key
         chat:
           options:
             model: qwen-plus
   ```
2. 用 `local` profile 启动，key 才生效：
   ```bash
   mvn spring-boot:run -Dspring-boot.run.profiles=local
   ```
3. `application.yml` 里保留 `api-key: ${DASHSCOPE_API_KEY:}` 作为**兜底**（走系统环境变量时用），与 profile 配置不冲突，profile 优先级更高。

**已落地文件**：
- 探针（`...\Temp\ai-p0-probe\`、`ai-p0-probe-min\`）：`src/main/resources/application-local.yml` 里**探针 key 已写入并实测调通**（内容不在文档里留痕）
- 主仓库 `mall-ai/src/main/resources/application-local.yml`：**已写入 mall-ai 自己的 key 并实测调通**（纯明文 `api-key: sk-...`；不要写成 `${DASHSCOPE_API_KEY:...}` 占位符默认值——少一个 `}` 就会变成 `401 InvalidApiKey`，T3 踩过一次）
- 各项目 `.gitignore` / 主仓库 `.gitignore` 均已忽略 `application-local.yml`

> 主仓库的 `mall-ai` 启动：`mvn -pl mall-ai spring-boot:run -Dspring-boot.run.profiles=local`（端口 8088，不需要 Nacos/MySQL/Redis；联调桩 portal 时再加 `--ai.portal.base-url=http://127.0.0.1:18085`）。
>
> 安全提醒：key 不要写进 `application.yml`、不要提交到 git、不要贴到聊天记录。Key 获取地址：阿里云百炼控制台 https://bailian.console.aliyun.com/ → API-KEY 管理。
