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

CREATE TABLE maintenance_task (
    id                      BIGINT PRIMARY KEY AUTO_INCREMENT,
    repo_id                 BIGINT       NOT NULL,
    title                   VARCHAR(255) NOT NULL,
    task_type               VARCHAR(32)  NOT NULL,
    description             CLOB         NOT NULL,
    issue_number            INT          NULL,
    issue_url               VARCHAR(512) NULL,
    base_branch             VARCHAR(64)  NOT NULL,
    task_branch             VARCHAR(128) NOT NULL,
    workspace_rel_path      VARCHAR(255) NOT NULL,
    status                  VARCHAR(32)  NOT NULL DEFAULT 'CREATED',
    pr_url                  VARCHAR(512) NULL,
    total_tokens            BIGINT       NOT NULL DEFAULT 0,
    created_by              BIGINT       NOT NULL,
    finished_at             DATETIME     NULL,
    created_at              DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at              DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP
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
