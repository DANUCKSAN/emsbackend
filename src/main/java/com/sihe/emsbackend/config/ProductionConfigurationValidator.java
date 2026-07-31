package com.sihe.emsbackend.config;

import jakarta.annotation.PostConstruct;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.util.Arrays;
import java.util.Locale;

@Component
@Profile("prod")
public class ProductionConfigurationValidator {

    private final String databaseUrl;
    private final String databaseUsername;
    private final String databasePassword;
    private final String deploymentEnvironment;
    private final String frontendUrl;
    private final String corsOrigins;
    private final boolean mailEnabled;
    private final String mailFrom;
    private final String mailRecipientOverride;
    private final String mailHost;
    private final String mailUsername;
    private final String mailPassword;
    private final boolean mailSmtpAuth;
    private final boolean mailStarttlsEnabled;
    private final boolean mailStarttlsRequired;
    private final String stripeSecretKey;
    private final String stripeWebhookSecret;
    private final String stripeCurrency;
    private final int stripeCheckoutExpirationMinutes;
    private final boolean authRateLimitEnabled;

    public ProductionConfigurationValidator(
            @Value("${spring.datasource.url:}") String databaseUrl,
            @Value("${spring.datasource.username:}") String databaseUsername,
            @Value("${spring.datasource.password:}") String databasePassword,
            @Value("${app.deployment-environment:}") String deploymentEnvironment,
            @Value("${app.frontend-url:}") String frontendUrl,
            @Value("${app.cors.allowed-origins:}") String corsOrigins,
            @Value("${app.mail.enabled:false}") boolean mailEnabled,
            @Value("${app.mail.from:}") String mailFrom,
            @Value("${app.mail.recipient-override:}") String mailRecipientOverride,
            @Value("${spring.mail.host:}") String mailHost,
            @Value("${spring.mail.username:}") String mailUsername,
            @Value("${spring.mail.password:}") String mailPassword,
            @Value("${spring.mail.properties.mail.smtp.auth:true}") boolean mailSmtpAuth,
            @Value("${spring.mail.properties.mail.smtp.starttls.enable:true}") boolean mailStarttlsEnabled,
            @Value("${spring.mail.properties.mail.smtp.starttls.required:true}") boolean mailStarttlsRequired,
            @Value("${stripe.secret-key:}") String stripeSecretKey,
            @Value("${stripe.webhook-secret:}") String stripeWebhookSecret,
            @Value("${stripe.currency:aud}") String stripeCurrency,
            @Value("${stripe.checkout-expiration-minutes:35}") int stripeCheckoutExpirationMinutes,
            @Value("${app.auth.rate-limit.enabled:true}") boolean authRateLimitEnabled
    ) {
        this.databaseUrl = databaseUrl;
        this.databaseUsername = databaseUsername;
        this.databasePassword = databasePassword;
        this.deploymentEnvironment = deploymentEnvironment;
        this.frontendUrl = frontendUrl;
        this.corsOrigins = corsOrigins;
        this.mailEnabled = mailEnabled;
        this.mailFrom = mailFrom;
        this.mailRecipientOverride = mailRecipientOverride;
        this.mailHost = mailHost;
        this.mailUsername = mailUsername;
        this.mailPassword = mailPassword;
        this.mailSmtpAuth = mailSmtpAuth;
        this.mailStarttlsEnabled = mailStarttlsEnabled;
        this.mailStarttlsRequired = mailStarttlsRequired;
        this.stripeSecretKey = stripeSecretKey;
        this.stripeWebhookSecret = stripeWebhookSecret;
        this.stripeCurrency = stripeCurrency;
        this.stripeCheckoutExpirationMinutes = stripeCheckoutExpirationMinutes;
        this.authRateLimitEnabled = authRateLimitEnabled;
    }

    @PostConstruct
    public void validate() {
        String normalizedEnvironment = deploymentEnvironment.trim().toLowerCase(Locale.ROOT);
        require("staging".equals(normalizedEnvironment) || "production".equals(normalizedEnvironment),
                "DEPLOYMENT_ENVIRONMENT must be staging or production");
        require(databaseUrl.startsWith("jdbc:mysql:"), "DATABASE_URL must be a MySQL JDBC URL");
        require(!databaseUrl.toLowerCase(Locale.ROOT).contains("usessl=false")
                        && !databaseUrl.toLowerCase(Locale.ROOT).contains("sslmode=disabled"),
                "DATABASE_URL must not explicitly disable transport security");
        require(!databaseUsername.isBlank() && !"root".equalsIgnoreCase(databaseUsername),
                "DATABASE_USERNAME must be a dedicated non-root account");
        require(!databasePassword.isBlank(), "DATABASE_PASSWORD must be configured");
        if ("production".equals(normalizedEnvironment)) {
            requireNotPlaceholder(databasePassword, "DATABASE_PASSWORD");
        }
        requireHttps(frontendUrl, "FRONTEND_URL");
        require(!corsOrigins.isBlank() && !corsOrigins.contains("*"),
                "CORS_ALLOWED_ORIGINS must contain exact HTTPS origins");
        Arrays.stream(corsOrigins.split(","))
                .map(String::trim)
                .forEach(origin -> requireHttps(origin, "CORS_ALLOWED_ORIGINS"));

        require(mailEnabled, "MAIL_ENABLED must be true because sign-in requires email MFA");
        require(!mailHost.isBlank(), "MAIL_HOST must be configured");
        require(!mailUsername.isBlank(), "MAIL_USERNAME must be configured");
        require(!mailPassword.isBlank(), "MAIL_PASSWORD must be configured");
        require(mailSmtpAuth, "MAIL_SMTP_AUTH must be true");
        require(mailStarttlsEnabled, "MAIL_STARTTLS_ENABLED must be true");
        require(mailStarttlsRequired, "MAIL_STARTTLS_REQUIRED must be true");
        require(mailFrom.contains("@") && !mailFrom.endsWith("@eventhub.local"),
                "MAIL_FROM must be a verified production sender");

        if ("production".equals(normalizedEnvironment)) {
            require(mailRecipientOverride == null || mailRecipientOverride.isBlank(),
                    "MAIL_RECIPIENT_OVERRIDE must be empty in production");
            require(!mailFrom.trim().toLowerCase(Locale.ROOT).endsWith("@resend.dev"),
                    "production MAIL_FROM must use a verified application domain");
            requireNotPlaceholder(mailUsername, "MAIL_USERNAME");
            requireNotPlaceholder(mailPassword, "MAIL_PASSWORD");
            require(stripeSecretKey.startsWith("sk_live_"),
                    "production STRIPE_SECRET_KEY must be a live-mode key");
            requireNotPlaceholder(stripeSecretKey, "STRIPE_SECRET_KEY");
            requireNotPlaceholder(stripeWebhookSecret, "STRIPE_WEBHOOK_SECRET");
        } else {
            require(stripeSecretKey.startsWith("sk_test_"),
                    "staging STRIPE_SECRET_KEY must be a test-mode key");
        }
        require(stripeWebhookSecret.startsWith("whsec_") && stripeWebhookSecret.length() >= 16,
                "STRIPE_WEBHOOK_SECRET must be configured");
        require("aud".equalsIgnoreCase(stripeCurrency),
                "Only AUD is supported until currency exponent handling is implemented");
        require(stripeCheckoutExpirationMinutes >= 31 && stripeCheckoutExpirationMinutes <= 24 * 60,
                "STRIPE_CHECKOUT_EXPIRATION_MINUTES must be between 31 and 1440");
        require(authRateLimitEnabled, "Authentication rate limiting cannot be disabled in production");
    }

    private void requireHttps(String value, String name) {
        try {
            URI uri = URI.create(value);
            require("https".equalsIgnoreCase(uri.getScheme())
                            && uri.getHost() != null
                            && (uri.getPath() == null || uri.getPath().isEmpty())
                            && uri.getQuery() == null
                            && uri.getFragment() == null
                            && uri.getUserInfo() == null,
                    name + " must use an absolute HTTPS origin");
        } catch (IllegalArgumentException exception) {
            throw new IllegalStateException(name + " must use an absolute HTTPS origin", exception);
        }
    }

    private void require(boolean condition, String message) {
        if (!condition) {
            throw new IllegalStateException("Invalid production configuration: " + message);
        }
    }

    private void requireNotPlaceholder(String value, String name) {
        String normalizedValue = value.toLowerCase(Locale.ROOT);
        require(!normalizedValue.contains("replace")
                        && !normalizedValue.contains("placeholder")
                        && !normalizedValue.contains("not_a_real"),
                name + " must not be a placeholder");
    }
}
