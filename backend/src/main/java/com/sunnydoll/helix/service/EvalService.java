package com.sunnydoll.helix.service;

import com.sunnydoll.helix.pojo.model.request.eval.CreateEvalRunRequest;
import com.sunnydoll.helix.pojo.model.result.CommonResult;
import com.sunnydoll.helix.pojo.model.result.eval.EvalDatasetInfoResult;
import com.sunnydoll.helix.pojo.model.result.eval.EvalRunDetailResult;
import com.sunnydoll.helix.pojo.model.result.eval.EvalRunResult;
import org.springframework.http.ResponseEntity;

import java.util.List;

/**
 * 开源基准评测数据集浏览、对比/消融实验批量调度、指标汇总与报表导出服务接口。
 */
public interface EvalService {

    /**
     * 扫描 {@code benchmarks/} 目录，列出所有可用的 JSON 格式基准评测数据集元信息。
     *
     * @return 数据集元信息列表响应
     */
    CommonResult<List<EvalDatasetInfoResult>> listDatasets();

    /**
     * 管理员发起一次新的无人值守对比实验或消融实验批次（异步顺序执行全部选中用例）。
     *
     * @param adminUserId 触发评测的管理员用户 ID
     * @param request     评测批次配置请求体
     * @return 新建评测批次摘要响应
     */
    CommonResult<EvalRunResult> startEvalRun(Long adminUserId, CreateEvalRunRequest request);

    /**
     * 查询历史及运行中的基准评测批次列表（支持按实验模式筛选，供前端多实验对比图表使用）。
     *
     * @param experimentMode 可选实验模式过滤
     * @return 评测批次摘要列表响应
     */
    CommonResult<List<EvalRunResult>> listEvalRuns(String experimentMode);

    /**
     * 查询单个评测批次的聚合定量指标与逐用例明细结果。
     *
     * @param runId 评测批次主键 ID
     * @return 评测批次完整详情响应
     */
    CommonResult<EvalRunDetailResult> getEvalRunSummary(Long runId);

    /**
     * 将评测批次汇总与逐用例结果导出为 UTF-8 CSV 或 Markdown 论文统计表格（支持附带多个对比批次联合输出）。
     *
     * @param runId         主评测批次 ID
     * @param format        导出格式（{@code csv} 或 {@code markdown}/{@code md}）
     * @param compareRunIds 可选横向对比的其他评测批次 ID 列表
     * @return 文件下载响应实体
     */
    ResponseEntity<byte[]> exportEvalRun(Long runId, String format, List<Long> compareRunIds);
}
