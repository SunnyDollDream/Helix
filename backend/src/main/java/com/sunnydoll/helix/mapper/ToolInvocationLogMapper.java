package com.sunnydoll.helix.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.sunnydoll.helix.pojo.domain.po.ToolInvocationLog;
import org.apache.ibatis.annotations.Mapper;

/**
 * 受限工具调用审计表 Mapper。
 */
@Mapper
public interface ToolInvocationLogMapper extends BaseMapper<ToolInvocationLog> {
}
