package com.sunnydoll.helix.service;

import com.sunnydoll.helix.pojo.model.request.settings.UpdateSettingsRequest;
import com.sunnydoll.helix.pojo.model.result.CommonResult;
import com.sunnydoll.helix.pojo.model.result.settings.SettingsResult;

/**
 * 全局运行时配置管理服务接口（数据库配置优先，缺失时回退至 .env / application.yml 默认值）。
 */
public interface SettingsService {

    /**
     * 获取当前全局运行时配置快照（敏感凭证如 GitHub PAT 仅返回脱敏展示信息）。
     *
     * @return 全局配置响应体
     */
    CommonResult<SettingsResult> getSettings();

    /**
     * 由管理员更新全局运行时配置；敏感字段（如 GitHub PAT）自动采用 AES-GCM 加密后持久化。
     *
     * @param operatorId 管理员 ID
     * @param request    待更新的配置项（null 字段保持原值不变）
     * @return 更新后的全局配置快照
     */
    CommonResult<SettingsResult> updateSettings(Long operatorId, UpdateSettingsRequest request);

    /**
     * 读取指定配置键的明文值；若数据库未配置则返回调用方提供的默认值。
     *
     * @param key          配置键
     * @param defaultValue 默认回退值
     * @return 配置明文值
     */
    String getStringValue(String key, String defaultValue);

    /**
     * 读取指定配置键的整型值；解析失败或未配置时返回默认值。
     *
     * @param key          配置键
     * @param defaultValue 默认回退值
     * @return 整型配置值
     */
    int getIntValue(String key, int defaultValue);

    /**
     * 读取指定配置键的浮点值；解析失败或未配置时返回默认值。
     *
     * @param key          配置键
     * @param defaultValue 默认回退值
     * @return 浮点配置值
     */
    double getDoubleValue(String key, double defaultValue);

    /**
     * 获取当前生效的 GitHub Personal Access Token 明文（优先读取数据库加密配置，其次回退环境变量）。
     *
     * @return PAT 明文，未配置时返回空串
     */
    String getEffectiveGithubPat();
}
