package com.sunnydoll.helix.agent;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.sunnydoll.helix.mapper.CodeFileEvolutionMapper;
import com.sunnydoll.helix.mapper.CodeGitCochangeMapper;
import com.sunnydoll.helix.pojo.domain.contract.FixPlan;
import com.sunnydoll.helix.pojo.domain.contract.RiskEvaluationResult;
import com.sunnydoll.helix.pojo.domain.po.CodeFileEvolution;
import com.sunnydoll.helix.pojo.domain.po.CodeGitCochange;
import com.sunnydoll.helix.pojo.domain.po.MaintenanceTask;
import com.sunnydoll.helix.pojo.model.resultEnum.RiskLevelEnum;
import com.sunnydoll.helix.pojo.model.resultEnum.TaskTypeEnum;
import com.sunnydoll.helix.service.SettingsService;
import com.sunnydoll.helix.service.impl.SettingsServiceImpl;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.*;
import java.util.stream.Collectors;

/**
 * 演进感知动态风险门禁评估器（RiskGateEvaluator）。
 * <p>综合评估：1) 任务类型硬规则（{@code CONFLICT_RESOLVE} 默认高风险）；2) 静态结构规则（修改文件数阈值、敏感配置与安全类）；
 * 3) Git 演进缺陷热点规则（本仓库 {@code bugfix_count} Top 10% 且 {@code >= 3}）；4) Git 历史共变遗漏检测
 * （{@code cochange_count >= 3 && confidence >= riskCochangeConfidence}）。</p>
 */
@Component
@RequiredArgsConstructor
public class RiskGateEvaluator {

    /** 触发演进高风险判定的单文件历史缺陷修复最小次数下限 */
    private static final int MIN_HOTSPOT_BUGFIX_COUNT = 3;
    /** 触发共变遗漏高风险预警的最小历史共同变更次数下限 */
    private static final int MIN_COCHANGE_WARNING_COUNT = 3;

    private final CodeFileEvolutionMapper fileEvolutionMapper;
    private final CodeGitCochangeMapper gitCochangeMapper;
    private final SettingsService settingsService;

    /**
     * 对方案规划结果执行静态 + Git 演进双维风险评定，决定是否挂起至 {@code WAITING_CONFIRMATION} 等待审批。
     *
     * @param task    维护任务实体
     * @param fixPlan 方案规划 Agent 输出的修改计划
     * @return 结构化风险等级、审批要求与详细预警依据
     */
    public RiskEvaluationResult evaluate(MaintenanceTask task, FixPlan fixPlan) {
        List<String> warnings = new ArrayList<>();
        boolean highRisk = false;

        // 1. 多分支合并冲突解决任务涉及双边业务语义取舍，默认置高风险需人工确认策略
        if (TaskTypeEnum.CONFLICT_RESOLVE.name().equals(task.getTaskType())) {
            highRisk = true;
            warnings.add("多分支合并冲突智能消解任务（CONFLICT_RESOLVE）默认需要人工确认融合策略");
        }

        // 归一化待修改目标文件集合（兼容 targetFiles 与 steps 中的 targetFile）
        LinkedHashSet<String> targetFiles = collectNormalizedTargetFiles(fixPlan);
        int fileThreshold = settingsService.getIntValue(SettingsServiceImpl.KEY_RISK_FILE_THRESHOLD, 3);
        double cochangeThreshold = settingsService.getDoubleValue(SettingsServiceImpl.KEY_RISK_COCHANGE_CONFIDENCE, 0.70);

        // 2. 静态结构规则检查：文件数阈值与关键敏感文件
        if (targetFiles.size() > fileThreshold) {
            highRisk = true;
            warnings.add(String.format("静态规则触发：拟修改文件数（%d）超过高风险阈值（%d）",
                    targetFiles.size(), fileThreshold));
        }
        for (String file : targetFiles) {
            if (isCriticalSensitiveFile(file)) {
                highRisk = true;
                warnings.add("静态规则触发：拟修改涉及关键构建/数据库/配置/安全文件 " + file);
            }
        }

        // 3. Git 演进缺陷热点规则：位于本仓库历史 bugfix_count Top 10% 且 bugfix_count >= 3
        if (!targetFiles.isEmpty()) {
            Set<String> topHotspotFiles = findTopBugfixHotspotFiles(task.getRepoId());
            for (String file : targetFiles) {
                if (topHotspotFiles.contains(file)) {
                    highRisk = true;
                    warnings.add("Git 演进热点触发：文件 " + file + " 位于本仓库历史缺陷修复频次 Top 10%（bugfix >= 3）");
                }
            }

            // 4. Git 共变遗漏检测：拟改文件 A 存在强共变关联文件 B 未纳入修改清单
            List<CodeGitCochange> cochanges = gitCochangeMapper.selectList(
                    new LambdaQueryWrapper<CodeGitCochange>()
                            .eq(CodeGitCochange::getRepoId, task.getRepoId())
                            .in(CodeGitCochange::getFileA, targetFiles)
                            .ge(CodeGitCochange::getCochangeCount, MIN_COCHANGE_WARNING_COUNT)
                            .ge(CodeGitCochange::getConfidence, BigDecimal.valueOf(cochangeThreshold)));
            // 去重记录已告警的 (fileA -> fileB) 组合
            Set<String> alertedPairs = new HashSet<>();
            for (CodeGitCochange row : cochanges) {
                String fileB = normalizePath(row.getFileB());
                if (!targetFiles.contains(fileB) && alertedPairs.add(row.getFileA() + "->" + fileB)) {
                    highRisk = true;
                    double pct = row.getConfidence() != null ? row.getConfidence().doubleValue() * 100.0 : 0.0;
                    warnings.add(String.format("Git 共变遗漏预警：文件 %s 历史上与 %s 同步变更 %d 次（置信度 %.0f%%），但后者未纳入修改计划",
                            row.getFileA(), fileB, row.getCochangeCount(), pct));
                }
            }
        }

        // 5. 结合模型自评风险等级确定最终风险枚举
        RiskLevelEnum finalLevel;
        if (highRisk || (fixPlan != null && "HIGH".equalsIgnoreCase(fixPlan.llmSuggestedRiskLevel()))) {
            finalLevel = RiskLevelEnum.HIGH;
            if (!highRisk && fixPlan != null && fixPlan.riskReason() != null && !fixPlan.riskReason().isBlank()) {
                warnings.add("方案规划 Agent 自评高风险：" + fixPlan.riskReason());
            }
        } else if (fixPlan != null && "MEDIUM".equalsIgnoreCase(fixPlan.llmSuggestedRiskLevel())) {
            finalLevel = RiskLevelEnum.MEDIUM;
        } else {
            finalLevel = RiskLevelEnum.LOW;
        }

        boolean requireApproval = finalLevel == RiskLevelEnum.HIGH || Boolean.TRUE.equals(task.getRequireApproval());
        if (Boolean.TRUE.equals(task.getRequireApproval()) && finalLevel != RiskLevelEnum.HIGH) {
            warnings.add("任务发起时用户手动勾选了修改前强制人工确认");
        }
        return new RiskEvaluationResult(finalLevel, requireApproval, warnings);
    }

    /**
     * 提取并规范化方案规划中的所有目标修改文件路径集合。
     *
     * @param fixPlan 修复计划
     * @return 去重且统一正斜杠的目标文件路径集合
     */
    private LinkedHashSet<String> collectNormalizedTargetFiles(FixPlan fixPlan) {
        LinkedHashSet<String> files = new LinkedHashSet<>();
        if (fixPlan == null) {
            return files;
        }
        if (fixPlan.targetFiles() != null) {
            for (String f : fixPlan.targetFiles()) {
                String norm = normalizePath(f);
                if (!norm.isEmpty()) {
                    files.add(norm);
                }
            }
        }
        if (fixPlan.steps() != null) {
            for (FixPlan.PlanStep step : fixPlan.steps()) {
                if (step != null) {
                    String norm = normalizePath(step.targetFile());
                    if (!norm.isEmpty()) {
                        files.add(norm);
                    }
                }
            }
        }
        return files;
    }

    /**
     * 判断路径是否命中关键构建、数据库脚本、全局配置或安全认证类敏感文件规则。
     *
     * @param normalizedPath 规范化相对路径
     * @return true 表示属于高敏感文件
     */
    private boolean isCriticalSensitiveFile(String normalizedPath) {
        String lower = normalizedPath.toLowerCase(Locale.ROOT);
        String fileName = lower.contains("/") ? lower.substring(lower.lastIndexOf('/') + 1) : lower;
        if ("pom.xml".equals(fileName) || fileName.endsWith(".sql")) {
            return true;
        }
        if (fileName.startsWith("application")
                && (fileName.endsWith(".yml") || fileName.endsWith(".yaml") || fileName.endsWith(".properties"))) {
            return true;
        }
        return fileName.contains("security") || fileName.contains("auth");
    }

    /**
     * 查询本仓库历史缺陷修复频次位于 Top 10% 且 {@code bugfix_count >= 3} 的高风险演进热点文件集合。
     *
     * @param repoId 仓库 ID
     * @return 热点文件相对路径集合
     */
    private Set<String> findTopBugfixHotspotFiles(Long repoId) {
        List<CodeFileEvolution> allEvo = fileEvolutionMapper.selectList(
                new LambdaQueryWrapper<CodeFileEvolution>()
                        .eq(CodeFileEvolution::getRepoId, repoId)
                        .orderByDesc(CodeFileEvolution::getBugfixCount)
                        .orderByDesc(CodeFileEvolution::getHotspotScore));
        if (allEvo.isEmpty()) {
            return Set.of();
        }
        // Top 10% 数量至少取 1 个文件
        int topCount = Math.max(1, (int) Math.ceil(allEvo.size() * 0.10));
        return allEvo.stream()
                .limit(topCount)
                .filter(e -> e.getBugfixCount() != null && e.getBugfixCount() >= MIN_HOTSPOT_BUGFIX_COUNT)
                .map(e -> normalizePath(e.getFilePath()))
                .collect(Collectors.toSet());
    }

    /**
     * 规范化文件路径（统一正斜杠并去除首部斜杠）。
     *
     * @param path 原始路径
     * @return 规范化路径
     */
    private String normalizePath(String path) {
        if (path == null) {
            return "";
        }
        String cleaned = path.replace('\\', '/').trim();
        while (cleaned.startsWith("/")) {
            cleaned = cleaned.substring(1);
        }
        return cleaned;
    }
}
