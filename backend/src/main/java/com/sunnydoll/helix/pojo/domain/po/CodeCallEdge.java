package com.sunnydoll.helix.pojo.domain.po;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

/**
 * 轻量静态方法调用关系边实体（对应 {@code code_call_edge} 表）。
 */
@Data
@TableName("code_call_edge")
public class CodeCallEdge {

    /** 调用边主键 ID */
    @TableId(type = IdType.AUTO)
    private Long id;

    /** 所属代码仓库 ID */
    private Long repoId;

    /** 调用方符号节点 ID（对应 {@code code_symbol_node.id}） */
    private Long callerSymbolId;

    /** 被调用方符号节点 ID（对应 {@code code_symbol_node.id}） */
    private Long calleeSymbolId;

    /** 调用边类型（DIRECT_CALL 直接调用 / IMPL_DISPATCH 接口单实现派发） */
    private String edgeType;
}
