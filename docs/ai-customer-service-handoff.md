# AI 客服项目 · 跨平台交接说明

> 生成于 2026-12-07。用途：换到新平台（新的 AI 编程助手 / 另一台机器）后，读完本文件即可无缝续接，无需重新口述上下文。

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
| **P0 最小验证**（约半天，当前卡点） | 仓库外临时 demo 验证版本兼容 | ① 启动成功 ② Chat 返回非空 ③ `@Tool` 真被调用，三条全中才继续 |
| **P1 最小可用**（当前起点） | `mall-ai` 模块 + 双通道鉴权 + 4 个只读工具 + 1 张卡 + demo 页 + BM25 + Graph/SSE + 13 条 JUnit + 留言工单 | L1 功能验收全过（本地、不需模型 key） |
| **P2 企业级**（简历主线） | 8 工具、1+2 卡、ES 混合检索、小程序组件与埋点 A/B、200+ 黄金集 | L2 质量验收（需真实模型+黄金集） |
| **P3 进阶** | `PendingAction` 写操作、一键加购、多智能体 | L3 生产验收（需灰度 A/B） |

**任务序列（按依赖，勿跳步）**：T1 版本验证 → T2 建模块+双通道鉴权 → T3 四个只读工具 → T4 卡片组装+demo 页 → T5 BM25+Graph+SSE → T6 JUnit 13 条+Python 交叉 → T7 留言工单闭环。

**三条硬准入（不满足别开工）**：① P0 验证通过 ② 模型供应商与 key ③ FAQ 语料 owner + 工单通知渠道。

## 4. 关键决策与事实（避免重复踩坑）

1. **架构已定：纯 Java 单服务，不用 Python 上线。** 依据是核实了 4 个真实 Java 电商客服项目（Alpha_Shop / MallAgents / CustomerOrderSupportAgent / ai-customer-service-agent）**均未用 Python**。`mall-ai-agent/`（Python）降为**离线评估基线 + 契约参考**，不接线上流量。

2. **版本硬约束（最重要）**：Spring AI Alibaba **2.x 线要求 Boot 4.1/4.2**，本项目 Boot 3.5.14 只能走 **1.x 线**。用 `spring-ai-alibaba-bom 1.1.2.2` 统一管版本，**不要再显式指定 Spring AI 版本**。

3. **6 个已修复的产品缺口**（评审时发现，已全部写进 v1.3）：双通道鉴权（售前匿名不能被 401）、转人工改留言工单（仓库无人工坐席）、入口/首轮/结束评价、demo 渲染页、三级验收、AI 生成内容标识（2025-09-01《标识办法》已施行）。

4. **P1 范围冻结**：只做 4 个只读工具（订单列表/详情、商品搜索/详情）+ 1 张卡 + demo 页。其余 4 工具、1+2 卡、ES、埋点移 P2。

## 5. 当前卡点与下一步

**进行到 P0 最小验证，已完成一半**：

- ✅ **已通过**：BOM 坐标可解析 + 代码编译通过（探针项目在 `C:\Users\32466\AppData\Local\Temp\ai-p0-probe\`，`mvn compile` EXIT=0，说明 `@Tool`/`@ToolParam`/`ChatClient` API 在 Boot 3.5.14 下编译无误）。
- ⏸ **待完成**：启动 + `@Tool` 真被调用 —— 需要 **DashScope API Key**，尚未注入。

**下一步命令**（拿到 Key 后执行）：

```bash
cd C:\Users\32466\AppData\Local\Temp\ai-p0-probe
mvn spring-boot:run          # 端口 8099
# 另开终端：
curl "http://localhost:8099/probe/chat?q=帮我查订单10001的状态"
curl "http://localhost:8099/probe/tool-count"   # 应从 0 → 1，证明工具被真调用
```

P0 三条通过后，回填执行方案「事实 #9」的实测版本组合，然后进入 T2（建 `mall-ai` 模块 + 双通道鉴权）。

## 6. API Key 注入方式（详细见正文对话）

三种方式，任选其一：

1. **临时环境变量（最简单，仅当前终端有效）**：
   - Git Bash：`export DASHSCOPE_API_KEY="sk-你的key"`
   - PowerShell：`$env:DASHSCOPE_API_KEY = "sk-你的key"`
2. **系统级环境变量（持久，推荐）**：系统设置 → 环境变量 → 新建用户变量 `DASHSCOPE_API_KEY`，值填 key，重启终端生效。
3. **Maven 命令行临时注入**（不落盘）：`mvn spring-boot:run -Dspring-boot.run.arguments="--spring.ai.dashscope.api-key=sk-你的key"`

> 安全提醒：key 不要写进 `application.yml`、不要提交到 git、不要贴到聊天记录。Key 获取地址：阿里云百炼控制台 https://bailian.console.aliyun.com/ → API-KEY 管理。
