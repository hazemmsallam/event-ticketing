package com.eventticketing.support;

import org.junit.jupiter.api.extension.AfterAllCallback;
import org.junit.jupiter.api.extension.BeforeAllCallback;
import org.junit.jupiter.api.extension.ConditionEvaluationResult;
import org.junit.jupiter.api.extension.ExecutionCondition;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.MySQLContainer;

import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.UUID;

/**
 * One fresh schema per test class. By default use Testcontainers. For a standalone
 * MySQL 8 test instance, set TICKETING_TEST_MYSQL_PORT and TICKETING_TEST_MYSQL_PASSWORD
 * for the ticketing_tests account, restricted to ticketing_it_* schemas on loopback.
 * Never use the application's datasource or accept an existing schema name.
 */
public final class TestDatabase implements ExecutionCondition, BeforeAllCallback, AfterAllCallback {
    private final String port = System.getenv("TICKETING_TEST_MYSQL_PORT");
    private final String schema = "ticketing_it_" + UUID.randomUUID().toString().replace("-", "");
    private MySQLContainer<?> container;
    private boolean created;

    @Override
    public ConditionEvaluationResult evaluateExecutionCondition(ExtensionContext context) {
        return port != null || DockerClientFactory.instance().isDockerAvailable()
                ? ConditionEvaluationResult.enabled("MySQL integration")
                : ConditionEvaluationResult.disabled("Start Docker or configure a local test MySQL instance");
    }

    @Override
    public void beforeAll(ExtensionContext context) throws SQLException {
        if (port == null) {
            container = new MySQLContainer<>("mysql:8.0");
            container.start();
            return;
        }
        if (!port.matches("[1-9][0-9]{0,4}") || Integer.parseInt(port) > 65535
                || getPassword() == null || getPassword().isBlank()) {
            throw new IllegalStateException("Set a valid test MySQL port and password");
        }
        execute("CREATE DATABASE " + schema + " CHARACTER SET utf8mb4");
        created = true;
    }

    @Override
    public void afterAll(ExtensionContext context) throws SQLException {
        if (container != null) container.stop();
        if (created) {
            execute("DROP DATABASE " + schema);
            created = false;
        }
    }

    private void execute(String sql) throws SQLException {
        try (var connection = DriverManager.getConnection(url(""), getUsername(), getPassword());
             var statement = connection.createStatement()) {
            statement.execute(sql);
        }
    }

    private String url(String database) {
        return "jdbc:mysql://127.0.0.1:" + port + "/" + database + "?serverTimezone=UTC";
    }

    public String getJdbcUrl() {
        return port == null ? container.getJdbcUrl() : url(schema);
    }

    public String getUsername() {
        return port == null ? container.getUsername() : "ticketing_tests";
    }

    public String getPassword() {
        return port == null ? container.getPassword() : System.getenv("TICKETING_TEST_MYSQL_PASSWORD");
    }
}
