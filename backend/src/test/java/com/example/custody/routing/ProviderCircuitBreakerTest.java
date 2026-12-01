package com.example.custody.routing;

import com.example.custody.routing.service.ProviderCircuitBreaker;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ProviderCircuitBreakerTest {
    @Test
    void opensAfterThreeFailuresAndResetsOnSuccess() {
        ProviderCircuitBreaker breaker = new ProviderCircuitBreaker();
        breaker.failure(42L);
        breaker.failure(42L);
        assertThat(breaker.isAvailable(42L)).isTrue();
        breaker.failure(42L);
        assertThat(breaker.isAvailable(42L)).isFalse();
        breaker.success(42L);
        assertThat(breaker.isAvailable(42L)).isTrue();
    }
}
