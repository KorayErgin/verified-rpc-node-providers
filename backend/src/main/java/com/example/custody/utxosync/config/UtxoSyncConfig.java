package com.example.custody.utxosync.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

@Configuration
public class UtxoSyncConfig {
    @Bean(name = "utxoSyncExecutor", destroyMethod = "shutdown")
    ExecutorService utxoSyncExecutor() {
        AtomicInteger sequence = new AtomicInteger();
        return Executors.newFixedThreadPool(16, task -> {
            Thread thread = new Thread(task, "bitcoin-sync-" + sequence.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        });
    }
}
