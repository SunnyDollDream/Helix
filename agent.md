# Helix 项目开发与 Agent 协作规范（agent.md）

本文件用于约束 Helix 项目的开发规范、Git 提交规范与工程安全红线，所有参与本项目开发的开发者及 AI Agent 均须严格遵守。

---

## 1. Git 提交与审阅流程规范（强制）

1. **逐功能点验证后立即提交、下一功能前暂停确认**：
   - 每完成一个独立、可验证的功能点（并通过构建测试与注释审计后），**立即执行 `git commit` 提交到本地仓库**；
   - 提交完成后，必须**在开始下一个功能点开发前暂停，向用户展示本次提交摘要与验证结果，并询问用户是否继续下一个功能点的开发**（未经用户确认不得自行跨入下一功能点）；
   - **严禁未经用户明确允许自行执行 `git push`** 推送至远端仓库。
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
   - 仅在任务进入终态时结算 `total_tokens`；发起新任务前统计 `max(今日 00:00, quota_reset_at)` 以来的已结算 Token，超额即拒绝并返回错误码 `C0429`（`ResultEnum.QUOTA_EXCEEDED`）。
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

- **后端包根路径**：`com.sunnydoll.helix`，采用经典分层 MVC + AI 扩展子包结构：
  - `config/`：Spring Security、Spring AI、Qdrant、Docker 及属性配置类
  - `controller/`：REST 与 SSE 控制器
  - `service/` 与 `service/impl/`：业务服务接口与实现类
  - `mapper/`：MyBatis-Plus 数据库 Mapper 接口
  - `storage/`：本地磁盘/Git 物理存储访问层（如 `GitRepoStorage`，对标 Mapper，配合 `@RepoLock` 处理最小临界区并发读写锁）
  - `annotation/` 与 `aspect/`：自定义声明式注解（如 `@RepoLock`）与 Spring AOP 切面（`RepoLockAspect`）
  - `handler/`：全局异常处理器（`GlobalExceptionHandler`）、引导器及 `handler/token/` 鉴权过滤器
  - `exception/`：自定义基础业务异常 `HelixBaseException`
  - `pojo/domain/po/`：数据库实体类（PO）
  - `pojo/domain/do_/`（或 `pojo/domain/contract/`）：领域对象与 Agent 强类型契约
  - `pojo/model/request/<module>/`：请求参数对象
  - `pojo/model/result/<module>/`：响应对象与统一返回封装 `CommonResult<T>`
  - `pojo/model/resultEnum/`：`ResultEnum`、`RoleEnum` 等核心枚举
  - `util/`：`JwtUtils`、`AesCryptoUtils`、`JsonUtils` 等通用静态工具类（对外方法统一使用 `static`，需读取配置时通过 Spring 构造器注入同步至静态字段）
  - `agent/`、`tool/`、`sandbox/`：Helix 多 Agent 执行器、受限工具工厂与 Docker 沙箱模块
- **多环境配置**：`application.yml`（公共）+ `application-dev.yml`（本地开发）+ `application-prod.yml`（Docker 生产部署）。
- **数据库迁移**：所有表结构变更通过 `backend/src/main/resources/db/migration/V{n}__{desc}.sql` 管理，严禁绕过 Flyway 手工改表。
- **Prompt 外部化**：Agent System Prompt 统一存放于根目录 `prompts/`，禁止大段硬编码在 Java 源码中。
- **Lombok 编码规范（强制）**：
  - 所有实体类（PO）、配置属性类、非 record 模型与枚举统一使用 Lombok 注解（`@Data`、`@Getter`、`@NoArgsConstructor`、`@AllArgsConstructor`、`@Builder` 等），**严禁显式手写 getter/setter**；
  - Controller、Service、Handler 等 Spring Bean 统一使用 `@RequiredArgsConstructor` 完成构造器依赖注入，日志统一使用 `@Slf4j`，禁止手写样板构造器与 `LoggerFactory.getLogger(...)`。
- **Javadoc 与代码注释规范（强制）**：
  - `service/` 接口与 `service/impl/` 实现类、`storage/` 存储访问层、`aspect/` 切面、`handler/` 处理器、`util/` 工具类，以及后续 `agent/`、`tool/`、`sandbox/` 中**所有包含逻辑的方法（含 `private` 私有辅助方法）**，均须编写清晰简洁的中文 Javadoc（说明职责、`@param`、`@return` 及关键业务异常/边界条件）；
  - `pojo/` 下所有类（含 `po/` 实体、`request/` 请求对象、`result/` 响应对象、`TokenModel` 与 `resultEnum/` 枚举）的**每个属性/字段都必须注明清晰中文含义**；
  - 类级常量、正则模式、阈值配置、内存缓存与状态字段（非普通 Spring 依赖注入字段），以及方法内部用于承载跨步状态、索引查表、集合累加、去重或计数统计的局部变量（尤其是 `Map`、`Set`、`List`、累加器、状态标志位与计数器），均须添加清晰简洁的中文注释说明其含义（`Map` 等键值结构需注明 `Key -> Value` 对应关系）；
  - 代码中的复杂逻辑（如并发锁状态流转、安全校验、SpEL/正则解析、AES-GCM 拼接、JGit/AST 演进算法、Issue 聚合防撞车等）必须编写清晰的行内注释解释关键意图与边界；
  - 纯透传的 Controller 路由方法避免冗余样板注释。
- **统一响应与分层职责（强制）**：
  - REST 接口统一返回 `CommonResult<T>`，业务状态码集中定义于 `ResultEnum`；
  - `CommonResult<T>` 的结果封装必须在 **Service 层**完成，**Controller 层保持极简，仅负责参数接收、权限注解与直接 `return xxxService.xxx(...)`**（不含业务封装逻辑）。
