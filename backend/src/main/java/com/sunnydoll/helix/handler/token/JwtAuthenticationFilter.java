package com.sunnydoll.helix.handler.token;

import com.sunnydoll.helix.mapper.SysUserMapper;
import com.sunnydoll.helix.pojo.domain.po.SysUser;
import com.sunnydoll.helix.pojo.model.TokenModel;
import com.sunnydoll.helix.util.JwtUtils;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/**
 * 无状态 JWT 认证过滤器：解析请求头中的 Bearer Token，校验账号启用状态并写入 SecurityContext。
 */
@Component
@RequiredArgsConstructor
public class JwtAuthenticationFilter extends OncePerRequestFilter {

    /** HTTP Authorization 请求头中的 Bearer 令牌前缀 */
    private static final String BEARER_PREFIX = "Bearer ";

    private final SysUserMapper sysUserMapper;

    /**
     * 提取并验证 {@code Authorization: Bearer <jwt>}，仅对仍处于启用状态的用户建立认证上下文。
     */
    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        String header = request.getHeader(HttpHeaders.AUTHORIZATION);
        if (header != null && header.startsWith(BEARER_PREFIX)
                && SecurityContextHolder.getContext().getAuthentication() == null) {
            String token = header.substring(BEARER_PREFIX.length()).trim();
            try {
                // 解析 JWT 后实时回查数据库校验启用状态，确保管理员禁用账号后旧令牌立即失效
                Long userId = JwtUtils.extractUserId(token);
                SysUser user = sysUserMapper.selectById(userId);
                if (user != null && Boolean.TRUE.equals(user.getEnabled())) {
                    TokenModel principal = TokenModel.from(user);
                    UsernamePasswordAuthenticationToken auth = new UsernamePasswordAuthenticationToken(
                            principal, null, principal.getAuthorities());
                    SecurityContextHolder.getContext().setAuthentication(auth);
                }
            } catch (Exception ignored) {
                // 令牌无效或已过期时不写入 SecurityContext，交由 SecurityConfig 的 AuthenticationEntryPoint 统一返回 401
            }
        }
        filterChain.doFilter(request, response);
    }
}
