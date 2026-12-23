package com.sunnydoll.helix.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.sunnydoll.helix.pojo.domain.po.CodeGitCochange;
import org.apache.ibatis.annotations.Mapper;

/**
 * Git 文件共变关系表（{@code code_git_cochange}）数据库访问接口。
 */
@Mapper
public interface CodeGitCochangeMapper extends BaseMapper<CodeGitCochange> {
}
