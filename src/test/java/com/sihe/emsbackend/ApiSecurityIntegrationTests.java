package com.sihe.emsbackend;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = "stripe.webhook-secret=whsec_test")
@AutoConfigureMockMvc
class ApiSecurityIntegrationTests {

    @Autowired
    private MockMvc mockMvc;

    @Test
    void publicEventCatalogueRemainsAccessible() throws Exception {
        mockMvc.perform(get("/api/events/all"))
                .andExpect(status().isOk());
    }

    @Test
    void anonymousUsersCannotReadAdminDashboard() throws Exception {
        mockMvc.perform(get("/api/admin/dashboard"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void anonymousUsersCannotCreateCheckoutSessions() throws Exception {
        mockMvc.perform(post("/api/payments/checkout-session")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Idempotency-Key", "request_12345678")
                        .content("{\"eventId\":1,\"quantity\":1,\"selectedSeats\":[\"A1\"]}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void anonymousUsersCannotResumeCheckoutSessions() throws Exception {
        mockMvc.perform(post("/api/payments/checkout-session/88/resume"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void hostReviewInboxIsNotPublic() throws Exception {
        mockMvc.perform(get("/api/reviews/host/1"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void firstAdminCannotBeBootstrappedWithoutSecret() throws Exception {
        mockMvc.perform(post("/api/admin/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "firstName":"Platform",
                                  "lastName":"Admin",
                                  "email":"admin@example.com",
                                  "password":"StrongPass!123"
                                }
                                """))
                .andExpect(status().isForbidden());
    }

    @Test
    void stripeWebhookRejectsInvalidSignatures() throws Exception {
        mockMvc.perform(post("/api/payments/webhook")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Stripe-Signature", "t=1,v1=invalid")
                        .content("{}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void unknownUserLoginReturnsUnauthorizedInsteadOfRollingBackAtCommit() throws Exception {
        mockMvc.perform(post("/api/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "email":"missing-user@example.invalid",
                                  "password":"Invalid-Password-123!"
                                }
                                """))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void unknownHostLoginReturnsUnauthorizedInsteadOfRollingBackAtCommit() throws Exception {
        mockMvc.perform(post("/api/hosts/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "email":"missing-host@example.invalid",
                                  "password":"Invalid-Password-123!"
                                }
                                """))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void unknownUserMfaChallengeReturnsUnauthorizedInsteadOfRollingBackAtCommit() throws Exception {
        mockMvc.perform(post("/api/login/verify-mfa")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "challengeId":"missing-challenge",
                                  "code":"123456"
                                }
                                """))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void unknownHostMfaChallengeReturnsUnauthorizedInsteadOfRollingBackAtCommit() throws Exception {
        mockMvc.perform(post("/api/hosts/login/verify-mfa")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "challengeId":"missing-challenge",
                                  "code":"123456"
                                }
                                """))
                .andExpect(status().isUnauthorized());
    }
}
