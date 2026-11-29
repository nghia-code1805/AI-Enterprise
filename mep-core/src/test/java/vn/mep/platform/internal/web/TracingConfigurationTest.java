package vn.mep.platform.internal.web;

import static org.assertj.core.api.Assertions.assertThat;

import io.micrometer.registry.otlp.OtlpMeterRegistry;
import io.micrometer.tracing.Tracer;
import io.opentelemetry.sdk.logs.export.LogRecordExporter;
import io.opentelemetry.sdk.trace.export.SpanExporter;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.micrometer.metrics.autoconfigure.CompositeMeterRegistryAutoConfiguration;
import org.springframework.boot.micrometer.metrics.autoconfigure.MetricsAutoConfiguration;
import org.springframework.boot.micrometer.metrics.autoconfigure.export.otlp.OtlpMetricsExportAutoConfiguration;
import org.springframework.boot.micrometer.tracing.autoconfigure.MicrometerTracingAutoConfiguration;
import org.springframework.boot.micrometer.tracing.opentelemetry.autoconfigure.OpenTelemetryTracingAutoConfiguration;
import org.springframework.boot.micrometer.tracing.opentelemetry.autoconfigure.otlp.OtlpTracingAutoConfiguration;
import org.springframework.boot.opentelemetry.autoconfigure.OpenTelemetrySdkAutoConfiguration;
import org.springframework.boot.opentelemetry.autoconfigure.logging.OpenTelemetryLoggingAutoConfiguration;
import org.springframework.boot.opentelemetry.autoconfigure.logging.otlp.OtlpLoggingAutoConfiguration;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

/**
 * Cấu hình tracing của {@code application.yml} (M6, ADR 0019), chạy trên đúng cấu hình auto-configuration của Spring Boot,
 * không cần Docker: có tracer (để lan truyền {@code traceparent} và lấy {@code traceId}), nhưng <b>không</b> có bộ xuất span, log
 * hay số liệu OTLP trừ khi đặt {@code MEP_OTLP_ENDPOINT}.
 */
class TracingConfigurationTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withInitializer(new ConfigDataApplicationContextInitializer())
            .withConfiguration(AutoConfigurations.of(
                    MicrometerTracingAutoConfiguration.class,
                    OpenTelemetrySdkAutoConfiguration.class,
                    OpenTelemetryTracingAutoConfiguration.class,
                    OtlpTracingAutoConfiguration.class,
                    OpenTelemetryLoggingAutoConfiguration.class,
                    OtlpLoggingAutoConfiguration.class,
                    MetricsAutoConfiguration.class,
                    CompositeMeterRegistryAutoConfiguration.class,
                    OtlpMetricsExportAutoConfiguration.class));

    @Test
    void tracerExistsButNothingIsExportedByDefault() {
        runner.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(Tracer.class);
            assertThat(context).doesNotHaveBean(SpanExporter.class);
            assertThat(context).doesNotHaveBean(LogRecordExporter.class);
            assertThat(context).doesNotHaveBean(OtlpMeterRegistry.class);
        });
    }

    @Test
    void spansAreExportedWhenAnEndpointIsGiven() {
        runner.withPropertyValues("MEP_OTLP_ENDPOINT=http://collector:4318/v1/traces")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(SpanExporter.class);
                    assertThat(context).doesNotHaveBean(OtlpMeterRegistry.class);
                });
    }

    /** Lý do mặc định là {@code false} chứ không phải chuỗi rỗng: endpoint rỗng làm context không khởi động được. */
    @Test
    void anEmptyEndpointBreaksStartup() {
        runner.withPropertyValues("MEP_OTLP_ENDPOINT=")
                .run(context -> assertThat(context).hasFailed());
    }

    @Test
    void samplingProbabilityDefaultsToTenPercentAndCanBeOverridden() {
        runner.run(
                context -> assertThat(context.getEnvironment().getProperty("management.tracing.sampling.probability"))
                        .isEqualTo("0.1"));
        runner.withPropertyValues("MEP_TRACING_SAMPLING=1.0")
                .run(context -> assertThat(
                                context.getEnvironment().getProperty("management.tracing.sampling.probability"))
                        .isEqualTo("1.0"));
    }
}
