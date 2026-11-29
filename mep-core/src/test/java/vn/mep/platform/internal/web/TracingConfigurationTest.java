package vn.mep.platform.internal.web;

import static org.assertj.core.api.Assertions.assertThat;

import io.micrometer.registry.otlp.OtlpMeterRegistry;
import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.otel.bridge.Slf4JEventListener;
import io.opentelemetry.context.propagation.ContextPropagators;
import io.opentelemetry.sdk.logs.export.LogRecordExporter;
import io.opentelemetry.sdk.trace.export.SpanExporter;
import io.opentelemetry.sdk.trace.samplers.Sampler;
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
import org.springframework.test.util.ReflectionTestUtils;

/**
 * Cấu hình tracing của {@code application.yml} (M6, ADR 0019), chạy trên đúng cấu hình auto-configuration của Spring Boot,
 * không cần Docker: có tracer (để lan truyền {@code traceparent} và lấy {@code traceId}), nhưng <b>không</b> có bộ xuất span, log
 * hay số liệu OTLP trừ khi bật {@code MEP_OTLP_ENABLED=true} kèm {@code MEP_OTLP_ENDPOINT} là một URL.
 */
class TracingConfigurationTest {

    private static final AutoConfigurations TRACING_ONLY = AutoConfigurations.of(
            MicrometerTracingAutoConfiguration.class,
            OpenTelemetrySdkAutoConfiguration.class,
            OpenTelemetryTracingAutoConfiguration.class);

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

    /** Biến môi trường rỗng (mẫu compose {@code MEP_OTLP_ENDPOINT: ${MEP_OTLP_ENDPOINT:-}}) không được làm tiến trình chết. */
    @Test
    void emptyEndpointDoesNotBreakStartupWhileExportIsOff() {
        runner.withPropertyValues("MEP_OTLP_ENDPOINT=", "MEP_OTLP_ENABLED=false")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(Tracer.class);
                    assertThat(context).doesNotHaveBean(SpanExporter.class);
                });
        runner.withPropertyValues("MEP_OTLP_ENDPOINT=").run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).doesNotHaveBean(SpanExporter.class);
        });
    }

    @Test
    void spansAreExportedOnlyWhenEnabledWithAnEndpoint() {
        runner.withPropertyValues("MEP_OTLP_ENABLED=true", "MEP_OTLP_ENDPOINT=http://collector:4318/v1/traces")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(SpanExporter.class);
                    assertThat(context).doesNotHaveBean(OtlpMeterRegistry.class);
                });
        // Có URL mà chưa bật công tắc thì vẫn không xuất.
        runner.withPropertyValues("MEP_OTLP_ENDPOINT=http://collector:4318/v1/traces")
                .run(context -> assertThat(context).doesNotHaveBean(SpanExporter.class));
    }

    /** Bật xuất mà không có địa chỉ là lỗi cấu hình: ứng dụng không khởi động (chủ ý, thà dừng còn hơn mất span âm thầm). */
    @Test
    void enablingExportWithoutAnEndpointFailsStartup() {
        runner.withPropertyValues("MEP_OTLP_ENABLED=true")
                .run(context -> assertThat(context).hasFailed());
    }

    /** Giá trị lấy mẫu thật sự tới {@code Sampler} của OTel, không chỉ nằm trong Environment. */
    @Test
    void samplingProbabilityReachesTheSampler() {
        runner.run(context ->
                assertThat(context.getBean(Sampler.class).getDescription()).contains("TraceIdRatioBased{0.100000}"));
        runner.withPropertyValues("MEP_TRACING_SAMPLING=0.25")
                .run(context -> assertThat(context.getBean(Sampler.class).getDescription())
                        .contains("TraceIdRatioBased{0.250000}"));
        // Profile dev lấy mẫu mọi request.
        new ApplicationContextRunner()
                .withInitializer(context -> context.getEnvironment().setActiveProfiles("dev"))
                .withInitializer(new ConfigDataApplicationContextInitializer())
                .withConfiguration(TRACING_ONLY)
                .run(context -> assertThat(context.getBean(Sampler.class).getDescription())
                        .containsAnyOf("TraceIdRatioBased{1.000000}", "AlwaysOnSampler"));
    }

    /** Chỉ W3C: header B3 không được nhận làm nguồn trace, và tracer chỉ phát {@code traceparent}. */
    @Test
    void onlyW3cPropagationIsConfigured() {
        runner.run(context -> {
            assertThat(context.getEnvironment().getProperty("management.tracing.propagation.type"))
                    .isEqualToIgnoringCase("w3c");
            assertThat(context.getBean(ContextPropagators.class)
                            .getTextMapPropagator()
                            .fields())
                    .contains("traceparent")
                    .doesNotContain("b3", "X-B3-TraceId");
        });
    }

    /**
     * Bean ghi MDC của tracer là bean của MEP (ghi trace-id sang khóa riêng), không phải bean mặc định của Spring Boot ghi vào
     * MDC {@code traceId} (ADR 0019). Hành vi đầu–cuối (giá trị MEP đặt sống qua {@code @PreAuthorize} trong handler) do
     * {@code OutboxProcessorIT} giữ; đây chỉ giữ việc thay bean.
     */
    @Test
    void tracerMdcListenerIsTheOneWhichDoesNotUseTheMepKey() {
        runner.withUserConfiguration(TracingMdcConfiguration.class).run(context -> {
            assertThat(context).hasSingleBean(Slf4JEventListener.class);
            Slf4JEventListener listener = context.getBean(Slf4JEventListener.class);
            assertThat(ReflectionTestUtils.getField(listener, "traceIdKey"))
                    .isEqualTo(TracingMdcConfiguration.TRACER_TRACE_ID_KEY)
                    .isNotEqualTo(TraceIds.MDC_KEY);
            assertThat(ReflectionTestUtils.getField(listener, "spanIdKey")).isEqualTo("spanId");
        });
    }
}
