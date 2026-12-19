package com.company.employeemanagement.config;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.CommandLineRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
@Order(2)
@Profile("!test")
@RequiredArgsConstructor
@Slf4j
public class DbSchemaPatcher implements CommandLineRunner {

    private final JdbcTemplate jdbcTemplate;

    @Override
    public void run(String... args) {
        if (DataSeeder.isPatchApplied(jdbcTemplate, "v2_leave_type_schema", log)) {
            return;
        }

        boolean postgres = DataSeeder.isPostgreSql(jdbcTemplate);
        log.info("Executing DB Schema patch for leave_requests.leave_type column...");

        String sql = postgres
                ? "ALTER TABLE leave_requests ALTER COLUMN leave_type TYPE VARCHAR(50)"
                : "ALTER TABLE leave_requests MODIFY COLUMN leave_type VARCHAR(50) NOT NULL";
        try {
            jdbcTemplate.execute(sql);
            log.info("{} succeeded.", sql);
        } catch (Exception e) {
            log.debug("Notice on schema patch ({}): {}", sql, e.getMessage());
        }

        DataSeeder.markPatchApplied(jdbcTemplate, "v2_leave_type_schema", postgres);
    }
}
