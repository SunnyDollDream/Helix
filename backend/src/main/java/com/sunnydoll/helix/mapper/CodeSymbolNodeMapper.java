package com.sunnydoll.helix.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.sunnydoll.helix.pojo.domain.po.CodeSymbolNode;
import org.apache.ibatis.annotations.Mapper;

/**
 * AST 代码符号节点表（{@code code_symbol_node}）数据库访问接口。
 */
@Mapper
public interface CodeSymbolNodeMapper extends BaseMapper<CodeSymbolNode> {
}
