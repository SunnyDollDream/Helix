-- =====================================================================
-- Helix Core Schema (MySQL 8.0+, utf8mb4)
-- Flyway Migration V1: Initial Schema & Default Settings
-- =====================================================================

-- 1. 用户账号与每日 Token 额度表（关闭公开注册，由 Admin 创建分配）
CREATE TABLE sys_user (
    id                 BIGINT       PRIMARY KEY AUTO_INCREMENT,
    username           VARCHAR(64)  NOT NULL UNIQUE,
    password_hash      VARCHAR(128) NOT NULL,
    nickname           VARCHAR(64)  NOT NULL,
    role               VARCHAR(16)  NOT NULL DEFAULT 'MEMBER' COMMENT 'ADMIN / MEMBER',
    enabled            TINYINT(1)   NOT NULL DEFAULT 1,
    daily_token_limit  BIGINT       NOT NULL DEFAULT 200000 COMMENT '-1 表示不限',
    quota_reset_at     DATETIME     NULL COMMENT '管理员最近一次手动重置今日额度时间',
    created_by         BIGINT       NULL,
    created_at         DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at         DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    INDEX idx_user_role (role)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- 2. 全局运行时配置表（覆盖 .env 默认项）
CREATE TABLE app_settings (
    setting_key        VARCHAR(64)  PRIMARY KEY,
    setting_value      TEXT         NULL,
    encrypted          TINYINT(1)   NOT NULL DEFAULT 0 COMMENT '敏感配置如 GitHub PAT 采用 AES-GCM 加密',
    description        VARCHAR(255) NULL,
    updated_by         BIGINT       NULL,
    updated_at         DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- 3. 代码仓库主表
CREATE TABLE code_repository (
    id                 BIGINT       PRIMARY KEY AUTO_INCREMENT,
    name               VARCHAR(128) NOT NULL,
    platform_type      VARCHAR(32)  NOT NULL DEFAULT 'GITHUB' COMMENT 'GITHUB / LOCAL_DEMO / GITLAB / GITEE',
    repo_url           VARCHAR(512) NOT NULL,
    owner_name         VARCHAR(128) NULL,
    repo_slug          VARCHAR(128) NULL,
    default_branch     VARCHAR(64)  NOT NULL DEFAULT 'main',
    local_base_path    VARCHAR(512) NOT NULL COMMENT '基础镜像仓库路径',
    last_commit_hash   VARCHAR(64)  NULL,
    jdk_version        VARCHAR(32)  NULL,
    build_tool         VARCHAR(32)  NOT NULL DEFAULT 'MAVEN',
    repo_profile_json  JSON         NULL COMMENT '仓库结构摘要 RepoProfile',
    index_status       VARCHAR(32)  NOT NULL DEFAULT 'PENDING' COMMENT 'PENDING / INDEXING / READY / FAILED',
    index_error        TEXT         NULL,
    file_count         INT          NOT NULL DEFAULT 0,
    symbol_count       INT          NOT NULL DEFAULT 0,
    indexed_at         DATETIME     NULL,
    created_by         BIGINT       NOT NULL,
    created_at         DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at         DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    INDEX idx_repo_status (index_status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- 4. Git 仓库 Issue 缓存表
CREATE TABLE repo_issue (
    id                 BIGINT       PRIMARY KEY AUTO_INCREMENT,
    repo_id            BIGINT       NOT NULL,
    issue_number       INT          NOT NULL,
    title              VARCHAR(512) NOT NULL,
    body               MEDIUMTEXT   NULL,
    state              VARCHAR(16)  NOT NULL DEFAULT 'open' COMMENT 'open / closed',
    author_login       VARCHAR(128) NULL,
    labels_json        JSON         NULL,
    comments_json      JSON         NULL COMMENT '前 N 条关键评论摘要',
    comment_count      INT          NOT NULL DEFAULT 0,
    html_url           VARCHAR(512) NULL,
    issue_updated_at   DATETIME     NULL,
    synced_at          DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE KEY uk_repo_issue (repo_id, issue_number),
    INDEX idx_issue_state (repo_id, state)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- 5. JavaParser AST 符号节点表
CREATE TABLE code_symbol_node (
    id                 BIGINT       PRIMARY KEY AUTO_INCREMENT,
    repo_id            BIGINT       NOT NULL,
    file_path          VARCHAR(512) NOT NULL,
    package_name       VARCHAR(255) NULL,
    class_name         VARCHAR(255) NOT NULL,
    symbol_type        VARCHAR(32)  NOT NULL COMMENT 'CLASS / INTERFACE / ENUM / METHOD / FIELD',
    symbol_name        VARCHAR(255) NOT NULL,
    signature          VARCHAR(512) NULL,
    annotations_json   JSON         NULL,
    super_types_json   JSON         NULL COMMENT 'extends / implements',
    start_line         INT          NOT NULL,
    end_line           INT          NOT NULL,
    javadoc_summary    TEXT         NULL,
    is_core_business   TINYINT(1)   NOT NULL DEFAULT 0 COMMENT '是否已入选 Qdrant 向量化',
    INDEX idx_sym_repo_file (repo_id, file_path(255)),
    INDEX idx_sym_repo_name (repo_id, symbol_name),
    INDEX idx_sym_repo_class (repo_id, class_name)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- 6. 轻量静态调用关系边表
CREATE TABLE code_call_edge (
    id                 BIGINT       PRIMARY KEY AUTO_INCREMENT,
    repo_id            BIGINT       NOT NULL,
    caller_symbol_id   BIGINT       NOT NULL,
    callee_symbol_id   BIGINT       NOT NULL,
    edge_type          VARCHAR(32)  NOT NULL DEFAULT 'DIRECT_CALL' COMMENT 'DIRECT_CALL / IMPL_DISPATCH',
    INDEX idx_edge_caller (repo_id, caller_symbol_id),
    INDEX idx_edge_callee (repo_id, callee_symbol_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- 7. Git 历史共变关系表
CREATE TABLE code_git_cochange (
    id                 BIGINT       PRIMARY KEY AUTO_INCREMENT,
    repo_id            BIGINT       NOT NULL,
    file_a             VARCHAR(512) NOT NULL,
    file_b             VARCHAR(512) NOT NULL,
    cochange_count     INT          NOT NULL DEFAULT 0,
    confidence         DECIMAL(5,4) NOT NULL DEFAULT 0.0000 COMMENT 'P(B|A) = cochange / commit_count(A)',
    INDEX idx_cochange_a (repo_id, file_a(255), confidence DESC)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- 8. Git 文件演进热度表
CREATE TABLE code_file_evolution (
    id                 BIGINT       PRIMARY KEY AUTO_INCREMENT,
    repo_id            BIGINT       NOT NULL,
    file_path          VARCHAR(512) NOT NULL,
    commit_count       INT          NOT NULL DEFAULT 0,
    bugfix_count       INT          NOT NULL DEFAULT 0,
    hotspot_score      DECIMAL(6,4) NOT NULL DEFAULT 0.0000,
    last_commit_hash   VARCHAR(64)  NULL,
    last_commit_msg    VARCHAR(512) NULL,
    last_modified_at   DATETIME     NULL,
    UNIQUE KEY uk_evo_repo_file (repo_id, file_path(255)),
    INDEX idx_evo_hotspot (repo_id, hotspot_score DESC)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- 9. 维护任务主表
CREATE TABLE maintenance_task (
    id                      BIGINT       PRIMARY KEY AUTO_INCREMENT,
    repo_id                 BIGINT       NOT NULL,
    title                   VARCHAR(255) NOT NULL,
    task_type               VARCHAR(32)  NOT NULL COMMENT 'DIAGNOSE_ONLY / TEST_GEN / AUTO_REPAIR',
    description             MEDIUMTEXT   NOT NULL,
    issue_number            INT          NULL,
    issue_url               VARCHAR(512) NULL,
    base_branch             VARCHAR(64)  NOT NULL,
    task_branch             VARCHAR(128) NOT NULL,
    workspace_rel_path      VARCHAR(255) NOT NULL COMMENT '命名卷内相对路径 task-{id}',
    model_preset            VARCHAR(32)  NOT NULL DEFAULT 'PRO' COMMENT 'PRO (Gemini 4 Neon) / FLASH (Gemini 4 Hydrogen)',
    require_approval        TINYINT(1)   NOT NULL DEFAULT 0 COMMENT '用户是否强制开启修改前确认',
    max_repair_rounds       INT          NOT NULL DEFAULT 3,
    current_round           INT          NOT NULL DEFAULT 0,
    status                  VARCHAR(32)  NOT NULL DEFAULT 'CREATED',
    risk_level              VARCHAR(16)  NULL COMMENT 'LOW / MEDIUM / HIGH',
    risk_warnings_json      JSON         NULL,
    diagnosis_json          JSON         NULL,
    fix_plan_json           JSON         NULL,
    review_json             JSON         NULL,
    final_diff              MEDIUMTEXT   NULL,
    pr_url                  VARCHAR(512) NULL,
    pr_number               INT          NULL,
    error_message           TEXT         NULL,
    total_prompt_tokens     BIGINT       NOT NULL DEFAULT 0,
    total_completion_tokens BIGINT       NOT NULL DEFAULT 0,
    total_tokens            BIGINT       NOT NULL DEFAULT 0,
    llm_call_count          INT          NOT NULL DEFAULT 0,
    duration_ms             BIGINT       NOT NULL DEFAULT 0,
    created_by              BIGINT       NOT NULL,
    approved_by             BIGINT       NULL,
    approval_comment        TEXT         NULL,
    approved_at             DATETIME     NULL,
    created_at              DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    started_at              DATETIME     NULL,
    finished_at             DATETIME     NULL,
    updated_at              DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    INDEX idx_task_repo_status (repo_id, status),
    INDEX idx_task_repo_issue (repo_id, issue_number, status),
    INDEX idx_task_user_finish (created_by, status, finished_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- 10. 任务级协作评审留言表
CREATE TABLE task_comment (
    id                 BIGINT       PRIMARY KEY AUTO_INCREMENT,
    task_id            BIGINT       NOT NULL,
    user_id            BIGINT       NOT NULL,
    content            TEXT         NOT NULL,
    created_at         DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    INDEX idx_comment_task (task_id, created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- 11. 持久化 SSE 事件流表（支持多人围观与断线重放）
CREATE TABLE task_event_log (
    id                 BIGINT       PRIMARY KEY AUTO_INCREMENT,
    task_id            BIGINT       NOT NULL,
    event_type         VARCHAR(64)  NOT NULL COMMENT 'STATE_CHANGED / AGENT_STARTED / TOOL_CALLED / SANDBOX_LOG / DIFF_UPDATED 等',
    payload_json       JSON         NOT NULL,
    created_at         DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    INDEX idx_event_task_id (task_id, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- 12. Agent 调用执行轨迹表（Spring AI CallAdvisor 采集）
CREATE TABLE agent_execution_trace (
    id                 BIGINT       PRIMARY KEY AUTO_INCREMENT,
    task_id            BIGINT       NOT NULL,
    user_id            BIGINT       NOT NULL,
    step_order         INT          NOT NULL,
    round_no           INT          NOT NULL DEFAULT 0,
    agent_role         VARCHAR(32)  NOT NULL COMMENT 'DIAGNOSIS / PLANNER / CODER_REPAIR / REVIEWER',
    model_name         VARCHAR(128) NOT NULL,
    prompt_summary     MEDIUMTEXT   NULL,
    output_json        MEDIUMTEXT   NULL,
    prompt_tokens      INT          NOT NULL DEFAULT 0,
    completion_tokens  INT          NOT NULL DEFAULT 0,
    total_tokens       INT          NOT NULL DEFAULT 0,
    latency_ms         BIGINT       NOT NULL DEFAULT 0,
    success            TINYINT(1)   NOT NULL DEFAULT 1,
    error_message      TEXT         NULL,
    created_at         DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    INDEX idx_trace_task (task_id, step_order),
    INDEX idx_trace_user_time (user_id, created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- 13. 受限工具调用审计表
CREATE TABLE tool_invocation_log (
    id                 BIGINT       PRIMARY KEY AUTO_INCREMENT,
    task_id            BIGINT       NOT NULL,
    trace_id           BIGINT       NULL,
    agent_role         VARCHAR(32)  NOT NULL,
    tool_name          VARCHAR(64)  NOT NULL,
    args_json          JSON         NULL,
    result_summary     MEDIUMTEXT   NULL,
    success            TINYINT(1)   NOT NULL DEFAULT 1,
    latency_ms         BIGINT       NOT NULL DEFAULT 0,
    created_at         DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    INDEX idx_tool_task (task_id, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- 14. 每轮修改/修复补丁与沙箱验证快照表
CREATE TABLE task_patch_snapshot (
    id                 BIGINT       PRIMARY KEY AUTO_INCREMENT,
    task_id            BIGINT       NOT NULL,
    round_no           INT          NOT NULL,
    diff_content       MEDIUMTEXT   NULL,
    changed_files_json JSON         NULL,
    compile_passed     TINYINT(1)   NOT NULL DEFAULT 0,
    tests_run          INT          NOT NULL DEFAULT 0,
    tests_passed       INT          NOT NULL DEFAULT 0,
    tests_failed       INT          NOT NULL DEFAULT 0,
    test_report_json   JSON         NULL,
    sandbox_log_tail   MEDIUMTEXT   NULL,
    created_at         DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    INDEX idx_patch_task_round (task_id, round_no)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- 15. 团队操作动态审计表
CREATE TABLE activity_log (
    id                 BIGINT       PRIMARY KEY AUTO_INCREMENT,
    user_id            BIGINT       NOT NULL,
    action_type        VARCHAR(64)  NOT NULL,
    repo_id            BIGINT       NULL,
    task_id            BIGINT       NULL,
    issue_number       INT          NULL,
    summary            VARCHAR(512) NOT NULL,
    detail_json        JSON         NULL,
    created_at         DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    INDEX idx_act_time (created_at DESC),
    INDEX idx_act_user (user_id, created_at DESC),
    INDEX idx_act_repo (repo_id, created_at DESC)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- 16. 开源基准评测批次与结果表
CREATE TABLE eval_run (
    id                 BIGINT       PRIMARY KEY AUTO_INCREMENT,
    name               VARCHAR(128) NOT NULL,
    dataset_path       VARCHAR(255) NOT NULL,
    experiment_mode    VARCHAR(32)  NOT NULL COMMENT 'BASELINE_LLM / BASELINE_SINGLE_AGENT / OURS / ABLATION_*',
    model_preset       VARCHAR(32)  NOT NULL DEFAULT 'PRO',
    status             VARCHAR(32)  NOT NULL DEFAULT 'RUNNING' COMMENT 'RUNNING / COMPLETED / FAILED',
    total_cases        INT          NOT NULL DEFAULT 0,
    completed_cases    INT          NOT NULL DEFAULT 0,
    summary_json       JSON         NULL COMMENT '聚合指标：Top-K命中率/编译率/通过率/平均Token/耗时',
    triggered_by       BIGINT       NOT NULL,
    started_at         DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    finished_at        DATETIME     NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE eval_case_result (
    id                 BIGINT       PRIMARY KEY AUTO_INCREMENT,
    eval_run_id        BIGINT       NOT NULL,
    case_id            VARCHAR(64)  NOT NULL,
    task_id            BIGINT       NULL,
    file_hit_top5      TINYINT(1)   NOT NULL DEFAULT 0,
    compile_passed     TINYINT(1)   NOT NULL DEFAULT 0,
    tests_passed       TINYINT(1)   NOT NULL DEFAULT 0,
    task_completed     TINYINT(1)   NOT NULL DEFAULT 0,
    repair_rounds      INT          NOT NULL DEFAULT 0,
    total_tokens       BIGINT       NOT NULL DEFAULT 0,
    duration_ms        BIGINT       NOT NULL DEFAULT 0,
    detail_json        JSON         NULL,
    INDEX idx_eval_case_run (eval_run_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- 默认运行时全局配置种子数据
INSERT INTO app_settings (setting_key, setting_value, encrypted, description) VALUES
('default_model_preset', 'PRO', 0, '默认模型预设（PRO: Gemini 4 Neon / FLASH: Gemini 4 Hydrogen）'),
('default_max_repair_rounds', '3', 0, '单任务默认最大自动修复轮次'),
('max_llm_calls_per_task', '25', 0, '单任务最大 LLM 调用总次数硬熔断上限'),
('risk_file_threshold', '3', 0, '静态高风险修改文件数阈值'),
('risk_cochange_confidence', '0.70', 0, 'Git 共变遗漏预警置信度阈值'),
('default_daily_token_limit', '200000', 0, '新建普通成员默认每日 Token 配额上限'),
('git_history_scan_limit', '300', 0, '仓库索引时扫描的最近 Git 提交数量');
