package com.sunnydoll.helix.util;

import com.sunnydoll.helix.config.HelixProperties;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;

/**
 * 基于 AES-256-GCM 的敏感凭证加解密静态工具类（用于数据库加密存储 GitHub PAT 等密钥）。
 */
@Component
public class AesCryptoUtils {

    /** AES-GCM 无填充认证加密算法变换名称 */
    private static final String TRANSFORMATION = "AES/GCM/NoPadding";
    /** GCM 模式推荐的随机初始化向量长度（12 字节 / 96 位） */
    private static final int IV_LENGTH_BYTES = 12;
    /** GCM 认证标签位数（128 位） */
    private static final int TAG_LENGTH_BITS = 128;
    /** 用于生成随机 IV 的线程安全密码学随机数生成器 */
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    /** 经 SHA-256 派生的当前生效 AES-256 密钥规范（Spring 启动时从配置同步更新） */
    private static volatile SecretKeySpec secretKeySpec = deriveKey("helix-default-aes-key-32-bytes-01");

    @Autowired
    public AesCryptoUtils(HelixProperties properties) {
        init(properties.getAuth().getSettingsAesKey());
    }

    /**
     * 初始化 AES 加密密钥（由 Spring 启动自动注入，也可用于单元测试显式初始化）。
     *
     * @param rawSecret 原始密钥文本
     */
    public static void init(String rawSecret) {
        AesCryptoUtils.secretKeySpec = deriveKey(rawSecret);
    }

    /**
     * 使用随机 12 字节 IV 对明文执行 AES-GCM 认证加密，输出 IV + 密文的 Base64 编码字符串。
     *
     * @param plaintext 待加密明文（null 或空串原样返回）
     * @return Base64 编码的密文载荷
     */
    public static String encrypt(String plaintext) {
        if (plaintext == null || plaintext.isEmpty()) {
            return plaintext;
        }
        try {
            // 每次加密生成独立 12 字节随机 IV（GCM 推荐长度），避免相同明文产生相同密文
            byte[] iv = new byte[IV_LENGTH_BYTES];
            SECURE_RANDOM.nextBytes(iv);
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.ENCRYPT_MODE, secretKeySpec, new GCMParameterSpec(TAG_LENGTH_BITS, iv));
            // GCM 输出字节数组末尾已自动包含 128 位认证标签（Auth Tag）
            byte[] cipherBytes = cipher.doFinal(plaintext.getBytes(StandardCharsets.UTF_8));
            // 载荷二进制布局：[12 字节 IV][密文 + 16 字节 GCM Tag]
            byte[] combined = new byte[iv.length + cipherBytes.length];
            System.arraycopy(iv, 0, combined, 0, iv.length);
            System.arraycopy(cipherBytes, 0, combined, iv.length, cipherBytes.length);
            return Base64.getEncoder().encodeToString(combined);
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to encrypt sensitive value", ex);
        }
    }

    /**
     * 对 {@link #encrypt(String)} 生成的 Base64 密文执行 AES-GCM 解密并校验认证标签。
     *
     * @param encryptedBase64 Base64 编码的 IV + 密文字符串（null 或空串原样返回）
     * @return 解密后的原始明文
     */
    public static String decrypt(String encryptedBase64) {
        if (encryptedBase64 == null || encryptedBase64.isEmpty()) {
            return encryptedBase64;
        }
        try {
            byte[] combined = Base64.getDecoder().decode(encryptedBase64);
            // 按加密时的布局拆出前 12 字节 IV 与后续密文+认证标签
            byte[] iv = Arrays.copyOfRange(combined, 0, IV_LENGTH_BYTES);
            byte[] cipherBytes = Arrays.copyOfRange(combined, IV_LENGTH_BYTES, combined.length);
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.DECRYPT_MODE, secretKeySpec, new GCMParameterSpec(TAG_LENGTH_BITS, iv));
            byte[] plainBytes = cipher.doFinal(cipherBytes);
            return new String(plainBytes, StandardCharsets.UTF_8);
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to decrypt sensitive value", ex);
        }
    }

    /**
     * 通过 SHA-256 将配置密钥规整为固定 256 位 AES 密钥。
     *
     * @param rawSecret 原始配置密钥
     * @return AES-256 密钥规范
     */
    private static SecretKeySpec deriveKey(String rawSecret) {
        try {
            MessageDigest sha256 = MessageDigest.getInstance("SHA-256");
            byte[] keyBytes = sha256.digest(rawSecret.getBytes(StandardCharsets.UTF_8));
            return new SecretKeySpec(keyBytes, "AES");
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to derive AES key", ex);
        }
    }
}
