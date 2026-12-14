package com.sunnydoll.helix.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.sunnydoll.helix.pojo.domain.po.IssueTaskRow;
import com.sunnydoll.helix.pojo.domain.po.RepoIssue;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

public interface RepoIssueMapper extends BaseMapper<RepoIssue> {

    @Select("""
            SELECT t.issue_number AS issueNumber,
                   t.id AS taskId,
                   t.status AS status,
                   t.created_by AS ownerUserId,
                   u.nickname AS ownerNickname,
                   t.pr_url AS prUrl,
                   t.updated_at AS updatedAt
            FROM maintenance_task t
            LEFT JOIN sys_user u ON t.created_by = u.id
            WHERE t.repo_id = #{repoId}
              AND t.issue_number IS NOT NULL
            ORDER BY t.id DESC
            """)
    List<IssueTaskRow> listIssueTasks(@Param("repoId") Long repoId);
}
