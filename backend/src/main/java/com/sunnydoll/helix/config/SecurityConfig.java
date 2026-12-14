package com.sunnydoll.helix.config;

import com.sunnydoll.helix.handler.token.JwtAuthenticationFilter;
import com.sunnydoll.helix.pojo.model.result.CommonResult;
import com.sunnydoll.helix.pojo.model.resultEnum.ResultEnum;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.MediaType;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * Spring Security 7 无状态 JWT 安全配置类（关闭公开注册，仅放行健康检查与登录接口）。
 */
@Configuration
@EnableMethodSecurity
public class SecurityConfig {

    /**
     * 配置 HTTP 安全过滤器链：关闭 Session/CSRF/表单登录，接入自定义 JWT 认证过滤器与统一 JSON 错误响应。
     *
     * @param http         Spring Security HTTP 构建器
     * @param jwtFilter    JWT 请求头解析与身份注入过滤器
     * @param objectMapper Jackson 序列化器
     * @return 安全过滤器链
     * @throws Exception 配置构建异常
     */
    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http,
                                                   JwtAuthenticationFilter jwtFilter,
                                                   ObjectMapper objectMapper) throws Exception {
        http
                // 前后端分离纯 Token 鉴权，禁用 CSRF 与服务端 Session
                .csrf(AbstractHttpConfigurer::disable)
                .cors(Customizer.withDefaults())
                .sessionManagement(sm -> sm.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .formLogin(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .authorizeHttpRequests(auth -> auth
                        // 仅允许健康检查与登录匿名访问，其余全部接口需携带合法 JWT
                        .requestMatchers("/api/health", "/api/auth/login").permitAll()
                        .anyRequest().authenticated()
                )
                .exceptionHandling(ex -> ex
                        // 未携带或无效 Token 返回 401，权限不足返回 403，统一包装为 CommonResult JSON
                        .authenticationEntryPoint((req, resp, e) -> writeError(resp, objectMapper, ResultEnum.TOKEN_NULL))
                        .accessDeniedHandler((req, resp, e) -> writeError(resp, objectMapper, ResultEnum.PERMISSION_DENIED))
                )
                .addFilterBefore(jwtFilter, UsernamePasswordAuthenticationFilter.class);
        return http.build();
    }

    /**
     * 注册 BCrypt 密码加密器，用于用户密码哈希存储与登录校验。
     *
     * @return BCrypt 密码编码器
     */
    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    /**
     * 注册全局跨域配置源，放行前端开发/自托管部署来源并暴露文件下载响应头。
     *
     * @return CORS 配置源
     */
    @Bean
    public CorsConfigurationSource corsConfigurationSource() {
        CorsConfiguration config = new CorsConfiguration();
        config.setAllowedOriginPatterns(List.of("*"));
        config.setAllowedMethods(List.of("GET", "POST", "PUT", "DELETE", "PATCH", "OPTIONS"));
        config.setAllowedHeaders(List.of("*"));
        config.setExposedHeaders(List.of("Content-Disposition"));
        config.setAllowCredentials(true);
        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", config);
        return source;
    }

    /**
     * 向 Servlet 响应直接写出统一格式的 {@link CommonResult} 错误 JSON（用于过滤器层 401/403 拦截）。
     *
     * @param response     HTTP 响应对象
     * @param objectMapper Jackson 序列化器
     * @param resultEnum   业务错误状态枚举
     */
    private void writeError(HttpServletResponse response, ObjectMapper objectMapper, ResultEnum resultEnum) {
        try {
            response.setStatus(resultEnum.getHttpStatus().value());
            response.setCharacterEncoding(StandardCharsets.UTF_8.name());
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            response.getWriter().write(objectMapper.writeValueAsString(CommonResult.fail(resultEnum)));
        } catch (Exception ignored) {
        }
    }
}
