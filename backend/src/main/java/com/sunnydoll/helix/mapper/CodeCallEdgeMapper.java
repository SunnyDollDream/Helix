package com.sunnydoll.helix.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.sunnydoll.helix.pojo.domain.po.CodeCallEdge;
import org.apache.ibatis.annotations.Mapper;

/**
 * 静态调用关系边表（{@code code_call_edge}）数据库访问接口。
 */
@Mapper
public interface CodeCallEdgeMapper extends BaseMapper<CodeCallEdge> {
}
