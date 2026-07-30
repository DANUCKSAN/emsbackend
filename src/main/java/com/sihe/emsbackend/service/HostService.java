package com.sihe.emsbackend.service;

import com.sihe.emsbackend.model.Host;
import com.sihe.emsbackend.dto.HostUpdateRequest;
import com.sihe.emsbackend.repository.HostRepository;
import com.sihe.emsbackend.exception.InvalidCredentialsException;
import com.sihe.emsbackend.exception.UserNotFoundException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.Period;
import java.util.Optional;
import java.util.Locale;

@Service
public class HostService {

    private final HostRepository hostRepository;
    private final PasswordEncoder passwordEncoder;

    public HostService(HostRepository hostRepository, PasswordEncoder passwordEncoder) {
        this.hostRepository = hostRepository;
        this.passwordEncoder = passwordEncoder;
    }

    // Register a new host
    public Host registerHost(Host host) throws Exception {
        // Ignore any persistence identity supplied to the public endpoint.
        host.setId(null);
        host.setEmail(normalizeEmail(host.getEmail()));
        if (emailExists(host.getEmail())) {
            throw new Exception("Email already in use");
        }

        // Ensure age is 18+
        if (host.getDateOfBirth() == null ||
                Period.between(host.getDateOfBirth(), LocalDate.now()).getYears() < 18) {
            throw new Exception("Host must be at least 18 years old");
        }

        // ✅ Correct usage — hash the password from the host object
        host.setPassword(passwordEncoder.encode(host.getPassword()));
        host.setApprovalStatus("PENDING");

        return hostRepository.save(host);
    }

    // Check if email is already registered
    public boolean emailExists(String email) {
        return hostRepository.existsByEmail(email);
    }

    public Optional<Host> login(String email, String rawPassword) {
        Optional<Host> hostOpt = hostRepository.findByEmail(normalizeEmail(email));
        if (hostOpt.isPresent()) {
            Host host = hostOpt.get();
            if (passwordEncoder.matches(rawPassword, host.getPassword())) {
                return Optional.of(host);
            }
        }
        return Optional.empty();
    }

    @Transactional
    public Host loginOrThrow(String email, String rawPassword) {
        Host host = hostRepository.findByEmailForUpdate(normalizeEmail(email))
                .orElseThrow(() -> new InvalidCredentialsException("Invalid email or password"));

        if (!passwordEncoder.matches(rawPassword, host.getPassword())) {
            throw new InvalidCredentialsException("Invalid email or password");
        }

        if (!"APPROVED".equalsIgnoreCase(host.getApprovalStatus())) {
            if ("REJECTED".equalsIgnoreCase(host.getApprovalStatus())) {
                throw new InvalidCredentialsException("Your host account was rejected by the admin");
            }
            throw new InvalidCredentialsException("Your host account is still pending admin approval");
        }

        return host;
    }



    public Host updateHost(Long id, HostUpdateRequest updatedHost) throws Exception {
        Optional<Host> existingHostOpt = hostRepository.findById(id);
        if (!existingHostOpt.isPresent()) {
            throw new Exception("Host not found");
        }

        Host existingHost = existingHostOpt.get();

        // Email and password changes require a dedicated re-verification flow.
        if (Period.between(updatedHost.dateOfBirth(), LocalDate.now()).getYears() < 18) {
            throw new IllegalArgumentException("Host must be at least 18 years old");
        }
        existingHost.setFirstName(updatedHost.firstName().trim());
        existingHost.setLastName(updatedHost.lastName().trim());
        existingHost.setMobileNumber(updatedHost.mobileNumber().trim());
        existingHost.setDateOfBirth(updatedHost.dateOfBirth());
        existingHost.setEventCategory(updatedHost.eventCategory().trim());

        return hostRepository.save(existingHost);
    }

    
public Optional<Host> getHostByEmail(String email) {
    return hostRepository.findByEmail(normalizeEmail(email));
}

@Transactional(noRollbackFor = {InvalidCredentialsException.class, UserNotFoundException.class})
public Host getApprovedHostByEmailForUpdate(String email) {
    Host host = hostRepository.findByEmailForUpdate(normalizeEmail(email))
            .orElseThrow(() -> new InvalidCredentialsException("Invalid verification challenge"));
    if (!"APPROVED".equalsIgnoreCase(host.getApprovalStatus())) {
        throw new InvalidCredentialsException("This host account is not available");
    }
    return host;
}

private String normalizeEmail(String email) {
    return email == null ? "" : email.trim().toLowerCase(Locale.ROOT);
}


}
