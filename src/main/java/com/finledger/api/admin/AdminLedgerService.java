package com.finledger.api.admin;

import com.finledger.api.db.SqliteTransactionExecutor;
import com.finledger.api.ledger.LedgerHashChainService;
import org.springframework.stereotype.Service;

import java.math.BigInteger;
import java.security.MessageDigest;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;

/**
 * Read-only admin operations for ledger hash-chain integrity verification
 * ({@code GET /admin/ledger-integrity}) and double-entry reconciliation
 * ({@code GET /admin/reconciliation}).
 */
@Service
public class AdminLedgerService {

    public record LedgerIntegrityReport(
            String status,
            long totalEntries,
            long lastSequence,
            boolean chainValid,
            boolean checkpointValid,
            Long earliestMismatchSequence,
            String details
    ) {
    }

    /**
     * Aggregate totals are exact {@link BigInteger} values because the sum of many valid
     * 64-bit entries can exceed {@code Long.MAX_VALUE}. They serialize as plain JSON integers.
     */
    public record CurrencyTotal(
            String currencyCode,
            BigInteger totalDebitsMinor,
            BigInteger totalCreditsMinor,
            boolean balanced
    ) {
    }

    public record UnbalancedTransaction(
            String transactionId,
            String currencyCode,
            BigInteger totalDebitsMinor,
            BigInteger totalCreditsMinor
    ) {
    }

    public record WalletDiscrepancy(
            String walletId,
            String userId,
            String currencyCode,
            long storedBalanceMinor,
            BigInteger ledgerBalanceMinor,
            BigInteger differenceMinor
    ) {
    }

    public record ReconciliationReport(
            String status,
            List<CurrencyTotal> currencyTotals,
            List<UnbalancedTransaction> unbalancedTransactions,
            List<WalletDiscrepancy> walletDiscrepancies,
            int walletCount,
            int matchedWalletCount,
            String checkedAt
    ) {
    }

    private final SqliteTransactionExecutor txExecutor;
    private final LedgerHashChainService hashChainService;

    public AdminLedgerService(
            SqliteTransactionExecutor txExecutor,
            LedgerHashChainService hashChainService) {
        this.txExecutor = txExecutor;
        this.hashChainService = hashChainService;
    }

    public LedgerIntegrityReport verifyIntegrity() {
        return txExecutor.executeReadTransaction(conn -> {
            String sql = """
                    SELECT entry_id, sequence_no, transaction_id, account_id, currency_code,
                           debit_minor, credit_minor, previous_hash, entry_hash, created_at
                    FROM ledger_entries
                    ORDER BY sequence_no ASC
                    """;

            long totalEntries = 0;
            long expectedSequence = 1;
            long actualLastSequence = 0;
            byte[] expectedPrevHash = LedgerHashChainService.GENESIS_HASH;
            byte[] actualHeadHash = LedgerHashChainService.GENESIS_HASH;

            boolean chainValid = true;
            Long earliestMismatchSequence = null;
            StringBuilder reason = new StringBuilder();

            try (PreparedStatement ps = conn.prepareStatement(sql);
                 ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    totalEntries++;
                    long seq = rs.getLong("sequence_no");
                    String entryId = rs.getString("entry_id");
                    String txId = rs.getString("transaction_id");
                    String accountId = rs.getString("account_id");
                    String currency = rs.getString("currency_code");
                    long debit = rs.getLong("debit_minor");
                    long credit = rs.getLong("credit_minor");
                    byte[] prevHash = rs.getBytes("previous_hash");
                    byte[] storedHash = rs.getBytes("entry_hash");
                    String createdAt = rs.getString("created_at");

                    if (chainValid) {
                        if (seq != expectedSequence) {
                            chainValid = false;
                            earliestMismatchSequence = expectedSequence;
                            reason.append("Missing or out-of-order sequence at expected ")
                                    .append(expectedSequence).append(" (found ").append(seq).append(").");
                        } else if (!MessageDigest.isEqual(prevHash, expectedPrevHash)) {
                            chainValid = false;
                            earliestMismatchSequence = seq;
                            reason.append("Previous hash mismatch at sequence ").append(seq).append(".");
                        } else {
                            byte[] canonical = hashChainService.canonicalEncode(
                                    seq, entryId, txId, accountId, currency, debit, credit, createdAt);
                            byte[] recomputed = hashChainService.computeEntryHash(expectedPrevHash, canonical);
                            if (!MessageDigest.isEqual(storedHash, recomputed)) {
                                chainValid = false;
                                earliestMismatchSequence = seq;
                                reason.append("Entry hash mismatch at sequence ").append(seq).append(".");
                            }
                        }
                    }

                    actualLastSequence = seq;
                    actualHeadHash = storedHash;
                    expectedPrevHash = storedHash;
                    expectedSequence = seq + 1;
                }
            }

            boolean checkpointValid = verifyCheckpoint(conn, actualLastSequence, actualHeadHash, reason);
            String status = (chainValid && checkpointValid) ? "PASS" : "FAIL";
            String details = "PASS".equals(status) ? "OK" : reason.toString().trim();

            return new LedgerIntegrityReport(
                    status,
                    totalEntries,
                    actualLastSequence,
                    chainValid,
                    checkpointValid,
                    earliestMismatchSequence,
                    details);
        });
    }

    private boolean verifyCheckpoint(
            Connection conn,
            long actualLastSequence,
            byte[] actualHeadHash,
            StringBuilder reason) throws SQLException {
        String cpSql = """
                SELECT last_entry_sequence, chain_head_hash, checkpoint_mac
                FROM integrity_checkpoints
                WHERE checkpoint_id = 1
                """;
        try (PreparedStatement ps = conn.prepareStatement(cpSql);
             ResultSet rs = ps.executeQuery()) {
            if (!rs.next()) {
                reason.append(" Integrity checkpoint row is missing.");
                return false;
            }
            long cpSeq = rs.getLong("last_entry_sequence");
            byte[] cpHead = rs.getBytes("chain_head_hash");
            byte[] cpMac = rs.getBytes("checkpoint_mac");

            if (cpSeq != actualLastSequence) {
                reason.append(" Checkpoint sequence (").append(cpSeq)
                        .append(") does not match ledger last sequence (").append(actualLastSequence).append(").");
                return false;
            }
            if (!MessageDigest.isEqual(cpHead, actualHeadHash)) {
                reason.append(" Checkpoint chain head hash does not match ledger head.");
                return false;
            }
            byte[] expectedMac = hashChainService.computeCheckpointMac(cpSeq, cpHead);
            if (!MessageDigest.isEqual(cpMac, expectedMac)) {
                reason.append(" Checkpoint HMAC verification failed.");
                return false;
            }
            return true;
        }
    }

    /**
     * Read-only. Every aggregate is accumulated in Java with {@link BigInteger} from the individual
     * ledger rows, so no SQLite {@code SUM()} (which raises "integer overflow" beyond the signed
     * 64-bit range) and no floating point is involved. Totals are exact for any number of entries;
     * the only practical bound is memory/time of a full ledger scan.
     */
    public ReconciliationReport reconcile() {
        return txExecutor.executeReadTransaction(conn -> {
            List<CurrencyTotal> currencyTotals = readCurrencyTotals(conn);
            List<UnbalancedTransaction> unbalancedTxs = readUnbalancedTransactions(conn);

            List<WalletDiscrepancy> discrepancies = new ArrayList<>();
            int walletCount = 0;
            int matchedCount = 0;

            String walletSql = """
                    SELECT w.wallet_id,
                           w.user_id,
                           w.currency_code,
                           w.stored_balance_minor,
                           le.debit_minor,
                           le.credit_minor
                    FROM wallets w
                    LEFT JOIN ledger_accounts la ON la.wallet_id = w.wallet_id
                    LEFT JOIN ledger_entries le ON le.account_id = la.account_id
                    ORDER BY w.wallet_id ASC
                    """;
            try (PreparedStatement ps = conn.prepareStatement(walletSql);
                 ResultSet rs = ps.executeQuery()) {
                String walletId = null;
                String userId = null;
                String currency = null;
                long stored = 0;
                BigInteger derived = BigInteger.ZERO;
                while (rs.next()) {
                    String rowWallet = rs.getString("wallet_id");
                    if (!rowWallet.equals(walletId)) {
                        if (walletId != null) {
                            walletCount++;
                            if (derived.equals(BigInteger.valueOf(stored))) {
                                matchedCount++;
                            } else {
                                discrepancies.add(new WalletDiscrepancy(walletId, userId, currency, stored,
                                        derived, BigInteger.valueOf(stored).subtract(derived)));
                            }
                        }
                        walletId = rowWallet;
                        userId = rs.getString("user_id");
                        currency = rs.getString("currency_code");
                        stored = rs.getLong("stored_balance_minor");
                        derived = BigInteger.ZERO;
                    }
                    long debit = rs.getLong("debit_minor");
                    long credit = rs.getLong("credit_minor");
                    // LEFT JOIN rows without entries yield NULL (read as 0), contributing nothing.
                    derived = derived.add(BigInteger.valueOf(credit)).subtract(BigInteger.valueOf(debit));
                }
                if (walletId != null) {
                    walletCount++;
                    if (derived.equals(BigInteger.valueOf(stored))) {
                        matchedCount++;
                    } else {
                        discrepancies.add(new WalletDiscrepancy(walletId, userId, currency, stored,
                                derived, BigInteger.valueOf(stored).subtract(derived)));
                    }
                }
            }

            boolean allCurrenciesBalanced = currencyTotals.stream().allMatch(CurrencyTotal::balanced);
            boolean pass = allCurrenciesBalanced && unbalancedTxs.isEmpty() && discrepancies.isEmpty();

            return new ReconciliationReport(
                    pass ? "PASS" : "FAIL",
                    currencyTotals,
                    unbalancedTxs,
                    discrepancies,
                    walletCount,
                    matchedCount,
                    Instant.now().truncatedTo(ChronoUnit.SECONDS).toString());
        });
    }

    private static List<CurrencyTotal> readCurrencyTotals(Connection conn) throws SQLException {
        String sql = """
                SELECT currency_code, debit_minor, credit_minor
                FROM ledger_entries
                ORDER BY currency_code ASC
                """;
        List<CurrencyTotal> totals = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {
            String currency = null;
            BigInteger debits = BigInteger.ZERO;
            BigInteger credits = BigInteger.ZERO;
            while (rs.next()) {
                String rowCurrency = rs.getString("currency_code");
                if (!rowCurrency.equals(currency)) {
                    if (currency != null) {
                        totals.add(new CurrencyTotal(currency, debits, credits, debits.equals(credits)));
                    }
                    currency = rowCurrency;
                    debits = BigInteger.ZERO;
                    credits = BigInteger.ZERO;
                }
                debits = debits.add(BigInteger.valueOf(rs.getLong("debit_minor")));
                credits = credits.add(BigInteger.valueOf(rs.getLong("credit_minor")));
            }
            if (currency != null) {
                totals.add(new CurrencyTotal(currency, debits, credits, debits.equals(credits)));
            }
        }
        return totals;
    }

    private static List<UnbalancedTransaction> readUnbalancedTransactions(Connection conn) throws SQLException {
        String sql = """
                SELECT transaction_id, currency_code, debit_minor, credit_minor
                FROM ledger_entries
                ORDER BY transaction_id ASC, currency_code ASC
                """;
        List<UnbalancedTransaction> list = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {
            String txId = null;
            String currency = null;
            BigInteger debits = BigInteger.ZERO;
            BigInteger credits = BigInteger.ZERO;
            while (rs.next()) {
                String rowTx = rs.getString("transaction_id");
                String rowCurrency = rs.getString("currency_code");
                if (!rowTx.equals(txId) || !rowCurrency.equals(currency)) {
                    if (txId != null && !debits.equals(credits)) {
                        list.add(new UnbalancedTransaction(txId, currency, debits, credits));
                    }
                    txId = rowTx;
                    currency = rowCurrency;
                    debits = BigInteger.ZERO;
                    credits = BigInteger.ZERO;
                }
                debits = debits.add(BigInteger.valueOf(rs.getLong("debit_minor")));
                credits = credits.add(BigInteger.valueOf(rs.getLong("credit_minor")));
            }
            if (txId != null && !debits.equals(credits)) {
                list.add(new UnbalancedTransaction(txId, currency, debits, credits));
            }
        }
        return list;
    }
}
