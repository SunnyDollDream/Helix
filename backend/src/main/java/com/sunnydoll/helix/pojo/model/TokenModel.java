package com.sunnydoll.helix.pojo.model;

import com.sunnydoll.helix.pojo.domain.po.SysUser;
import com.sunnydoll.helix.pojo.model.resultEnum.RoleEnum;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.UserDetails;

import java.util.Collection;
import java.util.List;

/**
 * Spring Security 认证上下文中的当前登录用户主体模型。
 */
@Getter
@RequiredArgsConstructor
public class TokenModel implements UserDetails {

    /** 用户主键 ID */
    private final Long id;

    /** 登录用户名 */
    private final String username;

    /** 展示昵称 */
    private final String nickname;

    /** 角色编码（ADMIN / MEMBER） */
    private final String role;

    /** 账号是否启用 */
    private final boolean enabled;

    /**
     * 由数据库用户实体构造认证主体对象。
     *
     * @param user 系统用户实体
     * @return 认证主体 {@link TokenModel}
     */
    public static TokenModel from(SysUser user) {
        return new TokenModel(
                user.getId(),
                user.getUsername(),
                user.getNickname(),
                user.getRole(),
                Boolean.TRUE.equals(user.getEnabled())
        );
    }

    /**
     * 判断当前认证用户是否具备管理员角色。
     *
     * @return true 表示 ADMIN
     */
    public boolean isAdmin() {
        return RoleEnum.ADMIN.name().equalsIgnoreCase(role);
    }

    /**
     * 返回 Spring Security 所需的 {@code ROLE_*} 权限集合。
     *
     * @return 角色权限列表
     */
    @Override
    public Collection<? extends GrantedAuthority> getAuthorities() {
        return List.of(new SimpleGrantedAuthority("ROLE_" + role.toUpperCase()));
    }

    /**
     * 无状态 JWT 模式下认证上下文不持有明文或哈希密码，固定返回空串。
     *
     * @return 空字符串
     */
    @Override
    public String getPassword() {
        return "";
    }
}
