package com.sihe.emsbackend.controller;

import com.sihe.emsbackend.dto.MfaVerifyRequest;
import com.sihe.emsbackend.exception.InvalidCredentialsException;
import com.sihe.emsbackend.model.Host;
import com.sihe.emsbackend.model.User;
import com.sihe.emsbackend.service.AuthSessionService;
import com.sihe.emsbackend.service.HostService;
import com.sihe.emsbackend.service.MfaService;
import com.sihe.emsbackend.service.UserService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class MfaRevocationControllerTests {

    @Mock UserService userService;
    @Mock HostService hostService;
    @Mock MfaService mfaService;
    @Mock AuthSessionService authSessionService;

    @Test
    void blockedUserCannotUseAChallengeCreatedBeforeRevocation() {
        MfaVerifyRequest request = request();
        User user = new User();
        user.setId(10L);
        user.setEmail("blocked@example.com");
        user.setApprovalStatus("REJECTED");
        when(mfaService.getEmailForChallenge("challenge-1", "USER"))
                .thenReturn(user.getEmail());
        when(userService.getApprovedUserByEmailForUpdate(user.getEmail()))
                .thenThrow(new InvalidCredentialsException("This account is not available"));

        var response = new AuthController(userService, mfaService, authSessionService).verifyMfa(request);

        assertThat(response.getStatusCode().value()).isEqualTo(401);
        verify(mfaService, never()).verifyChallengeOrThrow("challenge-1", "123456", "USER", 10L);
        verify(authSessionService, never()).issueSession("USER", 10L, user.getEmail(), user);
    }

    @Test
    void blockedHostCannotUseAChallengeCreatedBeforeRevocation() {
        MfaVerifyRequest request = request();
        Host host = new Host();
        host.setId(20L);
        host.setEmail("blocked-host@example.com");
        host.setApprovalStatus("REJECTED");
        when(mfaService.getEmailForChallenge("challenge-1", "HOST"))
                .thenReturn(host.getEmail());
        when(hostService.getApprovedHostByEmailForUpdate(host.getEmail()))
                .thenThrow(new InvalidCredentialsException("This host account is not available"));

        var response = new HostController(hostService, mfaService, authSessionService).verifyHostMfa(request);

        assertThat(response.getStatusCode().value()).isEqualTo(401);
        verify(mfaService, never()).verifyChallengeOrThrow("challenge-1", "123456", "HOST", 20L);
        verify(authSessionService, never()).issueSession("HOST", 20L, host.getEmail(), host);
    }

    private MfaVerifyRequest request() {
        MfaVerifyRequest request = new MfaVerifyRequest();
        request.setChallengeId("challenge-1");
        request.setCode("123456");
        return request;
    }
}
