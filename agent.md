# Helix 项目开发与 Agent 协作规范（agent.md）

本文件用于约束 Helix 项目的开发规范、Git 提交规范与工程安全红线，所有参与本项目开发的开发者及 AI Agent 均须严格遵守。

---

## 1. Git 提交与审阅流程规范（强制）

1. **逐功能点提交与先审后提**：
   - 每完成一个独立、可验证的功能点，必须**暂停并向用户展示变更摘要与验证结果**；
   - **严禁未经用户明确允许自行执行 `git commit` 或 `git push`**，待用户审阅确认后方可提交。
2. **Git Commit Message 格式**：
   统一使用 `[#<type>] <简洁中文描述>` 格式：
   - `[#init] 初始化...`：仓库首次初始化提交（如 `[#init] 初始化 Helix 项目规范与基础设施`）
   - `[#feat] 功能点...`：新增功能或模块（如 `[#feat] 实现 JWT 登录鉴权与初始 Admin 引导`）
   - `[#fix] 修改...`：修复缺陷或调整已有逻辑（如 `[#fix] 修复 replace_code 锚点偏移匹配异常`）
   - `[#refactor] 重构...`：不改变外部行为的代码结构重构
   - `[#docs] 文档...`：文档与规范更新
   - `[#test] 测试...`：新增或补充单元测试、集成测试及评测用例
   - `[#chore] 配置...`：构建脚本、Docker 编排、依赖升级与工程杂项
3. **禁止提交敏感文件**：
   - 严禁将 `.env`、真实 API Key、GitHub PAT、本地数据库数据卷或临时工作区提交至 Git。

---

## 2. 核心技术栈与版本约束

- **Java 与框架基线**：JDK 21+、**Spring Boot 4.x**（Spring Framework 7 / Jakarta EE 11 / **Jackson 3** `tools.jackson`）、Spring Web MVC。
- **AI 编排基线**：**Spring AI 2.0**（`org.springframework.ai:spring-ai-bom:2.0.x`）。
  - 工具注册必须显式通过 `ToolCallback` / `ToolCallbacks.from(...)` 传递，不使用已移除的 `toolNames` 字符串解析；
  - 工具调用型 Agent（诊断分析、实现修复）与底层 `json_schema` 解耦，统一使用 Prompt 约束 JSON 代码块 + 后端 `JsonBlockExtractor` 容错解析（支持最多 2 次重试）；
  - 纯结构化决策型 Agent（方案规划、代码审查）使用 `ChatClient.entity(...)`。
- **模型分级配置**：默认通过 OpenAI 兼容端点对接 Gemini 系列（主力 **`Gemini 4 Neon`**、快速 **`Gemini 4 Hydrogen`**、向量 **`gemini-embedding-2`**），保持对 OpenAI / DeepSeek / Ollama 端点的零代码切换兼容性。
- **数据层**：MySQL 8.0 + **MyBatis-Plus（`mybatis-plus-spring-boot4-starter`）** + Flyway 数据库迁移 + **Qdrant（`spring-ai-starter-vector-store-qdrant`）**。
- **前端基线**：Vue 3 + TypeScript + Vite + Pinia + Vue Router + Element Plus + Tailwind CSS + Monaco Editor + ECharts + `@microsoft/fetch-event-source`。

---

## 3. 安全与工程红线

1. **认证与权限边界**：
   - 严禁开放公开注册接口；
   - 仓库管理（导入/重索引/删除）、协作者账号与额度管理、全局系统配置及批量基准评测必须校验 `ADMIN` 角色；
   - 任务操作（取消、审批、推送建 PR、导出补丁）必须校验“任务发起人或 `ADMIN`”。
2. **成员每日 Token 额度治理**：
   - 任务执行期间不因每日额度中途暴力终止（由单任务最大 LLM 调用次数熔断保护）；
   - 仅在任务进入终态时结算 `total_tokens`；发起新任务前统计 `max(今日 00:00, quota_reset_at)` 以来的已结算 Token，超额即拒绝并返回错误码 `42901`。
3. **沙箱与路径安全**：
   - 严禁在宿主机 JVM 直接执行仓库构建或测试命令，所有 Maven 编译/测试必须在 `networkMode = none`、限 CPU/内存/超时的 Docker 沙箱容器内运行；
   - 容器化部署统一采用 Docker Named Volume（`agent_workspaces`、`maven_cache`）挂载兄弟沙箱容器，本地源码调试模式支持切换为宿主机目录绑定；
   - 所有文件工具必须经由 `WorkspacePathGuard` 校验规范化路径位于 `/workspaces/task-{id}` 内，严禁访问 `.git/**` 或目录穿越；
   - `replace_code` 在写入 `.java` 文件前必须执行锚点匹配与 JavaParser 瞬时语法校验，语法不通过禁止落盘；
   - 严禁拼接任意 Shell 字符串执行测试，测试类名必须通过正则白名单校验（`^[A-Za-z0-9_$.#*+,]+$`）。
4. **Git 推送与并发安全**：
   - 基础镜像仓库必须按 `repoId` 加 `ReentrantReadWriteLock` 保护并发同步与克隆；
   - 严禁无人值守静默推送至远端主分支，所有推送与创建 PR 操作必须针对隔离任务分支且由用户显式点击触发。

---

## 4. 代码风格与目录约定

- **后端包根路径**：`io.helix`，按领域分包（`common`, `config`, `auth`, `user`, `settings`, `activity`, `repo`, `issue`, `index`, `task`, `agent`, `tool`, `sandbox`, `delivery`, `eval`）。
- **数据库迁移**：所有表结构变更通过 `backend/src/main/resources/db/migration/V{n}__{desc}.sql` 管理，严禁绕过 Flyway 手工改表。
- **Prompt 外部化**：Agent System Prompt 统一存放于根目录 `prompts/`，禁止大段硬编码在 Java 源码中。
- **统一响应**：REST 接口统一返回 `ApiResponse<T>`，业务错误码集中定义于 `ErrorCode`。
