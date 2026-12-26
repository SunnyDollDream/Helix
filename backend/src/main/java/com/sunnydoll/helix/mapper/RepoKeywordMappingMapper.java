package com.sunnydoll.helix.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.sunnydoll.helix.pojo.domain.po.RepoKeywordMapping;
import org.apache.ibatis.annotations.Mapper;

/**
 * 仓库自学习业务关键词—代码标识符映射表 Mapper。
 */
@Mapper
public interface RepoKeywordMappingMapper extends BaseMapper<RepoKeywordMapping> {
}
