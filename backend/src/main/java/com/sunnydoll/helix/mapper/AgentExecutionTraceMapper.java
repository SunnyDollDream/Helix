package com.sunnydoll.helix.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.sunnydoll.helix.pojo.domain.po.AgentExecutionTrace;
import org.apache.ibatis.annotations.Mapper;

/**
 * Agent 执行轨迹表 Mapper。
 */
@Mapper
public interface AgentExecutionTraceMapper extends BaseMapper<AgentExecutionTrace> {
}
