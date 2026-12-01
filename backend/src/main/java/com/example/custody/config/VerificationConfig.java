package com.example.custody.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

@Configuration
public class VerificationConfig {
    @Bean(name = "verificationExecutor", destroyMethod = "shutdown")
    @Primary
    ExecutorService verificationExecutor() {
        AtomicInteger sequence = new AtomicInteger();
        return Executors.newFixedThreadPool(8, task -> {
            Thread thread = new Thread(task, "rpc-verify-" + sequence.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        });
    }
}
