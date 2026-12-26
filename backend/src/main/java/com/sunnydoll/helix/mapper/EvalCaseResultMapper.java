package com.sunnydoll.helix.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.sunnydoll.helix.pojo.domain.po.EvalCaseResult;
import org.apache.ibatis.annotations.Mapper;

/**
 * 基准评测单用例结果表（{@code eval_case_result}）MyBatis-Plus 数据访问接口。
 */
@Mapper
public interface EvalCaseResultMapper extends BaseMapper<EvalCaseResult> {
}
