package com.sunnydoll.helix.pojo.model.resultEnum;

/**
 * 代码仓库 AST / Git 演进 / 向量索引状态枚举。
 */
public enum RepoIndexStatusEnum {
    /** 已导入，尚未开始构建索引 */
    PENDING,
    /** 正在构建 AST 符号图、演进历史与向量索引 */
    INDEXING,
    /** 索引已就绪，可用于混合检索 */
    READY,
    /** 索引构建失败 */
    FAILED
}
