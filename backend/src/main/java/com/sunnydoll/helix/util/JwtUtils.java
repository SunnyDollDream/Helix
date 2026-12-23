package com.sunnydoll.helix.util;

import com.sunnydoll.helix.config.HelixProperties;
import com.sunnydoll.helix.pojo.domain.po.SysUser;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Date;

/**
 * JWT 令牌签发与解析静态工具类（基于 HS256 对称签名）。
 */
@Component
public class JwtUtils {

    /** 当前生效的 HS256 对称签名密钥（Spring 启动时由配置同步注入） */
    private static volatile SecretKey signingKey = deriveKey("helix-default-jwt-secret-key-2026");
    /** JWT 访问令牌有效时长（单位：小时，默认 72 小时） */
    private static volatile long expireHours = 72;

    @Autowired
    public JwtUtils(HelixProperties properties) {
        init(properties.getAuth().getJwtSecret(), properties.getAuth().getJwtExpireHours());
    }

    /**
     * 初始化 JWT 签名密钥与令牌有效期（由 Spring 启动自动注入，也可用于单元测试显式初始化）。
     *
     * @param rawSecret   原始密钥文本
     * @param expireHours 令牌过期小时数（最小 1 小时）
     */
    public static void init(String rawSecret, long expireHours) {
        JwtUtils.signingKey = deriveKey(rawSecret);
        JwtUtils.expireHours = Math.max(expireHours, 1);
    }

    /**
     * 为指定用户生成携带用户 ID、用户名与角色的 JWT 访问令牌。
     *
     * @param user 已认证的系统用户实体
     * @return 签名后的 JWT 字符串
     */
    public static String generateToken(SysUser user) {
        Instant now = Instant.now();
        Instant expiry = now.plus(expireHours, ChronoUnit.HOURS);
        return Jwts.builder()
                .subject(String.valueOf(user.getId()))
                .claim("username", user.getUsername())
                .claim("role", user.getRole())
                .issuedAt(Date.from(now))
                .expiration(Date.from(expiry))
                .signWith(signingKey)
                .compact();
    }

    /**
     * 校验签名并解析 JWT 中的声明载荷。
     *
     * @param token 原始 JWT 字符串（不含 Bearer 前缀）
     * @return 解析后的 Claims 载荷
     */
    public static Claims parseClaims(String token) {
        return Jwts.parser()
                .verifyWith(signingKey)
                .build()
                .parseSignedClaims(token)
                .getPayload();
    }

    /**
     * 从合法 JWT 中提取用户主键 ID。
     *
     * @param token 原始 JWT 字符串
     * @return 用户主键 ID
     */
    public static Long extractUserId(String token) {
        return Long.valueOf(parseClaims(token).getSubject());
    }

    /**
     * 对配置的原始密钥执行 SHA-256 摘要，派生固定 256 位 HMAC 签名密钥。
     *
     * @param rawSecret 原始密钥文本
     * @return HMAC-SHA256 密钥对象
     */
    private static SecretKey deriveKey(String rawSecret) {
        try {
            byte[] keyBytes = MessageDigest.getInstance("SHA-256")
                    .digest(rawSecret.getBytes(StandardCharsets.UTF_8));
            return Keys.hmacShaKeyFor(keyBytes);
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to initialize JWT signing key", ex);
        }
    }
}
