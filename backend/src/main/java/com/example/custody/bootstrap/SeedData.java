package com.example.custody.bootstrap;

import com.example.custody.p2p.dto.P2pNodeRequest;
import com.example.custody.p2p.service.P2pNodeService;
import com.example.custody.auth.service.ServiceClientAuthService;
import com.example.custody.provider.dto.ProviderRequest;
import com.example.custody.provider.service.ProviderService;
import com.example.custody.user.service.UserService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.CommandLineRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class SeedData {
    @Bean
    CommandLineRunner seedDevelopmentData(
            ProviderService providerService,
            P2pNodeService p2pNodeService,
            UserService userService,
            ServiceClientAuthService serviceClientAuthService,
            @Value("${app.bootstrap.admin-password}") String adminPassword,
            @Value("${app.bootstrap.viewer-password}") String viewerPassword,
            @Value("${app.bootstrap.service-client-id}") String serviceClientId,
            @Value("${app.bootstrap.service-client-secret}") String serviceClientSecret) {
        return args -> {
            providerService.normalizeLegacyPriorities();
            if (providerService.findAll().isEmpty()) {
                providerService.create(new ProviderRequest("PublicNode Ethereum", "ETHEREUM_MAINNET", "https://ethereum-rpc.publicnode.com", 1, "publicnode"));
                providerService.create(new ProviderRequest("dRPC Ethereum", "ETHEREUM_MAINNET", "https://eth.drpc.org", 2, "drpc"));
                providerService.create(new ProviderRequest("Solana Public RPC", "SOLANA_MAINNET", "https://api.mainnet-beta.solana.com", 1, "solana-foundation"));
                providerService.create(new ProviderRequest("Base Public RPC", "BASE_MAINNET", "https://mainnet.base.org", 1));
                p2pNodeService.create(new P2pNodeRequest("Bitcoin Signet institution node", "BITCOIN_SIGNET",
                        "seed.signet.bitcoin.sprovoost.nl", 38333, 1, 100));
            }

            if (!userService.hasUsers()) {
                userService.createBootstrapUsers(adminPassword, viewerPassword);
            }
            serviceClientAuthService.createBootstrapClient(serviceClientId, serviceClientSecret);
        };
    }
}
