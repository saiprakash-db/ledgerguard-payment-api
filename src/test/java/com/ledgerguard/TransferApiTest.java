package com.ledgerguard;

import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;

@SpringBootTest
@AutoConfigureMockMvc
@Import(TransferFailureTestConfiguration.class)
@TestPropertySource("classpath:ledgerguard-test.properties")
class TransferApiTest extends TransferApiContract {

    @Override
    String fixturePrefix() {
        return "880000000000";
    }
}
