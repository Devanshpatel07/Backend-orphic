package com.company.employeemanagement.controller;

import com.company.employeemanagement.entity.*;
import com.company.employeemanagement.exception.ApiResponse;
import com.company.employeemanagement.repository.DailyWorkRepository;
import com.company.employeemanagement.repository.TaskRepository;
import com.company.employeemanagement.repository.UserRepository;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.*;

@RestController
@RequiredArgsConstructor
@PreAuthorize("hasAnyRole('ADMIN', 'HR')")
@Tag(name = "Employee Performance", description = "Performance and extra work summary for Admin & HR")
public class EmployeePerformanceController {

    private static final ZoneId IST_ZONE = ZoneId.of("Asia/Kolkata");

    private final UserRepository userRepository;
    private final TaskRepository taskRepository;
    private final DailyWorkRepository dailyWorkRepository;

    @GetMapping({"/api/admin/employees/performance", "/api/hr/employees/performance"})
    @Transactional(readOnly = true)
    @Operation(summary = "Get performance and extra work summary for every employee")
    public ResponseEntity<ApiResponse<List<Map<String, Object>>>> getAllEmployeePerformance() {
        List<User> employees = userRepository.findByRole(Role.EMPLOYEE);
        LocalDate today = LocalDate.now(IST_ZONE);
        List<Map<String, Object>> result = new ArrayList<>();

        for (User emp : employees) {
            List<Task> tasks = taskRepository.findByAssignedTo(emp);
            long totalTasks = tasks.size();
            long completedTasks = tasks.stream().filter(t -> t.getStatus() == TaskStatus.COMPLETED).count();
            long inProgressTasks = tasks.stream().filter(t -> t.getStatus() == TaskStatus.IN_PROGRESS).count();
            long overdueTasks = tasks.stream()
                    .filter(t -> t.getStatus() != TaskStatus.COMPLETED
                            && t.getStatus() != TaskStatus.CANCELLED
                            && t.getDeadline() != null
                            && t.getDeadline().isBefore(today))
                    .count();
            double completionRate = totalTasks > 0
                    ? Math.round((completedTasks * 1000.0) / totalTasks) / 10.0
                    : 0.0;

            List<DailyWork> workLogs = dailyWorkRepository.findByUserOrderByWorkDateDesc(emp);
            BigDecimal totalHours = workLogs.stream()
                    .map(DailyWork::getHoursWorked)
                    .filter(Objects::nonNull)
                    .reduce(BigDecimal.ZERO, BigDecimal::add);
            long extraWorkCount = workLogs.stream().filter(w -> w.getTask() == null).count();

            List<Map<String, Object>> recentWork = workLogs.stream()
                    .limit(15)
                    .map(w -> {
                        Map<String, Object> item = new LinkedHashMap<>();
                        item.put("id", w.getId());
                        item.put("workDate", w.getWorkDate());
                        item.put("description", w.getDescription());
                        item.put("notes", w.getNotes());
                        item.put("hoursWorked", w.getHoursWorked());
                        item.put("progressPercentage", w.getProgressPercentage());
                        item.put("taskTitle", w.getTask() != null ? w.getTask().getTitle() : null);
                        item.put("isExtraWork", w.getTask() == null);
                        item.put("driveLink", w.getDriveLink());
                        item.put("reportFileName", w.getReportFileName());
                        return item;
                    })
                    .toList();

            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", emp.getId());
            row.put("employeeId", emp.getEmployeeId());
            row.put("name", emp.getName());
            row.put("email", emp.getEmail());
            row.put("departmentName", emp.getDepartment() != null ? emp.getDepartment().getName() : null);
            row.put("jobTitle", emp.getJobTitle());
            row.put("status", emp.getStatus().name());
            row.put("dateOfBirth", emp.getDateOfBirth());
            row.put("totalTasks", totalTasks);
            row.put("completedTasks", completedTasks);
            row.put("inProgressTasks", inProgressTasks);
            row.put("overdueTasks", overdueTasks);
            row.put("completionRate", completionRate);
            row.put("totalHoursWorked", totalHours);
            row.put("dailyWorkCount", workLogs.size());
            row.put("extraWorkCount", extraWorkCount);
            row.put("recentWork", recentWork);
            result.add(row);
        }

        result.sort(Comparator
                .comparingDouble((Map<String, Object> m) -> ((Number) m.get("completionRate")).doubleValue())
                .reversed()
                .thenComparing(m -> String.valueOf(m.get("name"))));

        return ResponseEntity.ok(ApiResponse.success(result));
    }
}
