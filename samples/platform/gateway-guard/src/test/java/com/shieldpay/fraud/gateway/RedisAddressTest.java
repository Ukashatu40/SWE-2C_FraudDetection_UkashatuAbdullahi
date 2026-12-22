package com.shieldpay.fraud.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import io.lettuce.core.RedisURI;
import org.junit.jupiter.api.Test;

/** The password comes from Vault as REDIS_PASSWORD (samples/kubernetes), not inside the address, so it never appears in a log. */
class RedisAddressTest {

    @Test
    void thePasswordIsAddedWhenThereIsOne() {
        RedisURI uri = GatewayGuardApplication.redisUri("rediss://redis-gateway.fraud-data:6380", "secret");
        assertThat(uri.getCredentialsProvider().resolveCredentials().block().getPassword()).containsExactly("secret".toCharArray());
        assertThat(uri.isSsl()).isTrue();
        assertThat(uri.getPort()).isEqualTo(6380);
    }

    @Test
    void withoutAPasswordTheAddressIsUsedAsItIs() {
        assertThat(GatewayGuardApplication.redisUri("redis://localhost:6379", "").getCredentialsProvider().resolveCredentials().block().hasPassword()).isFalse();
    }
}
