# Helix

> 面向小型 Java 团队的开源自托管多 Agent 代码维护、自动修复与测试验证工作台

Helix 基于 **Spring Boot 4 + Spring AI 2.0 + MySQL 8.0 + Qdrant + Vue 3** 构建，聚焦真实 Java（Maven）代码仓库，将 **静态 AST 符号调用图** 与 **Git 演进历史知识（共变关系图、缺陷热点、历史修复案例记忆、`git blame` 回归溯源）** 融为双螺旋检索上下文，通过确定性任务状态机与受限 Docker 无网沙箱完成 **Issue 一键触发 → 根因诊断 → 方案规划 → 代码修改与单测 → 沙箱自动修复闭环 → 独立代码审查 → 推送创建 PR** 全流程。

---

## 核心特性

- **Issue 一键驱动与团队防撞车**：同步 GitHub 仓库 Issue（内置离线演示靶场），列表实时展示协作者处理状态徽章，一键创建隔离分支启动修复流程。
- **双螺旋代码理解（AST + Git 演进挖掘）**：结合 JavaParser 轻量符号/Spring 注入调用图、Qdrant 核心业务向量检索，以及 JGit 挖掘的文件共变图、缺陷热点、`git blame` 溯源与历史 Fix 经验记忆（Commit-as-Memory）。
- **确定性状态机 + 4 个高内聚 Spring AI 2.0 Agent**：诊断分析、方案规划、实现与修复、独立代码审查角色隔离与最小工具授权，配 `replace_code` 锚点匹配与写入后 JavaParser 瞬时语法快检。
- **跨平台 Docker 无网沙箱**：通过 Docker 命名卷屏蔽 Windows/macOS/Linux 宿主机路径差异，`networkMode=none` 离线执行分级 Maven 单测（`test-compile` → 定向单测 → 全量回归）并自动迭代修复。
- **演进感知风险门禁与直接交付**：综合静态规则、文件缺陷热点与 Git 共变遗漏自动评定风险并触发人工审批；验证通过后支持一键推送分支创建规范 PR（同时提供下载 `.patch` 与一键复制标准 PR 说明作为兜底）。
- **小团队安全协作与全链路可观测**：关闭公开注册，由 Admin 分配协作者账号并按每日 Token 额度管控（任务结束后结算，超额需管理员重置）；基于 Spring AI `CallAdvisor` 采集全链路 Trace，内置 `benchmarks/` 对比评测框架。

---

## 快速开始（Quick Start）

### 前置依赖
- Docker & Docker Compose
- Gemini API Key（默认使用 **Gemini 4 Neon / Gemini 4 Hydrogen / `gemini-embedding-2`**，亦可切换为 OpenAI / DeepSeek / 本地 Ollama）

### 一键部署
```bash
cp .env.example .env
# 编辑 .env 填入 LLM_API_KEY（及可选代理 HTTP_PROXY / GITHUB_PAT）
docker compose up -d
```

启动完成后访问 `http://localhost:3000`，使用 `.env` 中配置的初始管理员账号（默认 `admin` / `admin123`）登录，导入内置演示靶场即可 5 分钟跑通首个 Issue 自动修复闭环。

---

## 开发与协作规范
- [agent.md](./agent.md)
