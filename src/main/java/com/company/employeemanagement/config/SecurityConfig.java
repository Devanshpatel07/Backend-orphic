package com.company.employeemanagement.config;

import com.company.employeemanagement.security.JwtAuthenticationFilter;
import com.company.employeemanagement.security.CustomUserDetailsService;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.config.annotation.authentication.configuration.AuthenticationConfiguration;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.cors.CorsConfigurationSource;

@Configuration
@EnableWebSecurity
@EnableMethodSecurity(prePostEnabled = true)
@RequiredArgsConstructor
public class SecurityConfig {

    private final JwtAuthenticationFilter jwtAuthFilter;
    private final CustomUserDetailsService userDetailsService;
    private final CorsConfigurationSource corsConfigurationSource;

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    public AuthenticationProvider authenticationProvider() {
        DaoAuthenticationProvider provider = new DaoAuthenticationProvider();
        provider.setUserDetailsService(userDetailsService);
        provider.setPasswordEncoder(passwordEncoder());
        return provider;
    }

    @Bean
    public AuthenticationManager authenticationManager(AuthenticationConfiguration config) throws Exception {
        return config.getAuthenticationManager();
    }

    @Bean
    public SecurityFilterChain filterChain(HttpSecurity http) throws Exception {
        http
            .csrf(AbstractHttpConfigurer::disable)
            .cors(cors -> cors.configurationSource(corsConfigurationSource))
            .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .exceptionHandling(ex -> ex
                .authenticationEntryPoint((request, response, authException) -> {
                    response.setContentType("application/json");
                    response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
                    response.getWriter().write("{\"success\":false,\"message\":\"Unauthorized: " + authException.getMessage() + "\",\"status\":401}");
                })
                .accessDeniedHandler((request, response, accessDeniedException) -> {
                    response.setContentType("application/json");
                    response.setStatus(HttpServletResponse.SC_FORBIDDEN);
                    response.getWriter().write("{\"success\":false,\"message\":\"Forbidden: You don't have permission to access this resource.\",\"status\":403}");
                })
            )
            .authorizeHttpRequests(auth -> auth
                // Public endpoints & CORS preflight
                .requestMatchers(HttpMethod.OPTIONS, "/**").permitAll()
                .requestMatchers("/", "/health", "/error").permitAll()
                .requestMatchers("/api/auth/**").permitAll()
                .requestMatchers("/api/health").permitAll()
                .requestMatchers("/swagger-ui/**", "/swagger-ui.html", "/api-docs/**", "/v3/api-docs/**").permitAll()
                .requestMatchers("/actuator/health").permitAll()
                // Admin and HR shared endpoints
                .requestMatchers("/api/admin/tasks", "/api/admin/tasks/**", "/api/v1/admin/tasks", "/api/v1/admin/tasks/**").hasAnyRole("ADMIN", "HR")
                .requestMatchers("/api/admin/attendance", "/api/admin/attendance/**", "/api/v1/admin/attendance", "/api/v1/admin/attendance/**").hasAnyRole("ADMIN", "HR")
                .requestMatchers("/api/admin/wfh", "/api/admin/wfh/**", "/api/v1/admin/wfh", "/api/v1/admin/wfh/**").hasAnyRole("ADMIN", "HR")
                .requestMatchers("/api/admin/employees", "/api/admin/employees/**", "/api/v1/admin/employees", "/api/v1/admin/employees/**").hasAnyRole("ADMIN", "HR")
                .requestMatchers("/api/admin/departments", "/api/admin/departments/**", "/api/v1/admin/departments", "/api/v1/admin/departments/**").hasAnyRole("ADMIN", "HR")
                .requestMatchers("/api/admin/reports", "/api/admin/reports/**", "/api/v1/admin/reports", "/api/v1/admin/reports/**").hasAnyRole("ADMIN", "HR")
                // Admin only
                .requestMatchers("/api/admin/**").hasRole("ADMIN")
                // HR and Admin
                .requestMatchers("/api/hr/**").hasAnyRole("HR", "ADMIN")
                // Employee (any authenticated user can access their own)
                .requestMatchers("/api/employee/**").hasAnyRole("EMPLOYEE", "HR", "ADMIN")
                .requestMatchers("/api/wfh/**", "/api/v1/wfh/**").hasAnyRole("EMPLOYEE", "HR", "ADMIN")
                .requestMatchers("/api/attendance/**", "/api/v1/attendance/**").hasAnyRole("EMPLOYEE", "HR", "ADMIN")
                // Everything else requires authentication
                .anyRequest().authenticated()
            )
            .authenticationProvider(authenticationProvider())
            .addFilterBefore(jwtAuthFilter, UsernamePasswordAuthenticationFilter.class);

        return http.build();
    }
}
