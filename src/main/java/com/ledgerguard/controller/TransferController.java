package com.ledgerguard.controller;

import com.ledgerguard.config.UuidFormat;
import com.ledgerguard.dto.CreateTransferRequest;
import com.ledgerguard.dto.TransferResponse;
import com.ledgerguard.service.IdempotentTransferService;
import com.ledgerguard.service.TransferService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Pattern;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/transfers")
public class TransferController {

    private final TransferService transfers;
    private final IdempotentTransferService idempotentTransfers;

    public TransferController(TransferService transfers, IdempotentTransferService idempotentTransfers) {
        this.transfers = transfers;
        this.idempotentTransfers = idempotentTransfers;
    }

    @PostMapping
    public ResponseEntity<TransferResponse> transfer(
            @RequestHeader(IdempotentTransferService.HEADER_NAME) String key,
            @Valid @RequestBody CreateTransferRequest request) {
        IdempotentTransferService.Result result = idempotentTransfers.execute(key, request);
        return ResponseEntity.status(result.status())
                .location(URI.create("/api/v1/transfers/" + result.response().reference()))
                .body(result.response());
    }

    @GetMapping("/{reference}")
    public TransferResponse get(@PathVariable @Pattern(regexp = UuidFormat.CANONICAL) String reference) {
        return transfers.get(UUID.fromString(reference));
    }

    @GetMapping
    public List<TransferResponse> list() {
        return transfers.list();
    }
}
