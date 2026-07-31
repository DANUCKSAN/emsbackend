package com.sihe.emsbackend.config;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThatNoException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ProductionConfigurationValidatorTests {

    @Test
    void acceptsHardenedStagingConfigurationWithTestModeStripe() {
        ProductionConfigurationValidator validator = validValidator(
                "staging",
                "jdbc:mysql://database.example/eventhub?sslMode=VERIFY_IDENTITY&serverTimezone=UTC",
                "eventhub_app",
                "sk_test_ci_not_a_real_key",
                true
        );

        assertThatNoException().isThrownBy(validator::validate);
    }

    @Test
    void rejectsTestModeStripeKeyInProduction() {
        ProductionConfigurationValidator validator = validValidator(
                "production",
                "jdbc:mysql://database.example/eventhub?sslMode=VERIFY_IDENTITY&serverTimezone=UTC",
                "eventhub_app",
                "sk_test_example",
                true
        );

        assertThatThrownBy(validator::validate)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("live-mode key");
    }

    @Test
    void rejectsPlaceholderLiveKeyInProduction() {
        ProductionConfigurationValidator validator = validValidator(
                "production",
                "jdbc:mysql://database.example/eventhub?sslMode=VERIFY_IDENTITY&serverTimezone=UTC",
                "eventhub_app",
                "sk_live_not_a_real_key",
                true
        );

        assertThatThrownBy(validator::validate)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("must not be a placeholder");
    }

    @Test
    void rejectsDatabaseTransportSecurityBeingDisabled() {
        ProductionConfigurationValidator validator = validValidator(
                "staging",
                "jdbc:mysql://database.example/eventhub?useSSL=false",
                "eventhub_app",
                "sk_test_example",
                true
        );

        assertThatThrownBy(validator::validate)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("transport security");
    }

    @Test
    void rejectsSmtpWithoutRequiredStartTls() {
        ProductionConfigurationValidator validator = validValidator(
                "staging",
                "jdbc:mysql://database.example/eventhub?sslMode=VERIFY_IDENTITY",
                "eventhub_app",
                "sk_test_example",
                false
        );

        assertThatThrownBy(validator::validate)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("MAIL_STARTTLS_REQUIRED");
    }

    @Test
    void acceptsRecipientOverrideInStaging() {
        ProductionConfigurationValidator validator = validValidator(
                "staging",
                "jdbc:mysql://database.example/eventhub?sslMode=VERIFY_IDENTITY",
                "eventhub_app",
                "sk_test_example",
                true,
                "owner@resend-account.example"
        );

        assertThatNoException().isThrownBy(validator::validate);
    }

    @Test
    void rejectsRecipientOverrideInProduction() {
        ProductionConfigurationValidator validator = validValidator(
                "production",
                "jdbc:mysql://database.example/eventhub?sslMode=VERIFY_IDENTITY",
                "eventhub_app",
                "sk_live_valid_value",
                true,
                "owner@resend-account.example"
        );

        assertThatThrownBy(validator::validate)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("MAIL_RECIPIENT_OVERRIDE must be empty in production");
    }

    @Test
    void rejectsResendOnboardingSenderInProduction() {
        ProductionConfigurationValidator validator = validValidator(
                "production",
                "jdbc:mysql://database.example/eventhub?sslMode=VERIFY_IDENTITY",
                "eventhub_app",
                "sk_live_valid_value",
                true,
                "",
                "onboarding@resend.dev"
        );

        assertThatThrownBy(validator::validate)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("verified application domain");
    }

    private ProductionConfigurationValidator validValidator(
            String deploymentEnvironment,
            String databaseUrl,
            String databaseUsername,
            String stripeSecretKey,
            boolean startTlsRequired
    ) {
        return validValidator(
                deploymentEnvironment,
                databaseUrl,
                databaseUsername,
                stripeSecretKey,
                startTlsRequired,
                ""
        );
    }

    private ProductionConfigurationValidator validValidator(
            String deploymentEnvironment,
            String databaseUrl,
            String databaseUsername,
            String stripeSecretKey,
            boolean startTlsRequired,
            String recipientOverride
    ) {
        return validValidator(
                deploymentEnvironment,
                databaseUrl,
                databaseUsername,
                stripeSecretKey,
                startTlsRequired,
                recipientOverride,
                "no-reply@eventhub.example"
        );
    }

    private ProductionConfigurationValidator validValidator(
            String deploymentEnvironment,
            String databaseUrl,
            String databaseUsername,
            String stripeSecretKey,
            boolean startTlsRequired,
            String recipientOverride,
            String mailFrom
    ) {
        return new ProductionConfigurationValidator(
                databaseUrl,
                databaseUsername,
                "database-password",
                deploymentEnvironment,
                "https://eventhub.example",
                "https://eventhub.example",
                true,
                mailFrom,
                recipientOverride,
                "smtp.eventhub.example",
                "smtp-user",
                "smtp-password",
                true,
                true,
                startTlsRequired,
                stripeSecretKey,
                "whsec_example_secret",
                "aud",
                35,
                true
        );
    }
}
