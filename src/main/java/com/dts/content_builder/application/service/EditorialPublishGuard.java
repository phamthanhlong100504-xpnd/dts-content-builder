package com.dts.content_builder.application.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;
import java.sql.Connection;

/**
 * Enables Postgres session flag dts.allow_editorial_publish inside controlled service transactions.
 * No-ops gracefully on non-PostgreSQL databases (such as H2 in unit tests).
 */
@Component
@Slf4j
public class EditorialPublishGuard {

    private final JdbcTemplate jdbcTemplate;
    private volatile Boolean postgres;

    public EditorialPublishGuard(@Autowired(required = false) JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public void allowPublishInTransaction() {
        if (jdbcTemplate == null || !isPostgres()) {
            return;
        }
        jdbcTemplate.queryForObject(
                "SELECT set_config('dts.allow_editorial_publish', 'true', true)",
                String.class
        );
    }

    private boolean isPostgres() {
        Boolean cached = postgres;
        if (cached != null) {
            return cached;
        }
        DataSource dataSource = jdbcTemplate.getDataSource();
        if (dataSource == null) {
            postgres = false;
            return false;
        }
        try (Connection connection = dataSource.getConnection()) {
            String product = connection.getMetaData().getDatabaseProductName();
            cached = product != null && product.toLowerCase().contains("postgres");
        } catch (Exception ex) {
            log.debug("Unable to inspect datasource product name: {}", ex.getMessage());
            cached = false;
        }
        postgres = cached;
        return cached;
    }
}
