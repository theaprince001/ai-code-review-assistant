package com.prince.codereview.config;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class LegacyUserSchemaInitializer implements ApplicationRunner {

    private final JdbcTemplate jdbcTemplate;

    public LegacyUserSchemaInitializer(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Override
    public void run(ApplicationArguments args) {
        makeLegacyGitHubFieldsOptional();
    }

    public void makeLegacyGitHubFieldsOptional() {
        String database = jdbcTemplate.execute((ConnectionCallback<String>) connection ->
                connection.getMetaData().getDatabaseProductName());
        if (!"PostgreSQL".equals(database)) {
            return;
        }

        jdbcTemplate.execute("ALTER TABLE users ALTER COLUMN github_username DROP NOT NULL, "
                + "ALTER COLUMN encrypted_pat DROP NOT NULL");
    }
}
