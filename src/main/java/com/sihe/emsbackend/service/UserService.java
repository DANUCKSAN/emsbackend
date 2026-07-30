package com.sihe.emsbackend.service;

import com.sihe.emsbackend.dto.LoginRequest;
import com.sihe.emsbackend.exception.InvalidCredentialsException;
import com.sihe.emsbackend.exception.UserNotFoundException;
import com.sihe.emsbackend.model.User;
import com.sihe.emsbackend.repository.UserRepository;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Locale;

@Service
public class UserService {
    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;

    public UserService(UserRepository userRepository, PasswordEncoder passwordEncoder) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
    }

    public User register(User user) {
        // Public registration always creates a new identity. Never allow a
        // client-supplied persistence id to make Spring Data merge an account.
        user.setId(null);
        user.setEmail(normalizeEmail(user.getEmail()));
        if (userRepository.existsByEmail(user.getEmail())) {
            throw new IllegalArgumentException("Email already in use");
        }

        user.setPassword(passwordEncoder.encode(user.getPassword()));
        user.setApprovalStatus("APPROVED");
        return userRepository.save(user);
    }

    @Transactional
    public User login(LoginRequest loginRequest) {
        User user = userRepository.findByEmailForUpdate(normalizeEmail(loginRequest.getEmail()))
                .orElseThrow(() -> new InvalidCredentialsException("Invalid email or password"));

        if (!passwordEncoder.matches(loginRequest.getPassword(), user.getPassword())) {
            throw new InvalidCredentialsException("Invalid email or password");
        }

        if (!"APPROVED".equalsIgnoreCase(user.getApprovalStatus())) {
            throw new InvalidCredentialsException("This account is not available");
        }
        return user;
    }

    public User getUserByEmail(String email) {
        return userRepository.findByEmail(normalizeEmail(email))
                .orElseThrow(() -> new UserNotFoundException("User not found"));
    }

    @Transactional(noRollbackFor = {InvalidCredentialsException.class, UserNotFoundException.class})
    public User getApprovedUserByEmailForUpdate(String email) {
        User user = userRepository.findByEmailForUpdate(normalizeEmail(email))
                .orElseThrow(() -> new UserNotFoundException("User not found"));
        if (!"APPROVED".equalsIgnoreCase(user.getApprovalStatus())) {
            throw new InvalidCredentialsException("This account is not available");
        }
        return user;
    }

    private String normalizeEmail(String email) {
        return email == null ? "" : email.trim().toLowerCase(Locale.ROOT);
    }
}
