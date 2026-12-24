package com.ledgerguard;

import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;

@EnabledIfEnvironmentVariable(named = "LEDGERGUARD_MYSQL_TEST", matches = "true")
@SpringBootTest
@AutoConfigureMockMvc
class MySqlAccountApiTest extends AccountApiContract {
}
