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

    private ProductionConfigurationValidator validValidator(
            String deploymentEnvironment,
            String databaseUrl,
            String databaseUsername,
            String stripeSecretKey,
            boolean startTlsRequired
    ) {
        return new ProductionConfigurationValidator(
                databaseUrl,
                databaseUsername,
                "database-password",
                deploymentEnvironment,
                "https://eventhub.example",
                "https://eventhub.example",
                true,
                "no-reply@eventhub.example",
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
