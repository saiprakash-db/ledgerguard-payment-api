package com.ledgerguard;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource("classpath:ledgerguard-test.properties")
class OpenApiDocumentationTest {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private ObjectMapper json;

    @Test
    void publishesExamplesAndCorrelationHeadersForEveryBusinessOperation() throws Exception {
        byte[] body = mvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        JsonNode document = json.readTree(body);
        JsonNode paths = document.path("paths");

        List<Endpoint> endpoints = List.of(
                new Endpoint("/health", "get", "200", "HealthResponse"),
                new Endpoint("/api/v1/accounts", "post", "201", "AccountResponse"),
                new Endpoint("/api/v1/accounts", "get", "200", "AccountResponse"),
                new Endpoint("/api/v1/accounts/{id}", "get", "200", "AccountResponse"),
                new Endpoint("/api/v1/accounts/{id}/balance", "get", "200", "AccountBalanceResponse"),
                new Endpoint("/api/v1/transfers", "post", "201", "TransferResponse"),
                new Endpoint("/api/v1/transfers", "get", "200", "TransferResponse"),
                new Endpoint("/api/v1/transfers/{reference}", "get", "200", "TransferResponse"),
                new Endpoint("/api/v1/audit-events", "get", "200", "AuditEventPage"));

        for (Endpoint endpoint : endpoints) {
            JsonNode operation = paths.path(endpoint.path()).path(endpoint.method());
            JsonNode responses = operation.path("responses");
            JsonNode success = responses.path(endpoint.success()).path("content").path("application/json");
            assertThat(operation.path("summary").asText()).as(endpoint.toString()).isNotBlank();
            assertThat(success.has("example")).as(endpoint.toString()).isTrue();
            assertThat(success.path("schema").toString()).contains("#/components/schemas/" + endpoint.schema());
            assertThat(document.path("components").path("schemas").has(endpoint.schema())).isTrue();
            responses.forEach(response ->
                    assertThat(response.path("headers").has("X-Correlation-ID")).as(endpoint.toString()).isTrue());
            assertThat(findParameter(operation, "X-Correlation-ID").path("required").asBoolean()).isFalse();
        }

        JsonNode transfer = paths.path("/api/v1/transfers").path("post");
        JsonNode key = findParameter(transfer, "Idempotency-Key");
        assertThat(key.path("required").asBoolean()).isTrue();
        assertThat(key.path("schema").path("maxLength").asInt()).isEqualTo(64);
        assertThat(transfer.at("/requestBody/content/application~1json/example").has("amount")).isTrue();
        assertThat(transfer.at("/responses/409/content/application~1problem+json/examples")
                .has("keyConflict")).isTrue();
        assertThat(transfer.at("/responses/409/content/application~1problem+json/examples")
                .has("insufficientFunds")).isTrue();
        assertThat(transfer.at("/responses/201/headers").has("Location")).isTrue();
        assertThat(paths.path("/api/v1/accounts").path("post")
                .at("/requestBody/content/application~1json/example").has("initialBalance")).isTrue();
        assertThat(findParameter(paths.path("/api/v1/audit-events").path("get"), "transferReference")
                .path("schema").path("format").asText()).isEqualTo("uuid");
    }

    @Test
    void servesSwaggerUiAndRejectsAnAbbreviatedAuditReference() throws Exception {
        mvc.perform(get("/swagger-ui/index.html"))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Swagger UI")));
        mvc.perform(get("/api/v1/audit-events").param("transferReference", "1-1-1-1-1"))
                .andExpect(status().isBadRequest());
    }

    private JsonNode findParameter(JsonNode operation, String name) {
        for (JsonNode parameter : operation.path("parameters")) {
            if (name.equals(parameter.path("name").asText())) {
                return parameter;
            }
        }
        throw new AssertionError("Missing OpenAPI parameter " + name);
    }

    private record Endpoint(String path, String method, String success, String schema) {
    }
}
