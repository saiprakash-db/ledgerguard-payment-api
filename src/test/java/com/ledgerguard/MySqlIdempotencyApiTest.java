package com.ledgerguard;

import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

@EnabledIfEnvironmentVariable(named = "LEDGERGUARD_MYSQL_TEST", matches = "true")
@SpringBootTest
@AutoConfigureMockMvc
@Import({TransferFailureTestConfiguration.class, IdempotencyClaimTestConfiguration.class})
class MySqlIdempotencyApiTest extends IdempotencyApiContract {

    @Value("${LEDGERGUARD_MYSQL_TRANSFER_PREFIX}")
    private String prefix;

    @Override
    String fixturePrefix() {
        if (!prefix.matches("[0-9]{12}")) {
            throw new IllegalStateException("Use a fresh 12-digit LEDGERGUARD_MYSQL_TRANSFER_PREFIX for each live run.");
        }
        return prefix;
    }
}
