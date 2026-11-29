package com.finledger.api.config;

import jakarta.annotation.PostConstruct;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Externalized application configuration bound from {@code app.*}.
 */
@Component
@ConfigurationProperties(prefix = "app")
public class AppProperties {

    private List<String> supportedCurrencies = List.of("INR", "USD");
    private Map<String, CurrencyConfig> currency = new HashMap<>();
    private String adminApiKey;
    private String ledgerHmacSecret;
    private long maxTransactionAmountMinor = 100_000_000_000L;
    private SqliteConfigProperties sqlite = new SqliteConfigProperties();
    private RateLimitProperties rateLimit = new RateLimitProperties();

    private byte[] decodedHmacSecret;

    @PostConstruct
    void validate() {
        if (maxTransactionAmountMinor <= 0) {
            throw new IllegalStateException(
                    "app.max-transaction-amount-minor must be a positive integer.");
        }
        if (rateLimit.getWindowSeconds() <= 0) {
            throw new IllegalStateException(
                    "app.rate-limit.window-seconds must be a positive integer.");
        }
        if (ledgerHmacSecret == null || ledgerHmacSecret.isBlank()) {
            throw new IllegalStateException(
                    "LEDGER_HMAC_SECRET (app.ledger-hmac-secret) must be configured and at least 32 bytes.");
        }
        try {
            decodedHmacSecret = Base64.getDecoder().decode(ledgerHmacSecret.trim());
        } catch (IllegalArgumentException ex) {
            throw new IllegalStateException("LEDGER_HMAC_SECRET must be valid Base64.", ex);
        }
        if (decodedHmacSecret.length < 32) {
            throw new IllegalStateException(
                    "LEDGER_HMAC_SECRET must decode to at least 32 bytes (256 bits).");
        }
    }

    public List<String> getSupportedCurrencies() {
        return supportedCurrencies;
    }

    public void setSupportedCurrencies(List<String> supportedCurrencies) {
        this.supportedCurrencies = supportedCurrencies;
    }

    public Map<String, CurrencyConfig> getCurrency() {
        return currency;
    }

    public void setCurrency(Map<String, CurrencyConfig> currency) {
        this.currency = currency;
    }

    public String getAdminApiKey() {
        return adminApiKey;
    }

    public void setAdminApiKey(String adminApiKey) {
        this.adminApiKey = adminApiKey;
    }

    public String getLedgerHmacSecret() {
        return ledgerHmacSecret;
    }

    public void setLedgerHmacSecret(String ledgerHmacSecret) {
        this.ledgerHmacSecret = ledgerHmacSecret;
    }

    public byte[] getDecodedHmacSecret() {
        return decodedHmacSecret.clone();
    }

    public SqliteConfigProperties getSqlite() {
        return sqlite;
    }

    public void setSqlite(SqliteConfigProperties sqlite) {
        this.sqlite = sqlite;
    }

    public long getMaxTransactionAmountMinor() {
        return maxTransactionAmountMinor;
    }

    public void setMaxTransactionAmountMinor(long maxTransactionAmountMinor) {
        this.maxTransactionAmountMinor = maxTransactionAmountMinor;
    }

    public RateLimitProperties getRateLimit() {
        return rateLimit;
    }

    public void setRateLimit(RateLimitProperties rateLimit) {
        this.rateLimit = rateLimit;
    }

    public static class RateLimitProperties {
        private boolean enabled = true;
        private int windowSeconds = 60;
        private int publicRequestsPerWindow = 60;
        private int authFailurePerWindow = 30;
        private int adminRequestsPerWindow = 60;
        private int transferRequestsPerWindow = 60;
        private int userRequestsPerWindow = 120;

        public boolean isEnabled() {
            return enabled;
        }

        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }

        public int getWindowSeconds() {
            return windowSeconds;
        }

        public void setWindowSeconds(int windowSeconds) {
            this.windowSeconds = windowSeconds;
        }

        public int getPublicRequestsPerWindow() {
            return publicRequestsPerWindow;
        }

        public void setPublicRequestsPerWindow(int publicRequestsPerWindow) {
            this.publicRequestsPerWindow = publicRequestsPerWindow;
        }

        public int getAuthFailurePerWindow() {
            return authFailurePerWindow;
        }

        public void setAuthFailurePerWindow(int authFailurePerWindow) {
            this.authFailurePerWindow = authFailurePerWindow;
        }

        public int getAdminRequestsPerWindow() {
            return adminRequestsPerWindow;
        }

        public void setAdminRequestsPerWindow(int adminRequestsPerWindow) {
            this.adminRequestsPerWindow = adminRequestsPerWindow;
        }

        public int getTransferRequestsPerWindow() {
            return transferRequestsPerWindow;
        }

        public void setTransferRequestsPerWindow(int transferRequestsPerWindow) {
            this.transferRequestsPerWindow = transferRequestsPerWindow;
        }

        public int getUserRequestsPerWindow() {
            return userRequestsPerWindow;
        }

        public void setUserRequestsPerWindow(int userRequestsPerWindow) {
            this.userRequestsPerWindow = userRequestsPerWindow;
        }
    }

    public static class CurrencyConfig {
        private int scale = 2;

        public int getScale() {
            return scale;
        }

        public void setScale(int scale) {
            this.scale = scale;
        }
    }

    public static class SqliteConfigProperties {
        private int busyTimeoutMs = 5000;
        private int retryCount = 3;
        private long retryWaitMs = 50;

        public int getBusyTimeoutMs() {
            return busyTimeoutMs;
        }

        public void setBusyTimeoutMs(int busyTimeoutMs) {
            this.busyTimeoutMs = busyTimeoutMs;
        }

        public int getRetryCount() {
            return retryCount;
        }

        public void setRetryCount(int retryCount) {
            this.retryCount = retryCount;
        }

        public long getRetryWaitMs() {
            return retryWaitMs;
        }

        public void setRetryWaitMs(long retryWaitMs) {
            this.retryWaitMs = retryWaitMs;
        }
    }
}
