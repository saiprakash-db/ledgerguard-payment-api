package com.ledgerguard.config;

import com.ledgerguard.service.IdempotentTransferService;
import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.examples.Example;
import io.swagger.v3.oas.models.headers.Header;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.media.ArraySchema;
import io.swagger.v3.oas.models.media.Content;
import io.swagger.v3.oas.models.media.IntegerSchema;
import io.swagger.v3.oas.models.media.MediaType;
import io.swagger.v3.oas.models.media.ObjectSchema;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.media.StringSchema;
import io.swagger.v3.oas.models.parameters.Parameter;
import io.swagger.v3.oas.models.parameters.RequestBody;
import io.swagger.v3.oas.models.responses.ApiResponse;
import io.swagger.v3.oas.models.responses.ApiResponses;
import io.swagger.v3.oas.models.tags.Tag;
import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

@Configuration(proxyBeanMethods = false)
public class OpenApiConfiguration {

    private static final String JSON = "application/json";
    private static final String PROBLEM_JSON = "application/problem+json";
    private static final String ACCOUNTS = "/api/v1/accounts";
    private static final String TRANSFERS = "/api/v1/transfers";
    private static final String AUDIT = "/api/v1/audit-events";
    private static final String CORRELATION = "02ed9988-5357-4649-8fe3-a5d782aa6e97";
    private static final String REFERENCE = "152f7b47-c06b-4bb9-996e-f83db0c0a08f";
    private static final String TIMESTAMP = "2026-01-02T12:00:00Z";

    private static final Map<String, Object> ACCOUNT = Map.of(
            "id", 1, "accountNumber", "000123456789", "accountHolderName", "Demo Holder",
            "balance", new BigDecimal("125.50"), "currency", "INR",
            "createdAt", TIMESTAMP, "updatedAt", TIMESTAMP);
    private static final Map<String, Object> PAYMENT = Map.of(
            "reference", REFERENCE, "senderAccountId", 1, "receiverAccountId", 2,
            "amount", new BigDecimal("25.50"), "currency", "INR", "status", "SUCCESS", "createdAt", TIMESTAMP);
    private static final Map<String, Object> AUDIT_EVENT = Map.of(
            "id", 3, "eventType", "TRANSFER_COMPLETED", "occurredAt", TIMESTAMP, "correlationId", CORRELATION,
            "transferReference", REFERENCE, "senderAccountId", 1, "receiverAccountId", 2,
            "amount", new BigDecimal("25.50"), "currency", "INR", "outcome", "SUCCESS");

    @Bean
    OpenAPI ledgerGuardApi() {
        return new OpenAPI()
                .info(new Info().title("LedgerGuard API").version("v1")
                        .description("Local simulated INR payments with atomic transfers, idempotent retries, "
                                + "and structured audit events. This demo has no production authentication or authorization."))
                .components(new Components().addSchemas("ApiProblem", new ObjectSchema()
                        .addProperty("type", new StringSchema().format("uri-reference"))
                        .addProperty("title", new StringSchema())
                        .addProperty("status", new IntegerSchema())
                        .addProperty("detail", new StringSchema())
                        .addProperty("instance", new StringSchema().format("uri-reference"))
                        .addProperty("errors", new ObjectSchema().additionalProperties(new StringSchema()))))
                .tags(List.of(new Tag().name("Health"), new Tag().name("Accounts"),
                        new Tag().name("Transfers"), new Tag().name("Audit")));
    }

    @Bean
    OpenApiCustomizer describeLedgerGuardEndpoints() {
        return api -> {
            Operation health = api.getPaths().get("/health").getGet();
            describe(health, "Health", "Check application liveness",
                    "Returns UP when the web application responds. Database readiness is checked separately.",
                    "200", "Application is responding", schema("HealthResponse"), Map.of("status", "UP"));

            Operation createAccount = api.getPaths().get(ACCOUNTS).getPost();
            describe(createAccount, "Accounts", "Create a demo account",
                    "Provide a 6–20 digit account number as text, a nonblank holder name of up to 120 characters, "
                            + "and a nonnegative INR starting balance with up to 17 integer and 2 fractional digits.",
                    "201", "Account created", schema("AccountResponse"), ACCOUNT);
            request(createAccount, "CreateAccountRequest", Map.of("accountNumber", "000123456789",
                    "accountHolderName", "Demo Holder", "initialBalance", new BigDecimal("125.50"), "currency", "INR"));
            location(createAccount, ACCOUNTS + "/1");
            problem(createAccount, HttpStatus.BAD_REQUEST, "Missing or invalid account input", Map.of(
                    "invalidBalance", issue(HttpStatus.BAD_REQUEST, "One or more request fields are invalid.",
                            Map.of("initialBalance", "must be greater than or equal to 0"))));
            problem(createAccount, HttpStatus.CONFLICT, "Account number already exists", Map.of(
                    "duplicate", issue(HttpStatus.CONFLICT, "An account with this account number already exists.")));
            databaseErrors(createAccount);

            Operation listAccounts = api.getPaths().get(ACCOUNTS).getGet();
            describe(listAccounts, "Accounts", "List accounts",
                    "Returns accounts in ascending ID order. The demo list is unpaginated.",
                    "200", "Accounts", arrayOf("AccountResponse"), List.of(ACCOUNT));
            databaseErrors(listAccounts);

            Operation account = api.getPaths().get(ACCOUNTS + "/{id}").getGet();
            describe(account, "Accounts", "Get an account",
                    "Find an account by its positive, server-generated numeric ID.",
                    "200", "Account details", schema("AccountResponse"), ACCOUNT);
            accountLookupErrors(account);

            Operation balance = api.getPaths().get(ACCOUNTS + "/{id}/balance").getGet();
            describe(balance, "Accounts", "Get an account balance",
                    "Returns the current exact-decimal balance and currency for a positive account ID.",
                    "200", "Account balance", schema("AccountBalanceResponse"),
                    Map.of("id", 1, "balance", new BigDecimal("125.50"), "currency", "INR"));
            accountLookupErrors(balance);

            Operation createTransfer = api.getPaths().get(TRANSFERS).getPost();
            describe(createTransfer, "Transfers", "Transfer simulated funds or replay a success",
                    "Use two distinct positive account IDs and a positive INR amount with up to 17 integer and "
                            + "2 fractional digits. Retrying the same key and normalized payload returns the original "
                            + "status, Location and body. The response correlation ID identifies this HTTP attempt.",
                    "201", "Transfer committed, or its successful response replayed", schema("TransferResponse"), PAYMENT);
            request(createTransfer, "CreateTransferRequest", Map.of("senderAccountId", 1,
                    "receiverAccountId", 2, "amount", new BigDecimal("25.50"), "currency", "INR"));
            findParameter(createTransfer, IdempotentTransferService.HEADER_NAME)
                    .required(true)
                    .description("Case-sensitive key for one intended payment. Use 1–64 ASCII letters, digits, "
                            + "periods, underscores or hyphens. Reuse it for retries with the same payload.")
                    .schema(new StringSchema().minLength(1).maxLength(64)
                            .pattern("^" + IdempotentTransferService.KEY_PATTERN + "$"))
                    .example("demo-transfer-2026-01");
            location(createTransfer, TRANSFERS + "/" + REFERENCE);
            problem(createTransfer, HttpStatus.BAD_REQUEST, "Invalid payload or Idempotency-Key", Map.of(
                    "missingKey", issue(HttpStatus.BAD_REQUEST, "Required request header is missing: Idempotency-Key."),
                    "invalidAmount", issue(HttpStatus.BAD_REQUEST, "One or more request fields are invalid.",
                            Map.of("amount", "must have at most 17 whole digits and 2 decimal places")),
                    "selfTransfer", issue(HttpStatus.BAD_REQUEST, "Sender and receiver must be different accounts.")));
            problem(createTransfer, HttpStatus.NOT_FOUND, "Sender or receiver account was not found", Map.of(
                    "missingAccount", issue(HttpStatus.NOT_FOUND, "Account 2 was not found.")));
            problem(createTransfer, HttpStatus.CONFLICT, "Balance limit or key conflict", Map.of(
                    "insufficientFunds", issue(HttpStatus.CONFLICT, "Sender has insufficient funds."),
                    "receiverLimit", issue(HttpStatus.CONFLICT, "Receiver balance would exceed the supported maximum."),
                    "keyConflict", issue(HttpStatus.CONFLICT,
                            "This Idempotency-Key is already associated with a different transfer request.")));
            databaseErrors(createTransfer);

            Operation listTransfers = api.getPaths().get(TRANSFERS).getGet();
            describe(listTransfers, "Transfers", "List successful transfers",
                    "Returns committed records in ascending ID order. The demo list is unpaginated.",
                    "200", "Transfer history", arrayOf("TransferResponse"), List.of(PAYMENT));
            databaseErrors(listTransfers);

            Operation transfer = api.getPaths().get(TRANSFERS + "/{reference}").getGet();
            describe(transfer, "Transfers", "Get a successful transfer",
                    "Find the history entry by its server-generated UUID reference.",
                    "200", "Transfer details", schema("TransferResponse"), PAYMENT);
            findParameter(transfer, "reference").schema(uuidSchema()).example(REFERENCE);
            problem(transfer, HttpStatus.BAD_REQUEST, "Malformed transfer reference", Map.of(
                    "invalidReference", issue(HttpStatus.BAD_REQUEST, "Transfer reference must be a UUID.")));
            problem(transfer, HttpStatus.NOT_FOUND, "No transfer with this reference", Map.of(
                    "missingTransfer", issue(HttpStatus.NOT_FOUND, "Transfer was not found.")));
            databaseErrors(transfer);

            Operation audit = api.getPaths().get(AUDIT).getGet();
            describe(audit, "Audit", "Read audit events",
                    "Read-only events across the local demo, newest ID first. Optionally filter by transfer UUID. "
                            + "Use page 0–10000 and size 1–100.",
                    "200", "Page of audit events", schema("AuditEventPage"),
                    Map.of("items", List.of(AUDIT_EVENT), "page", 0, "size", 20, "totalElements", 1, "totalPages", 1));
            findParameter(audit, "transferReference").description("Only events linked to this transfer UUID.")
                    .schema(uuidSchema()).example(REFERENCE);
            findParameter(audit, "page").description("Zero-based page, default 0.").example(0);
            findParameter(audit, "size").description("Events per page, default 20.").example(20);
            problem(audit, HttpStatus.BAD_REQUEST, "Invalid reference or pagination", Map.of(
                    "invalidPage", issue(HttpStatus.BAD_REQUEST, "Page must be 0 to 10000 and size must be 1 to 100."),
                    "invalidReference", issue(HttpStatus.BAD_REQUEST, "Transfer reference must be a UUID.")));
            databaseErrors(audit);
        };
    }

    private void describe(Operation operation, String tag, String summary, String description,
                          String code, String successDescription, Schema<?> schema, Object example) {
        operation.tags(List.of(tag)).summary(summary).description(description);
        operation.addParametersItem(new Parameter().in("header").name(RequestCorrelation.HEADER).required(false)
                .description("Optional UUID for this HTTP attempt. A missing or malformed value is replaced.")
                .schema(new StringSchema().format("uuid")).example(CORRELATION));
        operation.responses(new ApiResponses().addApiResponse(code, correlatedResponse(successDescription,
                new Content().addMediaType(JSON, new MediaType().schema(schema).example(example)))));
    }

    private void request(Operation operation, String schema, Object example) {
        operation.requestBody(new RequestBody().required(true)
                .content(new Content().addMediaType(JSON, new MediaType().schema(schema(schema)).example(example))));
    }

    private Parameter findParameter(Operation operation, String name) {
        return operation.getParameters().stream()
                .filter(parameter -> name.equals(parameter.getName()))
                .findFirst().orElseThrow(() -> new IllegalStateException("Missing OpenAPI parameter " + name));
    }

    private void location(Operation operation, String example) {
        operation.getResponses().get("201").addHeaderObject("Location", new Header()
                .description("URL path for the created resource. A replay returns the original transfer location.")
                .schema(new StringSchema().format("uri-reference")).example(example));
    }

    private void accountLookupErrors(Operation operation) {
        findParameter(operation, "id").example(1);
        problem(operation, HttpStatus.BAD_REQUEST, "Invalid account ID", Map.of(
                "invalidId", issue(HttpStatus.BAD_REQUEST, "Account ID must be a positive integer.")));
        problem(operation, HttpStatus.NOT_FOUND, "Account was not found", Map.of(
                "missingAccount", issue(HttpStatus.NOT_FOUND, "Account 1 was not found.")));
        databaseErrors(operation);
    }

    private void databaseErrors(Operation operation) {
        problem(operation, HttpStatus.INTERNAL_SERVER_ERROR, "Database operation failed", Map.of(
                "databaseError", issue(HttpStatus.INTERNAL_SERVER_ERROR, "The operation could not be completed.")));
        problem(operation, HttpStatus.SERVICE_UNAVAILABLE, "Database contention", Map.of(
                "databaseBusy", issue(HttpStatus.SERVICE_UNAVAILABLE, "The database is temporarily busy.")));
    }

    private void problem(Operation operation, HttpStatus status, String description,
                         Map<String, Map<String, Object>> examples) {
        MediaType problem = new MediaType().schema(schema("ApiProblem"));
        examples.forEach((name, body) -> problem.addExamples(name, new Example().value(body)));
        operation.getResponses().addApiResponse(Integer.toString(status.value()),
                correlatedResponse(description, new Content().addMediaType(PROBLEM_JSON, problem)));
    }

    private ApiResponse correlatedResponse(String description, Content content) {
        return new ApiResponse().description(description).content(content)
                .addHeaderObject(RequestCorrelation.HEADER, new Header()
                        .description("Correlation UUID for the current HTTP attempt.")
                        .schema(new StringSchema().format("uuid")).example(CORRELATION));
    }

    private Map<String, Object> issue(HttpStatus status, String detail) {
        return Map.of("type", "about:blank", "status", status.value(), "title", status.getReasonPhrase(), "detail", detail);
    }

    private Map<String, Object> issue(HttpStatus status, String detail, Map<String, String> errors) {
        return Map.of("type", "about:blank", "status", status.value(), "title", status.getReasonPhrase(),
                "detail", detail, "errors", errors);
    }

    private Schema<?> schema(String name) {
        return new Schema<>().$ref("#/components/schemas/" + name);
    }

    private ArraySchema arrayOf(String name) {
        return new ArraySchema().items(schema(name));
    }

    private StringSchema uuidSchema() {
        StringSchema schema = new StringSchema();
        schema.setFormat("uuid");
        schema.setPattern("^" + UuidFormat.CANONICAL + "$");
        return schema;
    }
}
