package vn.mep.testsupport.perf;

import java.io.IOException;
import java.util.Arrays;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.context.TypeExcludeFilter;
import org.springframework.core.type.classreading.MetadataReader;
import org.springframework.core.type.classreading.MetadataReaderFactory;
import vn.mep.MepApplication;

/**
 * Ứng dụng đo tải (M6): lõi thật ({@link MepApplication}) cộng chứng từ mẫu {@code /api/test/vouchers}, chạy <b>api và worker trong một
 * JVM</b> từ classpath <b>test</b> để kịch bản k6 ({@code perf/k6}) có luồng chứng từ đi hết api → outbox → worker mà chứng từ mẫu không
 * phải nằm trong JAR hay ảnh Docker (chúng chỉ có ở {@code src/test}). Cấu hình thêm nằm ở {@link PerfConfiguration} và
 * {@code application-perf.yml}.
 * <p>
 * Chạy ({@code perf/k6/README.md}): {@code ./mvnw -pl mep-core -am spring-boot:test-run -Dspring-boot.run.profiles=api,worker,dev,perf}
 * (goal {@code test-run} của Spring Boot Maven plugin dựng classpath gồm {@code test-classes}). Profile {@code perf} phải đứng <b>cuối</b>:
 * trong cùng một JVM profile đứng sau thắng, và {@code application-worker.yml} đặt cổng 8181/8183 và tắt Flyway; {@code application-perf.yml}
 * đặt lại cho một tiến trình duy nhất. Chạy bằng {@link #main} mà không đặt profile thì dùng {@value #DEFAULT_PROFILES}.
 * <p>
 * <b>Chỉ cho đo tải, không cho môi trường thật</b>: có bộ cấp số mẫu, quyền cấp sẵn cho người dùng dev ({@code dev}) và migration test
 * (schema {@code tst}). Kết nối PostgreSQL theo {@code MEP_DB_URL} (mặc định: compose dev, cổng 55432): <b>đừng chạy trên database dev có dữ
 * liệu thật của bạn</b> (xem README: Flyway của lõi thật sẽ từ chối database đã có migration của test).
 */
public final class PerfApplication {

    /** Bộ profile mặc định khi {@link #main} chạy mà không ai đặt {@code spring.profiles.active}; {@code perf} đứng cuối. */
    public static final String DEFAULT_PROFILES = "api,worker,dev,perf";

    private PerfApplication() {}

    public static void main(String[] args) {
        SpringApplicationBuilder builder = builder();
        boolean profilesGiven = System.getProperty("spring.profiles.active") != null
                || System.getenv("SPRING_PROFILES_ACTIVE") != null
                || Arrays.stream(args).anyMatch(arg -> arg.startsWith("--spring.profiles.active="));
        if (!profilesGiven) {
            builder.properties("spring.profiles.active=" + DEFAULT_PROFILES);
        }
        builder.run(args);
    }

    /**
     * Bộ dựng ứng dụng đo tải, dùng chung cho {@link #main} và {@code PerfApplicationIT}. Mọi lớp nằm trong {@code test-classes} bị loại
     * khỏi bước quét thành phần: nếu không, {@code @SpringBootApplication} của {@link MepApplication} (quét {@code vn.mep}) sẽ kéo cả
     * lớp mẫu {@code @TestComponent} lẫn các {@code @Configuration} lồng trong test khác vào ứng dụng. Chỉ {@link PerfConfiguration} (nạp
     * tường minh) đưa phần cần thiết của test vào.
     */
    public static SpringApplicationBuilder builder() {
        return new SpringApplicationBuilder(MepApplication.class, PerfConfiguration.class)
                .initializers(context -> context.getBeanFactory()
                        .registerSingleton("perfTestClassesExcludeFilter", new TestClassesExcludeFilter()));
    }

    /** Loại mọi lớp nằm trong {@code test-classes} khỏi bước quét thành phần (ứng dụng thật chỉ có code của {@code src/main}). */
    static final class TestClassesExcludeFilter extends TypeExcludeFilter {

        @Override
        public boolean match(MetadataReader metadataReader, MetadataReaderFactory metadataReaderFactory)
                throws IOException {
            return metadataReader.getResource().getURL().toString().contains("/test-classes/");
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof TestClassesExcludeFilter;
        }

        @Override
        public int hashCode() {
            return TestClassesExcludeFilter.class.hashCode();
        }
    }
}
