package com.company.employeemanagement.config;

import com.zaxxer.hikari.HikariDataSource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.orm.jpa.HibernatePropertiesCustomizer;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;

@Configuration
@Profile("!test")
@Slf4j
public class DatabaseConfig {

    private final Environment env;

    public DatabaseConfig(Environment env) {
        this.env = env;
    }

    public static class ResolvedDbInfo {
        public String jdbcUrl;
        public String username;
        public String password;
        public String driverClassName;
        public String dialect;
    }

    /**
     * Builds the DataSource directly from the resolved DB info.
     * NOTE: do not expose a DataSourceProperties bean here — Spring re-binds
     * "spring.datasource.*" onto it after creation, which would overwrite the
     * resolved URL/driver (e.g. a raw postgres:// URL with the MySQL driver).
     */
    @Bean
    @Primary
    @ConfigurationProperties("spring.datasource.hikari")
    public HikariDataSource dataSource() {
        ResolvedDbInfo info = resolveDbInfo();
        log.info("Initialized Database Configuration - Driver: [{}], User: [{}], Target: [{}]",
                info.driverClassName, info.username, maskJdbcUrl(info.jdbcUrl));

        HikariDataSource ds = new HikariDataSource();
        ds.setJdbcUrl(info.jdbcUrl);
        ds.setUsername(info.username);
        ds.setPassword(info.password);
        ds.setDriverClassName(info.driverClassName);
        ds.setConnectionTimeout(15000);
        ds.setMinimumIdle(1);
        ds.setInitializationFailTimeout(15000);
        return ds;
    }

    @Bean
    public HibernatePropertiesCustomizer hibernatePropertiesCustomizer() {
        return hibernateProperties -> {
            ResolvedDbInfo info = resolveDbInfo();
            if (info.dialect != null && !info.dialect.isBlank()) {
                hibernateProperties.put("hibernate.dialect", info.dialect);
            }
            hibernateProperties.put("hibernate.temp.use_jdbc_metadata_defaults", false);
        };
    }

    public ResolvedDbInfo resolveDbInfo() {
        ResolvedDbInfo info = new ResolvedDbInfo();

        boolean inRailway = getFirstNonBlank(
                env.getProperty("RAILWAY_ENVIRONMENT"),
                env.getProperty("RAILWAY_PROJECT_ID")
        ) != null;

        // Check explicit database URL environment variables first.
        // Outside Railway, prefer MYSQL_PUBLIC_URL over internal MYSQL_URL / MYSQL_PRIVATE_URL.
        String rawUrl = inRailway
                ? getFirstNonBlank(
                        env.getProperty("SPRING_DATASOURCE_URL"),
                        env.getProperty("DATABASE_URL"),
                        env.getProperty("MYSQL_URL"),
                        env.getProperty("MYSQL_PRIVATE_URL"),
                        env.getProperty("MYSQL_PUBLIC_URL"),
                        env.getProperty("DB_URL")
                )
                : getFirstNonBlank(
                        env.getProperty("SPRING_DATASOURCE_URL"),
                        env.getProperty("DATABASE_URL"),
                        env.getProperty("MYSQL_PUBLIC_URL"),
                        env.getProperty("MYSQL_URL"),
                        env.getProperty("MYSQL_PRIVATE_URL"),
                        env.getProperty("DB_URL")
                );

        String dbHost = getFirstNonBlank(
                env.getProperty("DB_HOST"),
                env.getProperty("MYSQLHOST"),
                env.getProperty("PGHOST")
        );

        // In case someone passed the full URL into DB_HOST / MYSQLHOST / PGHOST
        if ((rawUrl == null || rawUrl.isBlank()) && dbHost != null && (dbHost.contains("://") || dbHost.contains("@"))) {
            rawUrl = dbHost;
            dbHost = null;
        }

        // Only fall back to spring.datasource.url if neither URL env vars nor host env vars were provided
        if ((rawUrl == null || rawUrl.isBlank()) && (dbHost == null || dbHost.isBlank())) {
            rawUrl = env.getProperty("spring.datasource.url");
        }

        boolean hasPgHost = env.getProperty("PGHOST") != null && !env.getProperty("PGHOST").isBlank();

        String fallbackUsername = getFirstNonBlank(
                env.getProperty("DB_USERNAME"),
                env.getProperty("DB_USER"),
                env.getProperty("MYSQLUSER"),
                env.getProperty("PGUSER"),
                hasPgHost ? "postgres" : "root"
        );

        String fallbackPassword = getFirstNonBlank(
                env.getProperty("DB_PASSWORD"),
                env.getProperty("MYSQLPASSWORD"),
                env.getProperty("PGPASSWORD"),
                "Devansh@2004"
        );

        String fallbackPort = getFirstNonBlank(
                env.getProperty("DB_PORT"),
                env.getProperty("MYSQLPORT"),
                env.getProperty("PGPORT"),
                hasPgHost ? "5432" : "3306"
        );

        String fallbackDbName = getFirstNonBlank(
                env.getProperty("DB_NAME"),
                env.getProperty("MYSQLDATABASE"),
                env.getProperty("PGDATABASE"),
                "employee_management"
        );

        if (rawUrl != null && !rawUrl.isBlank()) {
            parseDatabaseUrl(stripQuotes(rawUrl), fallbackUsername, fallbackPassword, fallbackDbName, info);
        } else {
            String host = (dbHost != null && !dbHost.isBlank()) ? stripQuotes(dbHost) : "localhost";
            int defaultPort = hasPgHost ? 5432 : 3306;
            int port;
            try {
                port = Integer.parseInt(stripQuotes(fallbackPort));
            } catch (Exception e) {
                port = defaultPort;
            }
            String db = (fallbackDbName != null && !fallbackDbName.isBlank()) ? stripQuotes(fallbackDbName) : "employee_management";

            info.username = fallbackUsername;
            info.password = fallbackPassword;
            if (hasPgHost) {
                info.driverClassName = "org.postgresql.Driver";
                info.dialect = "org.hibernate.dialect.PostgreSQLDialect";
                boolean isLocal = "localhost".equalsIgnoreCase(host) || "127.0.0.1".equals(host);
                info.jdbcUrl = String.format(
                        "jdbc:postgresql://%s:%d/%s?%sconnectTimeout=15&socketTimeout=30",
                        host, port, db, isLocal ? "" : "sslmode=prefer&"
                );
            } else {
                info.driverClassName = "com.mysql.cj.jdbc.Driver";
                info.dialect = "org.hibernate.dialect.MySQLDialect";

                if ("localhost".equalsIgnoreCase(host) || "127.0.0.1".equals(host)) {
                    info.jdbcUrl = String.format(
                            "jdbc:mysql://%s:%d/%s?useSSL=false&serverTimezone=UTC&allowPublicKeyRetrieval=true&createDatabaseIfNotExist=true&connectTimeout=15000&socketTimeout=30000",
                            host, port, db
                    );
                } else {
                    info.jdbcUrl = String.format(
                            "jdbc:mysql://%s:%d/%s?sslMode=PREFERRED&serverTimezone=UTC&allowPublicKeyRetrieval=true&createDatabaseIfNotExist=true&connectTimeout=15000&socketTimeout=30000",
                            host, port, db
                    );
                }
            }
        }

        if (!inRailway && info.jdbcUrl != null && info.jdbcUrl.contains(".railway.internal")) {
            log.error("Resolved JDBC target [{}] uses Railway's internal-only DNS and cannot be reached from external hosts like Render. Set MYSQL_PUBLIC_URL or Railway's Public Networking host/port.", maskJdbcUrl(info.jdbcUrl));
        }
        if (info.jdbcUrl != null && info.jdbcUrl.matches(".*://db\\.[a-z0-9]+\\.supabase\\.co(:|/|$|\\?).*")) {
            log.warn("Resolved JDBC target [{}] uses Supabase's Direct Connection (IPv6-only). On Railway/Render this often fails to connect; switch to Supabase 'Session pooler' (pooler.supabase.com:5432).", maskJdbcUrl(info.jdbcUrl));
        }

        return info;
    }

    public static void parseDatabaseUrl(String rawUrl, String defaultUser, String defaultPass, String defaultDb, ResolvedDbInfo info) {
        String cleanUrl = stripQuotes(rawUrl);
        boolean wasJdbc = cleanUrl.startsWith("jdbc:");
        if (wasJdbc) {
            cleanUrl = cleanUrl.substring(5);
        }

        boolean isPostgres = cleanUrl.startsWith("postgres://") || cleanUrl.startsWith("postgresql://");

        if (isPostgres) {
            info.driverClassName = "org.postgresql.Driver";
            info.dialect = "org.hibernate.dialect.PostgreSQLDialect";
        } else {
            info.driverClassName = "com.mysql.cj.jdbc.Driver";
            info.dialect = "org.hibernate.dialect.MySQLDialect";
        }

        if (cleanUrl.contains("://")) {
            int schemeIdx = cleanUrl.indexOf("://");
            String afterScheme = cleanUrl.substring(schemeIdx + 3);

            String userInfo = null;
            String hostPortAndPath = afterScheme;

            int lastAt = afterScheme.lastIndexOf('@');
            if (lastAt != -1) {
                userInfo = afterScheme.substring(0, lastAt);
                hostPortAndPath = afterScheme.substring(lastAt + 1);
            }

            if (userInfo != null && !userInfo.isBlank()) {
                int colonIdx = userInfo.indexOf(':');
                if (colonIdx != -1) {
                    info.username = safeDecode(userInfo.substring(0, colonIdx));
                    info.password = safeDecode(userInfo.substring(colonIdx + 1));
                } else {
                    info.username = safeDecode(userInfo);
                    info.password = defaultPass;
                }
            } else {
                info.username = defaultUser;
                info.password = defaultPass;
            }

            String hostPort;
            String pathAndQuery = "";
            int slashIdx = hostPortAndPath.indexOf('/');
            if (slashIdx != -1) {
                hostPort = hostPortAndPath.substring(0, slashIdx);
                pathAndQuery = hostPortAndPath.substring(slashIdx + 1);
            } else {
                hostPort = hostPortAndPath;
            }

            String host = hostPort;
            int defaultPort = isPostgres ? 5432 : 3306;
            int port = defaultPort;
            int portColon = hostPort.lastIndexOf(':');
            if (portColon != -1) {
                host = hostPort.substring(0, portColon);
                try {
                    port = Integer.parseInt(hostPort.substring(portColon + 1));
                } catch (Exception ignored) {
                }
            }

            String dbName = defaultDb;
            String query = null;
            int qIdx = pathAndQuery.indexOf('?');
            if (qIdx != -1) {
                dbName = pathAndQuery.substring(0, qIdx);
                query = pathAndQuery.substring(qIdx + 1);
            } else if (!pathAndQuery.isBlank()) {
                dbName = pathAndQuery;
            }

            if (dbName == null || dbName.isBlank()) {
                dbName = defaultDb;
            }

            boolean isLocal = "localhost".equalsIgnoreCase(host) || "127.0.0.1".equals(host);

            if (isPostgres) {
                StringBuilder pgUrl = new StringBuilder("jdbc:postgresql://")
                        .append(host).append(':').append(port).append('/').append(dbName);
                StringBuilder q = new StringBuilder(query != null ? query : "");
                if (!isLocal && !q.toString().contains("sslmode")) {
                    appendQueryParam(q, "sslmode=prefer");
                }
                if (!q.toString().contains("connectTimeout")) {
                    appendQueryParam(q, "connectTimeout=15");
                }
                if (!q.toString().contains("socketTimeout")) {
                    appendQueryParam(q, "socketTimeout=30");
                }
                if (port == 6543 && !q.toString().contains("prepareThreshold")) {
                    appendQueryParam(q, "prepareThreshold=0");
                }
                if (!q.isEmpty()) {
                    pgUrl.append('?').append(q);
                }
                info.jdbcUrl = pgUrl.toString();
            } else {
                String normalizedQuery = query != null ? query.replace("ssl-mode=", "sslMode=") : "";
                StringBuilder myUrl = new StringBuilder("jdbc:mysql://")
                        .append(host).append(':').append(port).append('/').append(dbName);
                StringBuilder q = new StringBuilder(normalizedQuery);
                if (!q.toString().contains("sslMode") && !q.toString().contains("useSSL")) {
                    appendQueryParam(q, isLocal ? "useSSL=false" : "sslMode=PREFERRED");
                }
                if (!q.toString().contains("serverTimezone")) {
                    appendQueryParam(q, "serverTimezone=UTC");
                }
                if (!q.toString().contains("allowPublicKeyRetrieval")) {
                    appendQueryParam(q, "allowPublicKeyRetrieval=true");
                }
                if (!q.toString().contains("createDatabaseIfNotExist")) {
                    appendQueryParam(q, "createDatabaseIfNotExist=true");
                }
                if (!q.toString().contains("connectTimeout")) {
                    appendQueryParam(q, "connectTimeout=15000");
                }
                if (!q.toString().contains("socketTimeout")) {
                    appendQueryParam(q, "socketTimeout=30000");
                }
                myUrl.append('?').append(q);
                info.jdbcUrl = myUrl.toString();
            }
        } else {
            info.username = defaultUser;
            info.password = defaultPass;
            if (cleanUrl.startsWith("jdbc:") || rawUrl.startsWith("jdbc:")) {
                info.jdbcUrl = stripQuotes(rawUrl);
            } else {
                info.jdbcUrl = (isPostgres ? "jdbc:postgresql://" : "jdbc:mysql://") + cleanUrl;
            }
        }
    }

    private static void appendQueryParam(StringBuilder queryBuilder, String param) {
        if (!queryBuilder.isEmpty()) {
            queryBuilder.append('&');
        }
        queryBuilder.append(param);
    }

    private static String stripQuotes(String value) {
        if (value == null) return null;
        String trimmed = value.trim();
        if (trimmed.length() >= 2 &&
                ((trimmed.startsWith("\"") && trimmed.endsWith("\"")) ||
                 (trimmed.startsWith("'") && trimmed.endsWith("'")))) {
            return trimmed.substring(1, trimmed.length() - 1).trim();
        }
        return trimmed;
    }

    private static String safeDecode(String value) {
        try {
            return URLDecoder.decode(value, StandardCharsets.UTF_8);
        } catch (Exception e) {
            return value;
        }
    }

    private static String getFirstNonBlank(String... values) {
        if (values == null) return null;
        for (String v : values) {
            if (v != null && !v.isBlank()) {
                return v.trim();
            }
        }
        return null;
    }

    private static String maskJdbcUrl(String jdbcUrl) {
        if (jdbcUrl == null) return "null";
        return jdbcUrl.replaceAll("(?i)(password=)[^&;]+", "$1*****");
    }
}
