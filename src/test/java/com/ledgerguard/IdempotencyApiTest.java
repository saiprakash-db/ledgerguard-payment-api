package com.ledgerguard;

import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;

@SpringBootTest
@AutoConfigureMockMvc
@Import({TransferFailureTestConfiguration.class, IdempotencyClaimTestConfiguration.class})
@TestPropertySource("classpath:ledgerguard-test.properties")
class IdempotencyApiTest extends IdempotencyApiContract {

    @Override
    String fixturePrefix() {
        return "890000000000";
    }
}
