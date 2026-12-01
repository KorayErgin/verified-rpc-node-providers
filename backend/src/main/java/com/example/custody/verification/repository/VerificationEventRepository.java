package com.example.custody.verification.repository;

import com.example.custody.verification.entity.VerificationEvent;
import org.springframework.data.jpa.repository.JpaRepository;

public interface VerificationEventRepository extends JpaRepository<VerificationEvent, Long> {
}
