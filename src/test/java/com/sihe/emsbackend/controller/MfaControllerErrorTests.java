package com.sihe.emsbackend.controller;

import com.sihe.emsbackend.dto.HostLoginRequest;
import com.sihe.emsbackend.dto.LoginRequest;
import com.sihe.emsbackend.exception.MfaDeliveryException;
import com.sihe.emsbackend.model.Admin;
import com.sihe.emsbackend.model.Host;
import com.sihe.emsbackend.model.User;
import com.sihe.emsbackend.service.AdminService;
import com.sihe.emsbackend.service.AuthSessionService;
import com.sihe.emsbackend.service.HostService;
import com.sihe.emsbackend.service.MfaService;
import com.sihe.emsbackend.service.UserService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class MfaControllerErrorTests {

    @Mock
    private UserService userService;

    @Mock
    private HostService hostService;

    @Mock
    private AdminService adminService;

    @Mock
    private MfaService mfaService;

    @Mock
    private AuthSessionService authSessionService;

    @Test
    void userLoginReturnsStableServiceUnavailableErrorWhenDeliveryFails() {
        LoginRequest request = loginRequest();
        User user = new User();
        when(userService.login(request)).thenReturn(user);
        when(mfaService.createChallengeForUser(user))
                .thenThrow(new MfaDeliveryException("provider diagnostic"));

        var response = new AuthController(userService, mfaService, authSessionService).login(request);

        assertThat(response.getStatusCode().value()).isEqualTo(503);
        assertThat(response.getBody()).isEqualTo(Map.of("error", "mfa_delivery_unavailable"));
    }

    @Test
    void hostLoginReturnsStableServiceUnavailableErrorWhenDeliveryFails() {
        HostLoginRequest request = new HostLoginRequest();
        request.setEmail("host@example.com");
        request.setPassword("password");
        Host host = new Host();
        when(hostService.loginOrThrow(request.getEmail(), request.getPassword())).thenReturn(host);
        when(mfaService.createChallengeForHost(host))
                .thenThrow(new MfaDeliveryException("provider diagnostic"));

        var response = new HostController(hostService, mfaService, authSessionService).loginHost(request);

        assertThat(response.getStatusCode().value()).isEqualTo(503);
        assertThat(response.getBody()).isEqualTo(Map.of("error", "mfa_delivery_unavailable"));
    }

    @Test
    void adminLoginReturnsStableServiceUnavailableErrorWhenDeliveryFails() {
        LoginRequest request = loginRequest();
        Admin admin = new Admin();
        when(adminService.login(request)).thenReturn(admin);
        when(mfaService.createChallengeForAdmin(admin))
                .thenThrow(new MfaDeliveryException("provider diagnostic"));

        var response = new AdminAuthController(adminService, mfaService, authSessionService).login(request);

        assertThat(response.getStatusCode().value()).isEqualTo(503);
        assertThat(response.getBody()).isEqualTo(Map.of("error", "mfa_delivery_unavailable"));
    }

    private LoginRequest loginRequest() {
        LoginRequest request = new LoginRequest();
        request.setEmail("person@example.com");
        request.setPassword("password");
        return request;
    }
}
