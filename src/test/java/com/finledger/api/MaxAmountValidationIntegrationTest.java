package com.finledger.api;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.nio.file.Path;
import java.util.UUID;

import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class MaxAmountValidationIntegrationTest {

    private static final String ADMIN_KEY = "test-admin-secret-key-for-junit";
    private static final long MAX_AMOUNT = 100_000_000_000L;

    @TempDir
    static Path tempDir;

    @DynamicPropertySource
    static void registerTempDb(DynamicPropertyRegistry registry) {
        String dbFile = tempDir.resolve("max_amount_" + UUID.randomUUID() + ".db").toString();
        registry.add("spring.datasource.url", () -> "jdbc:sqlite:" + dbFile);
    }

    @Autowired
    private WebApplicationContext context;

    @Autowired
    private ObjectMapper objectMapper;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context)
                .apply(springSecurity())
                .build();
    }

    @Test
    void fundingAndTransferRespectMaxAmountAndRejectOverflowValues() throws Exception {
        UserWallet alice = registerAndCreateWallet("max_alice");
        UserWallet bob = registerAndCreateWallet("max_bob");

        // Normal valid amount succeeds
        mockMvc.perform(post("/admin/funding")
                        .header("X-Admin-API-Key", ADMIN_KEY)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"walletId\":\"" + alice.walletId() + "\",\"amountMinor\":5000,\"currencyCode\":\"INR\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.balanceMinor").value(5000));

        // Amount above max is rejected on funding
        mockMvc.perform(post("/admin/funding")
                        .header("X-Admin-API-Key", ADMIN_KEY)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"walletId\":\"" + alice.walletId() + "\",\"amountMinor\":" + (MAX_AMOUNT + 1) + ",\"currencyCode\":\"INR\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("INVALID_AMOUNT"));

        // Long.MAX_VALUE is rejected on funding
        mockMvc.perform(post("/admin/funding")
                        .header("X-Admin-API-Key", ADMIN_KEY)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"walletId\":\"" + alice.walletId() + "\",\"amountMinor\":" + Long.MAX_VALUE + ",\"currencyCode\":\"INR\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("INVALID_AMOUNT"));

        // Exact maximum amount succeeds on funding
        mockMvc.perform(post("/admin/funding")
                        .header("X-Admin-API-Key", ADMIN_KEY)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"walletId\":\"" + alice.walletId() + "\",\"amountMinor\":" + MAX_AMOUNT + ",\"currencyCode\":\"INR\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.balanceMinor").value(5000L + MAX_AMOUNT));

        // Amount above max is rejected on transfer
        mockMvc.perform(post("/transfers")
                        .header("X-User-API-Key", alice.apiKey())
                        .header("Idempotency-Key", "over-max-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sourceWalletId\":\"" + alice.walletId()
                                + "\",\"destinationWalletId\":\"" + bob.walletId()
                                + "\",\"currencyCode\":\"INR\",\"amountMinor\":" + (MAX_AMOUNT + 1) + "}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("INVALID_AMOUNT"));

        // Long.MAX_VALUE is rejected on transfer
        mockMvc.perform(post("/transfers")
                        .header("X-User-API-Key", alice.apiKey())
                        .header("Idempotency-Key", "max-long-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sourceWalletId\":\"" + alice.walletId()
                                + "\",\"destinationWalletId\":\"" + bob.walletId()
                                + "\",\"currencyCode\":\"INR\",\"amountMinor\":" + Long.MAX_VALUE + "}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("INVALID_AMOUNT"));

        // Exact maximum amount succeeds on transfer
        mockMvc.perform(post("/transfers")
                        .header("X-User-API-Key", alice.apiKey())
                        .header("Idempotency-Key", "exact-max-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sourceWalletId\":\"" + alice.walletId()
                                + "\",\"destinationWalletId\":\"" + bob.walletId()
                                + "\",\"currencyCode\":\"INR\",\"amountMinor\":" + MAX_AMOUNT + "}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.amountMinor").value(MAX_AMOUNT));

        // Balances remain exact
        mockMvc.perform(get("/wallets/" + alice.walletId())
                        .header("X-User-API-Key", alice.apiKey()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.balanceMinor").value(5000L));

        mockMvc.perform(get("/wallets/" + bob.walletId())
                        .header("X-User-API-Key", bob.apiKey()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.balanceMinor").value(MAX_AMOUNT));
    }

    private record UserWallet(String apiKey, String walletId) {
    }

    private UserWallet registerAndCreateWallet(String username) throws Exception {
        MvcResult reg = mockMvc.perform(post("/users")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + username + "\"}"))
                .andExpect(status().isCreated())
                .andReturn();
        String apiKey = objectMapper.readTree(reg.getResponse().getContentAsString())
                .get("apiKey").asText();

        MvcResult wallet = mockMvc.perform(post("/users/" + username + "/wallets")
                        .header("X-User-API-Key", apiKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"currencyCode\":\"INR\"}"))
                .andExpect(status().isCreated())
                .andReturn();
        String walletId = objectMapper.readTree(wallet.getResponse().getContentAsString())
                .get("walletId").asText();
        return new UserWallet(apiKey, walletId);
    }
}
