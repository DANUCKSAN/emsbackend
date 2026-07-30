package com.sihe.emsbackend.service;

import com.sihe.emsbackend.dto.LoginRequest;
import com.sihe.emsbackend.exception.InvalidCredentialsException;
import com.sihe.emsbackend.exception.UserNotFoundException;
import com.sihe.emsbackend.model.Admin;
import com.sihe.emsbackend.repository.AdminRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Locale;

@Service
public class AdminService {

    private static final String BOOTSTRAP_MARKER = "INITIAL_ADMIN";

    private final AdminRepository adminRepository;
    private final PasswordEncoder passwordEncoder;
    private final String setupToken;

    public AdminService(
            AdminRepository adminRepository,
            PasswordEncoder passwordEncoder,
            @Value("${app.admin.setup-token:}") String setupToken
    ) {
        this.adminRepository = adminRepository;
        this.passwordEncoder = passwordEncoder;
        this.setupToken = setupToken;
    }

    @Transactional
    public synchronized Admin registerFirstAdmin(Admin admin, String suppliedSetupToken) {
        if (!validSetupToken(suppliedSetupToken)) {
            throw new SecurityException("Admin bootstrap is not authorized");
        }
        if (adminRepository.count() != 0) {
            throw new IllegalStateException("Initial admin has already been configured");
        }

        admin.setId(null);
        admin.setEmail(normalizeEmail(admin.getEmail()));
        if (adminRepository.existsByEmail(admin.getEmail())) {
            throw new IllegalStateException("Initial admin has already been configured");
        }
        admin.setPassword(passwordEncoder.encode(admin.getPassword()));
        admin.setBootstrapMarker(BOOTSTRAP_MARKER);
        return adminRepository.saveAndFlush(admin);
    }

    public Admin login(LoginRequest loginRequest) {
        String email = normalizeEmail(loginRequest.getEmail());
        Admin admin = adminRepository.findByEmail(email)
                .orElseThrow(() -> new InvalidCredentialsException("Invalid email or password"));

        if (!passwordEncoder.matches(loginRequest.getPassword(), admin.getPassword())) {
            throw new InvalidCredentialsException("Invalid email or password");
        }
        return admin;
    }

    public Admin getByEmail(String email) {
        return adminRepository.findByEmail(normalizeEmail(email))
                .orElseThrow(() -> new UserNotFoundException("Admin not found"));
    }

    private boolean validSetupToken(String suppliedSetupToken) {
        if (setupToken == null || setupToken.isBlank() || suppliedSetupToken == null) {
            return false;
        }
        return MessageDigest.isEqual(
                setupToken.getBytes(StandardCharsets.UTF_8),
                suppliedSetupToken.getBytes(StandardCharsets.UTF_8)
        );
    }

    private String normalizeEmail(String email) {
        if (email == null) {
            return "";
        }
        return email.trim().toLowerCase(Locale.ROOT);
    }
}
