package com.ledgerguard;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ledgerguard.dto.CreateAccountRequest;
import com.ledgerguard.dto.CreateTransferRequest;
import com.ledgerguard.dto.TransferResponse;
import com.ledgerguard.TransferFailureTestConfiguration.TransferFailureProbe;
import com.ledgerguard.service.AccountService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.math.BigDecimal;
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
import static org.hamcrest.Matchers.hasItem;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

// These tests deliberately do not use @Transactional. Each request owns its transaction.
abstract class TransferApiContract {

    private static final String TRANSFERS = "/api/v1/transfers";
    private static final AtomicInteger ACCOUNT_SEQUENCE = new AtomicInteger();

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
    void commitsBothBalancesAndExposesTheSuccessfulTransferInHistory() throws Exception {
        long sender = account("100.10");
        long receiver = account("0.25");

        MvcResult result = transfer(sender, receiver, money("50.05"), "INR");
        assertThat(result.getResponse().getStatus()).isEqualTo(201);
        TransferResponse created = json.readValue(result.getResponse().getContentAsByteArray(), TransferResponse.class);

        assertThat(result.getResponse().getHeader("Location")).isEqualTo(TRANSFERS + "/" + created.reference());
        assertThat(created.amount()).isEqualByComparingTo("50.05");
        assertThat(created.senderAccountId()).isEqualTo(sender);
        assertThat(created.receiverAccountId()).isEqualTo(receiver);
        assertThat(created.currency()).isEqualTo("INR");
        assertThat(created.status()).isEqualTo("SUCCESS");
        assertThat(created.createdAt()).isNotNull();
        assertThat(balance(sender)).isEqualByComparingTo("50.05");
        assertThat(balance(receiver)).isEqualByComparingTo("50.30");
        assertThat(balance(sender).add(balance(receiver))).isEqualByComparingTo("100.35");

        mvc.perform(get(TRANSFERS + "/{reference}", created.reference()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.reference").value(created.reference()))
                .andExpect(jsonPath("$.status").value("SUCCESS"));
        mvc.perform(get(TRANSFERS))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].reference", hasItem(created.reference())));
    }

    @Test
    void rejectsInsufficientFundsWithoutChangingBalancesOrHistory() throws Exception {
        long sender = account("5.00");
        long receiver = account("1.00");

        assertProblem(transfer(sender, receiver, money("5.01"), "INR"), 409, "insufficient funds");
        assertUnchanged(sender, "5.00", receiver, "1.00");
    }

    @Test
    void rejectsReceiverOverflowWithoutChangingBalancesOrHistory() throws Exception {
        long sender = account("2.00");
        long receiver = account("99999999999999999.98");

        assertProblem(transfer(sender, receiver, money("0.02"), "INR"), 409, "supported maximum");
        assertUnchanged(sender, "2.00", receiver, "99999999999999999.98");
    }

    @Test
    void rejectsMissingAccountsAndReturnsNotFoundForUnknownReferences() throws Exception {
        long existing = account("10.00");
        long missing = Long.MAX_VALUE;

        assertProblem(transfer(missing, existing, money("1.00"), "INR"), 404, "was not found");
        assertProblem(transfer(existing, missing, money("1.00"), "INR"), 404, "was not found");
        assertThat(balance(existing)).isEqualByComparingTo("10.00");
        mvc.perform(get(TRANSFERS + "/{reference}", UUID.randomUUID()))
                .andExpect(status().isNotFound());
        mvc.perform(get(TRANSFERS + "/not-a-reference"))
                .andExpect(status().isBadRequest());
        mvc.perform(get(TRANSFERS + "/1-1-1-1-1"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void rejectsSelfTransfer() throws Exception {
        long sender = account("10.00");
        assertProblem(transfer(sender, sender, money("1.00"), "INR"), 400, "different accounts");
        assertThat(balance(sender)).isEqualByComparingTo("10.00");
        assertThat(transfersFrom(sender)).isZero();
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"0", "-0.01", "1.001", "100000000000000000", "1E+2147483647"})
    void rejectsInvalidAmounts(String input) throws Exception {
        MvcResult rejected = transfer(1, 2, input == null ? null : money(input), "INR");
        assertThat(rejected.getResponse().getStatus()).isEqualTo(400);
        assertThat(json.readTree(rejected.getResponse().getContentAsByteArray()).path("errors").has("amount")).isTrue();
    }

    @Test
    void rejectsUnsupportedCurrencyBeforeWriting() throws Exception {
        MvcResult rejected = transfer(1, 2, money("1.00"), "USD");
        assertThat(rejected.getResponse().getStatus()).isEqualTo(400);
        assertThat(json.readTree(rejected.getResponse().getContentAsByteArray()).path("errors").has("currency")).isTrue();
    }

    @Test
    void rejectsFractionalAccountIdsInsteadOfCoercingThemToIntegers() throws Exception {
        mvc.perform(post(TRANSFERS)
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"senderAccountId":1.9,"receiverAccountId":2,"amount":1.00,"currency":"INR"}
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value(
                        "Request body is missing, malformed, or contains an invalid field type."));
    }

    @Test
    void rollsBackBothFlushedBalancesAndInsertedHistoryWhenPersistenceFails() throws Exception {
        long sender = account("100.00");
        long receiver = account("5.00");
        AtomicReference<String> attemptedReference = new AtomicReference<>();
        failureProbe.afterNextSave(stored -> {
            attemptedReference.set(stored.getReference());
            // JDBC sees the writes inside the same transaction before we force the failure.
            assertThat(balance(sender)).isEqualByComparingTo("75.00");
            assertThat(balance(receiver)).isEqualByComparingTo("30.00");
            assertThat(transfersFrom(sender)).isEqualTo(1);
            throw new DataAccessResourceFailureException("forced persistence failure for test");
        });

        MvcResult result;
        try {
            result = transfer(sender, receiver, money("25.00"), "INR");
        } finally {
            failureProbe.reset();
        }

        assertProblem(result, 500, "The operation could not be completed.");
        assertThat(result.getResponse().getContentAsString()).doesNotContain("forced persistence failure");
        assertThat(attemptedReference.get()).isNotNull();
        assertUnchanged(sender, "100.00", receiver, "5.00");
        mvc.perform(get(TRANSFERS + "/{reference}", attemptedReference.get()))
                .andExpect(status().isNotFound());
    }

    @Test
    void concurrentTransfersFromOneSenderCannotOverspend() throws Exception {
        long sender = account("100.00");
        long firstReceiver = account("0.00");
        long secondReceiver = account("0.00");

        List<Integer> statuses = compete(
                new CreateTransferRequest(sender, firstReceiver, money("80.00"), "INR"),
                new CreateTransferRequest(sender, secondReceiver, money("80.00"), "INR")
        );

        assertThat(statuses).containsExactlyInAnyOrder(201, 409);
        assertThat(balance(sender)).isEqualByComparingTo("20.00");
        assertThat(balance(firstReceiver).add(balance(secondReceiver))).isEqualByComparingTo("80.00");
        assertThat(transfersFrom(sender)).isEqualTo(1);
        assertThat(auditEventsFrom(sender, "TRANSFER_COMPLETED")).isEqualTo(1);
        assertThat(auditEventsFrom(sender, "TRANSFER_REJECTED")).isEqualTo(1);
    }

    @Test
    void oppositeDirectionTransfersLockTheSamePairAndConserveFunds() throws Exception {
        long first = account("100.00");
        long second = account("100.00");

        List<Integer> statuses = compete(
                new CreateTransferRequest(first, second, money("40.00"), "INR"),
                new CreateTransferRequest(second, first, money("25.00"), "INR")
        );

        assertThat(statuses).containsExactly(201, 201);
        assertThat(balance(first)).isEqualByComparingTo("85.00");
        assertThat(balance(second)).isEqualByComparingTo("115.00");
        assertThat(balance(first).add(balance(second))).isEqualByComparingTo("200.00");
        assertThat(transfersFrom(first)).isEqualTo(1);
        assertThat(transfersFrom(second)).isEqualTo(1);
        assertThat(auditEventsFrom(first, "TRANSFER_COMPLETED")).isEqualTo(1);
        assertThat(auditEventsFrom(second, "TRANSFER_COMPLETED")).isEqualTo(1);
    }

    private List<Integer> compete(CreateTransferRequest first, CreateTransferRequest second) throws Exception {
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);

        try (var workers = Executors.newFixedThreadPool(2)) {
            Future<Integer> firstResult = workers.submit(() -> runTransfer(first, ready, start));
            Future<Integer> secondResult = workers.submit(() -> runTransfer(second, ready, start));
            try {
                assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
                start.countDown();
                return List.of(firstResult.get(15, TimeUnit.SECONDS), secondResult.get(15, TimeUnit.SECONDS));
            } finally {
                start.countDown();
                workers.shutdownNow();
            }
        }
    }

    private int runTransfer(CreateTransferRequest request, CountDownLatch ready, CountDownLatch start)
            throws Exception {
        ready.countDown();
        if (!start.await(5, TimeUnit.SECONDS)) {
            throw new IllegalStateException("Transfer workers did not start together.");
        }
        return transfer(request).getResponse().getStatus();
    }

    private long account(String initialBalance) {
        String number = fixturePrefix() + String.format(Locale.ROOT, "%08d", ACCOUNT_SEQUENCE.incrementAndGet());
        return accounts.create(new CreateAccountRequest(number, "Transfer test fixture", money(initialBalance), "INR")).id();
    }

    private MvcResult transfer(long sender, long receiver, BigDecimal amount, String currency) throws Exception {
        return transfer(new CreateTransferRequest(sender, receiver, amount, currency));
    }

    private MvcResult transfer(CreateTransferRequest request) throws Exception {
        return mvc.perform(post(TRANSFERS)
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsBytes(request)))
                .andReturn();
    }

    private void assertProblem(MvcResult result, int expectedStatus, String detail) throws Exception {
        assertThat(result.getResponse().getStatus()).isEqualTo(expectedStatus);
        assertThat(json.readTree(result.getResponse().getContentAsByteArray()).path("detail").asText())
                .contains(detail);
    }

    private void assertUnchanged(long sender, String originalSender, long receiver, String originalReceiver) {
        assertThat(balance(sender)).isEqualByComparingTo(originalSender);
        assertThat(balance(receiver)).isEqualByComparingTo(originalReceiver);
        assertThat(transfersFrom(sender)).isZero();
    }

    private BigDecimal balance(long id) {
        return jdbc.queryForObject("SELECT balance FROM accounts WHERE id = ?", BigDecimal.class, id);
    }

    private int transfersFrom(long senderId) {
        return jdbc.queryForObject(
                "SELECT COUNT(*) FROM payment_transactions WHERE sender_account_id = ?", Integer.class, senderId);
    }

    private int auditEventsFrom(long senderId, String type) {
        return jdbc.queryForObject(
                "SELECT COUNT(*) FROM audit_events WHERE sender_account_id = ? AND event_type = ?",
                Integer.class, senderId, type);
    }

    private static BigDecimal money(String value) {
        return new BigDecimal(value);
    }
}
