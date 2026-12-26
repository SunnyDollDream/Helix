-- =====================================================================
-- Helix Flyway Migration V2:
-- 1) Add parent_task_id on maintenance_task for CONFLICT_RESOLVE child tasks
-- 2) Create repo_keyword_mapping for self-evolving repo keyword-to-identifier glossary
-- =====================================================================

ALTER TABLE maintenance_task
    ADD COLUMN parent_task_id BIGINT NULL COMMENT '源任务 ID（如 CONFLICT_RESOLVE 关联原修复任务）' AFTER repo_id;

CREATE TABLE repo_keyword_mapping (
    id                 BIGINT       PRIMARY KEY AUTO_INCREMENT,
    repo_id            BIGINT       NOT NULL COMMENT '所属代码仓库 ID',
    keywords_json      JSON         NOT NULL COMMENT '同义业务关键词列表（长度>=2，单簇上限15个，如 ["围栏","栅栏","边界"]）',
    identifiers_json   JSON         NOT NULL COMMENT '强相关代码标识符列表（单簇上限15个，如 ["Fence","Distance","isPointInPolygon"]）',
    source_type        VARCHAR(32)  NOT NULL DEFAULT 'AUTO_LEARNED' COMMENT 'AUTO_LEARNED（验证通过自动提炼）/ MANUAL（人工维护）',
    source_task_id     BIGINT       NULL COMMENT '最近一次贡献该词簇的已完成任务 ID',
    hit_count          INT          NOT NULL DEFAULT 0 COMMENT '检索阶段命中注入累计次数',
    verified_count     INT          NOT NULL DEFAULT 1 COMMENT '经沙箱验证任务确认或人工确认累计次数',
    created_at         DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at         DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    INDEX idx_kw_repo_verified (repo_id, verified_count DESC, hit_count DESC)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
