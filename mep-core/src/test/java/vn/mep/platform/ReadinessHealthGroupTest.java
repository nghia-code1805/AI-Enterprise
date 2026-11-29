package vn.mep.platform;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.SQLException;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.availability.ApplicationAvailabilityAutoConfiguration;
import org.springframework.boot.autoconfigure.context.ConfigurationPropertiesAutoConfiguration;
import org.springframework.boot.availability.AvailabilityChangeEvent;
import org.springframework.boot.availability.LivenessState;
import org.springframework.boot.availability.ReadinessState;
import org.springframework.boot.health.actuate.endpoint.CompositeHealthDescriptor;
import org.springframework.boot.health.actuate.endpoint.HealthDescriptor;
import org.springframework.boot.health.actuate.endpoint.HealthEndpoint;
import org.springframework.boot.health.actuate.endpoint.HealthEndpointGroups;
import org.springframework.boot.health.autoconfigure.actuate.endpoint.AvailabilityProbesAutoConfiguration;
import org.springframework.boot.health.autoconfigure.actuate.endpoint.HealthEndpointAutoConfiguration;
import org.springframework.boot.health.autoconfigure.application.AvailabilityHealthContributorAutoConfiguration;
import org.springframework.boot.health.autoconfigure.contributor.HealthContributorAutoConfiguration;
import org.springframework.boot.health.autoconfigure.registry.HealthContributorRegistryAutoConfiguration;
import org.springframework.boot.jdbc.autoconfigure.health.DataSourceHealthContributorAutoConfiguration;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.assertj.AssertableApplicationContext;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.ApplicationListener;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.context.event.ContextRefreshedEvent;

/**
 * Nhóm health {@code readiness} của lõi (M6, {@code application.yml}) đọc từ cấu hình thật, không cần Docker: Spring Boot gom
 * mọi {@code DataSource} vào một thành phần {@code db}, mà lõi có hai pool (pool chính {@code mep_app} và pool chỉ đọc cho báo
 * cáo, {@code reportingDataSource}). Sẵn sàng nhận request chỉ được phụ thuộc pool chính: bản sao đọc ở môi trường thật hỏng thì
 * lõi vẫn phục vụ được ghi/đọc nghiệp vụ nên không được bị rút khỏi load balancer; ngược lại pool chính hỏng thì phải
 * {@code DOWN} (503), còn {@code liveness} luôn {@code UP} (không khởi động lại tiến trình chỉ vì database).
 * <p>
 * Tổng hợp {@code /actuator/health} (không phải probe) vẫn gồm cả hai pool: chủ ý, để người vận hành thấy bản sao đọc hỏng.
 */
class ReadinessHealthGroupTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withInitializer(new ConfigDataApplicationContextInitializer())
            // SpringApplication báo LivenessState.CORRECT và ReadinessState.ACCEPTING_TRAFFIC sau khi khởi động xong;
            // ApplicationContextRunner không làm việc đó.
            .withInitializer(context ->
                    context.addApplicationListener((ApplicationListener<ContextRefreshedEvent>) event -> {
                        AvailabilityChangeEvent.publish(context, LivenessState.CORRECT);
                        AvailabilityChangeEvent.publish(context, ReadinessState.ACCEPTING_TRAFFIC);
                    }))
            .withConfiguration(AutoConfigurations.of(
                    ConfigurationPropertiesAutoConfiguration.class,
                    ApplicationAvailabilityAutoConfiguration.class,
                    HealthContributorAutoConfiguration.class,
                    HealthContributorRegistryAutoConfiguration.class,
                    AvailabilityHealthContributorAutoConfiguration.class,
                    DataSourceHealthContributorAutoConfiguration.class,
                    HealthEndpointAutoConfiguration.class,
                    AvailabilityProbesAutoConfiguration.class));

    @Test
    void readinessIsUpWhenOnlyTheReportingPoolIsDown() {
        runner.withUserConfiguration(ReportingDownConfiguration.class).run(context -> {
            assertThat(status(context, "readiness")).isEqualTo("UP");
            assertThat(status(context, "liveness")).isEqualTo("UP");
            // Tổng hợp (không phải probe) cho thấy bản sao đọc hỏng.
            assertThat(context.getBean(HealthEndpoint.class)
                            .health()
                            .getStatus()
                            .getCode())
                    .isEqualTo("DOWN");
            assertThat(readinessComponents(context)).containsKey("db");
            assertThat(((CompositeHealthDescriptor) readinessComponents(context).get("db")).getComponents())
                    .containsOnlyKeys("dataSource");
        });
    }

    @Test
    void readinessIsDownWhenThePrimaryPoolIsDownButLivenessStaysUp() {
        runner.withUserConfiguration(PrimaryDownConfiguration.class).run(context -> {
            assertThat(status(context, "readiness")).isEqualTo("DOWN");
            assertThat(status(context, "liveness")).isEqualTo("UP");
            HealthEndpointGroups groups = context.getBean(HealthEndpointGroups.class);
            assertThat(groups.get("readiness")
                            .getHttpCodeStatusMapper()
                            .getStatusCode(context.getBean(HealthEndpoint.class)
                                    .healthForPath("readiness")
                                    .getStatus()))
                    .isEqualTo(503);
        });
    }

    @Test
    void readinessIsUpWhenBothPoolsAreUp() {
        runner.withUserConfiguration(BothUpConfiguration.class).run(context -> {
            assertThat(status(context, "readiness")).isEqualTo("UP");
            assertThat(context.getBean(HealthEndpoint.class)
                            .health()
                            .getStatus()
                            .getCode())
                    .isEqualTo("UP");
        });
    }

    /** Liveness chỉ gồm trạng thái vòng đời của tiến trình, không có database. */
    @Test
    void livenessGroupHasNoDatabase() {
        runner.withUserConfiguration(BothUpConfiguration.class).run(context -> {
            HealthEndpointGroups groups = context.getBean(HealthEndpointGroups.class);
            assertThat(groups.get("liveness").isMember("livenessState")).isTrue();
            assertThat(groups.get("liveness").isMember("db")).isFalse();
            assertThat(groups.get("liveness").isMember("db/dataSource")).isFalse();
            assertThat(groups.get("readiness").isMember("readinessState")).isTrue();
            assertThat(groups.get("readiness").isMember("db/dataSource")).isTrue();
            assertThat(groups.get("readiness").isMember("db/reportingDataSource"))
                    .isFalse();
        });
    }

    private static String status(AssertableApplicationContext context, String group) {
        HealthDescriptor descriptor = context.getBean(HealthEndpoint.class).healthForPath(group);
        assertThat(descriptor).as("nhóm %s", group).isNotNull();
        return descriptor.getStatus().getCode();
    }

    private static java.util.Map<String, HealthDescriptor> readinessComponents(AssertableApplicationContext context) {
        HealthDescriptor descriptor = context.getBean(HealthEndpoint.class).healthForPath("readiness");
        return ((CompositeHealthDescriptor) descriptor).getComponents();
    }

    // Hai DataSource như lõi: tên bean y hệt (dataSource là @Primary, reportingDataSource không).

    @Configuration(proxyBeanMethods = false)
    static class ReportingDownConfiguration {
        @Bean
        @Primary
        DataSource dataSource() throws SQLException {
            return healthyDataSource();
        }

        @Bean
        DataSource reportingDataSource() throws SQLException {
            return brokenDataSource();
        }
    }

    @Configuration(proxyBeanMethods = false)
    static class PrimaryDownConfiguration {
        @Bean
        @Primary
        DataSource dataSource() throws SQLException {
            return brokenDataSource();
        }

        @Bean
        DataSource reportingDataSource() throws SQLException {
            return healthyDataSource();
        }
    }

    @Configuration(proxyBeanMethods = false)
    static class BothUpConfiguration {
        @Bean
        @Primary
        DataSource dataSource() throws SQLException {
            return healthyDataSource();
        }

        @Bean
        DataSource reportingDataSource() throws SQLException {
            return healthyDataSource();
        }
    }

    private static DataSource healthyDataSource() throws SQLException {
        DataSource dataSource = mock(DataSource.class);
        Connection connection = mock(Connection.class);
        DatabaseMetaData metaData = mock(DatabaseMetaData.class);
        when(dataSource.getConnection()).thenReturn(connection);
        when(connection.getMetaData()).thenReturn(metaData);
        when(metaData.getDatabaseProductName()).thenReturn("PostgreSQL");
        when(connection.isValid(anyInt())).thenReturn(true);
        return dataSource;
    }

    private static DataSource brokenDataSource() throws SQLException {
        DataSource dataSource = mock(DataSource.class);
        when(dataSource.getConnection()).thenThrow(new SQLException("không nối được database"));
        return dataSource;
    }
}
