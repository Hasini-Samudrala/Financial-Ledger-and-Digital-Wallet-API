package com.finledger.api;

import com.finledger.api.config.AppProperties;
import com.finledger.api.security.RateLimitService;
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
import tools.jackson.databind.ObjectMapper;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD)
class RateLimitIntegrationTest {

    private static final String ADMIN_KEY = "test-admin-secret-key-for-junit";

    @TempDir
    static Path tempDir;

    @DynamicPropertySource
    static void registerProps(DynamicPropertyRegistry registry) {
        String dbFile = tempDir.resolve("ratelimit_" + UUID.randomUUID() + ".db").toString();
        registry.add("spring.datasource.url", () -> "jdbc:sqlite:" + dbFile);
        registry.add("app.rate-limit.enabled", () -> "true");
        registry.add("app.rate-limit.window-seconds", () -> "60");
        registry.add("app.rate-limit.public-requests-per-window", () -> "3");
        registry.add("app.rate-limit.auth-failure-per-window", () -> "2");
        registry.add("app.rate-limit.admin-requests-per-window", () -> "2");
        registry.add("app.rate-limit.transfer-requests-per-window", () -> "2");
        registry.add("app.rate-limit.user-requests-per-window", () -> "4");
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
    void publicRegistrationEnforcesIpLimitAndHealthRemainsExempt() throws Exception {
        for (int i = 1; i <= 3; i++) {
            mockMvc.perform(post("/users")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"username\":\"rl_pub_" + i + "\"}"))
                    .andExpect(status().isCreated());
        }

        // 4th registration from same IP exceeds limit -> 429 + Retry-After
        mockMvc.perform(post("/users")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"rl_pub_4\"}"))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().exists("Retry-After"))
                .andExpect(jsonPath("$.error.code").value("RATE_LIMIT_EXCEEDED"));

        // /health remains unaffected
        mockMvc.perform(get("/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"));
    }

    @Test
    void transferRateLimitIsScopedPerAuthenticatedUser() throws Exception {
        UserWallet alice = registerAndCreateWallet("rl_alice");
        UserWallet bob = registerAndCreateWallet("rl_bob");

        // Fund both (2 admin calls == admin limit of 2)
        fundWallet(alice.walletId(), 10000L);
        fundWallet(bob.walletId(), 10000L);

        // Alice executes 2 transfers (within limit of 2)
        for (int i = 1; i <= 2; i++) {
            mockMvc.perform(post("/transfers")
                            .header("X-User-API-Key", alice.apiKey())
                            .header("Idempotency-Key", "alice-rl-" + i)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"sourceWalletId\":\"" + alice.walletId()
                                    + "\",\"destinationWalletId\":\"" + bob.walletId()
                                    + "\",\"currencyCode\":\"INR\",\"amountMinor\":100}"))
                    .andExpect(status().isCreated());
        }

        // Alice's 3rd transfer -> 429
        mockMvc.perform(post("/transfers")
                        .header("X-User-API-Key", alice.apiKey())
                        .header("Idempotency-Key", "alice-rl-3")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sourceWalletId\":\"" + alice.walletId()
                                + "\",\"destinationWalletId\":\"" + bob.walletId()
                                + "\",\"currencyCode\":\"INR\",\"amountMinor\":100}"))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().exists("Retry-After"))
                .andExpect(jsonPath("$.error.code").value("RATE_LIMIT_EXCEEDED"));

        // Bob is a different authenticated user and can still transfer
        mockMvc.perform(post("/transfers")
                        .header("X-User-API-Key", bob.apiKey())
                        .header("Idempotency-Key", "bob-rl-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sourceWalletId\":\"" + bob.walletId()
                                + "\",\"destinationWalletId\":\"" + alice.walletId()
                                + "\",\"currencyCode\":\"INR\",\"amountMinor\":100}"))
                .andExpect(status().isCreated());
    }

    @Test
    void adminAndFailedAuthEndpointsEnforceStricterLimits() throws Exception {
        // Admin limit is 2
        mockMvc.perform(get("/admin/ledger-integrity")
                        .header("X-Admin-API-Key", ADMIN_KEY))
                .andExpect(status().isOk());
        mockMvc.perform(get("/admin/reconciliation")
                        .header("X-Admin-API-Key", ADMIN_KEY))
                .andExpect(status().isOk());
        mockMvc.perform(get("/admin/ledger-integrity")
                        .header("X-Admin-API-Key", ADMIN_KEY))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().exists("Retry-After"))
                .andExpect(jsonPath("$.error.code").value("RATE_LIMIT_EXCEEDED"));

        // Failed auth limit is 2
        mockMvc.perform(get("/wallets/" + UUID.randomUUID())
                        .header("X-User-API-Key", "bad-key-1"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/wallets/" + UUID.randomUUID())
                        .header("X-User-API-Key", "bad-key-2"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/wallets/" + UUID.randomUUID())
                        .header("X-User-API-Key", "bad-key-3"))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().exists("Retry-After"))
                .andExpect(jsonPath("$.error.code").value("RATE_LIMIT_EXCEEDED"));
    }

    @Test
    void rateLimitServiceIsThreadSafeUnderConcurrentLoad() throws Exception {
        AppProperties props = new AppProperties();
        props.getRateLimit().setEnabled(true);
        props.getRateLimit().setWindowSeconds(60);
        RateLimitService service = new RateLimitService(props);

        int threads = 16;
        int limit = 5;
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch go = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        List<Future<RateLimitService.RateLimitDecision>> futures = new ArrayList<>();

        for (int i = 0; i < threads; i++) {
            futures.add(pool.submit(() -> {
                ready.countDown();
                go.await();
                return service.tryConsume("concurrent-bucket", limit);
            }));
        }
        ready.await();
        go.countDown();

        int allowed = 0;
        int blocked = 0;
        for (Future<RateLimitService.RateLimitDecision> f : futures) {
            RateLimitService.RateLimitDecision d = f.get();
            if (d.allowed()) {
                allowed++;
            } else {
                blocked++;
                assertTrue(d.retryAfterSeconds() >= 1);
            }
        }
        pool.shutdown();

        assertEquals(limit, allowed);
        assertEquals(threads - limit, blocked);
        assertFalse(service.tryConsume("concurrent-bucket", limit).allowed());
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

    private void fundWallet(String walletId, long amountMinor) throws Exception {
        mockMvc.perform(post("/admin/funding")
                        .header("X-Admin-API-Key", ADMIN_KEY)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"walletId\":\"" + walletId + "\",\"amountMinor\":" + amountMinor + ",\"currencyCode\":\"INR\"}"))
                .andExpect(status().isOk());
    }
}
