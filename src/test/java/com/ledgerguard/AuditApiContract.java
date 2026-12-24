package com.ledgerguard;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ledgerguard.TransferFailureTestConfiguration.TransferFailureProbe;
import com.ledgerguard.dto.AccountResponse;
import com.ledgerguard.dto.CreateAccountRequest;
import com.ledgerguard.dto.CreateTransferRequest;
import com.ledgerguard.service.AccountService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

abstract class AuditApiContract {

    private static final String AUDIT = "/api/v1/audit-events";
    private static final String CORRELATION = "X-Correlation-ID";
    private static final AtomicInteger FIXTURE_SEQUENCE = new AtomicInteger();

    @Autowired
    private MockMvc mvc;

    @Autowired
    private ObjectMapper json;

    @Autowired
    private AccountService accounts;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private TransferFailureProbe failureProbe;

    abstract String fixturePrefix();

    @Test
    void recordsAccountAndTransferEventsAndFiltersAndPaginatesByReference() throws Exception {
        String accountCorrelation = correlation();
        MvcResult account = mvc.perform(post("/api/v1/accounts")
                        .header(CORRELATION, accountCorrelation)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsBytes(accountRequest("40.00"))))
                .andExpect(status().isCreated())
                .andExpect(header().string(CORRELATION, accountCorrelation))
                .andReturn();
        long sender = json.readValue(account.getResponse().getContentAsByteArray(), AccountResponse.class).id();
        long receiver = createAccount("10.00");
        assertThat(types(accountCorrelation)).containsExactly("ACCOUNT_CREATED");
        assertThat(jdbc.queryForObject("SELECT account_id FROM audit_events WHERE correlation_id = ?",
                Long.class, accountCorrelation)).isEqualTo(sender);

        String key = UUID.randomUUID().toString();
        String createdCorrelation = correlation();
        MvcResult created = transfer(key, createdCorrelation, sender, receiver, "15.00");
        assertThat(created.getResponse().getStatus()).isEqualTo(201);
        String reference = json.readTree(created.getResponse().getContentAsByteArray()).path("reference").asText();

        String replayCorrelation = correlation();
        MvcResult replay = transfer(key, replayCorrelation, sender, receiver, "15.0");
        assertThat(replay.getResponse().getStatus()).isEqualTo(201);
        assertThat(replay.getResponse().getContentAsString()).isEqualTo(created.getResponse().getContentAsString());
        assertThat(replay.getResponse().getHeader(CORRELATION)).isEqualTo(replayCorrelation);

        String conflictCorrelation = correlation();
        assertThat(transfer(key, conflictCorrelation, sender, receiver, "16.00").getResponse().getStatus()).isEqualTo(409);
        assertThat(types(createdCorrelation)).containsExactly("TRANSFER_REQUESTED", "TRANSFER_COMPLETED");
        assertThat(types(replayCorrelation)).containsExactly("TRANSFER_REQUESTED", "IDEMPOTENCY_REPLAYED");
        assertThat(types(conflictCorrelation)).containsExactly("TRANSFER_REQUESTED", "IDEMPOTENCY_CONFLICT");
        assertThat(reason(conflictCorrelation)).isEqualTo("KEY_PAYLOAD_MISMATCH");

        MvcResult page = mvc.perform(get(AUDIT)
                        .param("transferReference", reference)
                        .param("page", "0")
                        .param("size", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(6))
                .andExpect(jsonPath("$.totalPages").value(3))
                .andExpect(jsonPath("$.items[0].eventType").value("IDEMPOTENCY_CONFLICT"))
                .andExpect(jsonPath("$.items[0].correlationId").value(conflictCorrelation))
                .andExpect(jsonPath("$.items[0].transferReference").value(reference))
                .andExpect(jsonPath("$.items[0].senderAccountId").value(sender))
                .andExpect(jsonPath("$.items[0].receiverAccountId").value(receiver))
                .andExpect(jsonPath("$.items[0].amount").value(16.0))
                .andExpect(jsonPath("$.items[0].outcome").value("CONFLICT"))
                .andExpect(jsonPath("$.items[0].reasonCode").value("KEY_PAYLOAD_MISMATCH"))
                .andExpect(jsonPath("$.items[0].currency").value("INR"))
                .andExpect(jsonPath("$.items[0].occurredAt").isNotEmpty())
                .andReturn();
        assertThat(page.getResponse().getContentAsString()).doesNotContain(key, "Transfer test fixture");

        mvc.perform(get(AUDIT).param("transferReference", reference).param("page", "2").param("size", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].eventType").value("TRANSFER_COMPLETED"))
                .andExpect(jsonPath("$.items[1].eventType").value("TRANSFER_REQUESTED"));
    }

    @Test
    void rejectsInvalidAuditQueriesAndReplacesInvalidCorrelationIds() throws Exception {
        mvc.perform(get(AUDIT).param("size", "101")).andExpect(status().isBadRequest());
        mvc.perform(get(AUDIT).param("page", "-1")).andExpect(status().isBadRequest());
        mvc.perform(get(AUDIT).param("page", "10001")).andExpect(status().isBadRequest());
        mvc.perform(get(AUDIT).param("size", "0")).andExpect(status().isBadRequest());
        mvc.perform(get(AUDIT).param("transferReference", "not-a-uuid")).andExpect(status().isBadRequest());
        mvc.perform(post(AUDIT)).andExpect(status().isMethodNotAllowed());

        MvcResult generated = mvc.perform(get(AUDIT).header(CORRELATION, "untrusted text"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page").value(0))
                .andExpect(jsonPath("$.size").value(20))
                .andReturn();
        String id = generated.getResponse().getHeader(CORRELATION);
        assertThat(id).isNotEqualTo("untrusted text");
        assertThat(UUID.fromString(id).toString()).isEqualTo(id);

        mvc.perform(get(AUDIT).param("transferReference", correlation()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(0))
                .andExpect(jsonPath("$.items").isEmpty());
    }

    @Test
    void commitsRejectedAttemptAuditWithoutCommittingTransferWrites() throws Exception {
        long sender = createAccount("1.00");
        long receiver = createAccount("0.00");
        String correlationId = correlation();

        MvcResult failure = transfer(UUID.randomUUID().toString(), correlationId, sender, receiver, "5.00");

        assertThat(failure.getResponse().getStatus()).isEqualTo(409);
        assertThat(failure.getResponse().getHeader(CORRELATION)).isEqualTo(correlationId);
        assertThat(types(correlationId)).containsExactly("TRANSFER_REQUESTED", "TRANSFER_REJECTED");
        assertThat(reason(correlationId)).isEqualTo("INSUFFICIENT_FUNDS");
        assertThat(balance(sender)).isEqualByComparingTo("1.00");
        assertThat(balance(receiver)).isEqualByComparingTo("0.00");
        assertThat(transferCount(sender)).isZero();
    }

    @Test
    void rollsBackTheCompletedAuditAndBothBalancesThenRecordsTheFailureSeparately() throws Exception {
        long sender = createAccount("40.00");
        long receiver = createAccount("10.00");
        String correlationId = correlation();
        AtomicReference<String> stagedReference = new AtomicReference<>();

        failureProbe.afterNextSave(payment -> {
            stagedReference.set(payment.getReference());
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void beforeCommit(boolean readOnly) {
                    assertThat(types(correlationId)).containsExactly("TRANSFER_REQUESTED", "TRANSFER_COMPLETED");
                    assertThat(balance(sender)).isEqualByComparingTo("25.00");
                    assertThat(balance(receiver)).isEqualByComparingTo("25.00");
                    assertThat(transferCount(sender)).isEqualTo(1);
                    throw new DataAccessResourceFailureException("forced after the successful audit inserts");
                }
            });
        });

        try {
            MvcResult failure = transfer(UUID.randomUUID().toString(), correlationId, sender, receiver, "15.00");
            assertThat(failure.getResponse().getStatus()).isEqualTo(500);
            assertThat(failure.getResponse().getContentAsString()).doesNotContain("forced");
        } finally {
            failureProbe.reset();
        }

        assertThat(stagedReference.get()).isNotNull();
        assertThat(types(correlationId)).containsExactly("TRANSFER_REQUESTED", "TRANSFER_ROLLED_BACK");
        assertThat(reason(correlationId)).isEqualTo("TRANSACTION_FAILED");
        assertThat(balance(sender)).isEqualByComparingTo("40.00");
        assertThat(balance(receiver)).isEqualByComparingTo("10.00");
        assertThat(transferCount(sender)).isZero();
        mvc.perform(get(AUDIT).param("transferReference", stagedReference.get()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(0));
    }

    @Test
    void fourWorkersPreserveBalancesAndAuditTwentyFourMixedRequests() throws Exception {
        long sender = createAccount("100.00");
        long receiverOne = createAccount("0.00");
        long receiverTwo = createAccount("0.00");
        List<Attempt> attempts = new ArrayList<>();

        for (int index = 0; index < 12; index++) {
            String key = UUID.randomUUID().toString();
            long receiver = index % 2 == 0 ? receiverOne : receiverTwo;
            attempts.add(new Attempt(key, correlation(), receiver));
            attempts.add(new Attempt(key, correlation(), receiver));
        }

        CountDownLatch start = new CountDownLatch(1);
        List<Integer> statuses = new ArrayList<>();
        try (var workers = Executors.newFixedThreadPool(4)) {
            try {
                List<Future<Integer>> results = new ArrayList<>();
                for (Attempt attempt : attempts) {
                    results.add(workers.submit(() -> {
                        if (!start.await(5, TimeUnit.SECONDS)) {
                            throw new IllegalStateException("Test worker did not start.");
                        }
                        return transfer(attempt.key(), attempt.correlationId(), sender, attempt.receiver(), "15.00")
                                .getResponse().getStatus();
                    }));
                }
                start.countDown();
                for (Future<Integer> result : results) {
                    statuses.add(result.get(20, TimeUnit.SECONDS));
                }
            } finally {
                start.countDown();
                workers.shutdownNow();
            }
        }

        assertThat(statuses.stream().filter(code -> code == 201).count()).isEqualTo(12);
        assertThat(statuses.stream().filter(code -> code == 409).count()).isEqualTo(12);
        assertThat(balance(sender)).isEqualByComparingTo("10.00");
        assertThat(List.of(balance(sender), balance(receiverOne), balance(receiverTwo)))
                .allSatisfy(value -> assertThat(value).isNotNegative());
        assertThat(balance(sender).add(balance(receiverOne)).add(balance(receiverTwo))).isEqualByComparingTo("100.00");
        assertThat(transferCount(sender)).isEqualTo(6);
        assertThat(jdbc.queryForObject("""
                SELECT COUNT(*) FROM transfer_idempotency_records claim
                JOIN payment_transactions payment ON payment.reference = claim.transfer_reference
                WHERE payment.sender_account_id = ?
                """, Integer.class, sender)).isEqualTo(6);
        assertThat(eventCount(sender, "TRANSFER_REQUESTED")).isEqualTo(24);
        assertThat(eventCount(sender, "TRANSFER_COMPLETED")).isEqualTo(6);
        assertThat(eventCount(sender, "IDEMPOTENCY_REPLAYED")).isEqualTo(6);
        assertThat(eventCount(sender, "TRANSFER_REJECTED")).isEqualTo(12);
        assertThat(eventCount(sender, "TRANSFER_ROLLED_BACK")).isZero();
        for (Attempt attempt : attempts) {
            assertThat(types(attempt.correlationId())).hasSize(2).startsWith("TRANSFER_REQUESTED");
        }
        assertThat(jdbc.queryForObject("""
                SELECT COUNT(*) FROM payment_transactions payment
                WHERE payment.sender_account_id = ?
                    AND (SELECT COUNT(*) FROM audit_events audit
                         WHERE audit.transfer_reference = payment.reference
                             AND audit.event_type = 'TRANSFER_COMPLETED') <> 1
                """, Integer.class, sender)).isZero();
    }

    private MvcResult transfer(String key, String correlationId, long sender, long receiver, String value)
            throws Exception {
        return mvc.perform(post("/api/v1/transfers")
                        .header(CORRELATION, correlationId)
                        .header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsBytes(new CreateTransferRequest(
                                sender, receiver, new BigDecimal(value), "INR"))))
                .andReturn();
    }

    private CreateAccountRequest accountRequest(String amount) {
        String number = fixturePrefix() + "2" + String.format(Locale.ROOT, "%07d", FIXTURE_SEQUENCE.incrementAndGet());
        return new CreateAccountRequest(number, "Transfer test fixture", new BigDecimal(amount), "INR");
    }

    private long createAccount(String amount) {
        return accounts.create(accountRequest(amount)).id();
    }

    private String correlation() {
        return UUID.randomUUID().toString();
    }

    private List<String> types(String correlationId) {
        return jdbc.queryForList(
                "SELECT event_type FROM audit_events WHERE correlation_id = ? ORDER BY id", String.class, correlationId);
    }

    private String reason(String correlationId) {
        return jdbc.queryForObject("""
                SELECT reason_code FROM audit_events
                WHERE correlation_id = ? AND reason_code IS NOT NULL
                """, String.class, correlationId);
    }

    private BigDecimal balance(long id) {
        return jdbc.queryForObject("SELECT balance FROM accounts WHERE id = ?", BigDecimal.class, id);
    }

    private int transferCount(long sender) {
        return jdbc.queryForObject(
                "SELECT COUNT(*) FROM payment_transactions WHERE sender_account_id = ?", Integer.class, sender);
    }

    private int eventCount(long sender, String eventType) {
        return jdbc.queryForObject("""
                SELECT COUNT(*) FROM audit_events WHERE sender_account_id = ? AND event_type = ?
                """, Integer.class, sender, eventType);
    }

    private record Attempt(String key, String correlationId, long receiver) {
    }
}
