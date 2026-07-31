package com.sihe.emsbackend.service;

import com.sihe.emsbackend.exception.MfaDeliveryException;
import jakarta.mail.internet.MimeMessage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Service;

@Service
public class MfaDeliveryService {

    private static final Logger LOGGER = LoggerFactory.getLogger(MfaDeliveryService.class);

    private final ObjectProvider<JavaMailSender> mailSenderProvider;
    private final boolean mailEnabled;
    private final String fromEmail;
    private final String recipientOverride;
    private final int expiryMinutes;

    public MfaDeliveryService(
            ObjectProvider<JavaMailSender> mailSenderProvider,
            @Value("${app.mail.enabled:false}") boolean mailEnabled,
            @Value("${app.mail.from:no-reply@eventhub.local}") String fromEmail,
            @Value("${app.mail.recipient-override:}") String recipientOverride,
            @Value("${app.deployment-environment:local}") String deploymentEnvironment,
            @Value("${app.mfa.expiry-minutes:10}") int expiryMinutes
    ) {
        this.mailSenderProvider = mailSenderProvider;
        this.mailEnabled = mailEnabled;
        this.fromEmail = fromEmail;
        this.recipientOverride = recipientOverride == null ? "" : recipientOverride.trim();
        if ("production".equalsIgnoreCase(deploymentEnvironment == null ? "" : deploymentEnvironment.trim())
                && !this.recipientOverride.isBlank()) {
            throw new IllegalStateException("MAIL_RECIPIENT_OVERRIDE must be empty in production");
        }
        this.expiryMinutes = expiryMinutes;
    }

    public DeliveryReceipt sendLoginCode(String email, String code, String principalType) {
        if (!mailEnabled) {
            throw new MfaDeliveryException("MFA email delivery is unavailable");
        }

        try {
            JavaMailSender mailSender = mailSenderProvider.getIfAvailable();
            if (mailSender == null) {
                throw new MfaDeliveryException("MFA email delivery is unavailable");
            }
            MimeMessage message = mailSender.createMimeMessage();
            MimeMessageHelper helper = new MimeMessageHelper(message, false, "UTF-8");
            String deliveryEmail = recipientOverride.isBlank() ? email : recipientOverride;
            helper.setFrom(fromEmail);
            helper.setTo(deliveryEmail);
            helper.setSubject("Your EventHub verification code");
            helper.setText(buildHtmlMessage(code, principalType), true);
            mailSender.send(message);
            return new DeliveryReceipt(deliveryEmail);
        } catch (MfaDeliveryException exception) {
            throw exception;
        } catch (Exception exception) {
            LOGGER.error(
                    "MFA email delivery failed for principal type {} (cause: {})",
                    principalType,
                    exception.getClass().getSimpleName()
            );
            throw new MfaDeliveryException("MFA email delivery failed", exception);
        }
    }

    private String buildHtmlMessage(String code, String principalType) {
        return "<div style='font-family:Segoe UI,Tahoma,sans-serif;padding:24px;color:#102a43;'>"
                + "<h2 style='margin-bottom:12px;'>EventHub sign-in verification</h2>"
                + "<p>Your " + principalType.toLowerCase() + " login code is:</p>"
                + "<div style='display:inline-block;padding:12px 18px;background:#eff6ff;"
                + "border:1px solid #bfdbfe;border-radius:12px;font-size:28px;font-weight:700;"
                + "letter-spacing:6px;color:#1d4ed8;'>" + code + "</div>"
                + "<p style='margin-top:16px;'>This code expires in " + expiryMinutes + " minutes.</p>"
                + "</div>";
    }

    public record DeliveryReceipt(String recipientEmail) {
    }
}
