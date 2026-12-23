package com.sunnydoll.helix.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.sunnydoll.helix.pojo.domain.po.CodeFileEvolution;
import org.apache.ibatis.annotations.Mapper;

/**
 * Git 文件演进热度表（{@code code_file_evolution}）数据库访问接口。
 */
@Mapper
public interface CodeFileEvolutionMapper extends BaseMapper<CodeFileEvolution> {
}
