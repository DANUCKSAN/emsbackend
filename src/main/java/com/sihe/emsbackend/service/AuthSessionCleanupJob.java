package com.sihe.emsbackend.service;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
public class AuthSessionCleanupJob {

    private final AuthSessionService authSessionService;

    public AuthSessionCleanupJob(AuthSessionService authSessionService) {
        this.authSessionService = authSessionService;
    }

    @Scheduled(fixedDelayString = "${app.auth.session-cleanup-ms:3600000}")
    public void deleteExpiredOrRevokedSessions() {
        authSessionService.deleteExpiredOrRevokedSessions();
    }
}
