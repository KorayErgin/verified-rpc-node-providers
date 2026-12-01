package com.example.custody.user.service;

import com.example.custody.user.entity.AppUser;
import com.example.custody.user.repository.AppUserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(readOnly = true)
@RequiredArgsConstructor
public class UserService {
    private final AppUserRepository userRepository;
    private final PasswordEncoder passwordEncoder;

    public AppUser findEnabledByUsername(String username) {
        return userRepository.findByUsername(username)
                .filter(AppUser::isEnabled)
                .orElse(null);
    }

    public boolean hasUsers() {
        return userRepository.count() > 0;
    }

    @Transactional
    public void createBootstrapUsers(String adminPassword, String viewerPassword) {
        userRepository.save(new AppUser("admin", passwordEncoder.encode(adminPassword), "ROLE_ADMIN"));
        userRepository.save(new AppUser("viewer", passwordEncoder.encode(viewerPassword), "ROLE_VIEWER"));
    }
}
