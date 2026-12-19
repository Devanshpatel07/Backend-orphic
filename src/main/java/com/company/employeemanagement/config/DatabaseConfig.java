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
        public String source;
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
        log.info("Initialized Database Configuration - Source: [{}], Driver: [{}], User: [{}], Target: [{}]",
                info.source, info.driverClassName, info.username, maskJdbcUrl(info.jdbcUrl));
        logConnectionDiagnostics(info);

        HikariDataSource ds = new HikariDataSource();
        ds.setJdbcUrl(info.jdbcUrl);
        ds.setUsername(info.username);
        ds.setPassword(info.password);
        ds.setDriverClassName(info.driverClassName);
        ds.setConnectionTimeout(30000);
        ds.setMinimumIdle(1);
        ds.setInitializationFailTimeout(30000);
        return ds;
    }

    @Bean
    public HibernatePropertiesCustomizer hibernatePropertiesCustomizer() {
        return hibernateProperties -> {
            ResolvedDbInfo info = resolveDbInfo();
            if (info.dialect != null && !info.dialect.isBlank()) {
                hibernateProperties.put("hibernate.dialect", info.dialect);
            }
            hibernateProperties.put("hibernate.hbm2ddl.jdbc_metadata_extraction_strategy", "individually");
            if ("org.hibernate.dialect.PostgreSQLDialect".equals(info.dialect)) {
                hibernateProperties.put("hibernate.default_schema", extractPostgresSchema(info.jdbcUrl));
            }
        };
    }

    private boolean isRunningOnRailway() {
        return getFirstNonBlank(
                env.getProperty("RAILWAY_ENVIRONMENT"),
                env.getProperty("RAILWAY_PROJECT_ID")
        ) != null;
    }

    private boolean isRunningOnRender() {
        return getFirstNonBlank(
                env.getProperty("RENDER"),
                env.getProperty("RENDER_SERVICE_ID")
        ) != null;
    }

    private String[] firstNonBlankProperty(String... keys) {
        for (String key : keys) {
            String value = env.getProperty(key);
            if (value != null && !value.isBlank()) {
                return new String[]{key, value.trim()};
            }
        }
        return null;
    }

    public ResolvedDbInfo resolveDbInfo() {
        ResolvedDbInfo info = new ResolvedDbInfo();

        boolean inRailway = isRunningOnRailway();

        // Check explicit database URL environment variables first.
        // Outside Railway, prefer MYSQL_PUBLIC_URL over internal MYSQL_URL / MYSQL_PRIVATE_URL.
        String[] urlMatch = inRailway
                ? firstNonBlankProperty(
                        "SPRING_DATASOURCE_URL",
                        "DATABASE_URL",
                        "POSTGRES_URL",
                        "SUPABASE_DB_URL",
                        "MYSQL_URL",
                        "MYSQL_PRIVATE_URL",
                        "MYSQL_PUBLIC_URL",
                        "DB_URL"
                )
                : firstNonBlankProperty(
                        "SPRING_DATASOURCE_URL",
                        "DATABASE_URL",
                        "POSTGRES_URL",
                        "SUPABASE_DB_URL",
                        "MYSQL_PUBLIC_URL",
                        "MYSQL_URL",
                        "MYSQL_PRIVATE_URL",
                        "DB_URL"
                );

        String urlSource = urlMatch != null ? urlMatch[0] : null;
        String rawUrl = urlMatch != null ? urlMatch[1] : null;

        String[] hostMatch = firstNonBlankProperty("DB_HOST", "MYSQLHOST", "PGHOST");
        String dbHostSource = hostMatch != null ? hostMatch[0] : null;
        String dbHost = hostMatch != null ? hostMatch[1] : null;

        // In case someone passed the full URL into DB_HOST / MYSQLHOST / PGHOST
        if ((rawUrl == null || rawUrl.isBlank()) && dbHost != null && (dbHost.contains("://") || dbHost.contains("@"))) {
            rawUrl = dbHost;
            urlSource = dbHostSource;
            dbHost = null;
        }

        // Only fall back to spring.datasource.url if neither URL env vars nor host env vars were provided
        if ((rawUrl == null || rawUrl.isBlank()) && (dbHost == null || dbHost.isBlank())) {
            rawUrl = env.getProperty("spring.datasource.url");
            urlSource = "spring.datasource.url";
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
            info.source = urlSource;
            parseDatabaseUrl(stripQuotes(rawUrl), fallbackUsername, fallbackPassword, fallbackDbName, info);
        } else {
            info.source = dbHostSource != null ? dbHostSource : "default-localhost";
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
                info.jdbcUrl = buildPostgresJdbcUrl(host, port, db, null);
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

        return info;
    }

    private void logConnectionDiagnostics(ResolvedDbInfo info) {
        if (info.jdbcUrl == null) {
            return;
        }
        boolean inRailway = isRunningOnRailway();
        boolean inRender = isRunningOnRender();
        if (!inRailway && info.jdbcUrl.contains(".railway.internal")) {
            log.error("Resolved JDBC target [{}] uses Railway's internal-only DNS and cannot be reached from external hosts like Render. Set MYSQL_PUBLIC_URL or Railway's Public Networking host/port.", maskJdbcUrl(info.jdbcUrl));
        }
        if (!inRender && info.jdbcUrl.matches("^jdbc:postgresql://dpg-[a-z0-9]+-a(:|/|$|\\?).*")) {
            log.error("Resolved JDBC target [{}] uses Render's Internal Database URL, which only works inside Render. Use Render's External Database URL locally.", maskJdbcUrl(info.jdbcUrl));
        }
        if (info.jdbcUrl.matches(".*://db\\.[a-z0-9]+\\.supabase\\.co(:|/|$|\\?).*")) {
            log.error("Resolved JDBC target [{}] uses Supabase's Direct Connection (IPv6-only), which fails from IPv4 hosts such as Railway/Render. Switch DATABASE_URL to Supabase 'Session pooler' (aws-0-<region>.pooler.supabase.com:5432).", maskJdbcUrl(info.jdbcUrl));
        }
        if (info.jdbcUrl.contains("pooler.supabase.com") && info.username != null && !info.username.contains(".")) {
            log.error("Resolved JDBC user [{}] on Supabase pooler is missing the '.<project-ref>' suffix (expected e.g. 'postgres.<project-ref>').", info.username);
        }
        if (info.password != null && (info.password.contains("[YOUR-PASSWORD]") || "YOUR_PASSWORD".equalsIgnoreCase(info.password))) {
            log.error("Database password still contains placeholder '[YOUR-PASSWORD]'. Replace it with your actual Supabase database password.");
        }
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
                info.jdbcUrl = buildPostgresJdbcUrl(host, port, dbName, query);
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

    private static String buildPostgresJdbcUrl(String host, int port, String dbName, String query) {
        boolean isLocal = "localhost".equalsIgnoreCase(host) || "127.0.0.1".equals(host);
        StringBuilder pgUrl = new StringBuilder("jdbc:postgresql://")
                .append(host).append(':').append(port).append('/').append(dbName);
        StringBuilder q = new StringBuilder(query != null ? query : "");
        if (!isLocal && !q.toString().contains("sslmode")) {
            appendQueryParam(q, "sslmode=prefer");
        }
        if (!q.toString().contains("currentSchema")) {
            appendQueryParam(q, "currentSchema=public");
        }
        if (!q.toString().contains("connectTimeout")) {
            appendQueryParam(q, "connectTimeout=30");
        }
        if (!q.toString().contains("socketTimeout")) {
            appendQueryParam(q, "socketTimeout=60");
        }
        if (!q.toString().contains("tcpKeepAlive")) {
            appendQueryParam(q, "tcpKeepAlive=true");
        }
        if (port == 6543 && !q.toString().contains("prepareThreshold")) {
            appendQueryParam(q, "prepareThreshold=0");
        }
        if (!q.isEmpty()) {
            pgUrl.append('?').append(q);
        }
        return pgUrl.toString();
    }

    private static String extractPostgresSchema(String jdbcUrl) {
        if (jdbcUrl != null) {
            int idx = jdbcUrl.indexOf("currentSchema=");
            if (idx != -1) {
                String rest = jdbcUrl.substring(idx + "currentSchema=".length());
                int amp = rest.indexOf('&');
                String schema = (amp != -1 ? rest.substring(0, amp) : rest).trim();
                if (!schema.isEmpty()) {
                    return schema;
                }
            }
        }
        return "public";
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
        if (value == null || !value.contains("%")) {
            return value;
        }
        try {
            // Preserve literal '+' characters in DB passwords; only decode %XX escapes.
            return URLDecoder.decode(value.replace("+", "%2B"), StandardCharsets.UTF_8);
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
