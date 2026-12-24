package com.ledgerguard;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ledgerguard.dto.AccountBalanceResponse;
import com.ledgerguard.dto.AccountResponse;
import com.ledgerguard.dto.CreateAccountRequest;
import com.ledgerguard.entity.Account;
import com.ledgerguard.repository.AccountRepository;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.security.SecureRandom;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.hasItem;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@Transactional
abstract class AccountApiContract {

    private static final String ACCOUNTS = "/api/v1/accounts";
    private static final SecureRandom ACCOUNT_NUMBERS = new SecureRandom();

    @Autowired
    private MockMvc mvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private EntityManager entityManager;

    @Autowired
    private AccountRepository accounts;

    @Test
    void createsAnAccountAndReturnsTheStoredDetailsAndBalance() throws Exception {
        String number = nextAccountNumber();
        BigDecimal funding = new BigDecimal("900719925474099.99");
        MvcResult result = mvc.perform(post(ACCOUNTS)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(accountRequest(number, "  Demo Holder  ", funding, "INR")))
                .andExpect(status().isCreated())
                .andReturn();

        AccountResponse created = accountResponse(result);
        assertThat(result.getResponse().getHeader("Location")).isEqualTo(ACCOUNTS + "/" + created.id());
        assertThat(created.accountNumber()).isEqualTo(number);
        assertThat(created.accountHolderName()).isEqualTo("Demo Holder");
        assertThat(created.balance()).isEqualByComparingTo(funding);
        assertThat(created.currency()).isEqualTo("INR");
        assertThat(created.createdAt()).isNotNull();
        assertThat(created.updatedAt()).isAfterOrEqualTo(created.createdAt());

        entityManager.clear();
        assertThat(accountResponse(mvc.perform(get(ACCOUNTS + "/{id}", created.id()))
                .andExpect(status().isOk())
                .andReturn())).isEqualTo(created);

        MvcResult balance = mvc.perform(get(ACCOUNTS + "/{id}/balance", created.id()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(created.id()))
                .andExpect(jsonPath("$.currency").value("INR"))
                .andReturn();
        assertThat(objectMapper.readValue(balance.getResponse().getContentAsByteArray(),
                AccountBalanceResponse.class).balance()).isEqualByComparingTo(funding);
    }

    @Test
    void listsAccountsAndAllowsZeroDemoFunding() throws Exception {
        AccountResponse created = accountResponse(mvc.perform(post(ACCOUNTS)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(accountRequest(nextAccountNumber(), "Demo Holder", BigDecimal.ZERO, "INR")))
                .andExpect(status().isCreated())
                .andReturn());

        mvc.perform(get(ACCOUNTS))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].accountNumber", hasItem(created.accountNumber())));
        assertThat(created.balance()).isEqualByComparingTo("0.00");
    }

    @ParameterizedTest(name = "rejects invalid {4} for case {index}")
    @MethodSource("invalidRequests")
    void rejectsInvalidAccountRequests(String number, String name, BigDecimal balance, String currency, String field)
            throws Exception {
        mvc.perform(post(ACCOUNTS)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(accountRequest(number, name, balance, currency)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors." + field).isString());
    }

    static Stream<Arguments> invalidRequests() {
        return Stream.of(
                Arguments.of("abc", "Demo Holder", BigDecimal.ZERO, "INR", "accountNumber"),
                Arguments.of(nextAccountNumber(), " ", BigDecimal.ZERO, "INR", "accountHolderName"),
                Arguments.of(nextAccountNumber(), "Demo Holder", new BigDecimal("-0.01"), "INR", "initialBalance"),
                Arguments.of(nextAccountNumber(), "Demo Holder", new BigDecimal("1.001"), "INR", "initialBalance"),
                Arguments.of(nextAccountNumber(), "Demo Holder", new BigDecimal("100000000000000000"), "INR", "initialBalance"),
                Arguments.of(nextAccountNumber(), "Demo Holder", new BigDecimal("1E+2147483647"), "INR", "initialBalance"),
                Arguments.of(nextAccountNumber(), "Demo Holder", null, "INR", "initialBalance"),
                Arguments.of(nextAccountNumber(), "Demo Holder", BigDecimal.ZERO, "USD", "currency")
        );
    }

    @Test
    void returnsConflictForDuplicateAccountNumber() throws Exception {
        String request = accountRequest(nextAccountNumber(), "Demo Holder", BigDecimal.ZERO, "INR");
        mvc.perform(post(ACCOUNTS).contentType(MediaType.APPLICATION_JSON).content(request))
                .andExpect(status().isCreated());
        mvc.perform(post(ACCOUNTS).contentType(MediaType.APPLICATION_JSON).content(request))
                .andExpect(status().isConflict());
    }

    @Test
    void databaseRejectsDuplicateAccountNumbersEvenWithoutTheServiceCheck() {
        String number = nextAccountNumber();
        accounts.saveAndFlush(new Account(number, "Demo Holder", BigDecimal.ZERO, "INR"));

        assertThatThrownBy(() -> accounts.saveAndFlush(new Account(number, "Other Holder", BigDecimal.ZERO, "INR")))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void returnsNotFoundForMissingAccountAndBalance() throws Exception {
        mvc.perform(get(ACCOUNTS + "/{id}", Long.MAX_VALUE)).andExpect(status().isNotFound());
        mvc.perform(get(ACCOUNTS + "/{id}/balance", Long.MAX_VALUE)).andExpect(status().isNotFound());
    }

    @Test
    void returnsBadRequestForInvalidIdsAndMalformedJson() throws Exception {
        mvc.perform(get(ACCOUNTS + "/0")).andExpect(status().isBadRequest());
        mvc.perform(get(ACCOUNTS + "/abc/balance")).andExpect(status().isBadRequest());
        mvc.perform(post(ACCOUNTS).contentType(MediaType.APPLICATION_JSON).content("{"))
                .andExpect(status().isBadRequest());
    }

    private String accountRequest(String number, String name, BigDecimal balance, String currency) throws Exception {
        return objectMapper.writeValueAsString(new CreateAccountRequest(number, name, balance, currency));
    }

    private AccountResponse accountResponse(MvcResult result) throws Exception {
        return objectMapper.readValue(result.getResponse().getContentAsByteArray(), AccountResponse.class);
    }

    private static String nextAccountNumber() {
        return "0" + ACCOUNT_NUMBERS.nextLong(1_000_000_000_000_000_000L, Long.MAX_VALUE);
    }
}
