# Native MySQL setup and live verification

Use this guide to run LedgerGuard directly with Java 21 and Maven. For a separate containerized database, see the [Docker quick start](../README.md#quick-start-with-docker).

## Create the database and application account

Open a MySQL administrator session. The `-p` option prompts for the administrator password.

```powershell
mysql --no-defaults --protocol=tcp -h 127.0.0.1 -u root -p
```

With an empty LedgerGuard setup, run the SQL below. If the database or account already exists, verify that it belongs to this project before changing it.

```sql
CREATE DATABASE ledgerguard CHARACTER SET utf8mb4;
CREATE USER 'ledgerguard_app'@'127.0.0.1' IDENTIFIED BY RANDOM PASSWORD;
GRANT SELECT, INSERT, UPDATE, CREATE, INDEX
    ON ledgerguard.flyway_schema_history TO 'ledgerguard_app'@'127.0.0.1';
GRANT SELECT, INSERT, CREATE, REFERENCES
    ON ledgerguard.accounts TO 'ledgerguard_app'@'127.0.0.1';
GRANT SELECT, INSERT, CREATE, REFERENCES
    ON ledgerguard.payment_transactions TO 'ledgerguard_app'@'127.0.0.1';
GRANT SELECT, INSERT, CREATE
    ON ledgerguard.transfer_idempotency_records TO 'ledgerguard_app'@'127.0.0.1';
GRANT SELECT, INSERT, CREATE
    ON ledgerguard.audit_events TO 'ledgerguard_app'@'127.0.0.1';
```

Save the generated password displayed by MySQL in a password manager. In PowerShell, populate the process environment and apply V1–V5 with the migration connectivity test.

```powershell
$env:SPRING_DATASOURCE_USERNAME = 'ledgerguard_app'
$credential = Get-Credential -UserName 'ledgerguard_app' -Message 'Enter the LedgerGuard MySQL password'
$env:SPRING_DATASOURCE_PASSWORD = $credential.GetNetworkCredential().Password
$env:LEDGERGUARD_MYSQL_TEST = 'true'
mvn --batch-mode --no-transfer-progress '-Dtest=MySqlConnectivityTest' test
Remove-Item Env:LEDGERGUARD_MYSQL_TEST
```

MySQL requires the tables to exist before granting column privileges. Once the test reports successful migrations, run this as the administrator.

```sql
GRANT UPDATE (balance, updated_at)
    ON ledgerguard.accounts TO 'ledgerguard_app'@'127.0.0.1';
GRANT UPDATE (transfer_reference, response_status)
    ON ledgerguard.transfer_idempotency_records TO 'ledgerguard_app'@'127.0.0.1';
SHOW GRANTS FOR 'ledgerguard_app'@'127.0.0.1';
```

The default JDBC URL is `jdbc:mysql://127.0.0.1:3306/ledgerguard`. Set `SPRING_DATASOURCE_URL` only if it differs. With the credentials loaded in the current shell, run `mvn spring-boot:run` and open `http://127.0.0.1:8080/swagger-ui/index.html`. Remove `Env:SPRING_DATASOURCE_PASSWORD` and the `credential` variable when finished, or close that shell.

## Live MySQL tests

These tests use real commits in the transfer cases. Reserve a fresh 12-digit fixture prefix and verify it is unused before running the tests on an isolated LedgerGuard database. The Compose database can also run the live suite from within its private network using its separate Flyway credentials.

```powershell
$env:LEDGERGUARD_MYSQL_TEST = 'true'
$env:LEDGERGUARD_MYSQL_TRANSFER_PREFIX = '<unused 12-digit prefix>'
try {
    mvn --batch-mode --no-transfer-progress '-Dtest=MySql*' test
} finally {
    Remove-Item Env:LEDGERGUARD_MYSQL_TEST,Env:LEDGERGUARD_MYSQL_TRANSFER_PREFIX -ErrorAction SilentlyContinue
}
```

### Remove the fixture rows

Use an administrator session against the database you tested. Replace the example prefix with the one reserved for that run. Preview the matching rows first and proceed only if they belong to the test run. If a deletion fails, use `ROLLBACK` before ending the session.

```sql
USE ledgerguard;
SET @fixture_prefix = '987654321012';

SELECT id, account_number, account_holder_name
FROM accounts
WHERE LEFT(account_number, 12) = @fixture_prefix;

START TRANSACTION;
DELETE event FROM audit_events AS event
LEFT JOIN accounts AS owner ON owner.id = event.account_id
LEFT JOIN accounts AS sender ON sender.id = event.sender_account_id
LEFT JOIN accounts AS receiver ON receiver.id = event.receiver_account_id
WHERE (LEFT(owner.account_number, 12) = @fixture_prefix
       AND owner.account_holder_name = 'Transfer test fixture')
   OR (((LEFT(sender.account_number, 12) = @fixture_prefix AND sender.account_holder_name = 'Transfer test fixture')
        OR (LEFT(receiver.account_number, 12) = @fixture_prefix AND receiver.account_holder_name = 'Transfer test fixture'))
       AND (sender.id IS NULL OR (LEFT(sender.account_number, 12) = @fixture_prefix
                                 AND sender.account_holder_name = 'Transfer test fixture'))
       AND (receiver.id IS NULL OR (LEFT(receiver.account_number, 12) = @fixture_prefix
                                   AND receiver.account_holder_name = 'Transfer test fixture')));

DELETE claim FROM transfer_idempotency_records AS claim
JOIN payment_transactions AS payment ON payment.reference = claim.transfer_reference
JOIN accounts AS sender ON sender.id = payment.sender_account_id
JOIN accounts AS receiver ON receiver.id = payment.receiver_account_id
WHERE LEFT(sender.account_number, 12) = @fixture_prefix
  AND LEFT(receiver.account_number, 12) = @fixture_prefix
  AND sender.account_holder_name = 'Transfer test fixture'
  AND receiver.account_holder_name = 'Transfer test fixture';

DELETE payment FROM payment_transactions AS payment
JOIN accounts AS sender ON sender.id = payment.sender_account_id
JOIN accounts AS receiver ON receiver.id = payment.receiver_account_id
WHERE LEFT(sender.account_number, 12) = @fixture_prefix
  AND LEFT(receiver.account_number, 12) = @fixture_prefix
  AND sender.account_holder_name = 'Transfer test fixture'
  AND receiver.account_holder_name = 'Transfer test fixture';

DELETE FROM accounts
WHERE LEFT(account_number, 12) = @fixture_prefix
  AND account_holder_name = 'Transfer test fixture';
COMMIT;
```
