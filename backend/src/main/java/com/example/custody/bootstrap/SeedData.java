package com.example.custody.bootstrap;

import com.example.custody.auth.service.ServiceClientAuthService;
import com.example.custody.provider.service.ProviderService;
import com.example.custody.user.service.UserService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.CommandLineRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Empty-system bootstrap: only auth principals when the database has none.
 * No demo providers, P2P peers, or mock RPC endpoints are created.
 */
@Configuration
public class SeedData {
    @Bean
    CommandLineRunner seedDevelopmentData(
            ProviderService providerService,
            UserService userService,
            ServiceClientAuthService serviceClientAuthService,
            @Value("${app.bootstrap.admin-password}") String adminPassword,
            @Value("${app.bootstrap.viewer-password}") String viewerPassword,
            @Value("${app.bootstrap.service-client-id}") String serviceClientId,
            @Value("${app.bootstrap.service-client-secret}") String serviceClientSecret) {
        return args -> {
            providerService.normalizeLegacyPriorities();
            if (!userService.hasUsers()) {
                userService.createBootstrapUsers(adminPassword, viewerPassword);
            }
            serviceClientAuthService.createBootstrapClient(serviceClientId, serviceClientSecret);
        };
    }
}
