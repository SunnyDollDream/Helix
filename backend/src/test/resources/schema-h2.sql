DROP TABLE IF EXISTS eval_case_result;
DROP TABLE IF EXISTS eval_run;
DROP TABLE IF EXISTS task_patch_snapshot;
DROP TABLE IF EXISTS tool_invocation_log;
DROP TABLE IF EXISTS agent_execution_trace;
DROP TABLE IF EXISTS task_event_log;
DROP TABLE IF EXISTS task_comment;
DROP TABLE IF EXISTS repo_keyword_mapping;
DROP TABLE IF EXISTS activity_log;
DROP TABLE IF EXISTS maintenance_task;
DROP TABLE IF EXISTS code_file_evolution;
DROP TABLE IF EXISTS code_git_cochange;
DROP TABLE IF EXISTS code_call_edge;
DROP TABLE IF EXISTS code_symbol_node;
DROP TABLE IF EXISTS repo_issue;
DROP TABLE IF EXISTS code_repository;
DROP TABLE IF EXISTS app_settings;
DROP TABLE IF EXISTS sys_user;

CREATE TABLE sys_user (
    id                 BIGINT PRIMARY KEY AUTO_INCREMENT,
    username           VARCHAR(64)  NOT NULL UNIQUE,
    password_hash      VARCHAR(128) NOT NULL,
    nickname           VARCHAR(64)  NOT NULL,
    role               VARCHAR(16)  NOT NULL DEFAULT 'MEMBER',
    enabled            TINYINT(1)   NOT NULL DEFAULT 1,
    daily_token_limit  BIGINT       NOT NULL DEFAULT 200000,
    quota_reset_at     DATETIME     NULL,
    created_by         BIGINT       NULL,
    created_at         DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at         DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE app_settings (
    setting_key        VARCHAR(64)  PRIMARY KEY,
    setting_value      CLOB         NULL,
    encrypted          TINYINT(1)   NOT NULL DEFAULT 0,
    description        VARCHAR(255) NULL,
    updated_by         BIGINT       NULL,
    updated_at         DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE code_repository (
    id                 BIGINT PRIMARY KEY AUTO_INCREMENT,
    name               VARCHAR(128) NOT NULL,
    platform_type      VARCHAR(32)  NOT NULL DEFAULT 'GITHUB',
    repo_url           VARCHAR(512) NOT NULL,
    owner_name         VARCHAR(128) NULL,
    repo_slug          VARCHAR(128) NULL,
    default_branch     VARCHAR(64)  NOT NULL DEFAULT 'main',
    local_base_path    VARCHAR(512) NOT NULL,
    last_commit_hash   VARCHAR(64)  NULL,
    jdk_version        VARCHAR(32)  NULL,
    build_tool         VARCHAR(32)  NOT NULL DEFAULT 'MAVEN',
    repo_profile_json  CLOB         NULL,
    index_status       VARCHAR(32)  NOT NULL DEFAULT 'PENDING',
    index_error        CLOB         NULL,
    file_count         INT          NOT NULL DEFAULT 0,
    symbol_count       INT          NOT NULL DEFAULT 0,
    indexed_at         DATETIME     NULL,
    created_by         BIGINT       NOT NULL,
    created_at         DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at         DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE repo_issue (
    id                 BIGINT PRIMARY KEY AUTO_INCREMENT,
    repo_id            BIGINT       NOT NULL,
    issue_number       INT          NOT NULL,
    title              VARCHAR(512) NOT NULL,
    body               CLOB         NULL,
    state              VARCHAR(16)  NOT NULL DEFAULT 'open',
    author_login       VARCHAR(128) NULL,
    labels_json        CLOB         NULL,
    comments_json      CLOB         NULL,
    comment_count      INT          NOT NULL DEFAULT 0,
    html_url           VARCHAR(512) NULL,
    issue_updated_at   DATETIME     NULL,
    synced_at          DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uk_repo_issue UNIQUE (repo_id, issue_number)
);

CREATE TABLE code_symbol_node (
    id                 BIGINT PRIMARY KEY AUTO_INCREMENT,
    repo_id            BIGINT       NOT NULL,
    file_path          VARCHAR(512) NOT NULL,
    package_name       VARCHAR(255) NULL,
    class_name         VARCHAR(255) NOT NULL,
    symbol_type        VARCHAR(32)  NOT NULL,
    symbol_name        VARCHAR(255) NOT NULL,
    signature          VARCHAR(512) NULL,
    annotations_json   CLOB         NULL,
    super_types_json   CLOB         NULL,
    start_line         INT          NOT NULL,
    end_line           INT          NOT NULL,
    javadoc_summary    CLOB         NULL,
    is_core_business   TINYINT(1)   NOT NULL DEFAULT 0
);

CREATE TABLE code_call_edge (
    id                 BIGINT PRIMARY KEY AUTO_INCREMENT,
    repo_id            BIGINT       NOT NULL,
    caller_symbol_id   BIGINT       NOT NULL,
    callee_symbol_id   BIGINT       NOT NULL,
    edge_type          VARCHAR(32)  NOT NULL DEFAULT 'DIRECT_CALL'
);

CREATE TABLE code_git_cochange (
    id                 BIGINT PRIMARY KEY AUTO_INCREMENT,
    repo_id            BIGINT       NOT NULL,
    file_a             VARCHAR(512) NOT NULL,
    file_b             VARCHAR(512) NOT NULL,
    cochange_count     INT          NOT NULL DEFAULT 0,
    confidence         DECIMAL(5,4) NOT NULL DEFAULT 0.0000
);

CREATE TABLE code_file_evolution (
    id                 BIGINT PRIMARY KEY AUTO_INCREMENT,
    repo_id            BIGINT       NOT NULL,
    file_path          VARCHAR(512) NOT NULL,
    commit_count       INT          NOT NULL DEFAULT 0,
    bugfix_count       INT          NOT NULL DEFAULT 0,
    hotspot_score      DECIMAL(6,4) NOT NULL DEFAULT 0.0000,
    last_commit_hash   VARCHAR(64)  NULL,
    last_commit_msg    VARCHAR(512) NULL,
    last_modified_at   DATETIME     NULL,
    CONSTRAINT uk_evo_repo_file UNIQUE (repo_id, file_path)
);

CREATE TABLE repo_keyword_mapping (
    id                 BIGINT PRIMARY KEY AUTO_INCREMENT,
    repo_id            BIGINT       NOT NULL,
    keywords_json      CLOB         NOT NULL,
    identifiers_json   CLOB         NOT NULL,
    source_type        VARCHAR(32)  NOT NULL DEFAULT 'AUTO_LEARNED',
    source_task_id     BIGINT       NULL,
    hit_count          INT          NOT NULL DEFAULT 0,
    verified_count     INT          NOT NULL DEFAULT 1,
    created_at         DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at         DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE maintenance_task (
    id                      BIGINT PRIMARY KEY AUTO_INCREMENT,
    repo_id                 BIGINT       NOT NULL,
    parent_task_id          BIGINT       NULL,
    title                   VARCHAR(255) NOT NULL,
    task_type               VARCHAR(32)  NOT NULL,
    description             CLOB         NOT NULL,
    issue_number            INT          NULL,
    issue_url               VARCHAR(512) NULL,
    base_branch             VARCHAR(64)  NOT NULL,
    task_branch             VARCHAR(128) NOT NULL,
    workspace_rel_path      VARCHAR(255) NOT NULL,
    model_preset            VARCHAR(32)  NOT NULL DEFAULT 'PRO',
    require_approval        TINYINT(1)   NOT NULL DEFAULT 0,
    max_repair_rounds       INT          NOT NULL DEFAULT 3,
    current_round           INT          NOT NULL DEFAULT 0,
    status                  VARCHAR(32)  NOT NULL DEFAULT 'CREATED',
    risk_level              VARCHAR(16)  NULL,
    risk_warnings_json      CLOB         NULL,
    diagnosis_json          CLOB         NULL,
    fix_plan_json           CLOB         NULL,
    review_json             CLOB         NULL,
    final_diff              CLOB         NULL,
    pr_url                  VARCHAR(512) NULL,
    pr_number               INT          NULL,
    error_message           CLOB         NULL,
    total_prompt_tokens     BIGINT       NOT NULL DEFAULT 0,
    total_completion_tokens BIGINT       NOT NULL DEFAULT 0,
    total_tokens            BIGINT       NOT NULL DEFAULT 0,
    llm_call_count          INT          NOT NULL DEFAULT 0,
    duration_ms             BIGINT       NOT NULL DEFAULT 0,
    created_by              BIGINT       NOT NULL,
    approved_by             BIGINT       NULL,
    approval_comment        CLOB         NULL,
    approved_at             DATETIME     NULL,
    created_at              DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    started_at              DATETIME     NULL,
    finished_at             DATETIME     NULL,
    updated_at              DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE task_comment (
    id                 BIGINT PRIMARY KEY AUTO_INCREMENT,
    task_id            BIGINT       NOT NULL,
    user_id            BIGINT       NOT NULL,
    content            CLOB         NOT NULL,
    created_at         DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE task_event_log (
    id                 BIGINT PRIMARY KEY AUTO_INCREMENT,
    task_id            BIGINT       NOT NULL,
    event_type         VARCHAR(64)  NOT NULL,
    payload_json       CLOB         NOT NULL,
    created_at         DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE agent_execution_trace (
    id                 BIGINT PRIMARY KEY AUTO_INCREMENT,
    task_id            BIGINT       NOT NULL,
    user_id            BIGINT       NOT NULL,
    step_order         INT          NOT NULL,
    round_no           INT          NOT NULL DEFAULT 0,
    agent_role         VARCHAR(32)  NOT NULL,
    model_name         VARCHAR(128) NOT NULL,
    prompt_summary     CLOB         NULL,
    output_json        CLOB         NULL,
    prompt_tokens      INT          NOT NULL DEFAULT 0,
    completion_tokens  INT          NOT NULL DEFAULT 0,
    total_tokens       INT          NOT NULL DEFAULT 0,
    latency_ms         BIGINT       NOT NULL DEFAULT 0,
    success            TINYINT(1)   NOT NULL DEFAULT 1,
    error_message      CLOB         NULL,
    created_at         DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE tool_invocation_log (
    id                 BIGINT PRIMARY KEY AUTO_INCREMENT,
    task_id            BIGINT       NOT NULL,
    trace_id           BIGINT       NULL,
    agent_role         VARCHAR(32)  NOT NULL,
    tool_name          VARCHAR(64)  NOT NULL,
    args_json          CLOB         NULL,
    result_summary     CLOB         NULL,
    success            TINYINT(1)   NOT NULL DEFAULT 1,
    latency_ms         BIGINT       NOT NULL DEFAULT 0,
    created_at         DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE task_patch_snapshot (
    id                 BIGINT PRIMARY KEY AUTO_INCREMENT,
    task_id            BIGINT       NOT NULL,
    round_no           INT          NOT NULL,
    diff_content       CLOB         NULL,
    changed_files_json CLOB         NULL,
    compile_passed     TINYINT(1)   NOT NULL DEFAULT 0,
    tests_run          INT          NOT NULL DEFAULT 0,
    tests_passed       INT          NOT NULL DEFAULT 0,
    tests_failed       INT          NOT NULL DEFAULT 0,
    test_report_json   CLOB         NULL,
    sandbox_log_tail   CLOB         NULL,
    created_at         DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE activity_log (
    id                 BIGINT PRIMARY KEY AUTO_INCREMENT,
    user_id            BIGINT       NOT NULL,
    action_type        VARCHAR(64)  NOT NULL,
    repo_id            BIGINT       NULL,
    task_id            BIGINT       NULL,
    issue_number       INT          NULL,
    summary            VARCHAR(512) NOT NULL,
    detail_json        CLOB         NULL,
    created_at         DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE eval_run (
    id                 BIGINT PRIMARY KEY AUTO_INCREMENT,
    name               VARCHAR(128) NOT NULL,
    dataset_path       VARCHAR(255) NOT NULL,
    experiment_mode    VARCHAR(32)  NOT NULL,
    model_preset       VARCHAR(32)  NOT NULL DEFAULT 'PRO',
    status             VARCHAR(32)  NOT NULL DEFAULT 'RUNNING',
    total_cases        INT          NOT NULL DEFAULT 0,
    completed_cases    INT          NOT NULL DEFAULT 0,
    summary_json       CLOB         NULL,
    triggered_by       BIGINT       NOT NULL,
    started_at         DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    finished_at        DATETIME     NULL
);

CREATE TABLE eval_case_result (
    id                 BIGINT PRIMARY KEY AUTO_INCREMENT,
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
    detail_json        CLOB         NULL
);
