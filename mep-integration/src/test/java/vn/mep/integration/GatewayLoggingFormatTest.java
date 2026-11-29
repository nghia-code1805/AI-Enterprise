package vn.mep.integration;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.Appender;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Configuration;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Định dạng log console của gateway (M6, ADR 0019) theo profile, cùng cách kiểm với lõi ({@code LoggingFormatTest} ở mep-core):
 * khởi động một ứng dụng rỗng để Spring Boot dựng lại cấu hình log từ {@code application.yml} và {@code application-dev.yml} thật.
 * Production: JSON một dòng theo ECS có {@code service.name} = {@code mep-integration} và mọi khóa MDC (gồm {@code traceId} do
 * tracer ghi) thành trường; profile {@code dev}: văn bản thường với {@code traceId} ở mẫu tương quan. Cấu hình log là trạng thái
 * toàn cục của JVM: test trả lại appender và mức log ban đầu.
 */
@ExtendWith(OutputCaptureExtension.class)
class GatewayLoggingFormatTest {

    private static final String TRACE_ID = "0123456789abcdef0123456789abcdef";
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final Logger root = (Logger) LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME);
    private final List<Appender<ILoggingEvent>> originalAppenders = new ArrayList<>();
    private Level originalLevel = Level.INFO;
    private ConfigurableApplicationContext context;

    @BeforeEach
    void rememberLoggingState() {
        originalLevel = root.getLevel();
        for (Iterator<Appender<ILoggingEvent>> it = root.iteratorForAppenders(); it.hasNext(); ) {
            originalAppenders.add(it.next());
        }
    }

    @AfterEach
    void restoreLoggingState() {
        MDC.clear();
        if (context != null) {
            context.close();
        }
        root.detachAndStopAllAppenders();
        originalAppenders.forEach(root::addAppender);
        root.setLevel(originalLevel);
    }

    @Test
    void productionWritesOneLineJsonWithServiceNameAndMdcFields(CapturedOutput output) {
        context = start();

        String line = logLine(output, "dòng thử gateway production");
        assertThat(line).startsWith("{").endsWith("}");
        JsonNode json = JSON.readTree(line);
        assertThat(json.path("service").path("name").asString()).isEqualTo("mep-integration");
        assertThat(json.path("message").asString()).isEqualTo("dòng thử gateway production");
        assertThat(json.path("traceId").asString()).isEqualTo(TRACE_ID);
    }

    @Test
    void devWritesPlainTextWithTraceId(CapturedOutput output) {
        context = start("dev");

        String line = logLine(output, "dòng thử gateway dev");
        assertThat(line).doesNotStartWith("{");
        assertThat(line).contains("dòng thử gateway dev").contains("[" + TRACE_ID + ",");
    }

    private ConfigurableApplicationContext start(String... profiles) {
        ConfigurableApplicationContext started = new SpringApplicationBuilder(Empty.class)
                .web(WebApplicationType.NONE)
                .profiles(profiles)
                .properties("spring.main.banner-mode=off")
                .run();
        MDC.put("traceId", TRACE_ID);
        return started;
    }

    private static String logLine(CapturedOutput output, String message) {
        LoggerFactory.getLogger(GatewayLoggingFormatTest.class).info(message);
        List<String> lines = (output.getOut() + output.getErr())
                .lines()
                .filter(text -> text.contains(message))
                .toList();
        assertThat(lines).as("dòng log %s", message).hasSize(1);
        return lines.getFirst();
    }

    @Configuration(proxyBeanMethods = false)
    static class Empty {}
}
