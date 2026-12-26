package com.sunnydoll.helix.service;

import com.sunnydoll.helix.pojo.domain.contract.AgentExecutionContext;
import com.sunnydoll.helix.pojo.domain.contract.QueryRewriteResult;
import com.sunnydoll.helix.pojo.domain.contract.RetrievalChannels;

/**
 * 面向代码语义的 Code-HyDE 查询改写服务接口（集成仓库自学习关键词映射表与快模型结构化扩展）。
 */
public interface QueryRewriteService {

    /**
     * 执行双路查询增强：先查仓库关键词映射表做确定性标识符注入，再按开关与模型可用性调用快速模型生成
     * 双语代码语义描述、候选标识符、2~3 条缺陷模式假设及 5~15 行假想 Java 代码片段（Code-HyDE）。
     *
     * @param repoId      目标仓库 ID
     * @param query       原始自然语言查询或 Issue 描述
     * @param channels    检索通道与改写/词表消融开关配置
     * @param execContext 可选任务执行上下文（用于 Token 记账与轨迹记录，独立检索时可为 null）
     * @return 结构化查询改写结果（离线或关闭改写时自动降级保留原句与词表注入）
     */
    QueryRewriteResult rewrite(Long repoId,
                               String query,
                               RetrievalChannels channels,
                               AgentExecutionContext execContext);

    /**
     * 清理指定仓库的查询改写缓存（适用于词表更新或重建索引后）。
     *
     * @param repoId 仓库 ID（传 null 时清空全部缓存）
     */
    void clearCache(Long repoId);
}
