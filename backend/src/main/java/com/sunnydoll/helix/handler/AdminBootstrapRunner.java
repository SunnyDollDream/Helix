package com.sunnydoll.helix.handler;

import com.sunnydoll.helix.config.HelixProperties;
import com.sunnydoll.helix.mapper.SysUserMapper;
import com.sunnydoll.helix.pojo.domain.po.SysUser;
import com.sunnydoll.helix.pojo.model.resultEnum.RoleEnum;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;

/**
 * 初始管理员自动引导器：首次启动且用户表为空时，依据环境配置创建默认 ADMIN 账号。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AdminBootstrapRunner implements ApplicationRunner {

    private final SysUserMapper sysUserMapper;
    private final PasswordEncoder passwordEncoder;
    private final HelixProperties properties;

    /**
     * 检查 {@code sys_user} 是否已有账号；若为空则自动写入初始 ADMIN 账号（每日 Token 额度设为不限）。
     *
     * @param args Spring Boot 启动参数
     */
    @Override
    public void run(ApplicationArguments args) {
        Long count = sysUserMapper.selectCount(null);
        if (count != null && count > 0) {
            return;
        }
        HelixProperties.Auth authCfg = properties.getAuth();
        SysUser admin = new SysUser();
        admin.setUsername(authCfg.getInitAdminUsername());
        admin.setPasswordHash(passwordEncoder.encode(authCfg.getInitAdminPassword()));
        admin.setNickname(authCfg.getInitAdminNickname());
        admin.setRole(RoleEnum.ADMIN.name());
        admin.setEnabled(true);
        admin.setDailyTokenLimit(-1L);
        admin.setCreatedAt(LocalDateTime.now());
        admin.setUpdatedAt(LocalDateTime.now());
        sysUserMapper.insert(admin);
        log.info("Initialized default ADMIN account: username={}", admin.getUsername());
    }
}
