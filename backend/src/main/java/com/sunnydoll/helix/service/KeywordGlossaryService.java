package com.sunnydoll.helix.service;

import com.sunnydoll.helix.pojo.domain.contract.AgentExecutionContext;
import com.sunnydoll.helix.pojo.domain.contract.DiagnosisReport;
import com.sunnydoll.helix.pojo.domain.po.MaintenanceTask;
import com.sunnydoll.helix.pojo.model.request.glossary.SaveGlossaryMappingRequest;
import com.sunnydoll.helix.pojo.model.result.CommonResult;
import com.sunnydoll.helix.pojo.model.result.glossary.KeywordMappingResult;

import java.util.List;

/**
 * 仓库自学习业务关键词—代码标识符映射表服务接口。
 */
public interface KeywordGlossaryService {

    /**
     * 检索前词表匹配结果契约（任一关键词命中即返回该词簇全部候选标识符）。
     *
     * @param identifiers       按词簇优先级聚合去重后的全部候选代码标识符列表
     * @param clusterHints      可读词簇提示文本列表（供注入查询改写 Prompt 与轨迹展示）
     * @param matchedMappingIds 命中的词簇主键 ID 列表
     */
    record GlossaryMatchResult(
            /** 按词簇优先级聚合去重后的全部候选代码标识符列表 */
            List<String> identifiers,
            /** 可读词簇提示文本列表 */
            List<String> clusterHints,
            /** 命中的词簇主键 ID 列表 */
            List<Long> matchedMappingIds
    ) {
        /**
         * 构造未命中任何词簇的空结果。
         *
         * @return 空匹配结果
         */
        public static GlossaryMatchResult empty() {
            return new GlossaryMatchResult(List.of(), List.of(), List.of());
        }
    }

    /**
     * 单组待归并入库的业务关键词—代码标识符簇输入载荷。
     *
     * @param keywords    同义业务关键词列表
     * @param identifiers 强相关代码标识符列表
     */
    record KeywordClusterInput(
            /** 同义业务关键词列表 */
            List<String> keywords,
            /** 强相关代码标识符列表 */
            List<String> identifiers
    ) {
    }

    /**
     * 在指定仓库词表中匹配查询语句（忽略长度 &lt; 2 的单字词，命中簇内任一词即注入该簇全部标识符，上限 Top-5 词簇）。
     *
     * @param repoId 仓库 ID
     * @param query  用户或 Issue 查询语句
     * @return 命中的候选标识符及词簇提示
     */
    GlossaryMatchResult matchAndExpandIdentifiers(Long repoId, String query);

    /**
     * 过滤停用词并按关键词交集去重并集归并词簇入库（单簇上限 15 个关键词 / 15 个标识符）。
     *
     * @param repoId       仓库 ID
     * @param clusters     待写入的词簇列表
     * @param sourceType   来源类型（{@code AUTO_LEARNED} / {@code MANUAL}）
     * @param sourceTaskId 关联验证通过的任务 ID（人工维护时为 null）
     * @return 实际新建或归并更新的词簇条数
     */
    int upsertAndMergeClusters(Long repoId, List<KeywordClusterInput> clusters, String sourceType, Long sourceTaskId);

    /**
     * 完工自学习钩子：仅对通过沙箱验证且进入 {@code COMPLETED} 终态的代码修改类任务提炼业务词与代码标识符映射。
     *
     * @param task        已完成并验证通过的任务实体
     * @param diagnosis   诊断报告（可为空）
     * @param execContext 可选任务执行上下文（用于轨迹与 Token 归因）
     * @return 本次新增或归并的词簇数量
     */
    int learnFromCompletedTask(MaintenanceTask task, DiagnosisReport diagnosis, AgentExecutionContext execContext);

    /**
     * REST 接口：查询指定仓库的全部关键词映射词簇（按验证次数与命中次数降序）。
     *
     * @param repoId 仓库 ID
     * @return 统一响应封装的词簇列表
     */
    CommonResult<List<KeywordMappingResult>> listMappings(Long repoId);

    /**
     * REST 接口：人工新增或按关键词交集归并一条映射词簇。
     *
     * @param operatorId 操作人用户 ID
     * @param repoId     仓库 ID
     * @param request    词簇请求体
     * @return 统一响应封装的保存结果
     */
    CommonResult<KeywordMappingResult> createMapping(Long operatorId, Long repoId, SaveGlossaryMappingRequest request);

    /**
     * REST 接口：人工修订指定映射词簇的关键词或候选标识符列表。
     *
     * @param operatorId 操作人用户 ID
     * @param repoId     仓库 ID
     * @param mappingId  词簇主键 ID
     * @param request    修订后的词簇请求体
     * @return 统一响应封装的更新结果
     */
    CommonResult<KeywordMappingResult> updateMapping(Long operatorId,
                                                     Long repoId,
                                                     Long mappingId,
                                                     SaveGlossaryMappingRequest request);

    /**
     * REST 接口：删除指定映射词簇并记录团队动态。
     *
     * @param operatorId 操作人用户 ID
     * @param repoId     仓库 ID
     * @param mappingId  词簇主键 ID
     * @return 空数据成功响应
     */
    CommonResult<Void> deleteMapping(Long operatorId, Long repoId, Long mappingId);

    /**
     * 级联删除指定仓库下的全部关键词映射词簇（供删除仓库时调用）。
     *
     * @param repoId 仓库 ID
     */
    void deleteByRepoId(Long repoId);

    /**
     * 判断给定标识符是否属于通用框架/类型停用词黑名单（同时供查询改写过滤使用）。
     *
     * @param identifier 待校验标识符
     * @return true 表示属于泛化停用词应被过滤
     */
    boolean isGenericIdentifierStopword(String identifier);
}
