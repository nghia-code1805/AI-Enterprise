package vn.mep.platform.internal.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.bind.PropertySourcesPlaceholdersResolver;
import org.springframework.boot.context.properties.source.ConfigurationPropertySources;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.ClassPathResource;

class DbSessionPropertiesTest {

    @Test
    void acceptsPositiveDurations() {
        var properties = new DbSessionProperties(Duration.ofSeconds(5), Duration.ofSeconds(30), Duration.ofMinutes(1));

        assertThat(properties.lockTimeout()).isEqualTo(Duration.ofSeconds(5));
        assertThat(properties.statementTimeout()).isEqualTo(Duration.ofSeconds(30));
        assertThat(properties.idleInTransactionTimeout()).isEqualTo(Duration.ofMinutes(1));
    }

    @Test
    void rejectsMissingLockTimeoutNamingTheKey() {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new DbSessionProperties(null, Duration.ofSeconds(30), Duration.ofMinutes(1)))
                .withMessageContaining("mep.db.lock-timeout");
    }

    @Test
    void rejectsMissingStatementTimeoutNamingTheKey() {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new DbSessionProperties(Duration.ofSeconds(5), null, Duration.ofMinutes(1)))
                .withMessageContaining("mep.db.statement-timeout");
    }

    @Test
    void rejectsMissingIdleInTransactionTimeoutNamingTheKey() {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new DbSessionProperties(Duration.ofSeconds(5), Duration.ofSeconds(30), null))
                .withMessageContaining("mep.db.idle-in-transaction-timeout");
    }

    @Test
    void rejectsZeroBecausePostgresqlTreatsItAsNoTimeout() {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new DbSessionProperties(Duration.ZERO, Duration.ofSeconds(30), Duration.ofMinutes(1)))
                .withMessageContaining("mep.db.lock-timeout");
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new DbSessionProperties(Duration.ofSeconds(5), Duration.ZERO, Duration.ofMinutes(1)))
                .withMessageContaining("mep.db.statement-timeout");
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new DbSessionProperties(Duration.ofSeconds(5), Duration.ofSeconds(30), Duration.ZERO))
                .withMessageContaining("mep.db.idle-in-transaction-timeout");
    }

    @Test
    void rejectsNegativeDurations() {
        assertThatIllegalArgumentException()
                .isThrownBy(() ->
                        new DbSessionProperties(Duration.ofSeconds(-1), Duration.ofSeconds(30), Duration.ofMinutes(1)));
        assertThatIllegalArgumentException()
                .isThrownBy(() ->
                        new DbSessionProperties(Duration.ofSeconds(5), Duration.ofMillis(-1), Duration.ofMinutes(1)));
        assertThatIllegalArgumentException()
                .isThrownBy(() ->
                        new DbSessionProperties(Duration.ofSeconds(5), Duration.ofSeconds(30), Duration.ofMillis(-1)));
    }

    @Test
    void apiProfileUsesFiveSecondLockThirtySecondStatementAndOneMinuteIdleTimeout() throws IOException {
        DbSessionProperties properties = bind("application.yml");

        assertThat(properties.lockTimeout()).isEqualTo(Duration.ofSeconds(5));
        assertThat(properties.statementTimeout()).isEqualTo(Duration.ofSeconds(30));
        assertThat(properties.idleInTransactionTimeout()).isEqualTo(Duration.ofMinutes(1));
    }

    @Test
    void workerProfileOverridesToTenSecondLockFiveMinuteStatementAndTenMinuteIdleTimeout() throws IOException {
        // Profile worker nạp application-worker.yml đè lên application.yml.
        DbSessionProperties properties = bind("application-worker.yml", "application.yml");

        assertThat(properties.lockTimeout()).isEqualTo(Duration.ofSeconds(10));
        assertThat(properties.statementTimeout()).isEqualTo(Duration.ofMinutes(5));
        assertThat(properties.idleInTransactionTimeout()).isEqualTo(Duration.ofMinutes(10));
    }

    @Test
    void hikariDefaultsToTenConnectionsFixedPoolAndInitSqlWithSessionTimeouts() throws IOException {
        // Mặc định của application.yml (không có biến môi trường MEP_DB_POOL_*): pool cố định 10 kết nối.
        // connection-init-sql đặt statement_timeout 30s và lock_timeout 5s cho phiên (SessionDefaultsIT chạy thật).
        Binder binder = binder("application.yml");

        assertThat(binder.bind("spring.datasource.hikari.maximum-pool-size", Integer.class)
                        .get())
                .isEqualTo(10);
        assertThat(binder.bind("spring.datasource.hikari.minimum-idle", Integer.class)
                        .get())
                .isEqualTo(10);
        assertThat(binder.bind("spring.datasource.hikari.connection-init-sql", String.class)
                        .get())
                .isEqualTo("set statement_timeout = '30s'; set lock_timeout = '5s'");
    }

    /** Gắn {@code mep.db.*} từ các file YAML thật trong classpath, file đứng trước thắng. */
    private static DbSessionProperties bind(String... yamlFilesByPriority) throws IOException {
        return binder(yamlFilesByPriority)
                .bind("mep.db", DbSessionProperties.class)
                .get();
    }

    private static Binder binder(String... yamlFilesByPriority) throws IOException {
        YamlPropertySourceLoader loader = new YamlPropertySourceLoader();
        List<PropertySource<?>> sources = new ArrayList<>();
        for (String file : yamlFilesByPriority) {
            sources.addAll(loader.load(file, new ClassPathResource(file)));
        }
        return new Binder(ConfigurationPropertySources.from(sources), new PropertySourcesPlaceholdersResolver(sources));
    }
}
