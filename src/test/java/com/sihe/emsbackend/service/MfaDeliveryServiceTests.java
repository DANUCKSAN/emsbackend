package com.sihe.emsbackend.service;

import com.sihe.emsbackend.exception.MfaDeliveryException;
import jakarta.mail.Message;
import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.mail.MailSendException;
import org.springframework.mail.javamail.JavaMailSender;

import java.util.Properties;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.same;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class MfaDeliveryServiceTests {

    @Mock
    private ObjectProvider<JavaMailSender> mailSenderProvider;

    @Mock
    private JavaMailSender mailSender;

    private MimeMessage message;

    @BeforeEach
    void setUp() {
        message = new MimeMessage(Session.getInstance(new Properties()));
    }

    @Test
    void sendsToConfiguredOverrideAndReportsThatInbox() throws Exception {
        MfaDeliveryService service = serviceWithOverride("owner@resend-account.example");

        MfaDeliveryService.DeliveryReceipt receipt = service.sendLoginCode(
                "customer@example.com",
                "123456",
                "USER"
        );

        assertThat(receipt.recipientEmail()).isEqualTo("owner@resend-account.example");
        assertThat(message.getRecipients(Message.RecipientType.TO))
                .extracting(Object::toString)
                .containsExactly("owner@resend-account.example");
        assertThat(message.getSubject()).isEqualTo("Your EventHub verification code");
        verify(mailSender).send(same(message));
    }

    @Test
    void sendsToPrincipalWhenOverrideIsBlank() throws Exception {
        MfaDeliveryService service = serviceWithOverride("   ");

        MfaDeliveryService.DeliveryReceipt receipt = service.sendLoginCode(
                "customer@example.com",
                "123456",
                "HOST"
        );

        assertThat(receipt.recipientEmail()).isEqualTo("customer@example.com");
        assertThat(message.getRecipients(Message.RecipientType.TO))
                .extracting(Object::toString)
                .containsExactly("customer@example.com");
    }

    @Test
    void providerFailureReturnsOnlyTheStableDeliveryError() {
        MfaDeliveryService service = serviceWithOverride("");
        doThrow(new MailSendException("provider diagnostic must not reach the client"))
                .when(mailSender).send(any(MimeMessage.class));

        assertThatThrownBy(() -> service.sendLoginCode("customer@example.com", "123456", "ADMIN"))
                .isInstanceOf(MfaDeliveryException.class)
                .hasMessage("MFA email delivery failed")
                .hasCauseInstanceOf(MailSendException.class)
                .message()
                .doesNotContain("provider diagnostic");
    }

    @Test
    void rejectsRecipientOverrideInProductionEvenWithoutTheProdProfile() {
        assertThatThrownBy(() -> new MfaDeliveryService(
                mailSenderProvider,
                true,
                "no-reply@eventhub.example",
                "owner@example.com",
                "production",
                10
        ))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("MAIL_RECIPIENT_OVERRIDE must be empty in production");
    }

    private MfaDeliveryService serviceWithOverride(String recipientOverride) {
        when(mailSenderProvider.getIfAvailable()).thenReturn(mailSender);
        when(mailSender.createMimeMessage()).thenReturn(message);
        return new MfaDeliveryService(
                mailSenderProvider,
                true,
                "onboarding@resend.dev",
                recipientOverride,
                "local",
                10
        );
    }
}
