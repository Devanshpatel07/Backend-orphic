package com.company.employeemanagement.service.impl;

import com.company.employeemanagement.dto.auth.LoginRequest;
import com.company.employeemanagement.dto.auth.LoginResponse;
import com.company.employeemanagement.dto.auth.UserInfo;
import com.company.employeemanagement.entity.*;
import com.company.employeemanagement.exception.ResourceNotFoundException;
import com.company.employeemanagement.repository.LoginActivityRepository;
import com.company.employeemanagement.repository.UserRepository;
import com.company.employeemanagement.security.JwtTokenProvider;
import com.company.employeemanagement.security.SecurityUtils;
import com.company.employeemanagement.service.AuditLogService;
import com.company.employeemanagement.service.AuthService;
import com.company.employeemanagement.service.LocationValidationService;
import com.company.employeemanagement.util.DateUtils;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.DisabledException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;

@Service
@RequiredArgsConstructor
public class AuthServiceImpl implements AuthService {

    private static final Logger log = LoggerFactory.getLogger(AuthServiceImpl.class);
    private static final ZoneId IST_ZONE = ZoneId.of("Asia/Kolkata");

    private final AuthenticationManager authenticationManager;
    private final JwtTokenProvider jwtTokenProvider;
    private final UserRepository userRepository;
    private final LoginActivityRepository loginActivityRepository;
    private final SecurityUtils securityUtils;
    private final AuditLogService auditLogService;
    private final LocationValidationService locationValidationService;

    @Value("${jwt.expiration}")
    private long jwtExpirationMs;

    @Override
    @Transactional
    public LoginResponse login(LoginRequest request, String ipAddress) {
        // Support login by email OR employeeId; block TERMINATED / SUSPENDED / INACTIVE accounts
        Authentication authentication;
        try {
            authentication = authenticationManager.authenticate(
                    new UsernamePasswordAuthenticationToken(request.getUsername(), request.getPassword())
            );
        } catch (DisabledException ex) {
            User disabledUser = userRepository.findByEmailOrEmployeeId(request.getUsername(), request.getUsername()).orElse(null);
            if (disabledUser != null && disabledUser.getStatus() == UserStatus.TERMINATED) {
                throw new DisabledException("Your account has been terminated. You can no longer log in. Please contact HR/Admin.");
            }
            if (disabledUser != null && disabledUser.getStatus() == UserStatus.SUSPENDED) {
                throw new DisabledException("Your account is suspended. Please contact HR/Admin.");
            }
            throw new DisabledException("Your account is inactive. Please contact HR/Admin.");
        }

        SecurityContextHolder.getContext().setAuthentication(authentication);
        String email = authentication.getName();

        User user = userRepository.findByEmail(email)
                .orElseThrow(() -> new ResourceNotFoundException("User", "email", email));

        // Generate JWT
        String token = jwtTokenProvider.generateTokenForEmail(email);

        // Verify office vs outside-office status server-side whenever coordinates are supplied
        boolean isOffice = request.getIsOfficeLocation() == null || Boolean.TRUE.equals(request.getIsOfficeLocation());
        Double lat = request.getLatitude();
        Double lng = request.getLongitude();
        if (lat != null && lng != null && locationValidationService != null) {
            OfficeLocation office = locationValidationService.getOrCreateDefaultOfficeLocation();
            double distance = locationValidationService.calculateDistanceMeters(
                    lat, lng, office.getLatitude(), office.getLongitude()
            );
            isOffice = locationValidationService.isWithinRadius(distance, office.getRadiusMeters());
        }
        String locName = isOffice
                ? "In Office"
                : (request.getLocationName() != null && !request.getLocationName().isBlank() ? request.getLocationName().trim() : "Outside Office");

        LoginActivity activity = LoginActivity.builder()
                .user(user)
                .loginDate(LocalDate.now(IST_ZONE))
                .loginTime(LocalTime.now(IST_ZONE).truncatedTo(ChronoUnit.SECONDS))
                .status(LoginStatus.ACTIVE)
                .ipAddress(ipAddress)
                .isOfficeLocation(isOffice)
                .latitude(isOffice ? null : lat)
                .longitude(isOffice ? null : lng)
                .locationName(locName)
                .build();
        loginActivityRepository.save(activity);

        // Audit log
        auditLogService.log(user, AuditAction.LOGIN, "User", user.getId(), "User logged in from " + ipAddress);

        log.info("User logged in: {} ({})", user.getEmployeeId(), user.getEmail());

        return LoginResponse.builder()
                .success(true)
                .message("Login successful")
                .token(token)
                .tokenType("Bearer")
                .expiresIn(jwtExpirationMs / 1000)
                .user(UserInfo.builder()
                        .id(user.getId())
                        .employeeId(user.getEmployeeId())
                        .name(user.getName())
                        .email(user.getEmail())
                        .role(user.getRole())
                        .departmentName(user.getDepartment() != null ? user.getDepartment().getName() : null)
                        .jobTitle(user.getJobTitle())
                        .status(user.getStatus().name())
                        .dateOfBirth(user.getDateOfBirth())
                        .build())
                .build();
    }

    @Override
    @Transactional
    public void logout() {
        User currentUser = securityUtils.getCurrentUser();

        // Find the most recent ACTIVE session — use JWT identity, never frontend-provided ID
        loginActivityRepository.findTopByUserAndStatusOrderByCreatedAtDesc(currentUser, LoginStatus.ACTIVE)
                .ifPresent(activity -> {
                    LocalTime logoutTime = LocalTime.now(IST_ZONE).truncatedTo(ChronoUnit.SECONDS);
                    activity.setLogoutTime(logoutTime);
                    activity.setSessionDuration(DateUtils.calculateDuration(activity.getLoginTime(), logoutTime));
                    activity.setStatus(LoginStatus.LOGGED_OUT);
                    loginActivityRepository.save(activity);
                    log.info("User logged out: {} — duration: {}", currentUser.getEmployeeId(), activity.getSessionDuration());
                });

        auditLogService.log(currentUser, AuditAction.LOGOUT, "User", currentUser.getId(), "User logged out");
        SecurityContextHolder.clearContext();
    }
}
