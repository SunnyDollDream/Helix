package com.sunnydoll.helix.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.sunnydoll.helix.pojo.domain.po.EvalRun;
import org.apache.ibatis.annotations.Mapper;

/**
 * 基准评测运行批次表（{@code eval_run}）MyBatis-Plus 数据访问接口。
 */
@Mapper
public interface EvalRunMapper extends BaseMapper<EvalRun> {
}
