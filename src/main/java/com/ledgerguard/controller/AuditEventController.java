package com.ledgerguard.controller;

import com.ledgerguard.config.UuidFormat;
import com.ledgerguard.dto.AuditEventPage;
import com.ledgerguard.service.AuditService;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/audit-events")
public class AuditEventController {

    private final AuditService audit;

    public AuditEventController(AuditService audit) {
        this.audit = audit;
    }

    @GetMapping
    public AuditEventPage list(
            @RequestParam(required = false) @Pattern(regexp = UuidFormat.CANONICAL) String transferReference,
            @RequestParam(defaultValue = "0") @Min(0) @Max(10000) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return audit.list(transferReference == null ? null : UUID.fromString(transferReference), page, size);
    }
}
