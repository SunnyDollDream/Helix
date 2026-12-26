package com.sunnydoll.helix.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.sunnydoll.helix.pojo.domain.po.TaskEventLog;
import org.apache.ibatis.annotations.Mapper;

/**
 * 持久化 SSE 事件日志表 Mapper。
 */
@Mapper
public interface TaskEventLogMapper extends BaseMapper<TaskEventLog> {
}
