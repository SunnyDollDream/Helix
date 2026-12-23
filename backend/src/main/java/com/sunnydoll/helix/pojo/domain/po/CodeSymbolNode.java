package com.sunnydoll.helix.pojo.domain.po;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

/**
 * JavaParser 提取的轻量 AST 代码符号节点实体（对应 {@code code_symbol_node} 表）。
 */
@Data
@TableName("code_symbol_node")
public class CodeSymbolNode {

    /** 符号主键 ID */
    @TableId(type = IdType.AUTO)
    private Long id;

    /** 所属代码仓库 ID */
    private Long repoId;

    /** 符号所在文件的仓库内相对路径（统一正斜杠） */
    private String filePath;

    /** 所在 Java 包名 */
    private String packageName;

    /** 所属类/接口/枚举/记录体简单名 */
    private String className;

    /** 符号类型（CLASS / INTERFACE / ENUM / RECORD / METHOD / FIELD） */
    private String symbolType;

    /** 符号名称（类名、方法名或字段名） */
    private String symbolName;

    /** 符号签名（类全限定名、方法参数签名或字段类型名） */
    private String signature;

    /** 符号上标注的注解名称列表 JSON */
    private String annotationsJson;

    /** 类或接口继承/实现的父类型名称列表 JSON */
    private String superTypesJson;

    /** 符号在源码文件中的起始行号（1-based） */
    private Integer startLine;

    /** 符号在源码文件中的结束行号（1-based） */
    private Integer endLine;

    /** 提取的 Javadoc 摘要文本 */
    private String javadocSummary;

    /** 是否为核心业务方法（入选 Qdrant {@code code_chunks} 向量化） */
    private Boolean isCoreBusiness;
}
