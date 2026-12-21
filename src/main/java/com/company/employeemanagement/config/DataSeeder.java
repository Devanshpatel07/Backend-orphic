package com.company.employeemanagement.config;

import com.company.employeemanagement.entity.*;
import com.company.employeemanagement.repository.DepartmentRepository;
import com.company.employeemanagement.repository.OfficeLocationRepository;
import com.company.employeemanagement.repository.UserRepository;
import com.company.employeemanagement.service.LocationValidationService;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.CommandLineRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

import java.time.LocalDate;

@Component
@Order(1)
@Profile("!test")
@RequiredArgsConstructor
public class DataSeeder implements CommandLineRunner {

    private static final Logger log = LoggerFactory.getLogger(DataSeeder.class);

    private final UserRepository userRepository;
    private final DepartmentRepository departmentRepository;
    private final OfficeLocationRepository officeLocationRepository;
    private final PasswordEncoder passwordEncoder;
    private final JdbcTemplate jdbcTemplate;

    // Intentionally NOT @Transactional: on PostgreSQL a single failed statement
    // (e.g. MySQL-only "MODIFY COLUMN") aborts the whole transaction, which would
    // break the seeding below. Each statement / repository call runs on its own.
    @Override
    public void run(String... args) {
        fixSchemaConstraints();
        syncOfficeLocation();
        seedDepartments();
        seedUsers();
    }

    private void syncOfficeLocation() {
        if (isPatchApplied(jdbcTemplate, "v3_office_location_bhopal", log)) {
            return;
        }
        boolean postgres = isPostgreSql(jdbcTemplate);
        try {
            OfficeLocation office = officeLocationRepository.findFirstByActiveTrue()
                    .orElseGet(OfficeLocation::new);
            office.setName(LocationValidationService.DEFAULT_OFFICE_NAME);
            office.setLatitude(LocationValidationService.DEFAULT_OFFICE_LATITUDE);
            office.setLongitude(LocationValidationService.DEFAULT_OFFICE_LONGITUDE);
            office.setRadiusMeters(LocationValidationService.DEFAULT_OFFICE_RADIUS_METERS);
            office.setActive(true);
            officeLocationRepository.save(office);
            markPatchApplied(jdbcTemplate, "v3_office_location_bhopal", postgres);
            log.info("✅ Office location synced to {}", LocationValidationService.DEFAULT_OFFICE_NAME);
        } catch (Exception e) {
            log.warn("Office location sync skipped: {}", e.getMessage());
        }
    }

    private void fixSchemaConstraints() {
        if (isPatchApplied(jdbcTemplate, "v1_schema_constraints", log)) {
            log.info("✅ Schema fixes already applied, skipping.");
            return;
        }

        boolean postgres = isPostgreSql(jdbcTemplate);
        String[] alterQueries = postgres
                ? new String[]{
                        "UPDATE departments SET name = 'Search Engine Optimisation (SEO)' WHERE name = 'Engineering'",
                        "UPDATE departments SET name = 'Human Resource (HR)' WHERE name = 'Human Resources'",
                        "UPDATE departments SET name = 'Video Editing' WHERE name = 'Finance'",
                        "UPDATE departments SET name = 'Social Media' WHERE name = 'Operations'",
                        "UPDATE departments SET name = 'Digital Marketing' WHERE name = 'Marketing'"
                }
                : new String[]{
                        "ALTER TABLE notifications MODIFY COLUMN recipient_id BIGINT NULL",
                        "ALTER TABLE leave_requests MODIFY COLUMN employee_id BIGINT NULL",
                        "ALTER TABLE daily_work MODIFY COLUMN employee_id BIGINT NULL",
                        "ALTER TABLE login_activities MODIFY COLUMN employee_id BIGINT NULL",
                        "ALTER TABLE tasks MODIFY COLUMN assigned_to_id BIGINT NULL",
                        "ALTER TABLE tasks MODIFY COLUMN user_id BIGINT NULL",
                        "ALTER TABLE audit_logs MODIFY COLUMN action VARCHAR(100) NOT NULL",
                        "ALTER TABLE daily_work ADD COLUMN report_file_name VARCHAR(255) NULL",
                        "ALTER TABLE daily_work ADD COLUMN drive_link VARCHAR(500) NULL",
                        "UPDATE departments SET name = 'Search Engine Optimisation (SEO)' WHERE name = 'Engineering'",
                        "UPDATE departments SET name = 'Human Resource (HR)' WHERE name = 'Human Resources'",
                        "UPDATE departments SET name = 'Video Editing' WHERE name = 'Finance'",
                        "UPDATE departments SET name = 'Social Media' WHERE name = 'Operations'",
                        "UPDATE departments SET name = 'Digital Marketing' WHERE name = 'Marketing'"
                };

        for (String query : alterQueries) {
            try {
                jdbcTemplate.execute(query);
                log.info("✅ Applied schema fix query: {}", query);
            } catch (Exception e) {
                log.debug("Skipping schema query: {} -> {}", query, e.getMessage());
            }
        }

        markPatchApplied(jdbcTemplate, "v1_schema_constraints", postgres);
    }

    static boolean isPostgreSql(JdbcTemplate jdbcTemplate) {
        try {
            Boolean pg = jdbcTemplate.execute((ConnectionCallback<Boolean>) conn -> {
                String product = conn.getMetaData().getDatabaseProductName();
                return product != null && product.toLowerCase().contains("postgresql");
            });
            return Boolean.TRUE.equals(pg);
        } catch (Exception e) {
            return false;
        }
    }

    static boolean isPatchApplied(JdbcTemplate jdbcTemplate, String patchName, Logger logger) {
        try {
            jdbcTemplate.execute("CREATE TABLE IF NOT EXISTS _schema_patch_version (patch_name VARCHAR(100) PRIMARY KEY)");
            Integer count = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM _schema_patch_version WHERE patch_name = ?",
                    Integer.class,
                    patchName
            );
            return count != null && count > 0;
        } catch (Exception e) {
            logger.debug("Schema patch check failed for {}: {}", patchName, e.getMessage());
            return false;
        }
    }

    static void markPatchApplied(JdbcTemplate jdbcTemplate, String patchName, boolean postgres) {
        try {
            String sql = postgres
                    ? "INSERT INTO _schema_patch_version (patch_name) VALUES (?) ON CONFLICT DO NOTHING"
                    : "INSERT INTO _schema_patch_version (patch_name) VALUES (?) ON DUPLICATE KEY UPDATE patch_name = patch_name";
            jdbcTemplate.update(sql, patchName);
        } catch (Exception ignored) {}
    }

    private void seedDepartments() {
        seedDefaultDepartments(departmentRepository, log);
        log.info("✅ Departments seeded/synced");
    }

    static void seedDefaultDepartments(DepartmentRepository departmentRepository, Logger logger) {
        String[][] departments = {
                {"Search Engine Optimisation (SEO)", "Search Engine Optimisation Department"},
                {"Video Editing", "Video Editing and Post Production"},
                {"Social Media", "Social Media Marketing & Operations"},
                {"Graphic Design", "Graphic Design and Visual Media"},
                {"Digital Marketing", "Digital Marketing & Advertising"},
                {"Human Resource (HR)", "Human Resource and People Operations"},
                {"Meta Ads", "Meta & Paid Social Advertising"},
                {"Business Development", "Business Development & Client Growth"},
                {"Team Leader", "Team Leadership & Delivery Management"},
                {"Developer", "Software Development & Engineering"}
        };

        try {
            if (departmentRepository.count() >= departments.length) {
                return;
            }
        } catch (Exception e) {
            logger.warn("Department count check skipped: {}", e.getMessage());
            return;
        }

        for (String[] dept : departments) {
            try {
                if (!departmentRepository.existsByName(dept[0])) {
                    departmentRepository.save(Department.builder()
                            .name(dept[0])
                            .description(dept[1])
                            .build());
                }
            } catch (Exception e) {
                logger.warn("Department seed skipped for {}: {}", dept[0], e.getMessage());
            }
        }
    }

    static Department findHrDepartment(DepartmentRepository departmentRepository) {
        return departmentRepository.findByName("Human Resource (HR)")
                .orElseGet(() -> departmentRepository.findByName("Human Resources").orElse(null));
    }

    private void seedUsers() {
        Department hrDept = null;
        Department seoDept = null;
        try {
            hrDept = findHrDepartment(departmentRepository);
            seoDept = departmentRepository.findByName("Search Engine Optimisation (SEO)").orElse(null);
        } catch (Exception e) {
            log.warn("Department lookup skipped during user seeding: {}", e.getMessage());
        }

        seedUserIfAbsent("ADMIN001", "System Administrator", "admin@company.com", "Admin@12345",
                Role.ADMIN, hrDept, "System Administrator", LocalDate.of(2023, 1, 1), "9000000001");
        seedUserIfAbsent("HR001", "HR Manager", "hr@company.com", "Hr@12345",
                Role.HR, hrDept, "HR Manager", LocalDate.of(2023, 3, 1), "9000000002");
        seedUserIfAbsent("EMP001", "Rahul Sharma", "emp@company.com", "Emp@12345",
                Role.EMPLOYEE, seoDept, "SEO Specialist", LocalDate.of(2024, 1, 15), "9000000003");
    }

    private void seedUserIfAbsent(String employeeId, String name, String email, String rawPassword,
                                  Role role, Department department, String jobTitle,
                                  LocalDate joiningDate, String phone) {
        try {
            if (!userRepository.existsByEmployeeId(employeeId) && !userRepository.existsByEmail(email)) {
                User user = User.builder()
                        .employeeId(employeeId)
                        .name(name)
                        .email(email)
                        .password(passwordEncoder.encode(rawPassword))
                        .role(role)
                        .department(department)
                        .jobTitle(jobTitle)
                        .joiningDate(joiningDate)
                        .employmentType(EmploymentType.FULL_TIME)
                        .status(UserStatus.ACTIVE)
                        .phone(phone)
                        .build();
                userRepository.save(user);
                log.info("✅ Seeded default {} account: {}", role, employeeId);
            }
        } catch (Exception e) {
            log.warn("User seed skipped for {}: {}", employeeId, e.getMessage());
        }
    }
}
