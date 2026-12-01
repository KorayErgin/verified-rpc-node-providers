package com.example.custody.verification.service;

import com.example.custody.alert.service.AlertService;
import com.example.custody.verification.dto.VerificationResponse;
import com.example.custody.verification.entity.VerificationEvent;
import com.example.custody.verification.repository.VerificationEventRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class VerificationAuditService {
    private final VerificationEventRepository repository;
    private final AlertService alertService;

    @Transactional
    public void record(String clientId, VerificationResponse response) {
        repository.save(new VerificationEvent(response.requestId(), clientId, response.networkCode(),
                response.rpcMethod(), response.status(), response.requiredQuorum(),
                response.eligibleProviders(), response.respondedProviders(), response.agreementCount()));
        alertService.syncVerification(response.networkCode(), response.status(), response.requestId(),
                response.agreementCount(), response.requiredQuorum());
    }
}
