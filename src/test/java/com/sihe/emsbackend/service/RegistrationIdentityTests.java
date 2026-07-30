package com.sihe.emsbackend.service;

import com.sihe.emsbackend.model.Host;
import com.sihe.emsbackend.model.User;
import com.sihe.emsbackend.repository.HostRepository;
import com.sihe.emsbackend.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class RegistrationIdentityTests {

    @Mock UserRepository userRepository;
    @Mock HostRepository hostRepository;
    @Mock PasswordEncoder passwordEncoder;

    @Test
    void publicUserRegistrationDiscardsClientSuppliedPersistenceId() {
        User user = new User();
        user.setId(42L);
        user.setEmail("new-user@example.com");
        user.setPassword("StrongPass!123");
        when(userRepository.existsByEmail(user.getEmail())).thenReturn(false);
        when(passwordEncoder.encode(user.getPassword())).thenReturn("encoded-password");
        when(userRepository.save(any(User.class))).thenAnswer(invocation -> invocation.getArgument(0));

        User saved = new UserService(userRepository, passwordEncoder).register(user);

        assertThat(saved.getId()).isNull();
        assertThat(saved.getApprovalStatus()).isEqualTo("APPROVED");
    }

    @Test
    void publicHostRegistrationDiscardsClientSuppliedPersistenceId() throws Exception {
        Host host = new Host();
        host.setId(84L);
        host.setEmail("new-host@example.com");
        host.setPassword("StrongPass!123");
        host.setDateOfBirth(LocalDate.now().minusYears(30));
        when(hostRepository.existsByEmail(host.getEmail())).thenReturn(false);
        when(passwordEncoder.encode(host.getPassword())).thenReturn("encoded-password");
        when(hostRepository.save(any(Host.class))).thenAnswer(invocation -> invocation.getArgument(0));

        Host saved = new HostService(hostRepository, passwordEncoder).registerHost(host);

        assertThat(saved.getId()).isNull();
        assertThat(saved.getApprovalStatus()).isEqualTo("PENDING");
    }
}
