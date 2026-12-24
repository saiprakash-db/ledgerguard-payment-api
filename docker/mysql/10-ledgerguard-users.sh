#!/bin/sh

(
    set -eu
    export LC_ALL=C

    validate_password() {
        label="$1"
        value="$2"
        case "$value" in
            *[!A-Za-z0-9_-]*|'')
                printf '%s must use only letters, digits, underscore or hyphen.\n' "$label" >&2
                return 1
                ;;
        esac
        if [ "${#value}" -lt 24 ] || [ "${#value}" -gt 128 ]; then
            printf '%s must contain 24 to 128 characters.\n' "$label" >&2
            return 1
        fi
    }

    validate_password MYSQL_ROOT_PASSWORD "${MYSQL_ROOT_PASSWORD:?}"
    validate_password LEDGERGUARD_DB_APP_PASSWORD "${LEDGERGUARD_DB_APP_PASSWORD:?}"
    validate_password LEDGERGUARD_DB_MIGRATOR_PASSWORD "${LEDGERGUARD_DB_MIGRATOR_PASSWORD:?}"

    if [ "$MYSQL_ROOT_PASSWORD" = "$LEDGERGUARD_DB_APP_PASSWORD" ] ||
       [ "$MYSQL_ROOT_PASSWORD" = "$LEDGERGUARD_DB_MIGRATOR_PASSWORD" ] ||
       [ "$LEDGERGUARD_DB_APP_PASSWORD" = "$LEDGERGUARD_DB_MIGRATOR_PASSWORD" ]; then
        printf 'Root, application and migration passwords must be distinct.\n' >&2
        exit 1
    fi

    # MySQL runs its initialization server without TCP. Use only its local root socket.
    MYSQL_PWD="$MYSQL_ROOT_PASSWORD" mysql --protocol=SOCKET --socket=/var/run/mysqld/mysqld.sock --user=root <<SQL
CREATE USER 'ledgerguard_app'@'%' IDENTIFIED BY '$LEDGERGUARD_DB_APP_PASSWORD';
CREATE USER 'ledgerguard_migrator'@'%' IDENTIFIED BY '$LEDGERGUARD_DB_MIGRATOR_PASSWORD';

GRANT SELECT, INSERT, UPDATE, CREATE, INDEX
    ON ledgerguard.flyway_schema_history TO 'ledgerguard_migrator'@'%';
GRANT SELECT, INSERT, UPDATE, CREATE, REFERENCES
    ON ledgerguard.accounts TO 'ledgerguard_migrator'@'%' WITH GRANT OPTION;
GRANT SELECT, INSERT, CREATE, REFERENCES
    ON ledgerguard.payment_transactions TO 'ledgerguard_migrator'@'%' WITH GRANT OPTION;
GRANT SELECT, INSERT, UPDATE, CREATE
    ON ledgerguard.transfer_idempotency_records TO 'ledgerguard_migrator'@'%' WITH GRANT OPTION;
GRANT SELECT, INSERT, CREATE
    ON ledgerguard.audit_events TO 'ledgerguard_migrator'@'%' WITH GRANT OPTION;
SQL
)
