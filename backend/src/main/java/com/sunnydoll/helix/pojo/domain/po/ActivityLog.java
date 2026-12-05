package com.sunnydoll.helix.pojo.domain.po;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("activity_log")
public class ActivityLog {

    @TableId(type = IdType.AUTO)
    private Long id;
    private Long userId;
    private String actionType;
    private Long repoId;
    private Long taskId;
    private Integer issueNumber;
    private String summary;
    private String detailJson;
    private LocalDateTime createdAt;
}
