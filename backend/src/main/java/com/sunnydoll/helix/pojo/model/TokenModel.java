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

@Getter
@RequiredArgsConstructor
public class TokenModel implements UserDetails {

    private final Long id;
    private final String username;
    private final String nickname;
    private final String role;
    private final boolean enabled;

    public static TokenModel from(SysUser user) {
        return new TokenModel(
                user.getId(),
                user.getUsername(),
                user.getNickname(),
                user.getRole(),
                Boolean.TRUE.equals(user.getEnabled())
        );
    }

    public boolean isAdmin() {
        return RoleEnum.ADMIN.name().equalsIgnoreCase(role);
    }

    @Override
    public Collection<? extends GrantedAuthority> getAuthorities() {
        return List.of(new SimpleGrantedAuthority("ROLE_" + role.toUpperCase()));
    }

    @Override
    public String getPassword() {
        return "";
    }
}
