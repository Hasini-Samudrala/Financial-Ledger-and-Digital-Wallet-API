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

import javax.sql.DataSource;
import java.math.BigInteger;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD)
class AuditRegressionIntegrationTest {

    private static final String ADMIN_KEY = "test-admin-secret-key-for-junit";
    private static final long LARGE_AMOUNT = 5_000_000_000_000_000_000L; // 5e18; 2 * 5e18 > Long.MAX_VALUE

    @TempDir
    static Path tempDir;

    @DynamicPropertySource
    static void registerProps(DynamicPropertyRegistry registry) {
        String dbFile = tempDir.resolve("audit_reg_" + UUID.randomUUID() + ".db").toString();
        registry.add("spring.datasource.url", () -> "jdbc:sqlite:" + dbFile);
        registry.add("app.max-transaction-amount-minor", () -> String.valueOf(LARGE_AMOUNT));
    }

    @Autowired
    private WebApplicationContext context;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private DataSource dataSource;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context)
                .apply(springSecurity())
                .build();
    }

    @Test
    void literalNullJsonBodiesReturn400ValidationErrorWithoutPartialState() throws Exception {
        UserWallet alice = registerAndCreateWallet("null_alice");

        long txBefore = count("ledger_transactions");
        long entriesBefore = count("ledger_entries");
        long transfersBefore = count("transfers");
        long seqBefore = checkpointSeq();

        // Literal JSON "null" to POST /admin/funding -> 400 VALIDATION_ERROR
        mockMvc.perform(post("/admin/funding")
                        .header("X-Admin-API-Key", ADMIN_KEY)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("null"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"));

        // Literal JSON "null" to POST /transfers -> 400 VALIDATION_ERROR
        mockMvc.perform(post("/transfers")
                        .header("X-User-API-Key", alice.apiKey())
                        .header("Idempotency-Key", "null-body-key-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("null"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"));

        assertEquals(txBefore, count("ledger_transactions"));
        assertEquals(entriesBefore, count("ledger_entries"));
        assertEquals(transfersBefore, count("transfers"));
        assertEquals(seqBefore, checkpointSeq());
    }

    @Test
    void cumulativeFundingAndTransferDestinationOverflowRollBackCompletely() throws Exception {
        UserWallet alice = registerAndCreateWallet("ovf_alice");
        UserWallet bob = registerAndCreateWallet("ovf_bob");

        // Fund Alice with 5e18 -> succeeds
        fundWallet(alice.walletId(), LARGE_AMOUNT);

        long txAfterFirstFund = count("ledger_transactions");
        long entriesAfterFirstFund = count("ledger_entries");
        long seqAfterFirstFund = checkpointSeq();

        // Cumulative funding: 5e18 + 5e18 > Long.MAX_VALUE -> 400 INVALID_AMOUNT, no partial state
        mockMvc.perform(post("/admin/funding")
                        .header("X-Admin-API-Key", ADMIN_KEY)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"walletId\":\"" + alice.walletId()
                                + "\",\"amountMinor\":" + LARGE_AMOUNT + ",\"currencyCode\":\"INR\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("INVALID_AMOUNT"));

        assertBalance(alice, LARGE_AMOUNT);
        assertEquals(txAfterFirstFund, count("ledger_transactions"));
        assertEquals(entriesAfterFirstFund, count("ledger_entries"));
        assertEquals(seqAfterFirstFund, checkpointSeq());

        // Fund Bob with 5e18 -> succeeds
        fundWallet(bob.walletId(), LARGE_AMOUNT);

        long txBeforeTransferOvf = count("ledger_transactions");
        long entriesBeforeTransferOvf = count("ledger_entries");
        long transfersBeforeTransferOvf = count("transfers");
        long seqBeforeTransferOvf = checkpointSeq();

        // Transfer 5e18 from Alice to Bob (Bob already has 5e18) -> 400 INVALID_AMOUNT, no partial state
        mockMvc.perform(post("/transfers")
                        .header("X-User-API-Key", alice.apiKey())
                        .header("Idempotency-Key", "dest-ovf-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sourceWalletId\":\"" + alice.walletId()
                                + "\",\"destinationWalletId\":\"" + bob.walletId()
                                + "\",\"currencyCode\":\"INR\",\"amountMinor\":" + LARGE_AMOUNT + "}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("INVALID_AMOUNT"));

        assertBalance(alice, LARGE_AMOUNT);
        assertBalance(bob, LARGE_AMOUNT);
        assertEquals(txBeforeTransferOvf, count("ledger_transactions"));
        assertEquals(entriesBeforeTransferOvf, count("ledger_entries"));
        assertEquals(transfersBeforeTransferOvf, count("transfers"));
        assertEquals(seqBeforeTransferOvf, checkpointSeq());
    }

    @Test
    void reversalBalanceOverflowRejectsAndLeavesZeroPartialChanges() throws Exception {
        UserWallet alice = registerAndCreateWallet("rev_ovf_alice");
        UserWallet bob = registerAndCreateWallet("rev_ovf_bob");

        long transferAmount = 4_500_000_000_000_000_000L; // 4.5e18
        fundWallet(alice.walletId(), LARGE_AMOUNT); // Alice: 5.0e18

        // Alice transfers 4.5e18 to Bob -> Alice: 0.5e18, Bob: 4.5e18
        MvcResult txRes = mockMvc.perform(post("/transfers")
                        .header("X-User-API-Key", alice.apiKey())
                        .header("Idempotency-Key", "rev-ovf-tx-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sourceWalletId\":\"" + alice.walletId()
                                + "\",\"destinationWalletId\":\"" + bob.walletId()
                                + "\",\"currencyCode\":\"INR\",\"amountMinor\":" + transferAmount + "}"))
                .andExpect(status().isCreated())
                .andReturn();
        String transferId = objectMapper.readTree(txRes.getResponse().getContentAsString())
                .get("transferId").asText();

        // Fund Alice another 5.0e18 -> Alice: 5.5e18 (5.5e18 + 4.5e18 = 10e18 > Long.MAX_VALUE)
        fundWallet(alice.walletId(), LARGE_AMOUNT);
        long aliceExpected = LARGE_AMOUNT - transferAmount + LARGE_AMOUNT;
        assertBalance(alice, aliceExpected);
        assertBalance(bob, transferAmount);

        long txBefore = count("ledger_transactions");
        long entriesBefore = count("ledger_entries");
        long transfersBefore = count("transfers");
        long seqBefore = checkpointSeq();

        // Reversal must fail with 400 INVALID_AMOUNT before modifying any state
        mockMvc.perform(post("/transfers/" + transferId + "/reversal")
                        .header("X-User-API-Key", alice.apiKey()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("INVALID_AMOUNT"));

        // Verify original transfer remains COMPLETED and all tables/balances/checkpoint are intact
        mockMvc.perform(get("/transfers/" + transferId)
                        .header("X-User-API-Key", alice.apiKey()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("COMPLETED"));
        assertBalance(alice, aliceExpected);
        assertBalance(bob, transferAmount);
        assertEquals(txBefore, count("ledger_transactions"));
        assertEquals(entriesBefore, count("ledger_entries"));
        assertEquals(transfersBefore, count("transfers"));
        assertEquals(seqBefore, checkpointSeq());

        mockMvc.perform(get("/admin/ledger-integrity")
                        .header("X-Admin-API-Key", ADMIN_KEY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PASS"));
    }

    @Test
    void reconciliationReportsExactTotalsBeyondInt64AndModifiesNothing() throws Exception {
        UserWallet alice = registerAndCreateWallet("agg_alice");
        UserWallet bob = registerAndCreateWallet("agg_bob");

        // Each wallet balance (5e18) is a valid int64, but the INR funding account is debited 1e19 > Long.MAX_VALUE.
        // A plain SQLite SUM(debit_minor) would raise "integer overflow" here.
        fundWallet(alice.walletId(), LARGE_AMOUNT);
        fundWallet(bob.walletId(), LARGE_AMOUNT);

        long txBefore = count("ledger_transactions");
        long entriesBefore = count("ledger_entries");
        long transfersBefore = count("transfers");
        long seqBefore = checkpointSeq();

        MvcResult result = mockMvc.perform(get("/admin/reconciliation")
                        .header("X-Admin-API-Key", ADMIN_KEY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PASS"))
                .andExpect(jsonPath("$.currencyTotals[0].currencyCode").value("INR"))
                .andExpect(jsonPath("$.currencyTotals[0].balanced").value(true))
                .andExpect(jsonPath("$.unbalancedTransactions").isEmpty())
                .andExpect(jsonPath("$.walletDiscrepancies").isEmpty())
                .andExpect(jsonPath("$.walletCount").value(2))
                .andExpect(jsonPath("$.matchedWalletCount").value(2))
                .andReturn();

        JsonNode inr = objectMapper.readTree(result.getResponse().getContentAsString())
                .get("currencyTotals").get(0);
        BigInteger expectedTotal = BigInteger.valueOf(LARGE_AMOUNT).multiply(BigInteger.TWO);
        assertEquals(expectedTotal, inr.get("totalDebitsMinor").bigIntegerValue());
        assertEquals(expectedTotal, inr.get("totalCreditsMinor").bigIntegerValue());

        // Reconciliation is read-only: no ledger, transfer or checkpoint change; the chain still verifies.
        assertEquals(txBefore, count("ledger_transactions"));
        assertEquals(entriesBefore, count("ledger_entries"));
        assertEquals(transfersBefore, count("transfers"));
        assertEquals(seqBefore, checkpointSeq());
        mockMvc.perform(get("/admin/ledger-integrity")
                        .header("X-Admin-API-Key", ADMIN_KEY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PASS"));
    }

    @Test
    void decimalMonetaryAmountsAreRejectedWithoutAnyStateChange() throws Exception {
        UserWallet alice = registerAndCreateWallet("dec_alice");
        UserWallet bob = registerAndCreateWallet("dec_bob");
        fundWallet(alice.walletId(), 100_000L);

        long txBefore = count("ledger_transactions");
        long entriesBefore = count("ledger_entries");
        long transfersBefore = count("transfers");
        long idempotencyBefore = count("idempotency_records");
        long seqBefore = checkpointSeq();

        // Decimal JSON amount on admin funding -> 400 VALIDATION_ERROR (never truncated to 10)
        mockMvc.perform(post("/admin/funding")
                        .header("X-Admin-API-Key", ADMIN_KEY)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"walletId\":\"" + alice.walletId()
                                + "\",\"amountMinor\":10.5,\"currencyCode\":\"INR\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"));

        // Decimal JSON amount on transfers -> 400 VALIDATION_ERROR
        mockMvc.perform(post("/transfers")
                        .header("X-User-API-Key", alice.apiKey())
                        .header("Idempotency-Key", "decimal-amount-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sourceWalletId\":\"" + alice.walletId()
                                + "\",\"destinationWalletId\":\"" + bob.walletId()
                                + "\",\"currencyCode\":\"INR\",\"amountMinor\":10.5}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"));

        assertBalance(alice, 100_000L);
        assertBalance(bob, 0L);
        assertEquals(txBefore, count("ledger_transactions"));
        assertEquals(entriesBefore, count("ledger_entries"));
        assertEquals(transfersBefore, count("transfers"));
        assertEquals(idempotencyBefore, count("idempotency_records"));
        assertEquals(seqBefore, checkpointSeq());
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

    private void assertBalance(UserWallet owner, long expected) throws Exception {
        mockMvc.perform(get("/wallets/" + owner.walletId())
                        .header("X-User-API-Key", owner.apiKey()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.balanceMinor").value(expected));
    }

    private long count(String table) throws Exception {
        try (Connection conn = dataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement("SELECT COUNT(*) FROM " + table);
             ResultSet rs = ps.executeQuery()) {
            rs.next();
            return rs.getLong(1);
        }
    }

    private long checkpointSeq() throws Exception {
        try (Connection conn = dataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement(
                     "SELECT last_entry_sequence FROM integrity_checkpoints WHERE checkpoint_id = 1");
             ResultSet rs = ps.executeQuery()) {
            rs.next();
            return rs.getLong(1);
        }
    }
}
