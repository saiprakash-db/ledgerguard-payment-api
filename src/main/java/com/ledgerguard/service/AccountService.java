package com.ledgerguard.service;

import com.ledgerguard.dto.AccountBalanceResponse;
import com.ledgerguard.dto.AccountResponse;
import com.ledgerguard.dto.CreateAccountRequest;
import com.ledgerguard.entity.Account;
import com.ledgerguard.exception.AccountNotFoundException;
import com.ledgerguard.exception.DuplicateAccountNumberException;
import com.ledgerguard.repository.AccountRepository;
import org.hibernate.exception.ConstraintViolationException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.RoundingMode;
import java.util.List;
import java.util.Locale;

@Service
@Transactional(readOnly = true)
public class AccountService {

    private static final String ACCOUNT_NUMBER_CONSTRAINT = "uk_accounts_account_number";

    private final AccountRepository accounts;
    private final AuditService audit;

    public AccountService(AccountRepository accounts, AuditService audit) {
        this.accounts = accounts;
        this.audit = audit;
    }

    @Transactional
    public AccountResponse create(CreateAccountRequest request) {
        if (accounts.existsByAccountNumber(request.accountNumber())) {
            throw new DuplicateAccountNumberException();
        }

        Account account = new Account(
                request.accountNumber(),
                request.accountHolderName().strip(),
                request.initialBalance().setScale(2, RoundingMode.UNNECESSARY),
                request.currency()
        );

        try {
            Account created = accounts.saveAndFlush(account);
            audit.accountCreated(created);
            return toResponse(created);
        } catch (DataIntegrityViolationException failure) {
            // A concurrent request can insert the number after the existence check.
            if (violatesAccountNumberConstraint(failure)) {
                throw new DuplicateAccountNumberException();
            }
            throw failure;
        }
    }

    public AccountResponse get(long id) {
        return toResponse(find(id));
    }

    public List<AccountResponse> list() {
        return accounts.findAll(Sort.by("id")).stream().map(this::toResponse).toList();
    }

    public AccountBalanceResponse getBalance(long id) {
        Account account = find(id);
        return new AccountBalanceResponse(account.getId(), account.getBalance(), account.getCurrency());
    }

    private Account find(long id) {
        return accounts.findById(id).orElseThrow(() -> new AccountNotFoundException(id));
    }

    private AccountResponse toResponse(Account account) {
        return new AccountResponse(
                account.getId(), account.getAccountNumber(), account.getAccountHolderName(),
                account.getBalance(), account.getCurrency(), account.getCreatedAt(), account.getUpdatedAt()
        );
    }

    private boolean violatesAccountNumberConstraint(DataIntegrityViolationException failure) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof ConstraintViolationException violation) {
                String name = violation.getConstraintName();
                return name != null && name.toLowerCase(Locale.ROOT).contains(ACCOUNT_NUMBER_CONSTRAINT);
            }
        }
        return false;
    }
}
