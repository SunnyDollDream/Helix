# Helix

> 面向小型 Java（Maven）团队的开源自托管多 Agent 代码理解、缺陷定位、自动修复、冲突消解与基准评测工作台

Helix 基于 **JDK 21 + Spring Boot 4.0 + Spring AI 2.0 + MySQL 8.0 + MyBatis-Plus + Flyway + Qdrant + JavaParser + JGit + Docker Java + Vue 3 + TypeScript + Element Plus + Tailwind CSS + Monaco Editor + ECharts** 构建。系统面向真实 Java（Maven）项目，将**静态 AST 符号调用图**与 **Git 演进历史知识**融合为双螺旋代码理解底座，并引入 **Code-HyDE 结构化查询改写**与**仓库自学习关键词词表**弥合自然语言业务故障与源码标识符之间的语义鸿沟；通过确定性 12 态任务编排器与无网 Docker 沙箱，实现 **Issue 一键触发 -> 根因定位 -> 方案规划 -> 风险审批 -> 代码修复与单测补充 -> 分级沙箱验证与迭代自愈 -> 独立代码审查 -> 合并预检/AI 冲突消解与 PR 交付** 的端到端工程闭环。

---

## 核心技术特性

1. **双螺旋代码索引与四维多查询 RRF 混合检索**
   - **静态结构螺旋（JavaParser 两遍 AST）**：解析类/接口/枚举/方法/注解与继承实现关系，结合字段注入类型与单实现类映射构建 `DIRECT_CALL` 与 Spring `IMPL_DISPATCH` 调用边存入 MySQL；筛选核心业务非平凡方法（方法体行数 >= 4）按完整方法粒度写入 Qdrant `code_chunks` 集合。
   - **演进历史螺旋（JGit + 三层缺陷提交识别）**：扫描仓库提交历史构建文件共变概率图（`code_git_cochange`）与文件变更/缺陷热点表（`code_file_evolution`）；采用**三层确定性缺陷提交识别器**（第一层：中英文修复关键词正则 + 前缀/纯格式化/纯注释有效代码行降噪；第二层：关联 `repo_issue` 缺陷标签匹配；第三层：主业务 Java 文件 Diff 结构启发式评分 >= 2 兜底），并将历史 Bugfix 提交提炼存入 Qdrant `git_fix_history` 集合作为动态 Few-Shot 团队修复经验记忆（Commit-as-Memory）。
   - **Code-HyDE 查询改写与自学习业务词表**：检索前先匹配仓库级同义词簇表（`repo_keyword_mapping`，命中任一业务词即注入整簇强相关代码标识符），再由快速模型生成中英双语代码语义、候选标识符、缺陷模式假设与 5~15 行假想 Java 代码片段（Code-HyDE），保留原句保底执行多查询四维 RRF 融合；代码修复类任务通过沙箱单测进入 `COMPLETED` 后自动提炼归并新词簇，并支持前端随时人工纠偏。

2. **确定性 12 态编排器与 4 角色高内聚 Agent 协同**
   - 编排器集中管控 12 个确定性状态流转、任务取消、容器回收与单任务最大 LLM 调用次数熔断。
   - `DiagnosisAgent`（只读探索 + 四维检索 + `git blame` 溯源）、`PlannerAgent`（结合历史 Fix 范例与共变提示生成 `FixPlan`）、`CoderRepairAgent`（受限编辑 + 测试失败堆栈迭代自愈）与 `ReviewerAgent`（独立上下文代码审查与共变遗漏检查）职责严格隔离。
   - 工具调用型 Agent 采用 Prompt JSON 代码块容错解析（支持最多 2 次重试）以兼容各类 OpenAI 兼容模型端点；`replace_code` 支持行号窗口锚点容错并在落盘前执行 JavaParser 瞬时语法快检，提前拦截残缺语法或残留 Git 冲突标记。

3. **跨平台无网 Docker 沙箱与分级验证闭环**
   - 严禁在宿主机 JVM 直接运行被测项目构建；所有 Maven 命令均在 `networkMode = none`、限 CPU（默认 2 核）/内存（默认 2GB）/超时（默认 180 秒）的独立容器内以 `-o` 离线模式运行。
   - 测试类名参数严格经过正则白名单校验（`^[A-Za-z0-9_$.#*+,]+$`），按 `mvn -o test-compile` -> 定向单测 -> 全量回归分级执行；测试失败时将裁剪后的 JUnit 异常堆栈回喂给修复 Agent 迭代收敛（默认最多 3 轮）。
   - 容器化部署通过 Docker Named Volume（`helix_agent_workspaces`、`helix_maven_cache`）屏蔽 Windows/macOS/Linux 宿主机路径差异；本地 IDE 开发模式可无缝切换为 `BIND` 宿主机路径挂载。

4. **演进感知风险门禁、推送前合并重验与 AI 智能冲突消解**
   - 方案规划后综合**静态阈值规则**（修改文件数、敏感配置文件）与 **Git 演进信号**（历史缺陷热点文件、高置信度共变文件遗漏）评定风险等级；高风险或用户勾选强制审批时挂起至 `WAITING_CONFIRMATION`，由发起人或 Admin 批准或附意见打回重规划。
   - 推送建 PR 前自动执行远端基线合并预检（`POST /api/tasks/{id}/check-merge`）：基线领先且无冲突时自动合并并触发沙箱全量回归重验（Merge-and-Reverify）；检测到多分支代码冲突（错误码 `C0410`）时中止合并保留原补丁，支持一键发起关联 `parent_task_id` 的 **`CONFLICT_RESOLVE` AI 智能冲突消解子任务**（提取双边 Commit 意图与冲突块上下文，复用完整四 Agent 流程、高风险审批、语法快检与双边回归单测）或直接推送隔离分支创建 Draft PR。
   - 无远端写权限或离线演示场景下，无缝提供**下载 `.patch` 补丁文件**与**一键复制标准 PR Markdown 描述**作为兜底交付通道。

5. **小团队安全协作、每日 Token 配额与全链路可观测**
   - 关闭公开注册，由初始 Admin 创建/禁用协作者账号并设置每日 Token 上限；单任务运行期间不中途强行中断，任务进入终态时结算 `total_tokens`，超额发起新任务时拦截返回 `C0429`（支持管理员一键清零今日配额窗口）。
   - Issue 列表实时关联任务表展示协作者防撞车徽章，同 Issue 存在运行中任务时默认返回 `C0409` 引导直达查看；基于 `@microsoft/fetch-event-source` 与 `task_event_log` 支持 SSE 断线增量重放、多人同步围观与任务评审留言。
   - 基于 Spring AI `CallAdvisor` 采集每次模型与工具调用的 Prompt 摘要、Token 与耗时，持久化供回放与团队成员用量统计（`GET /api/stats/usage`）。

6. **字节风亮/暗双模前端工作台与开源基准评测引擎**
   - 前端采用字节跳动 / Arco 企业级设计语言与自定义几何 SVG 图标体系（全站零 emoji），支持一键无闪烁切换浅色/暗色主题（同步驱动 Element Plus、Tailwind、Monaco Side-by-Side Diff 与 ECharts）。
   - 内置 `benchmarks/java-maintenance-bench.json`（32 个 Java 维护评测用例）与 9 组对比/消融实验模式，提供 `/eval` ECharts 柱状对比图、综合能力雷达图及一键导出 CSV / Markdown 论文表格。

---

## 系统架构与状态机流程

### 1. 系统总体与双螺旋检索架构

```mermaid
flowchart TD
    UI["Vue 3 协作工作台 (Monaco Side-by-Side Diff / ECharts / SSE)"] --> NGINX["Nginx 反向代理 (Gzip & SSE 零缓冲)"]
    NGINX --> API["Spring Boot 4 REST & SSE 控制器 (JWT / RBAC / 配额校验)"]
    API --> ORCH["TaskOrchestrator 确定性 12 态状态机"]

    subgraph RETRIEVAL["双螺旋代码索引与四维多查询 RRF 检索引擎"]
        direction TB
        GLOSSARY["仓库自学习词表 (repo_keyword_mapping)"] --> HYDE["Code-HyDE 查询改写 (假想 Java 代码 + 缺陷假设)"]
        HYDE --> R1["R1: MySQL AST 符号与关键词检索"]
        HYDE --> R2["R2: Qdrant code_chunks 完整方法语义向量"]
        HYDE --> R3["R3: JavaParser 静态调用图 + Spring IMPL_DISPATCH"]
        HYDE --> R4["R4: JGit 共变图 / 三层缺陷热点 / git_fix_history"]
        R1 & R2 & R3 & R4 --> RRF["多查询加权 RRF 融合排序"]
    end

    ORCH --> DIAG["DiagnosisAgent (只读工具 + 混合检索 + git blame)"]
    ORCH --> PLAN["PlannerAgent (FixPlan + 历史相似 Fix 范例)"]
    ORCH --> GATE["RiskGateEvaluator (静态规则 + Git 热点/共变门禁)"]
    ORCH --> CODER["CoderRepairAgent (replace_code 锚点 + JavaParser 语法快检)"]
    ORCH --> SANDBOX["DockerSandboxService (networkMode=none 无网离线 Maven 单测)"]
    ORCH --> REVIEW["ReviewerAgent (独立 Diff 审查 + 共变遗漏核查)"]

    DIAG --> RETRIEVAL
    PLAN --> GATE
    CODER --> SANDBOX
    SANDBOX --> REVIEW
    REVIEW --> DELIVERY["Git 交付层 (Merge-and-Reverify / CONFLICT_RESOLVE / PR / .patch)"]
```

### 2. 维护任务 12 态与多分支冲突消解生命周期

```mermaid
stateDiagram-v2
    [*] --> CREATED
    CREATED --> ANALYZING: 克隆隔离分支 workspace
    ANALYZING --> COMPLETED: DIAGNOSE_ONLY 诊断完成
    ANALYZING --> PLANNING: 输出 DiagnosisReport
    PLANNING --> WAITING_CONFIRMATION: 高风险 / 强制审批 / CONFLICT_RESOLVE
    PLANNING --> IMPLEMENTING: 中低风险自动直通
    WAITING_CONFIRMATION --> IMPLEMENTING: 人工批准 (APPROVE)
    WAITING_CONFIRMATION --> PLANNING: 附意见打回重规划 (REJECT)
    IMPLEMENTING --> TESTING: 落盘补丁 (含语法快检)
    TESTING --> REVIEWING: 编译与全量单测通过
    TESTING --> REPAIRING: 失败且未达最大轮次
    REPAIRING --> TESTING: 结合 JUnit 堆栈迭代修复
    TESTING --> NEED_HUMAN_REVIEW: 超过最大修复轮次或沙箱异常
    REVIEWING --> COMPLETED: 生成 CodeReviewReport + 词表自学习
    CREATED --> CANCELLED: 用户取消
    ANALYZING --> CANCELLED: 用户取消
    PLANNING --> CANCELLED: 用户取消
    WAITING_CONFIRMATION --> CANCELLED: 用户取消
    IMPLEMENTING --> CANCELLED: 用户取消
    TESTING --> CANCELLED: 用户取消
    REPAIRING --> CANCELLED: 用户取消
    COMPLETED --> [*]: 预检无冲突推送 PR / 冲突触发 CONFLICT_RESOLVE 子任务
    NEED_HUMAN_REVIEW --> [*]
    FAILED --> [*]
    CANCELLED --> [*]
```

---

## 目录结构

```text
Helix/
├── backend/                          # Spring Boot 4 + Spring AI 2.0 后端服务
│   ├── src/main/java/com/sunnydoll/helix/
│   │   ├── agent/                    # 多 Agent 实现、RiskGateEvaluator、TraceCaptureAdvisor、TaskOrchestrator
│   │   ├── annotation/ & aspect/     # 声明式 @RepoLock 与原子引用计数分段读写锁切面
│   │   ├── config/                   # Spring Security 7、ModelRouter、Qdrant、Docker 属性配置
│   │   ├── controller/               # REST & SSE 控制器（Auth/User/Repo/Issue/Task/Eval/Activity/Stats/Settings）
│   │   ├── handler/                  # 全局异常处理、JWT 过滤器、初始 Admin 引导器
│   │   ├── mapper/                   # MyBatis-Plus Mapper 接口
│   │   ├── pojo/                     # PO 实体、Agent 强类型契约、Request/Result DTO 与核心枚举
│   │   ├── sandbox/                  # DockerSandboxService（无网沙箱、Named Volume、Surefire 解析）
│   │   ├── service/                  # 业务服务接口与实现（索引、检索、词表、任务、交付、评测）
│   │   ├── storage/                  # GitRepoStorage（JGit 镜像与工作区管理）、VectorIndexStorage（Qdrant）
│   │   ├── tool/                     # 最小权限工具集（replace_code 锚点+语法快检、混合检索、blame）
│   │   └── util/                     # JWT、AES-256-GCM、JSON、WorkspacePathGuard 静态工具
│   ├── src/main/resources/
│   │   ├── application*.yml          # 公共、本地开发（dev）与生产容器（prod）配置
│   │   └── db/migration/             # Flyway 迁移脚本（V1 16 张主表 + V2 parent_task_id 与词表）
│   └── Dockerfile                    # Maven + Temurin 21 多阶段生产镜像构建
├── frontend/                         # Vue 3 + TypeScript + Vite 前端工作台
│   ├── src/
│   │   ├── api/                      # 统一 CommonResult 请求封装、业务码错误处理与二进制导出
│   │   ├── components/
│   │   │   ├── icons/                # 自定义字节风四柱双螺旋 Logo 与几何 SVG 图标库
│   │   │   ├── layout/               # 顶栏导航、仓库管理、配额胶囊与一键暗色切换
│   │   │   ├── workbench/            # 三栏工作台组件（Issue/任务/文件树/词表、时间线、Monaco Diff、交付审查）
│   │   │   └── drawers/              # 团队动态与用量、成员配额管理、系统设置抽屉
│   │   ├── stores/                   # Pinia 状态（theme、auth、repo、task+SSE、team）
│   │   ├── styles/                   # 亮/暗双模设计令牌与 Element Plus 主题覆写
│   │   ├── utils/                    # Unified Diff 解析还原器与格式化工具
│   │   └── views/                    # /login 极简登录页、/ 三栏工作台、/eval ECharts 评测看板
│   └── Dockerfile                    # Node 22 + Nginx 多阶段静态构建镜像
├── prompts/                          # 外置可挂载的 6 个 Agent System Prompt 模板
├── benchmarks/                       # 开源 Java 维护评测数据集（java-maintenance-bench.json，32 用例）
├── examples/demo-spring-boot-app/    # 内置 Spring Boot + H2 演示靶场（含 .demo-issues.json）
├── deploy/nginx.conf                 # 生产 Nginx 配置（Gzip、SPA 回退、SSE 专属零缓冲反代）
├── docker-compose.yml                # 全栈一键生产编排（MySQL + Qdrant + Backend + Frontend）
├── docker-compose.dev.yml            # 本地开发依赖编排（仅 MySQL + Qdrant）
├── .env.example                      # 环境变量模板
├── agent.md                          # 工程与 AI Agent 协作规范
└── LICENSE                           # MIT 开源协议
```

---

## 快速开始（Docker Compose 一键部署）

### 前置依赖
- Docker Engine 24+ 与 Docker Compose v2
- 可用的 OpenAI 兼容模型 API Key（默认对接 Google Gemini OpenAI 兼容端点，亦支持 OpenAI / DeepSeek / 通义千问 / 本地 Ollama）
- 宿主机建议预先拉取沙箱镜像（减少首次单测等待）：
  ```bash
  docker pull maven:3.9-eclipse-temurin-21
  ```

### 一键启动全栈服务
```bash
# 1. 复制环境变量模板并填写密钥
cp .env.example .env

# 2. 编辑 .env，至少配置 LLM_API_KEY（按需配置 HTTP_PROXY / GITHUB_PAT / JWT_SECRET）

# 3. 构建并后台启动 MySQL、Qdrant、Backend 与 Frontend
docker compose up -d --build
```

服务启动后：
- 前端工作台入口：`http://localhost:3000`
- 后端健康检查接口：`http://localhost:8080/api/health`
- Qdrant 控制台：`http://localhost:6333/dashboard`

### 5 分钟靶场体验流程
1. 打开 `http://localhost:3000`，使用 `.env` 中的初始管理员账号登录（默认 `admin` / `admin123`，登录后可在右上角菜单修改密码）。
2. 在工作台中央或顶部点击 **导入仓库 -> 内置演示靶场 (LOCAL_DEMO)**，系统自动导入 `examples/demo-spring-boot-app`、同步内置 Issue 并构建双螺旋索引。
3. 在左侧 `Issues` 面板中任选一个缺陷 Issue（如 `#1 优惠券面额大于订单商品总价导致实付金额为负`），点击 **一键修复**。
4. 在中间主区实时观看 SSE 多 Agent 协作时间线与 Docker 沙箱 Maven/JUnit 测试终端输出；点击诊断报告中的源码证据行，即可在 **Monaco Side-by-Side Diff** 中高亮查看修改前后对比。
5. 验证通过后，在右侧栏查看代码审查报告，可直接体验 **基线合并预检 / 推送建 PR** 或 **下载 `.patch` / 复制标准 PR Markdown**；也可进入顶部 **基准评测（`/eval`）** 启动对比实验与消融实验。

---

## 本地源码开发指南

若需在本地 IDE 中调试后端并热更新前端：

```bash
# 1. 仅启动 MySQL 8.0 与 Qdrant
docker compose -f docker-compose.dev.yml up -d

# 2. 启动后端（JDK 21，使用 dev Profile，沙箱采用宿主机 BIND 模式）
cd backend
# 设置环境变量：LLM_API_KEY、SANDBOX_MOUNT_MODE=BIND、SANDBOX_HOST_WORKSPACES、SANDBOX_HOST_M2
mvn spring-boot:run

# 3. 启动前端开发服务器（Vite 5173 代理 /api 到 localhost:8080）
cd ../frontend
pnpm install
pnpm dev
```

前端验证与构建命令：
```bash
cd frontend
pnpm typecheck
pnpm build
```

后端单元测试与打包命令：
```bash
cd backend
mvn clean package
```

---

## 核心环境变量说明（`.env`）

| 变量名 | 默认值 | 说明 |
| --- | --- | --- |
| `LLM_BASE_URL` | `https://generativelanguage.googleapis.com/v1beta/openai/` | OpenAI 兼容模型接口地址，可替换为 OpenAI / DeepSeek / Ollama 地址 |
| `LLM_API_KEY` | 空（必填） | 模型接口访问密钥 |
| `LLM_MODEL_PRO` | `gemini-4-neon` | 主力高精度模型名称（用于核心诊断、规划、修复与审查） |
| `LLM_MODEL_FLASH` | `gemini-4-hydrogen` | 轻量快速模型名称（用于 Code-HyDE 查询改写、词表提炼与低成本档位） |
| `EMBEDDING_MODEL` | `gemini-embedding-2` | 向量嵌入模型名称 |
| `EMBEDDING_DIMENSIONS` | `768` | 向量维度（与 Qdrant 集合维度保持一致） |
| `HTTP_PROXY` / `HTTPS_PROXY` | 空 | 可选代理地址（容器内访问宿主机代理可使用 `http://host.docker.internal:7890`） |
| `INIT_ADMIN_USERNAME` / `INIT_ADMIN_PASSWORD` | `admin` / `admin123` | 首次启动自动引导的初始管理员账号密码 |
| `JWT_SECRET` | 模板占位值 | JWT 签名密钥（生产环境请替换为 256 位随机串） |
| `SETTINGS_AES_KEY` | 模板占位值 | 数据库加密存储 GitHub PAT 的 AES-GCM 密钥（16/24/32 字节 UTF-8） |
| `DEFAULT_DAILY_TOKEN_LIMIT` | `200000` | 普通协作者默认每日 Token 限额（`-1` 为不限；管理员默认不限） |
| `GITHUB_PAT` | 空 | 可选 GitHub Personal Access Token（也可在前端“系统设置”中加密保存） |
| `SANDBOX_IMAGE` | `maven:3.9-eclipse-temurin-21` | 无网测试沙箱 Docker 镜像 |
| `SANDBOX_MOUNT_MODE` | `VOLUME` | 容器部署固定为 `VOLUME`，本地 IDE 运行后端时改为 `BIND` |
| `SANDBOX_MAX_CONCURRENT` / `SANDBOX_TIMEOUT_SECONDS` | `2` / `180` | 沙箱最大并发容器数与单次执行超时秒数 |
| `APP_PORT` / `BACKEND_PORT` | `3000` / `8080` | 前端 Nginx 访问端口与后端直连调试端口 |

---

## 开源基准评测与消融实验（`/eval`）

项目在 [benchmarks/java-maintenance-bench.json](./benchmarks/java-maintenance-bench.json) 中内置了 **32 个 Java 维护评测用例**（覆盖业务边界条件、空指针与异常处理、多文件联动修改、状态流转与权限校验等场景）。管理员可在前端 `/eval` 页面一键无人值守运行 9 组实验模式并自动统计指标：

| 实验模式枚举 | 所属实验组 | 说明 |
| --- | --- | --- |
| `BASELINE_LLM` | 对比基线 1 | 单 LLM 无检索工具单次直接修改，无多 Agent 分工与沙箱迭代修复 |
| `BASELINE_SINGLE_AGENT` | 对比基线 2 | 单 Agent + 基础符号/向量检索单次修改，无规划审查分工与多轮自愈 |
| `OURS` | 完整方案 | Helix 多 Agent 协作 + 四维演进检索 + Code-HyDE 改写 + 自学习词表 + 沙箱多轮闭环 |
| `ABLATION_VECTOR_ONLY` | 消融实验 1 | 仅开启纯向量语义检索（`R2`） |
| `ABLATION_SYMBOL_AST_ONLY` | 消融实验 2 | 仅开启符号关键词与 AST 调用图（`R1 + R3`） |
| `ABLATION_NO_GIT` | 消融实验 3 | 去除 Git 共变热点与历史修复记忆（`R1 + R2 + R3`） |
| `ABLATION_RAW_FOUR_DIM` | 消融实验 4 | 基础四维检索（关闭 Code-HyDE 查询改写与自学习词表注入） |
| `ABLATION_NO_HYDE` | 消融实验 5 | 四维检索 + 自学习词表（关闭 Code-HyDE 查询改写） |
| `ABLATION_NO_GLOSSARY` | 消融实验 6 | 四维检索 + Code-HyDE 查询改写（关闭自学习词表注入） |

自动采集并可视化的核心定量指标包括：**Top-5 缺陷文件命中率**、**沙箱编译通过率**、**单元测试通过率**、**端到端任务完成率**、**平均修复轮次**、**单用例平均 Token 消耗**与**平均耗时**，支持多批次勾选叠加 ECharts 柱状图与雷达图，并一键导出对比 CSV 及 Markdown 表格。

---

## 安全红线与开发规范

- 完整工程约定、Lombok/Javadoc 规范与安全边界详见 [agent.md](./agent.md)。
- 严禁将 `.env`、真实模型 API Key、GitHub PAT 或本地数据库数据卷提交至代码仓库。
- 所有任务修改均在独立隔离分支进行，严禁无人值守向远端主分支静默推送。

---

## 开源协议

本项目基于 [MIT License](./LICENSE) 开源发布。
