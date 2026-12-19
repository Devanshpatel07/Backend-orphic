package com.company.employeemanagement.config;

import com.company.employeemanagement.entity.*;
import com.company.employeemanagement.repository.DepartmentRepository;
import com.company.employeemanagement.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.time.LocalDate;

@Configuration
@Profile("!test")
@RequiredArgsConstructor
public class DataInitializer {

    private static final Logger log = LoggerFactory.getLogger(DataInitializer.class);

    private final UserRepository userRepository;
    private final DepartmentRepository departmentRepository;
    private final PasswordEncoder passwordEncoder;

    @Bean
    public ApplicationRunner initData() {
        return args -> {
            DataSeeder.seedDefaultDepartments(departmentRepository, log);
            Department hrDept = null;
            try {
                hrDept = DataSeeder.findHrDepartment(departmentRepository);
            } catch (Exception e) {
                log.warn("HR department lookup skipped during initialization: {}", e.getMessage());
            }

            seedDefaultAccount("orphic2026", "System Administrator", "privateorphic@gmail.com",
                    "orphic@2026", Role.ADMIN, hrDept, "System Administrator");
            seedDefaultAccount("orphichr2026", "HR Manager", "privateorphichr@gmail.com",
                    "Hr@2026", Role.HR, hrDept, "HR Manager");
        };
    }

    private void seedDefaultAccount(String employeeId, String name, String email, String rawPassword,
                                    Role role, Department department, String jobTitle) {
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
                        .joiningDate(LocalDate.now())
                        .employmentType(EmploymentType.FULL_TIME)
                        .status(UserStatus.ACTIVE)
                        .build();
                userRepository.save(user);
                log.info("Default {} user created: {}", role, employeeId);
            }
        } catch (Exception e) {
            log.warn("{} user initialization skipped: {}", role, e.getMessage());
        }
    }
}
