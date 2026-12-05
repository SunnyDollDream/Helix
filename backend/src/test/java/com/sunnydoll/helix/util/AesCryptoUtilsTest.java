package com.sunnydoll.helix.util;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class AesCryptoUtilsTest {

    @Test
    void encryptAndDecryptRoundTrip() {
        AesCryptoUtils.init("unit-test-secret-key-2026");

        String secret = "ghp_ExampleSecretToken1234567890";
        String cipher1 = AesCryptoUtils.encrypt(secret);
        String cipher2 = AesCryptoUtils.encrypt(secret);

        assertThat(cipher1).isNotEqualTo(secret);
        assertThat(cipher1).isNotEqualTo(cipher2);
        assertThat(AesCryptoUtils.decrypt(cipher1)).isEqualTo(secret);
        assertThat(AesCryptoUtils.decrypt(cipher2)).isEqualTo(secret);
    }
}
