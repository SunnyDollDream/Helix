DROP TABLE IF EXISTS activity_log;
DROP TABLE IF EXISTS maintenance_task;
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

CREATE TABLE maintenance_task (
    id                      BIGINT PRIMARY KEY AUTO_INCREMENT,
    repo_id                 BIGINT       NOT NULL,
    title                   VARCHAR(255) NOT NULL,
    task_type               VARCHAR(32)  NOT NULL,
    description             CLOB         NOT NULL,
    base_branch             VARCHAR(64)  NOT NULL,
    task_branch             VARCHAR(128) NOT NULL,
    workspace_rel_path      VARCHAR(255) NOT NULL,
    status                  VARCHAR(32)  NOT NULL DEFAULT 'CREATED',
    total_tokens            BIGINT       NOT NULL DEFAULT 0,
    created_by              BIGINT       NOT NULL,
    finished_at             DATETIME     NULL,
    created_at              DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP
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
