package com.ledgerguard;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ledgerguard.IdempotencyClaimTestConfiguration.IdempotencyClaimProbe;
import com.ledgerguard.TransferFailureTestConfiguration.TransferFailureProbe;
import com.ledgerguard.dto.CreateAccountRequest;
import com.ledgerguard.dto.CreateTransferRequest;
import com.ledgerguard.dto.TransferResponse;
import com.ledgerguard.service.AccountService;
import com.ledgerguard.service.IdempotentTransferService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.util.TestPropertyValues;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.Environment;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

abstract class IdempotencyApiContract {

    private static final String TRANSFERS = "/api/v1/transfers";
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
    private Environment environment;

    @Autowired
    private TransferFailureProbe failureProbe;

    @Autowired
    private IdempotencyClaimProbe claimProbe;

    abstract String fixturePrefix();

    @Test
    void identicalAndEquivalentAmountsReplayTheOriginalStatusLocationAndBody() throws Exception {
        long sender = account("70.00");
        long receiver = account("5.00");
        String key = "max-" + UUID.randomUUID() + "-".repeat(24);

        MvcResult original = transfer(key, request(sender, receiver, "25.50"));
        MvcResult same = transfer(key, request(sender, receiver, "25.50"));
        MvcResult equivalent = transfer(key, request(sender, receiver, "25.5"));

        assertReplay(original, same);
        assertReplay(original, equivalent);
        assertThat(balance(sender)).isEqualByComparingTo("44.50");
        assertThat(balance(receiver)).isEqualByComparingTo("30.50");
        assertThat(paymentsFrom(sender)).isEqualTo(1);
        assertThat(claimsFor(key)).isEqualTo(1);
    }

    @Test
    void sameKeyWithDifferentValidatedPayloadReturnsConflict() throws Exception {
        long sender = account("70.00");
        long receiver = account("5.00");
        String key = newKey();

        assertThat(status(transfer(key, request(sender, receiver, "25.50")))).isEqualTo(201);
        MvcResult conflict = transfer(key, request(sender, receiver, "25.51"));

        assertThat(status(conflict)).isEqualTo(409);
        assertThat(conflict.getResponse().getContentAsString()).contains("different transfer request");
        assertThat(balance(sender)).isEqualByComparingTo("44.50");
        assertThat(paymentsFrom(sender)).isEqualTo(1);
    }

    @Test
    void distinctCaseSensitiveKeysCanCreateSeparateIdenticalPayments() throws Exception {
        long sender = account("70.00");
        long receiver = account("5.00");
        String key = newKey();
        CreateTransferRequest transfer = request(sender, receiver, "10.00");

        MvcResult first = transfer(key + "-A", transfer);
        MvcResult second = transfer(key + "-a", transfer);

        assertThat(status(first)).isEqualTo(201);
        assertThat(status(second)).isEqualTo(201);
        assertThat(response(first).reference()).isNotEqualTo(response(second).reference());
        assertThat(balance(sender)).isEqualByComparingTo("50.00");
        assertThat(balance(receiver)).isEqualByComparingTo("25.00");
        assertThat(paymentsFrom(sender)).isEqualTo(2);
    }

    @Test
    void rejectsMissingAndInvalidKeysWithoutWriting() throws Exception {
        long sender = account("10.00");
        long receiver = account("0.00");
        CreateTransferRequest body = request(sender, receiver, "1.00");

        for (String badKey : new String[] {null, "", "spaces inside", "slash/key", "é", "x".repeat(65)}) {
            MvcResult result = transfer(badKey, body);
            assertThat(status(result)).isEqualTo(400);
            assertThat(result.getResponse().getContentAsString()).contains("Idempotency-Key");
        }

        assertThat(balance(sender)).isEqualByComparingTo("10.00");
        assertThat(paymentsFrom(sender)).isZero();
    }

    @Test
    void rollsBackTheClaimAndTransferWritesAndAllowsSameKeyRetry() throws Exception {
        long sender = account("70.00");
        long receiver = account("5.00");
        String key = newKey();
        CreateTransferRequest request = request(sender, receiver, "25.50");
        failureProbe.afterNextSave(payment -> {
            assertThat(claimsFor(key)).isEqualTo(1);
            assertThat(paymentsFrom(sender)).isEqualTo(1);
            assertThat(balance(sender)).isEqualByComparingTo("44.50");
            assertThat(balance(receiver)).isEqualByComparingTo("30.50");
            throw new DataAccessResourceFailureException("forced failure after all transfer writes");
        });

        try {
            assertThat(status(transfer(key, request))).isEqualTo(500);
        } finally {
            failureProbe.reset();
        }
        assertThat(claimsFor(key)).isZero();
        assertThat(paymentsFrom(sender)).isZero();
        assertThat(balance(sender)).isEqualByComparingTo("70.00");
        assertThat(balance(receiver)).isEqualByComparingTo("5.00");

        MvcResult retried = transfer(key, request);
        assertReplay(retried, transfer(key, request));
        assertThat(claimsFor(key)).isEqualTo(1);
        assertThat(paymentsFrom(sender)).isEqualTo(1);
    }

    @Test
    void businessFailureDoesNotReserveTheKeyAndTheRequestCanSucceedAfterFunding() throws Exception {
        long sender = account("1.00");
        long receiver = account("20.00");
        String key = newKey();
        CreateTransferRequest attempt = request(sender, receiver, "5.00");

        assertThat(status(transfer(key, attempt))).isEqualTo(409);
        assertThat(claimsFor(key)).isZero();
        assertThat(status(transfer(newKey(), request(receiver, sender, "6.00")))).isEqualTo(201);
        assertThat(status(transfer(key, attempt))).isEqualTo(201);
        assertThat(balance(sender)).isEqualByComparingTo("2.00");
        assertThat(paymentsFrom(sender)).isEqualTo(1);
    }

    @Test
    void concurrentIdenticalRequestsRaceForOneClaimAndBothReturnTheSameSuccess() throws Exception {
        long sender = account("100.00");
        long receiver = account("0.00");
        String key = newKey();
        CreateTransferRequest request = request(sender, receiver, "30.00");

        List<MvcResult> results = raceForKey(key, request, request);

        assertReplay(results.getFirst(), results.getLast());
        assertThat(balance(sender)).isEqualByComparingTo("70.00");
        assertThat(balance(receiver)).isEqualByComparingTo("30.00");
        assertThat(paymentsFrom(sender)).isEqualTo(1);
        assertThat(claimsFor(key)).isEqualTo(1);
        assertThat(auditEventsFrom(sender, "TRANSFER_COMPLETED")).isEqualTo(1);
        assertThat(auditEventsFrom(sender, "IDEMPOTENCY_REPLAYED")).isEqualTo(1);
    }

    @Test
    void concurrentDifferentPayloadsRaceForOneClaimAndTheLoserGetsConflict() throws Exception {
        long sender = account("100.00");
        long receiver = account("0.00");
        String key = newKey();

        List<MvcResult> results = raceForKey(
                key, request(sender, receiver, "25.00"), request(sender, receiver, "35.00"));

        assertThat(status(results.getFirst())).isEqualTo(201);
        assertThat(status(results.getLast())).isEqualTo(409);
        assertThat(balance(sender)).isEqualByComparingTo("75.00");
        assertThat(balance(receiver)).isEqualByComparingTo("25.00");
        assertThat(paymentsFrom(sender)).isEqualTo(1);
        assertThat(claimsFor(key)).isEqualTo(1);
        assertThat(auditEventsFrom(sender, "TRANSFER_COMPLETED")).isEqualTo(1);
        assertThat(auditEventsFrom(sender, "IDEMPOTENCY_CONFLICT")).isEqualTo(1);
    }

    @Test
    void recreatingTheApplicationContextKeepsTheSuccessfulResponse() {
        long sender = account("70.00");
        long receiver = account("5.00");
        String key = newKey();
        CreateTransferRequest request = request(sender, receiver, "25.50");

        IdempotentTransferService.Result original;
        try (ConfigurableApplicationContext first = applicationContext()) {
            original = first.getBean(IdempotentTransferService.class).execute(key, request);
        }
        try (ConfigurableApplicationContext restarted = applicationContext()) {
            assertThat(restarted.getBean(IdempotentTransferService.class).execute(key, request)).isEqualTo(original);
        }

        assertThat(original.status()).isEqualTo(201);
        assertThat(balance(sender)).isEqualByComparingTo("44.50");
        assertThat(paymentsFrom(sender)).isEqualTo(1);
    }

    private List<MvcResult> raceForKey(String key, CreateTransferRequest first, CreateTransferRequest second)
            throws Exception {
        CountDownLatch firstHasUncommittedWrites = new CountDownLatch(1);
        CountDownLatch secondIsInsertingClaim = new CountDownLatch(1);
        CountDownLatch allowCommit = new CountDownLatch(1);
        int rejectedBefore = claimProbe.rejectedInserts();

        failureProbe.afterNextSave(payment -> {
            firstHasUncommittedWrites.countDown();
            try {
                if (!allowCommit.await(10, TimeUnit.SECONDS)) {
                    throw new IllegalStateException("Timed out waiting for the second request.");
                }
            } catch (InterruptedException failure) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("Winner interrupted before commit.", failure);
            }
        });

        try (var workers = Executors.newFixedThreadPool(2)) {
            try {
                Future<MvcResult> firstResult = workers.submit(() -> transfer(key, first));
                assertThat(firstHasUncommittedWrites.await(5, TimeUnit.SECONDS)).isTrue();
                claimProbe.beforeNextInsert(secondIsInsertingClaim::countDown);
                Future<MvcResult> secondResult = workers.submit(() -> transfer(key, second));
                assertThat(secondIsInsertingClaim.await(5, TimeUnit.SECONDS)).isTrue();
                allowCommit.countDown();

                List<MvcResult> results = List.of(
                        firstResult.get(15, TimeUnit.SECONDS), secondResult.get(15, TimeUnit.SECONDS));
                assertThat(claimProbe.rejectedInserts()).isEqualTo(rejectedBefore + 1);
                return results;
            } finally {
                allowCommit.countDown();
                workers.shutdownNow();
            }
        } finally {
            failureProbe.reset();
            claimProbe.reset();
        }
    }

    private ConfigurableApplicationContext applicationContext() {
        Map<String, String> properties = Map.of(
                "spring.datasource.url", environment.getRequiredProperty("spring.datasource.url"),
                "spring.datasource.username", environment.getRequiredProperty("spring.datasource.username"),
                "spring.datasource.password", environment.getProperty("spring.datasource.password", ""),
                "spring.main.banner-mode", "off",
                "logging.level.root", "WARN");
        return new SpringApplicationBuilder(LedgerGuardApplication.class)
                .web(WebApplicationType.NONE)
                .initializers(context -> TestPropertyValues.of(properties).applyTo(context))
                .run();
    }

    private long account(String amount) {
        String number = fixturePrefix() + "1" + String.format(Locale.ROOT, "%07d", FIXTURE_SEQUENCE.incrementAndGet());
        return accounts.create(new CreateAccountRequest(
                number, "Transfer test fixture", new BigDecimal(amount), "INR")).id();
    }

    private CreateTransferRequest request(long sender, long receiver, String amount) {
        return new CreateTransferRequest(sender, receiver, new BigDecimal(amount), "INR");
    }

    private MvcResult transfer(String key, CreateTransferRequest body) throws Exception {
        var request = post(TRANSFERS).contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(body));
        if (key != null) {
            request.header(IdempotentTransferService.HEADER_NAME, key);
        }
        return mvc.perform(request).andReturn();
    }

    private void assertReplay(MvcResult original, MvcResult replay) throws Exception {
        assertThat(status(original)).isEqualTo(201);
        assertThat(status(replay)).isEqualTo(201);
        assertThat(replay.getResponse().getHeader("Location")).isEqualTo(original.getResponse().getHeader("Location"));
        assertThat(replay.getResponse().getContentAsString()).isEqualTo(original.getResponse().getContentAsString());
    }

    private int status(MvcResult result) {
        return result.getResponse().getStatus();
    }

    private TransferResponse response(MvcResult result) throws Exception {
        return json.readValue(result.getResponse().getContentAsByteArray(), TransferResponse.class);
    }

    private BigDecimal balance(long id) {
        return jdbc.queryForObject("SELECT balance FROM accounts WHERE id = ?", BigDecimal.class, id);
    }

    private int paymentsFrom(long senderId) {
        return jdbc.queryForObject(
                "SELECT COUNT(*) FROM payment_transactions WHERE sender_account_id = ?", Integer.class, senderId);
    }

    private int auditEventsFrom(long senderId, String type) {
        return jdbc.queryForObject(
                "SELECT COUNT(*) FROM audit_events WHERE sender_account_id = ? AND event_type = ?",
                Integer.class, senderId, type);
    }

    private int claimsFor(String key) {
        return jdbc.queryForObject(
                "SELECT COUNT(*) FROM transfer_idempotency_records WHERE idempotency_key = ?",
                Integer.class, key.getBytes(StandardCharsets.US_ASCII));
    }

    private String newKey() {
        return UUID.randomUUID().toString();
    }
}
