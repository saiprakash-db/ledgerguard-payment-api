package com.ledgerguard;

import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;

@SpringBootTest
@AutoConfigureMockMvc
@Import(TransferFailureTestConfiguration.class)
@TestPropertySource("classpath:ledgerguard-test.properties")
class AuditApiTest extends AuditApiContract {

    @Override
    String fixturePrefix() {
        return "900000000000";
    }
}
