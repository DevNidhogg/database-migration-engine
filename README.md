# Database Migration Engine

Forward-only PostgreSQL schema migration runner using JDBC. Orders SQL scripts, verifies applied checksums and coordinates concurrent deployments.

## Build and run

Java 17+, PostgreSQL and the PostgreSQL JDBC driver are required at runtime. Run `./build.sh` or `build.bat` to create `dist/app.jar`. Maven declares the driver as a runtime dependency.

```sh
mvn package dependency:copy-dependencies
export JDBC_URL=jdbc:postgresql://localhost:5432/example
export JDBC_USER=example
# Set JDBC_PASSWORD securely in the environment.
java -cp 'target/*:target/dependency/*' io.nidhogg.migration.Main examples/migrations
```

On Windows use a semicolon as the classpath separator. Alternatively place the PostgreSQL JDBC driver alongside the built application JAR and include both on the classpath.

## Integration

```java
try (var connection = java.sql.DriverManager.getConnection(url, user, password)) {
    var applied = io.nidhogg.migration.MigrationEngine.migrate(
        connection, java.nio.file.Path.of("migrations"));
    System.out.println(applied);
}
```

Requires a dedicated idle READ COMMITTED auto-commit connection. Files follow V1__customers.sql, V2__email.sql and similar names. Discovery checks numeric ordering, duplicate versions, malformed UTF-8, symlinks and size limits. SHA-256 covers exact bytes, including whitespace. Previously applied files must remain available; newly introduced versions below the latest installed version are rejected.

```mermaid
flowchart TD
    A[Discover and hash scripts] --> B[Begin transaction]
    B --> C[Acquire advisory transaction lock]
    C --> D[Validate history]
    D --> E[Execute pending SQL and record versions]
    E --> F[Commit]
    D -->|Mismatch| G[Rollback]
    E -->|SQL error| G
```

## Architecture and trust boundary

MigrationEngine.java discovers files, validates history and runs the transaction; Main.java adapts environment variables and command-line arguments. A fixed PostgreSQL transaction advisory lock serializes participating runners in the database. The history table records version, name, checksum and installation time. All pending migrations and their history rows commit in one transaction. JDBC receives complete SQL scripts rather than using a naive semicolon splitter.

Scripts must be trusted operator-authored SQL and must not issue transaction-control commands, modify the history table or cause nontransactional side effects. The engine does not parse or enforce those restrictions. The rollback applies to a failed pending batch, not to versions already installed. Nontransactional DDL such as CREATE INDEX CONCURRENTLY is unsupported. Advisory locks coordinate only cooperating runners. Other databases are not supported.

Discovery costs O(B + M log M) for B script bytes and M migrations. Limit: 1,000 migrations, 2 MiB each. Use a dedicated migration role, staging and backups before production.

Local verification covered Java 17 compilation, numeric ordering, duplicate rejection and SHA-256 changes. Live PostgreSQL execution, concurrent migration locking, actual database rollback, Maven and native Windows execution were not verified.
