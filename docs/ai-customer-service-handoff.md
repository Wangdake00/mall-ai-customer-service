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
| **P1 最小可用**（当前起点） | `mall-ai` 模块 + 双通道鉴权 + 4 个只读工具 + 1 张卡 + demo 页 + BM25 + Graph/SSE + 13 条 JUnit + 留言工单 | L1 功能验收全过（本地、不需模型 key） |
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

**P0 未覆盖、进 T2/T5 要先补验的两件事**：

1. **Graph 未验证** —— 只验了 `ChatClient` + `@Tool`。T2 建模块当天先写 10 行最小 `StateGraph` 编译一次（`spring-ai-alibaba-graph-core` 由主线 BOM 管版本，本地仓库尚未下载该 jar）。
2. **WebFlux / SSE 未验证** —— 探针用的是 Servlet 栈，Step 6 的 SSE 走 WebFlux。

**下一步 = T2（建 `mall-ai` 模块 + 双通道鉴权）**，按执行方案 Step 2 与 4.1/4.2/4.3：

```bash
cd C:\Users\32466\Desktop\mall-swarm
git checkout -b feature/ai-customer-service    # 当前已在此分支
# 1) 根 pom: <modules> 加 mall-ai；dependencyManagement 加两个 BOM（见执行方案 4.1）
# 2) mall-ai/pom.xml: 两个 BOM + starter-dashscope + webflux + sa-token + openfeign + mall-common
#    mall-ai/src/main/resources/application-local.yml 写 mall-ai 专属 key（与探针 key 分开）
# 3) 先只求编译通过：
mvn -pl mall-ai -am clean package -Ddocker.skip=true     # 必须 BUILD SUCCESS
# 4) 再补鉴权：SaTokenConfig 双通道（匿名 /chat 放行；会员路径 401）→ 网关路由 /mall-ai/**
```

T2 的完成定义（执行方案 T2 行）：`mvn -pl mall-ai -am package` 成功；匿名 `/chat` 可用；会员路径未登录返回 `login_required`（不是 401）。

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

**已落地文件**（探针项目 `C:\Users\32466\AppData\Local\Temp\ai-p0-probe\`，`ai-p0-probe-min\` 同）：
- `src/main/resources/application-local.yml`：**探针 key 已写入并实测调通**（`qwen-plus` 返回正常；内容不在文档里留痕）
- `.gitignore`：忽略 `application-local.yml`，防 key 泄漏

> 以后建 `mall-ai` 模块时，在 `mall-ai/src/main/resources/` 下**再建一份** `application-local.yml` 写另一个 key，启动同样加 `-Dspring-boot.run.profiles=local`。主仓库 `.gitignore` 已含 `application-local.yml`，不需要再改。
>
> 安全提醒：key 不要写进 `application.yml`、不要提交到 git、不要贴到聊天记录。Key 获取地址：阿里云百炼控制台 https://bailian.console.aliyun.com/ → API-KEY 管理。
