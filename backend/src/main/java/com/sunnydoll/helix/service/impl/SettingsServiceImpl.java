package com.sunnydoll.helix.service.impl;

import com.sunnydoll.helix.config.HelixProperties;
import com.sunnydoll.helix.exception.HelixBaseException;
import com.sunnydoll.helix.mapper.AppSettingMapper;
import com.sunnydoll.helix.pojo.domain.po.AppSetting;
import com.sunnydoll.helix.pojo.model.request.settings.UpdateSettingsRequest;
import com.sunnydoll.helix.pojo.model.result.CommonResult;
import com.sunnydoll.helix.pojo.model.result.settings.SettingsResult;
import com.sunnydoll.helix.pojo.model.resultEnum.ResultEnum;
import com.sunnydoll.helix.service.ActivityService;
import com.sunnydoll.helix.service.SettingsService;
import com.sunnydoll.helix.util.AesCryptoUtils;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 全局运行时配置管理服务实现类。
 */
@Service
@RequiredArgsConstructor
public class SettingsServiceImpl implements SettingsService {

    /** 配置键：默认模型预设（PRO / FLASH） */
    public static final String KEY_DEFAULT_MODEL_PRESET = "default_model_preset";
    /** 配置键：单任务默认最大自动修复轮次 */
    public static final String KEY_DEFAULT_MAX_REPAIR_ROUNDS = "default_max_repair_rounds";
    /** 配置键：单任务最大 LLM 调用次数熔断阈值 */
    public static final String KEY_MAX_LLM_CALLS_PER_TASK = "max_llm_calls_per_task";
    /** 配置键：静态高风险修改文件数阈值 */
    public static final String KEY_RISK_FILE_THRESHOLD = "risk_file_threshold";
    /** 配置键：Git 共变遗漏预警置信度阈值 */
    public static final String KEY_RISK_COCHANGE_CONFIDENCE = "risk_cochange_confidence";
    /** 配置键：新建普通成员默认每日 Token 配额上限 */
    public static final String KEY_DEFAULT_DAILY_TOKEN_LIMIT = "default_daily_token_limit";
    /** 配置键：仓库索引时扫描的历史 Git 提交数量上限 */
    public static final String KEY_GIT_HISTORY_SCAN_LIMIT = "git_history_scan_limit";
    /** 配置键：AES-GCM 加密存储的 GitHub Personal Access Token */
    public static final String KEY_GITHUB_PAT = "github_pat";

    private final AppSettingMapper appSettingMapper;
    private final HelixProperties properties;
    private final ActivityService activityService;

    /**
     * 聚合数据库配置与环境默认值，组装前端展示用的配置快照（PAT 自动脱敏）。
     *
     * @return 全局配置响应
     */
    @Override
    public CommonResult<SettingsResult> getSettings() {
        return CommonResult.success(buildSnapshot());
    }

    /**
     * 校验参数边界后逐项持久化配置，敏感凭证经 {@link AesCryptoUtils#encrypt(String)} 加密落库并记入团队动态。
     *
     * @param operatorId 管理员 ID
     * @param request    更新请求
     * @return 最新配置快照
     */
    @Override
    public CommonResult<SettingsResult> updateSettings(Long operatorId, UpdateSettingsRequest request) {
        // 本次实际发生变更的配置项明细（配置键 -> 变更后安全值/状态标记，用于记录团队审计动态）
        Map<String, Object> changed = new LinkedHashMap<>();

        if (request.defaultModelPreset() != null) {
            String preset = request.defaultModelPreset().trim().toUpperCase();
            if (!"PRO".equals(preset) && !"FLASH".equals(preset)) {
                throw new HelixBaseException(ResultEnum.INVALID_PARAM, "模型预设仅支持 PRO 或 FLASH");
            }
            upsert(KEY_DEFAULT_MODEL_PRESET, preset, false, "默认模型预设", operatorId);
            changed.put(KEY_DEFAULT_MODEL_PRESET, preset);
        }
        if (request.defaultMaxRepairRounds() != null) {
            int rounds = request.defaultMaxRepairRounds();
            if (rounds < 0 || rounds > 5) {
                throw new HelixBaseException(ResultEnum.INVALID_PARAM, "最大自动修复轮次范围需在 0~5 之间");
            }
            upsert(KEY_DEFAULT_MAX_REPAIR_ROUNDS, String.valueOf(rounds), false, "单任务默认最大自动修复轮次", operatorId);
            changed.put(KEY_DEFAULT_MAX_REPAIR_ROUNDS, rounds);
        }
        if (request.maxLlmCallsPerTask() != null) {
            int calls = request.maxLlmCallsPerTask();
            if (calls < 5 || calls > 100) {
                throw new HelixBaseException(ResultEnum.INVALID_PARAM, "单任务最大 LLM 调用次数范围需在 5~100 之间");
            }
            upsert(KEY_MAX_LLM_CALLS_PER_TASK, String.valueOf(calls), false, "单任务最大 LLM 调用总次数硬熔断上限", operatorId);
            changed.put(KEY_MAX_LLM_CALLS_PER_TASK, calls);
        }
        if (request.riskFileThreshold() != null) {
            int threshold = request.riskFileThreshold();
            if (threshold < 1 || threshold > 50) {
                throw new HelixBaseException(ResultEnum.INVALID_PARAM, "高风险修改文件数阈值范围需在 1~50 之间");
            }
            upsert(KEY_RISK_FILE_THRESHOLD, String.valueOf(threshold), false, "静态高风险修改文件数阈值", operatorId);
            changed.put(KEY_RISK_FILE_THRESHOLD, threshold);
        }
        if (request.riskCochangeConfidence() != null) {
            double conf = request.riskCochangeConfidence();
            if (conf <= 0 || conf > 1.0) {
                throw new HelixBaseException(ResultEnum.INVALID_PARAM, "Git 共变遗漏预警置信度范围需在 (0, 1] 之间");
            }
            upsert(KEY_RISK_COCHANGE_CONFIDENCE, String.valueOf(conf), false, "Git 共变遗漏预警置信度阈值", operatorId);
            changed.put(KEY_RISK_COCHANGE_CONFIDENCE, conf);
        }
        if (request.defaultDailyTokenLimit() != null) {
            long limit = request.defaultDailyTokenLimit();
            if (limit < -1) {
                throw new HelixBaseException(ResultEnum.INVALID_PARAM, "默认每日 Token 上限必须为 -1 或非负整数");
            }
            upsert(KEY_DEFAULT_DAILY_TOKEN_LIMIT, String.valueOf(limit), false, "新建普通成员默认每日 Token 配额上限", operatorId);
            changed.put(KEY_DEFAULT_DAILY_TOKEN_LIMIT, limit);
        }
        if (request.gitHistoryScanLimit() != null) {
            int scan = request.gitHistoryScanLimit();
            if (scan < 10 || scan > 2000) {
                throw new HelixBaseException(ResultEnum.INVALID_PARAM, "Git 历史扫描提交数范围需在 10~2000 之间");
            }
            upsert(KEY_GIT_HISTORY_SCAN_LIMIT, String.valueOf(scan), false, "仓库索引时扫描的最近 Git 提交数量", operatorId);
            changed.put(KEY_GIT_HISTORY_SCAN_LIMIT, scan);
        }
        if (request.githubPat() != null) {
            String rawPat = request.githubPat().trim();
            // 传入空串表示主动清空已保存的 PAT，非空时经 AES-GCM 加密后密文落库
            String stored = rawPat.isEmpty() ? "" : AesCryptoUtils.encrypt(rawPat);
            upsert(KEY_GITHUB_PAT, stored, true, "GitHub Personal Access Token（AES-GCM 加密）", operatorId);
            // 审计日志仅记录状态变化，严禁写入明文或密文 Token
            changed.put(KEY_GITHUB_PAT, rawPat.isEmpty() ? "CLEARED" : "UPDATED");
        }

        if (!changed.isEmpty()) {
            activityService.record(operatorId, "UPDATE_SETTINGS", null, null, null,
                    "更新全局系统配置（共 " + changed.size() + " 项）", changed);
        }
        return CommonResult.success(buildSnapshot());
    }

    /**
     * 读取指定键的配置明文，若为加密项则自动解密。
     *
     * @param key          配置键
     * @param defaultValue 默认值
     * @return 明文配置值
     */
    @Override
    public String getStringValue(String key, String defaultValue) {
        AppSetting setting = appSettingMapper.selectById(key);
        if (setting == null || setting.getSettingValue() == null || setting.getSettingValue().isEmpty()) {
            return defaultValue;
        }
        if (Boolean.TRUE.equals(setting.getEncrypted())) {
            return AesCryptoUtils.decrypt(setting.getSettingValue());
        }
        return setting.getSettingValue();
    }

    /**
     * 读取指定键的整型配置值，格式异常时平滑回退默认值。
     *
     * @param key          配置键
     * @param defaultValue 默认值
     * @return 整型值
     */
    @Override
    public int getIntValue(String key, int defaultValue) {
        String raw = getStringValue(key, null);
        if (raw == null) {
            return defaultValue;
        }
        try {
            return Integer.parseInt(raw.trim());
        } catch (NumberFormatException ex) {
            return defaultValue;
        }
    }

    /**
     * 读取指定键的浮点配置值，格式异常时平滑回退默认值。
     *
     * @param key          配置键
     * @param defaultValue 默认值
     * @return 浮点值
     */
    @Override
    public double getDoubleValue(String key, double defaultValue) {
        String raw = getStringValue(key, null);
        if (raw == null) {
            return defaultValue;
        }
        try {
            return Double.parseDouble(raw.trim());
        } catch (NumberFormatException ex) {
            return defaultValue;
        }
    }

    /**
     * 优先读取数据库加密保存的 GitHub PAT，未配置时回退环境变量 {@code helix.git.github-pat}。
     *
     * @return PAT 明文或空串
     */
    @Override
    public String getEffectiveGithubPat() {
        // 数据库加密配置优先级高于环境变量，方便管理员在前端运行时热更新
        String fromDb = getStringValue(KEY_GITHUB_PAT, "");
        if (fromDb != null && !fromDb.isBlank()) {
            return fromDb.trim();
        }
        String fromEnv = properties.getGit().getGithubPat();
        return fromEnv != null ? fromEnv.trim() : "";
    }

    /**
     * 幂等新增或更新 {@code app_settings} 中的单条配置记录。
     *
     * @param key         配置键
     * @param value       待存储的配置值（敏感项需预先加密）
     * @param encrypted   是否密文存储
     * @param description 配置项说明（仅首次插入时写入）
     * @param operatorId  操作管理员 ID
     */
    private void upsert(String key, String value, boolean encrypted, String description, Long operatorId) {
        AppSetting existing = appSettingMapper.selectById(key);
        if (existing == null) {
            AppSetting setting = new AppSetting();
            setting.setSettingKey(key);
            setting.setSettingValue(value);
            setting.setEncrypted(encrypted);
            setting.setDescription(description);
            setting.setUpdatedBy(operatorId);
            setting.setUpdatedAt(LocalDateTime.now());
            appSettingMapper.insert(setting);
        } else {
            existing.setSettingValue(value);
            existing.setEncrypted(encrypted);
            existing.setUpdatedBy(operatorId);
            existing.setUpdatedAt(LocalDateTime.now());
            appSettingMapper.updateById(existing);
        }
    }

    /**
     * 汇总数据库配置项与 {@link HelixProperties} 环境变量默认值，生成前端展示用配置快照。
     *
     * @return 全局配置快照（GitHub PAT 自动脱敏）
     */
    private SettingsResult buildSnapshot() {
        String pat = getEffectiveGithubPat();
        boolean patConfigured = !pat.isEmpty();
        long defaultQuota = parseLong(getStringValue(KEY_DEFAULT_DAILY_TOKEN_LIMIT, null),
                properties.getQuota().getDefaultDailyTokenLimit());
        return new SettingsResult(
                getStringValue(KEY_DEFAULT_MODEL_PRESET, "PRO"),
                properties.getLlm().getModelPro(),
                properties.getLlm().getModelFlash(),
                properties.getLlm().getEmbeddingModel(),
                getIntValue(KEY_DEFAULT_MAX_REPAIR_ROUNDS, 3),
                getIntValue(KEY_MAX_LLM_CALLS_PER_TASK, 25),
                getIntValue(KEY_RISK_FILE_THRESHOLD, 3),
                getDoubleValue(KEY_RISK_COCHANGE_CONFIDENCE, 0.70),
                defaultQuota,
                getIntValue(KEY_GIT_HISTORY_SCAN_LIMIT, 300),
                patConfigured,
                patConfigured ? maskSecret(pat) : ""
        );
    }

    /**
     * 安全解析长整型配置值，空值或格式非法时回退指定默认值。
     *
     * @param raw        原始字符串值
     * @param defaultVal 解析失败时的回退默认值
     * @return 长整型配置值
     */
    private long parseLong(String raw, long defaultVal) {
        if (raw == null) {
            return defaultVal;
        }
        try {
            return Long.parseLong(raw.trim());
        } catch (NumberFormatException ex) {
            return defaultVal;
        }
    }

    /**
     * 对敏感密钥做前后保留 4 位、中间打码的脱敏展示处理。
     *
     * @param secret 原始密钥明文
     * @return 脱敏掩码字符串
     */
    private String maskSecret(String secret) {
        if (secret.length() <= 8) {
            return "****";
        }
        return secret.substring(0, 4) + "****" + secret.substring(secret.length() - 4);
    }
}
