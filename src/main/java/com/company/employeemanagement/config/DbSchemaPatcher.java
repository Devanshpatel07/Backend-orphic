package com.company.employeemanagement.config;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.CommandLineRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
@Profile("!test")
@RequiredArgsConstructor
@Slf4j
public class DbSchemaPatcher implements CommandLineRunner {

    private final JdbcTemplate jdbcTemplate;

    @Override
    public void run(String... args) {
        try {
            jdbcTemplate.execute("CREATE TABLE IF NOT EXISTS _schema_patch_version (patch_name VARCHAR(100) PRIMARY KEY)");
            Integer count = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM _schema_patch_version WHERE patch_name = 'v2_leave_type_schema'",
                    Integer.class
            );
            if (count != null && count > 0) {
                return;
            }
        } catch (Exception e) {
            log.debug("Patch version check notice: {}", e.getMessage());
        }

        log.info("Executing DB Schema patch for leave_requests.leave_type column...");

        // Try MySQL syntax: MODIFY COLUMN to VARCHAR(50)
        boolean patched = false;
        try {
            jdbcTemplate.execute("ALTER TABLE leave_requests MODIFY COLUMN leave_type VARCHAR(50) NOT NULL");
            log.info("ALTER TABLE leave_requests MODIFY COLUMN leave_type VARCHAR(50) NOT NULL succeeded.");
            patched = true;
        } catch (Exception e) {
            log.debug("Notice on MySQL MODIFY COLUMN: {}", e.getMessage());
        }

        // If MySQL syntax didn't apply (e.g. PostgreSQL), try ALTER COLUMN
        if (!patched) {
            try {
                jdbcTemplate.execute("ALTER TABLE leave_requests ALTER COLUMN leave_type TYPE VARCHAR(50)");
                log.info("ALTER TABLE leave_requests ALTER COLUMN leave_type TYPE VARCHAR(50) succeeded.");
            } catch (Exception e) {
                log.debug("Notice on PostgreSQL ALTER COLUMN: {}", e.getMessage());
            }
        }

        try {
            jdbcTemplate.execute("INSERT INTO _schema_patch_version (patch_name) VALUES ('v2_leave_type_schema') ON DUPLICATE KEY UPDATE patch_name = patch_name");
        } catch (Exception e) {
            try {
                jdbcTemplate.execute("INSERT INTO _schema_patch_version (patch_name) VALUES ('v2_leave_type_schema') ON CONFLICT DO NOTHING");
            } catch (Exception ignored) {}
        }
    }
}
