package com.sunnydoll.helix.pojo.model.result.activity;

import java.time.LocalDateTime;

public record ActivityItemResult(
        Long id,
        Long userId,
        String username,
        String nickname,
        String actionType,
        Long repoId,
        Long taskId,
        Integer issueNumber,
        String summary,
        String detailJson,
        LocalDateTime createdAt
) {
}
