package com.ledgerguard.controller;

import com.ledgerguard.dto.AccountBalanceResponse;
import com.ledgerguard.dto.AccountResponse;
import com.ledgerguard.dto.CreateAccountRequest;
import com.ledgerguard.service.AccountService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Positive;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;
import java.util.List;

@RestController
@RequestMapping("/api/v1/accounts")
public class AccountController {

    private final AccountService accounts;

    public AccountController(AccountService accounts) {
        this.accounts = accounts;
    }

    @PostMapping
    public ResponseEntity<AccountResponse> create(@Valid @RequestBody CreateAccountRequest request) {
        AccountResponse account = accounts.create(request);
        return ResponseEntity.created(URI.create("/api/v1/accounts/" + account.id())).body(account);
    }

    @GetMapping("/{id}")
    public AccountResponse get(@PathVariable @Positive long id) {
        return accounts.get(id);
    }

    @GetMapping
    public List<AccountResponse> list() {
        return accounts.list();
    }

    @GetMapping("/{id}/balance")
    public AccountBalanceResponse getBalance(@PathVariable @Positive long id) {
        return accounts.getBalance(id);
    }
}
