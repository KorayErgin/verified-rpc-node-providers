package com.example.custody.network;

import com.example.custody.provider.entity.Provider;
import com.example.custody.provider.repository.ProviderRepository;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

class ProviderRateLimitServiceTest {
    private final ProviderRepository repository = mock(ProviderRepository.class);
    private final ProviderRateLimitService service = new ProviderRateLimitService(repository);

    @Test
    void reservesTwentyPercentOfContractedCapacity() {
        Provider provider = provider(5);

        for (int i = 0; i < 4; i++) service.beforeRequest(provider);

        assertThatThrownBy(() -> service.beforeRequest(provider))
                .isInstanceOfSatisfying(RpcTransportException.class,
                        error -> assertThat(error.code()).isEqualTo("LOCAL_RATE_LIMITED"));
    }

    @Test
    void upstream429CreatesAtLeastOneMinutePersistentCooldown() {
        Provider provider = provider(75);
        when(repository.findById(1L)).thenReturn(Optional.of(provider));
        Instant started = Instant.now();

        service.upstreamRateLimited(provider, null);

        assertThat(provider.getRateLimitedUntil()).isAfterOrEqualTo(started.plusSeconds(60));
        assertThat(provider.getRateLimitStrikes()).isEqualTo(1);
        assertThatThrownBy(() -> service.beforeRequest(provider))
                .isInstanceOfSatisfying(RpcTransportException.class,
                        error -> assertThat(error.code()).isEqualTo("UPSTREAM_RATE_LIMITED"));
        verify(repository).save(provider);
    }

    @Test
    void retryAfterAndRepeated429UseIncreasingBackoff() {
        Provider provider = provider(75);
        when(repository.findById(1L)).thenReturn(Optional.of(provider));

        service.upstreamRateLimited(provider, Duration.ofSeconds(90));
        Instant first = provider.getRateLimitedUntil();
        service.upstreamRateLimited(provider, null);

        assertThat(provider.getRateLimitStrikes()).isEqualTo(2);
        assertThat(provider.getRateLimitedUntil()).isAfter(first);
    }

    @Test
    void successfulRecoveryProbeClearsCooldownImmediately() {
        Provider provider = provider(75);
        when(repository.findById(1L)).thenReturn(Optional.of(provider));
        service.upstreamRateLimited(provider, null);

        service.success(provider);

        assertThat(provider.getRateLimitedUntil()).isNull();
        assertThat(provider.getRateLimitStrikes()).isZero();
        service.beforeRequest(provider);
    }

    @Test
    void automaticBackoffIsCappedAtThreeMinutes() {
        Provider provider = provider(75);
        when(repository.findById(1L)).thenReturn(Optional.of(provider));

        for (int i = 0; i < 6; i++) service.upstreamRateLimited(provider, null);

        assertThat(provider.getRateLimitedUntil())
                .isBeforeOrEqualTo(Instant.now().plusSeconds(181));
    }

    private Provider provider(int maxRps) {
        Provider provider = new Provider("provider", "ETHEREUM_MAINNET", "https://provider.example", 1);
        provider.setId(1L);
        provider.setMaxRps(maxRps);
        return provider;
    }
}
