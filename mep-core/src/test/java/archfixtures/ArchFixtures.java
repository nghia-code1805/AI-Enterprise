package archfixtures;

import jakarta.annotation.Resource;
import jakarta.inject.Inject;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.function.ToDoubleFunction;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.repository.Repository;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.scheduling.annotation.Schedules;
import org.springframework.stereotype.Component;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.MatrixVariable;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.request.async.DeferredResult;
import org.springframework.web.context.request.async.WebAsyncTask;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;
import vn.mep.platform.DocumentLifecycle;
import vn.mep.platform.kernel.Amounts;
import vn.mep.platform.kernel.DocumentEntity;
import vn.mep.platform.kernel.DocumentLine;
import vn.mep.platform.kernel.DocumentPostingTarget;
import vn.mep.platform.kernel.PageQuery;
import vn.mep.platform.kernel.RetentionClass;
import vn.mep.platform.kernel.SortableBy;
import vn.mep.platform.kernel.TenantContext;

/**
 * Các lớp mẫu cho {@code ArchitectureRulesTest}: mỗi quy tắc của {@code MepArchitectureRules}
 * có một lớp cố ý vi phạm và một lớp hợp lệ tương ứng.
 * <p>
 * Đặt ngoài gói {@code vn.mep} để {@code @SpringBootTest} không quét thành bean và để các quy tắc
 * chạy trên code thật ({@code vn.mep}) không bắt nhầm chính các lớp cố ý sai này.
 */
public final class ArchFixtures {

    private ArchFixtures() {}

    // ---- NO_FLOATING_POINT ----

    /** Vi phạm: field kiểu double. */
    public static class MoneyWithDouble {
        double amount;
    }

    /** Hợp lệ: field kiểu BigDecimal. */
    public static class MoneyWithBigDecimal {
        BigDecimal amount;
    }

    /**
     * Hợp lệ: lambda sinh ra method synthetic {@code lambda$new$0(List)} trả về double; quy tắc phải bỏ
     * qua method synthetic vì người viết không khai báo kiểu đó.
     */
    public static class LambdaReturningDouble {
        final ToDoubleFunction<List<String>> size = list -> list.size();
    }

    /**
     * Vi phạm: {@code BigDecimal::doubleValue} là tham chiếu method, không phải lời gọi trực tiếp, và không sinh
     * method synthetic; quy tắc phải bắt cả tham chiếu này.
     */
    public static class BigDecimalToDoubleReference {
        final ToDoubleFunction<BigDecimal> toDouble = BigDecimal::doubleValue;
    }

    /** Vi phạm: kiểu trả về double (method không có tham số số thực). */
    public static class MethodReturningDouble {
        double amount() {
            return 0;
        }
    }

    /** Vi phạm: tham số kiểu hộp {@code Float} cũng là số thực nhị phân. */
    public static class MethodWithBoxedFloatParameter {
        void apply(Float rate) {}
    }

    /** Vi phạm: gọi trực tiếp {@code BigDecimal.doubleValue()} (không qua tham chiếu method). */
    public static class BigDecimalDoubleValueCall {
        long truncated(BigDecimal amount) {
            return (long) amount.doubleValue();
        }
    }

    /** Vi phạm: mảng {@code double[]} ở field, vì {@code double[]} không bằng kiểu {@code double} khi so theo kiểu thô. */
    public static class DoubleArrayField {
        double[] rates;
    }

    /** Vi phạm: số thực "dính" vào kiểu tham số của field, {@code List<Double>}. */
    public static class ListOfDoubleField {
        List<Double> rates;
    }

    /** Vi phạm: {@code Map<String, Float>} ở tham số phương thức. */
    public static class MethodTakingMapOfFloat {
        void apply(Map<String, Float> rates) {}
    }

    /** Vi phạm: kiểu trả về {@code float[]}. */
    public static class MethodReturningFloatArray {
        float[] values() {
            return new float[0];
        }
    }

    /** Vi phạm: kiểu trả về lồng nhiều tầng, {@code Map<String, List<Double>>}. */
    public static class MethodReturningNestedListOfDouble {
        Map<String, List<Double>> series() {
            return Map.of();
        }
    }

    /** Vi phạm: tham số wildcard có cận trên là số thực, {@code List<? extends Double>}. */
    public static class MethodTakingWildcardOfDouble {
        void apply(List<? extends Double> rates) {}
    }

    /** Vi phạm: constructor có tham số {@code Double[]}, mảng kiểu hộp. */
    public static class ConstructorTakingBoxedArray {
        ConstructorTakingBoxedArray(Double[] rates) {}
    }

    /** Hợp lệ: generic và mảng không dính số thực ({@code List<BigDecimal>}, {@code Map<String, long[]>}, {@code byte[]}). */
    public static class GenericsAndArraysWithoutFloatingPoint {
        List<BigDecimal> amounts;
        Map<String, long[]> counters;
        byte[] payload;

        Map<String, List<BigDecimal>> series(int[] indexes, List<? extends Number> numbers) {
            return Map.of();
        }
    }

    // ---- NO_BIGDECIMAL_FROM_DOUBLE ----

    /** Vi phạm: tạo BigDecimal từ double, giữ nguyên sai số nhị phân. */
    @SuppressWarnings("BigDecimalLiteralDouble") // Mẫu cố ý sai: Error Prone cũng cảnh báo đúng chỗ này.
    public static class BigDecimalFromDouble {
        BigDecimal value = new BigDecimal(0.1);
    }

    /**
     * Vi phạm: dạng có {@code MathContext} vẫn nhận {@code double} nên mang cùng sai số nhị phân; giá trị đi qua biến
     * cục bộ nên chỉ quy tắc ở chỗ gọi constructor mới bắt được.
     */
    public static class BigDecimalFromDoubleWithContext {
        BigDecimal value() {
            double raw = Double.parseDouble("0.1");
            return new BigDecimal(raw, MathContext.DECIMAL64);
        }
    }

    /** Vi phạm: {@code BigDecimal.valueOf(double)} đi qua {@code Double.toString}, không phải giá trị chính xác. */
    public static class BigDecimalValueOfDouble {
        BigDecimal value() {
            double raw = Double.parseDouble("0.1");
            return BigDecimal.valueOf(raw);
        }
    }

    /** Hợp lệ: tạo BigDecimal từ chuỗi. */
    public static class BigDecimalFromString {
        BigDecimal value = new BigDecimal("0.1");
    }

    /**
     * Hợp lệ: các dạng không nhận {@code double} ở tham số đầu: {@code valueOf(long)}, {@code valueOf(long, int)},
     * {@code BigDecimal(String, MathContext)}. Chặn quy tắc bắt nhầm khi chỉ nhìn tên {@code valueOf}/{@code <init>}.
     */
    public static class BigDecimalFromExactValues {
        final BigDecimal whole = BigDecimal.valueOf(100L);
        final BigDecimal scaled = BigDecimal.valueOf(1L, 2);
        final BigDecimal rounded = new BigDecimal("0.1", MathContext.DECIMAL64);
    }

    // ---- NO_DIVIDE_WITHOUT_SCALE ----

    /** Vi phạm: divide không có scale và chế độ làm tròn (ném ArithmeticException khi chia không hết). */
    public static class DivideWithoutScale {
        BigDecimal ratio(BigDecimal a, BigDecimal b) {
            return a.divide(b);
        }
    }

    /** Hợp lệ: divide có scale và RoundingMode. */
    public static class DivideWithScale {
        BigDecimal ratio(BigDecimal a, BigDecimal b) {
            return a.divide(b, 0, RoundingMode.HALF_UP);
        }
    }

    // ---- ROUNDING_ONLY_IN_AMOUNTS ----

    /** Vi phạm: {@code setScale} kèm {@code RoundingMode} ngoài {@code Amounts}. */
    public static class RoundingBySetScale {
        BigDecimal vnd(BigDecimal value) {
            return value.setScale(0, RoundingMode.HALF_UP);
        }
    }

    /** Vi phạm: {@code divide(BigDecimal, int, RoundingMode)}, dạng duy nhất {@code NO_DIVIDE_WITHOUT_SCALE} cho phép. */
    public static class RoundingByDivideWithScale {
        BigDecimal ratio(BigDecimal a, BigDecimal b) {
            return a.divide(b, 2, RoundingMode.HALF_UP);
        }
    }

    /** Vi phạm: {@code divide(BigDecimal, RoundingMode)} (giữ scale của số bị chia). */
    public static class RoundingByDivideWithRoundingMode {
        BigDecimal ratio(BigDecimal a, BigDecimal b) {
            return a.divide(b, RoundingMode.HALF_UP);
        }
    }

    /** Vi phạm: {@code divide(BigDecimal, MathContext)}. */
    public static class RoundingByDivideWithMathContext {
        BigDecimal ratio(BigDecimal a, BigDecimal b) {
            return a.divide(b, MathContext.DECIMAL64);
        }
    }

    /** Vi phạm: {@code round(MathContext)}. */
    public static class RoundingByRoundWithMathContext {
        BigDecimal rounded(BigDecimal value) {
            return value.round(MathContext.DECIMAL32);
        }
    }

    /** Vi phạm: phép tính khác có {@code MathContext} ({@code multiply(BigDecimal, MathContext)}) cũng làm tròn. */
    public static class RoundingByMultiplyWithMathContext {
        BigDecimal product(BigDecimal a, BigDecimal b) {
            return a.multiply(b, MathContext.DECIMAL64);
        }
    }

    /** Vi phạm: constructor có {@code MathContext} làm tròn ngay lúc dựng. */
    public static class RoundingByConstructorWithMathContext {
        BigDecimal parsed(String text) {
            return new BigDecimal(text, MathContext.DECIMAL64);
        }
    }

    /** Vi phạm: dạng cũ {@code setScale(int, int)} với hằng {@code ROUND_HALF_UP} (đã deprecated). */
    @SuppressWarnings("deprecation") // Mẫu cố ý dùng API cũ: quy tắc phải bắt cả cách làm tròn kiểu số nguyên.
    public static class RoundingByLegacyIntMode {
        BigDecimal vnd(BigDecimal value) {
            return value.setScale(0, BigDecimal.ROUND_HALF_UP);
        }
    }

    /** Vi phạm: tham chiếu method tới {@code BigDecimal::round} cũng là làm tròn. */
    public static class RoundingByMethodReference {
        final BiFunction<BigDecimal, MathContext, BigDecimal> rounder = BigDecimal::round;
    }

    /** Hợp lệ: {@code setScale(int)} không kèm chế độ làm tròn (ném lỗi khi mất chữ số, không tự làm tròn). */
    public static class ScaleWithoutRounding {
        BigDecimal exact(BigDecimal value) {
            return value.setScale(2);
        }
    }

    /** Hợp lệ: phép tính không làm tròn ({@code add}, {@code multiply}, {@code divide(BigDecimal)} không bị bắt ở đây). */
    public static class ArithmeticWithoutRounding {
        BigDecimal total(BigDecimal a, BigDecimal b) {
            return a.add(b).multiply(b).subtract(a).negate();
        }
    }

    /** Hợp lệ: làm tròn đi qua {@code Amounts}. */
    public static class RoundingThroughAmounts {
        BigDecimal vnd(BigDecimal value) {
            return Amounts.vnd(value);
        }

        BigDecimal line(BigDecimal quantity, BigDecimal unitPrice) {
            return Amounts.lineAmount(quantity, unitPrice);
        }
    }

    // ---- NO_SYSTEM_CLOCK ----

    /** Vi phạm: lấy ngày từ đồng hồ hệ thống, test không cố định được thời điểm. */
    @SuppressWarnings("JavaTimeDefaultTimeZone") // Mẫu cố ý sai: Error Prone cũng cảnh báo đúng chỗ này.
    public static class SystemClockUser {
        LocalDate today() {
            return LocalDate.now();
        }
    }

    /** Vi phạm: {@code LocalDate::now} là tham chiếu method lấy giờ hệ thống, cũng không qua Clock. */
    public static class SystemClockMethodReference {
        final Supplier<LocalDate> today = LocalDate::now;
    }

    /** Hợp lệ: lấy ngày từ Clock được tiêm vào. */
    public static class InjectedClockUser {
        LocalDate today(Clock clock) {
            return LocalDate.now(clock);
        }
    }

    /** Vi phạm: {@code System.currentTimeMillis()} là đồng hồ hệ thống, không qua Clock. */
    public static class CurrentTimeMillisUser {
        long nowMillis() {
            return System.currentTimeMillis();
        }
    }

    /** Vi phạm: service tự dựng Clock hệ thống UTC thay vì nhận Clock từ bean. */
    public static class SystemUtcClockUser {
        Clock clock() {
            return Clock.systemUTC();
        }
    }

    /** Vi phạm: {@code Clock.systemDefaultZone()} cũng là đồng hồ hệ thống, lại phụ thuộc múi giờ máy chạy. */
    @SuppressWarnings("JavaTimeDefaultTimeZone") // Mẫu cố ý sai: Error Prone cũng cảnh báo đúng chỗ này.
    public static class SystemDefaultZoneClockUser {
        Clock clock() {
            return Clock.systemDefaultZone();
        }
    }

    /** Vi phạm: {@code Clock.system(ZoneId)} ngoài lớp {@code @Configuration}. */
    public static class SystemZoneClockUser {
        Clock clock() {
            return Clock.system(ZoneId.of("Asia/Ho_Chi_Minh"));
        }
    }

    /** Vi phạm: {@code Clock.tickMillis(ZoneId)} cũng dựng đồng hồ hệ thống (làm tròn theo mili giây). */
    public static class TickMillisClockUser {
        Clock clock() {
            return Clock.tickMillis(ZoneId.of("Asia/Ho_Chi_Minh"));
        }
    }

    /** Vi phạm: {@code Clock.tickSeconds(ZoneId)} dựng đồng hồ hệ thống làm tròn theo giây. */
    public static class TickSecondsClockUser {
        Clock clock() {
            return Clock.tickSeconds(ZoneId.of("Asia/Ho_Chi_Minh"));
        }
    }

    /** Vi phạm: {@code Clock.tickMinutes(ZoneId)} dựng đồng hồ hệ thống làm tròn theo phút. */
    public static class TickMinutesClockUser {
        Clock clock() {
            return Clock.tickMinutes(ZoneId.of("Asia/Ho_Chi_Minh"));
        }
    }

    /** Hợp lệ: {@code Clock.tick(Clock, Duration)} bọc Clock được tiêm vào, không lấy giờ hệ thống. */
    public static class TickInjectedClockUser {
        Clock clock(Clock injected) {
            return Clock.tick(injected, Duration.ofSeconds(1));
        }
    }

    /** Hợp lệ: lớp {@code @Configuration} là nơi duy nhất được dựng Clock hệ thống để khai báo bean. */
    @Configuration(proxyBeanMethods = false)
    public static class ClockConfiguration {
        @Bean
        Clock clock() {
            return Clock.system(ZoneId.of("Asia/Ho_Chi_Minh"));
        }
    }

    /** Annotation ghép sẵn {@code @Configuration}, để thử việc nhận lớp cấu hình qua meta-annotation. */
    @Retention(RetentionPolicy.RUNTIME)
    @Target(ElementType.TYPE)
    @Configuration(proxyBeanMethods = false)
    public @interface ComposedConfiguration {}

    /** Hợp lệ: lớp cấu hình qua annotation ghép cũng được dựng Clock hệ thống. */
    @ComposedConfiguration
    public static class ComposedClockConfiguration {
        @Bean
        Clock clock() {
            return Clock.systemUTC();
        }
    }

    /** Vi phạm: lớp {@code @Configuration} chỉ được dựng Clock hệ thống, không được lấy {@code currentTimeMillis()}. */
    @Configuration(proxyBeanMethods = false)
    public static class ConfigurationUsingCurrentTimeMillis {
        @Bean
        long startupMillis() {
            return System.currentTimeMillis();
        }
    }

    /** Hợp lệ: {@code System.nanoTime()} đo khoảng thời gian chứ không lấy thời điểm, vẫn được dùng. */
    public static class NanoTimeUser {
        long elapsedNanos(long startNanos) {
            return System.nanoTime() - startNanos;
        }
    }

    // ---- CONTROLLERS_ONLY_IN_API_PROFILE ----

    /** Vi phạm: controller không có @Profile nên chạy cả ở tiến trình worker. */
    @RestController
    public static class ControllerWithoutProfile {}

    /** Vi phạm: {@code !worker} không bảo đảm là profile api (chạy cả khi không bật profile nào). */
    @RestController
    @Profile("!worker")
    public static class ControllerNotInWorker {}

    /** Hợp lệ: profile api nằm trong danh sách profile. */
    @RestController
    @Profile({"api", "dev"})
    public static class ControllerInApiAndDev {}

    /** Annotation ghép sẵn {@code @RestController @Profile("api")}, để thử việc đọc profile qua meta-annotation. */
    @Retention(RetentionPolicy.RUNTIME)
    @Target(ElementType.TYPE)
    @RestController
    @Profile("api")
    public @interface ApiController {}

    /** Hợp lệ: profile api đến từ annotation ghép. */
    @ApiController
    public static class ComposedApiController {}

    /** Lớp cha có {@code @Profile("api")}; {@code @Profile} không có {@code @Inherited} nên lớp con không thừa hưởng. */
    @Profile("api")
    public abstract static class BaseApiProfile {}

    /** Vi phạm: chỉ thừa kế {@code @Profile("api")} từ lớp cha, Spring không đọc profile đó nên vẫn chạy ở worker. */
    @RestController
    public static class ControllerInheritingApiProfile extends BaseApiProfile {}

    // ---- SCHEDULED_ONLY_IN_WORKER_PROFILE ----

    /** Vi phạm: job @Scheduled không có @Profile nên chạy cả ở tiến trình api. */
    @Component
    public static class JobWithoutProfile {
        @Scheduled(fixedDelay = 1000)
        void run() {}
    }

    /** Hợp lệ: job @Scheduled chỉ chạy ở profile worker. */
    @Component
    @Profile("worker")
    public static class JobInWorker {
        @Scheduled(fixedDelay = 1000)
        void run() {}
    }

    /**
     * Vi phạm: hai {@code @Scheduled} trên một phương thức được trình biên dịch gói thành {@code @Schedules}, bytecode không
     * còn {@code @Scheduled} nào; không có @Profile nên job chạy cả ở tiến trình api.
     */
    @Component
    public static class RepeatedScheduleJobWithoutProfile {
        @Scheduled(fixedDelay = 1000)
        @Scheduled(cron = "0 0 3 * * *")
        void run() {}
    }

    /** Vi phạm: khai {@code @Schedules} tường minh, không có @Profile. */
    @Component
    public static class ExplicitSchedulesJobWithoutProfile {
        @Schedules({@Scheduled(fixedDelay = 1000), @Scheduled(cron = "0 0 3 * * *")})
        void run() {}
    }

    /** Hợp lệ: job nhiều lịch chỉ chạy ở profile worker. */
    @Component
    @Profile("worker")
    public static class RepeatedScheduleJobInWorker {
        @Scheduled(fixedDelay = 1000)
        @Scheduled(cron = "0 0 3 * * *")
        void run() {}
    }

    // ---- SCHEDULED_CRON_HAS_ZONE ----

    /** Vi phạm: cron không khai zone nên theo múi giờ của JVM, lệch giờ nghiệp vụ khi máy chủ chạy UTC. */
    @Component
    @Profile("worker")
    public static class CronJobWithoutZone {
        @Scheduled(cron = "0 0 3 * * *")
        void run() {}
    }

    /** Vi phạm: {@code zone} khai nhưng rỗng thì Spring vẫn dùng múi giờ của JVM. */
    @Component
    @Profile("worker")
    public static class CronJobWithBlankZone {
        @Scheduled(cron = "0 0 3 * * *", zone = "")
        void run() {}
    }

    /** Hợp lệ: cron kèm zone. */
    @Component
    @Profile("worker")
    public static class CronJobWithZone {
        @Scheduled(cron = "0 0 3 * * *", zone = "Asia/Ho_Chi_Minh")
        void run() {}
    }

    /** Hợp lệ: lịch theo khoảng cách (không cron) không cần zone. */
    @Component
    @Profile("worker")
    public static class FixedDelayJobWithoutZone {
        @Scheduled(fixedDelay = 1000)
        void run() {}
    }

    /**
     * Vi phạm: hai {@code @Scheduled} trên một phương thức được gói thành {@code @Schedules}; lịch cron thứ hai thiếu zone
     * (lịch đầu có zone nên không che được lịch sau).
     */
    @Component
    @Profile("worker")
    public static class RepeatedCronJobSecondWithoutZone {
        @Scheduled(cron = "0 0 3 * * *", zone = "Asia/Ho_Chi_Minh")
        @Scheduled(cron = "0 30 3 * * *")
        void run() {}
    }

    /** Vi phạm: khai {@code @Schedules} tường minh, một lịch cron thiếu zone. */
    @Component
    @Profile("worker")
    public static class ExplicitSchedulesCronWithoutZone {
        @Schedules({@Scheduled(fixedDelay = 1000), @Scheduled(cron = "0 0 3 * * *")})
        void run() {}
    }

    /** Hợp lệ: job nhiều lịch cron, mỗi lịch đều có zone. */
    @Component
    @Profile("worker")
    public static class RepeatedCronJobWithZone {
        @Scheduled(cron = "0 0 3 * * *", zone = "Asia/Ho_Chi_Minh")
        @Scheduled(cron = "0 30 3 * * *", zone = "Asia/Ho_Chi_Minh")
        void run() {}
    }

    /** Meta-annotation gói {@code @Scheduled(cron)} mà không có zone. */
    @Retention(RetentionPolicy.RUNTIME)
    @Target(ElementType.METHOD)
    @Scheduled(cron = "0 0 3 * * *")
    public @interface NightlyWithoutZone {}

    /** Vi phạm: lịch cron thiếu zone đi vào qua một meta-annotation. */
    @Component
    @Profile("worker")
    public static class ComposedCronJobWithoutZone {
        @NightlyWithoutZone
        void run() {}
    }

    // ---- CONTROLLERS_DO_NOT_USE_REPOSITORIES ----

    /** Repository mẫu cho controller phụ thuộc vào. */
    public interface FixtureRepository extends Repository<Object, UUID> {}

    /** Service mẫu cho controller phụ thuộc vào (không phải repository). */
    public static class FixtureService {}

    /** Hợp lệ: controller đi qua service, không phụ thuộc repository. */
    @RestController
    @Profile("api")
    public static class ControllerUsingService {
        final FixtureService service;

        ControllerUsingService(FixtureService service) {
            this.service = service;
        }
    }

    /** Vi phạm: controller gọi thẳng repository, bỏ qua tầng service. */
    @RestController
    @Profile("api")
    public static class ControllerUsingRepository {
        final FixtureRepository repository;

        ControllerUsingRepository(FixtureRepository repository) {
            this.repository = repository;
        }
    }

    /** Repository tự viết: gắn {@code @Repository} của Spring nhưng không kế thừa interface của Spring Data. */
    @org.springframework.stereotype.Repository
    public static class JdbcOrderRepository {
        final JdbcClient jdbc;

        JdbcOrderRepository(JdbcClient jdbc) {
            this.jdbc = jdbc;
        }
    }

    /** Vi phạm: controller gọi lớp {@code @Repository} tự viết bằng JdbcClient, bỏ qua tầng service. */
    @RestController
    @Profile("api")
    public static class ControllerUsingJdbcRepository {
        final JdbcOrderRepository repository;

        ControllerUsingJdbcRepository(JdbcOrderRepository repository) {
            this.repository = repository;
        }
    }

    /** Vi phạm: controller dùng thẳng JdbcClient để truy vấn. */
    @RestController
    @Profile("api")
    public static class ControllerUsingJdbcClient {
        final JdbcClient jdbc;

        ControllerUsingJdbcClient(JdbcClient jdbc) {
            this.jdbc = jdbc;
        }
    }

    /** Annotation ghép sẵn {@code @Repository}, để thử việc nhận repository qua meta-annotation. */
    @Retention(RetentionPolicy.RUNTIME)
    @Target(ElementType.TYPE)
    @org.springframework.stereotype.Repository
    public @interface ComposedRepository {}

    /** Lớp lưu trữ tự viết gắn annotation ghép {@code @ComposedRepository}. */
    @ComposedRepository
    public static class ComposedOrderStore {}

    /** Vi phạm: controller phụ thuộc lớp lưu trữ có {@code @Repository} qua annotation ghép. */
    @RestController
    @Profile("api")
    public static class ControllerUsingComposedRepository {
        final ComposedOrderStore store;

        ControllerUsingComposedRepository(ComposedOrderStore store) {
            this.store = store;
        }
    }

    // ---- NO_ASYNC_REQUEST_HANDLING ----

    /** Vi phạm: handler trả {@code Callable}, Spring MVC chạy nó ở luồng khác, ngoài phạm vi tenant của request. */
    @RestController
    @Profile("api")
    public static class ControllerReturningCallable {
        @GetMapping("/callable")
        Callable<String> run() {
            return () -> "kết quả";
        }
    }

    /** Vi phạm: xuất file bằng {@code StreamingResponseBody} bọc trong {@code ResponseEntity} cũng chạy ở luồng khác. */
    @RestController
    @Profile("api")
    public static class ControllerReturningStreamingBody {
        @GetMapping("/export")
        ResponseEntity<StreamingResponseBody> export() {
            return ResponseEntity.ok(output -> output.write(0));
        }
    }

    /** Vi phạm: {@code CompletableFuture} là {@code CompletionStage}, Spring MVC cũng xử lý bất đồng bộ. */
    @RestController
    @Profile("api")
    public static class ControllerReturningCompletableFuture {
        @GetMapping("/future")
        CompletableFuture<String> run() {
            return CompletableFuture.completedFuture("kết quả");
        }
    }

    /** Vi phạm: {@code DeferredResult} đợi luồng khác điền kết quả. */
    @RestController
    @Profile("api")
    public static class ControllerReturningDeferredResult {
        @GetMapping("/deferred")
        DeferredResult<String> run() {
            return new DeferredResult<>();
        }
    }

    /** Vi phạm: {@code WebAsyncTask} là {@code Callable} kèm timeout, cũng chạy ở luồng khác. */
    @RestController
    @Profile("api")
    public static class ControllerReturningWebAsyncTask {
        @GetMapping("/task")
        WebAsyncTask<String> run() {
            return new WebAsyncTask<>(() -> "kết quả");
        }
    }

    /** Vi phạm: {@code SseEmitter} là kiểu con của {@code ResponseBodyEmitter}, đẩy dữ liệu từ luồng khác. */
    @RestController
    @Profile("api")
    public static class ControllerReturningSseEmitter {
        @GetMapping("/events")
        SseEmitter run() {
            return new SseEmitter();
        }
    }

    /** Lớp cha không phải controller khai báo handler bất đồng bộ; lớp con là controller thừa hưởng nó. */
    public abstract static class BaseAsyncHandlers {
        @GetMapping("/inherited")
        Callable<String> inherited() {
            return () -> "kết quả";
        }
    }

    /** Vi phạm: controller thừa hưởng một handler trả {@code Callable} từ lớp cha. */
    @RestController
    @Profile("api")
    public static class ControllerInheritingAsyncHandler extends BaseAsyncHandlers {}

    /** Hợp lệ: handler đồng bộ trả {@code ResponseEntity<String>} (và kiểu thường), chạy hết trên luồng của request. */
    @RestController
    @Profile("api")
    public static class ControllerReturningPlainResponseEntity {
        @GetMapping("/plain")
        ResponseEntity<String> get() {
            return ResponseEntity.ok("kết quả");
        }

        @GetMapping("/list")
        List<String> list() {
            return List.of("kết quả");
        }
    }

    /** Hợp lệ: quy tắc chỉ áp cho controller; service trả {@code CompletableFuture} là việc của chính service đó. */
    @Component
    public static class ServiceReturningCompletableFuture {
        CompletableFuture<String> run() {
            return CompletableFuture.completedFuture("kết quả");
        }
    }

    // ---- TENANT_SCOPE_ONLY_IN_ENTRY_POINTS ----

    /** Vi phạm: service mở phạm vi tenant theo chuỗi client gửi lên, vượt cách ly dữ liệu. */
    @Component
    public static class TenantSwitchFromHeaderService {
        void run(String tenantHeader, Runnable action) {
            TenantContext.runAs(UUID.fromString(tenantHeader), TenantContext.SYSTEM_USER_ID, action);
        }
    }

    /** Hàm có chữ ký của {@code TenantContext.callAs}, để thử việc tham chiếu method tới nó. */
    public interface TenantScopeFunction {
        String call(UUID tenantId, UUID userId, Supplier<String> action);
    }

    /** Vi phạm: {@code TenantContext::callAs} là tham chiếu method, không phải lời gọi trực tiếp. */
    @Component
    public static class TenantSwitchMethodReference {
        final TenantScopeFunction scope = TenantContext::callAs;
    }

    /** Vi phạm: có {@code @Profile} nhưng không phải worker (ở đây api, tiến trình phục vụ request). */
    @Component
    @Profile("api")
    public static class TenantSwitchInApiProfile {
        void run(UUID tenantId, Runnable action) {
            TenantContext.runAs(tenantId, TenantContext.SYSTEM_USER_ID, action);
        }
    }

    /** Hợp lệ: job của worker tự mở phạm vi tenant cho từng đơn vị việc. */
    @Component
    @Profile("worker")
    public static class WorkerJobScopingTenant {
        void run(UUID tenantId, Runnable action) {
            TenantContext.runAs(tenantId, TenantContext.SYSTEM_USER_ID, action);
        }
    }

    /** Annotation ghép sẵn {@code @Component @Profile("worker")}, để thử việc đọc profile qua meta-annotation. */
    @Retention(RetentionPolicy.RUNTIME)
    @Target(ElementType.TYPE)
    @Component
    @Profile("worker")
    public @interface ComposedWorkerJob {}

    /** Hợp lệ: profile worker đến từ annotation ghép. */
    @ComposedWorkerJob
    public static class ComposedWorkerJobScopingTenant {
        String run(UUID tenantId, Supplier<String> action) {
            return TenantContext.callAs(tenantId, TenantContext.SYSTEM_USER_ID, action);
        }
    }

    /** Vi phạm: profile gộp {@code {"api", "worker"}} chạy cả ở tiến trình api, không phải chỉ ở worker. */
    @Component
    @Profile({"api", "worker"})
    public static class TenantSwitchInApiAndWorkerProfile {
        void run(UUID tenantId, Runnable action) {
            TenantContext.runAs(tenantId, TenantContext.SYSTEM_USER_ID, action);
        }
    }

    /** Hợp lệ: lớp ẩn danh dựng trong job worker (lớp riêng trong bytecode, không mang {@code @Profile}). */
    @Component
    @Profile("worker")
    public static class WorkerJobWithAnonymousTenantSwitch {
        Runnable task(UUID tenantId, Runnable action) {
            return new Runnable() {
                @Override
                public void run() {
                    TenantContext.runAs(tenantId, TenantContext.SYSTEM_USER_ID, action);
                }
            };
        }
    }

    /**
     * Hợp lệ: lớp lồng {@code static} tự có {@code @Profile("worker")} (lớp lồng static không đi theo lớp bao ngoài).
     */
    @Component
    @Profile("worker")
    public static class WorkerJobWithNestedTenantSwitch {
        @Profile("worker")
        static class Helper {
            void run(UUID tenantId, Runnable action) {
                TenantContext.runAs(tenantId, TenantContext.SYSTEM_USER_ID, action);
            }
        }
    }

    /**
     * Vi phạm: lớp lồng {@code static} không có {@code @Profile} riêng: nó độc lập với lớp bao ngoài (ai cũng dùng được,
     * kể cả code chạy ở api) nên không được miễn dù lớp bao ngoài là job worker.
     */
    @Component
    @Profile("worker")
    public static class WorkerJobWithStaticNestedWithoutProfile {
        static class Helper {
            void run(UUID tenantId, Runnable action) {
                TenantContext.runAs(tenantId, TenantContext.SYSTEM_USER_ID, action);
            }
        }
    }

    /** Hợp lệ: lớp lồng không {@code static} (inner class) gắn với một đối tượng của job worker. */
    @Component
    @Profile("worker")
    public static class WorkerJobWithInnerClassTenantSwitch {
        class Helper {
            void run(UUID tenantId, Runnable action) {
                TenantContext.runAs(tenantId, TenantContext.SYSTEM_USER_ID, action);
            }
        }
    }

    /** Hợp lệ: lớp cục bộ khai báo trong phương thức của job worker. */
    @Component
    @Profile("worker")
    public static class WorkerJobWithLocalClassTenantSwitch {
        void run(UUID tenantId, Runnable action) {
            class Local {
                void go() {
                    TenantContext.runAs(tenantId, TenantContext.SYSTEM_USER_ID, action);
                }
            }
            new Local().go();
        }
    }

    /**
     * Vi phạm: lớp ẩn danh nằm trong lớp lồng {@code static} không có profile; đi lên gặp lớp lồng static thì dừng, không
     * tới được job worker bao ngoài.
     */
    @Component
    @Profile("worker")
    public static class WorkerJobWithAnonymousInsideStaticNested {
        static class Helper {
            Runnable task(UUID tenantId, Runnable action) {
                return new Runnable() {
                    @Override
                    public void run() {
                        TenantContext.runAs(tenantId, TenantContext.SYSTEM_USER_ID, action);
                    }
                };
            }
        }
    }

    /** Vi phạm: gỡ tenant ({@code callWithoutTenant}) ở lớp chạy ở api cũng là đổi phạm vi tenant. */
    @Component
    @Profile("api")
    public static class TenantClearInApiProfile {
        String run(Supplier<String> action) {
            return TenantContext.callWithoutTenant(action);
        }
    }

    /** Hợp lệ: job của worker gỡ tenant để chạy việc chung của hệ thống. */
    @Component
    @Profile("worker")
    public static class WorkerJobClearingTenant {
        String run(Supplier<String> action) {
            return TenantContext.callWithoutTenant(action);
        }
    }

    /** Vi phạm: lớp ẩn danh trong service không có profile worker; được miễn chỉ khi lớp bao ngoài được miễn. */
    @Component
    public static class ServiceWithAnonymousTenantSwitch {
        Runnable task(UUID tenantId, Runnable action) {
            return new Runnable() {
                @Override
                public void run() {
                    TenantContext.runAs(tenantId, TenantContext.SYSTEM_USER_ID, action);
                }
            };
        }
    }

    /** Vi phạm: lớp lồng trong lớp có profile gộp {@code {"api", "worker"}} (lớp bao ngoài không được miễn). */
    @Component
    @Profile({"api", "worker"})
    public static class ApiAndWorkerWithNestedTenantSwitch {
        static class Helper {
            void run(UUID tenantId, Runnable action) {
                TenantContext.runAs(tenantId, TenantContext.SYSTEM_USER_ID, action);
            }
        }
    }

    // ---- NO_FIELD_INJECTION ----

    /** Vi phạm: tiêm phụ thuộc qua field. */
    public static class FieldInjected {
        @Autowired
        Object dependency;
    }

    /** Hợp lệ: tiêm phụ thuộc qua constructor. */
    public static class ConstructorInjected {
        final Object dependency;

        ConstructorInjected(Object dependency) {
            this.dependency = dependency;
        }
    }

    /** Vi phạm: nạp cấu hình qua field gắn {@code @Value}. */
    public static class ValueFieldInjected {
        @Value("${fixture.name}")
        String name;
    }

    /** Vi phạm: tiêm phụ thuộc qua field gắn {@code @Inject} (jakarta.inject). */
    public static class InjectFieldInjected {
        @Inject
        Object dependency;
    }

    /** Vi phạm: tiêm phụ thuộc qua field gắn {@code @Resource} (jakarta.annotation). */
    public static class ResourceFieldInjected {
        @Resource
        Object dependency;
    }

    /**
     * Hợp lệ: {@code @Value} trên component của record. Annotation có đích FIELD nên lan xuống field private của
     * record do trình biên dịch sinh ra, nhưng đó không phải tiêm qua field.
     */
    public record RecordWithValueComponent(
            @Value("${fixture.name}") String name) {}

    /** Hợp lệ: nhận cấu hình bằng tham số constructor gắn {@code @Value}. */
    public static class ConstructorValueInjected {
        final String name;

        ConstructorValueInjected(@Value("${fixture.name}") String name) {
            this.name = name;
        }
    }

    // ---- TENANT_NOT_FROM_REQUEST ----

    /** Vi phạm: nhận tenant từ query parameter. */
    public static class TenantFromRequestParam {
        String find(@RequestParam("tenantId") String tenantId) {
            return tenantId;
        }
    }

    /** Vi phạm: nhận tenant từ header (thuộc tính {@code name}, khác chữ hoa/thường với "tenant"). */
    public static class TenantFromHeader {
        String find(@RequestHeader(name = "X-Tenant-Id") String tenant) {
            return tenant;
        }
    }

    /**
     * Vi phạm: {@code @PathVariable} không ghi tên, Spring lấy tên từ tham số ({@code tenantId}) vì build giữ
     * {@code -parameters}; đây là cách tự nhiên nhất để nhận tenant từ đường dẫn {@code /tenants/{tenantId}/...}.
     */
    public static class TenantFromImplicitPathVariable {
        String find(@PathVariable UUID tenantId) {
            return tenantId.toString();
        }
    }

    /** Vi phạm: nhận tenant từ matrix variable ({@code /orders;tenantId=...}), cũng là dữ liệu do client gửi lên. */
    public static class TenantFromMatrixVariable {
        String find(@MatrixVariable UUID tenantId) {
            return tenantId.toString();
        }
    }

    /** Hợp lệ: tham số request không liên quan đến tenant, kể cả khi tên lấy ngầm từ tham số. */
    public static class NonTenantRequestBindings {
        String find(@PathVariable UUID orderId, @RequestParam("page") int page) {
            return orderId + ":" + page;
        }
    }
    // ---- NO_SPRING_DATA_PAGING_IN_CONTROLLERS ----

    /** Vi phạm: handler nhận {@code Pageable} của Spring Data, client sort được theo mọi thuộc tính. */
    @RestController
    @Profile("api")
    public static class ControllerTakingPageable {
        @GetMapping("/pageable")
        List<String> list(Pageable pageable) {
            return List.of(String.valueOf(pageable.getPageNumber()));
        }
    }

    /** Vi phạm: handler nhận {@code Sort} của Spring Data. */
    @RestController
    @Profile("api")
    public static class ControllerTakingSort {
        @GetMapping("/sort")
        List<String> list(@RequestParam("q") String query, Sort sort) {
            return List.of(query + sort);
        }
    }

    /** Vi phạm: kiểu con của {@code Pageable} ({@code PageRequest}) cũng bị bắt. */
    @RestController
    @Profile("api")
    public static class ControllerTakingPageRequest {
        @GetMapping("/page-request")
        List<String> list(PageRequest request) {
            return List.of(String.valueOf(request.getPageSize()));
        }
    }

    /** Lớp cha không phải controller khai báo handler nhận {@code Pageable}; lớp con là controller thừa hưởng nó. */
    public abstract static class BasePagingHandlers {
        @GetMapping("/inherited-pageable")
        List<String> inherited(Pageable pageable) {
            return List.of(String.valueOf(pageable.getPageSize()));
        }
    }

    /** Vi phạm: controller thừa hưởng một handler nhận {@code Pageable} từ lớp cha. */
    @RestController
    @Profile("api")
    public static class ControllerInheritingPageableHandler extends BasePagingHandlers {}

    /** Hợp lệ: danh sách nhận {@code PageQuery} kèm {@code @SortableBy} (ADR 0014). */
    @RestController
    @Profile("api")
    public static class ControllerTakingPageQuery {
        @GetMapping("/page-query")
        List<String> list(@SortableBy({"code", "createdAt"}) PageQuery page) {
            return List.of(String.valueOf(page.page()));
        }
    }

    /** Hợp lệ: quy tắc chỉ áp cho controller; service và repository nhận {@code Pageable} là việc bình thường. */
    @Component
    public static class ServiceTakingPageable {
        List<String> find(Pageable pageable, Sort sort) {
            return List.of(pageable.toString() + sort);
        }
    }

    /** Chứng từ mẫu cho các quy tắc về chuyển trạng thái chứng từ: kế thừa khung, không thêm gì. */
    public static class FixtureDocument extends DocumentEntity {
        public FixtureDocument() {
            super(UUID.randomUUID(), LocalDate.of(2026, 3, 15), RetentionClass.R10);
        }

        @Override
        public String documentType() {
            return "FIXTURE_DOC";
        }

        @Override
        public String numberPrefix() {
            return "FX";
        }

        @Override
        public String permissionBase() {
            return "tst.fixture";
        }

        @Override
        public Object contentForHash() {
            return Map.of();
        }
    }

    /** Vi phạm: dòng con có {@code @ManyToOne} tới chứng từ mà không khai {@code DocumentLine}. */
    public static class LineWithoutDocumentLineMarker {
        @jakarta.persistence.ManyToOne
        private FixtureDocument document;

        public FixtureDocument document() {
            return document;
        }
    }

    /** Hợp lệ: dòng con khai {@code DocumentLine}. */
    public static class LineWithDocumentLineMarker implements DocumentLine {
        @jakarta.persistence.ManyToOne
        private FixtureDocument document;

        @Override
        public String documentType() {
            return "FIXTURE_DOC";
        }

        @Override
        public UUID documentId() {
            return UUID.randomUUID();
        }

        public FixtureDocument document() {
            return document;
        }
    }

    /** Hợp lệ: {@code @ManyToOne} tới thực thể không phải chứng từ thì không cần {@code DocumentLine}. */
    public static class RelationToNonDocument {
        @jakarta.persistence.ManyToOne
        private Object owner;

        public Object owner() {
            return owner;
        }
    }

    /** Vi phạm: lớp con ghi đè {@code requireDraft} thành hàm rỗng nên sửa được chứng từ đã duyệt. */
    public static class DocumentOverridingRequireDraft extends DocumentEntity {
        public DocumentOverridingRequireDraft() {
            super(UUID.randomUUID(), LocalDate.of(2026, 3, 15), RetentionClass.R10);
        }

        @Override
        protected void requireDraft() {}

        @Override
        public String documentType() {
            return "FIXTURE_OVERRIDE";
        }

        @Override
        public String numberPrefix() {
            return "FX";
        }

        @Override
        public String permissionBase() {
            return "tst.fixture";
        }

        @Override
        public Object contentForHash() {
            return Map.of();
        }
    }

    /** Vi phạm: lớp con nạp chồng {@code markApproved} (không tham số) tự đổi trạng thái, bỏ qua {@code DocumentLifecycle}. */
    public static class DocumentOverloadingMarkApproved extends DocumentEntity {
        public DocumentOverloadingMarkApproved() {
            super(UUID.randomUUID(), LocalDate.of(2026, 3, 15), RetentionClass.R10);
        }

        public void markApproved() {
            markApproved("TU-SO", null);
        }

        @Override
        public String documentType() {
            return "FIXTURE_OVERLOAD";
        }

        @Override
        public String numberPrefix() {
            return "FX";
        }

        @Override
        public String permissionBase() {
            return "tst.fixture";
        }

        @Override
        public Object contentForHash() {
            return Map.of();
        }
    }

    /**
     * Vi phạm: service tự duyệt chứng từ bằng {@code markApproved} qua kiểu con của {@code DocumentEntity}, bỏ qua kiểm tra
     * người lập, cấp số và luồng duyệt của {@code DocumentLifecycle}.
     */
    @Component
    public static class ServiceMarkingApprovedDirectly {
        void approve(FixtureDocument document) {
            document.markApproved("DOC-1", null);
        }
    }

    /** Vi phạm: gửi duyệt thẳng bằng {@code markSubmitted}. */
    @Component
    public static class ServiceMarkingSubmittedDirectly {
        void submit(FixtureDocument document) {
            document.markSubmitted();
        }
    }

    /** Vi phạm: trả về nháp thẳng bằng {@code markReturnedToDraft}. */
    @Component
    public static class ServiceReturningToDraftDirectly {
        void reject(FixtureDocument document) {
            document.markReturnedToDraft();
        }
    }

    /** Vi phạm: ghi sổ thẳng bằng {@code markPosted}, bỏ qua mã băm nội dung do {@code DocumentLifecycle} tính. */
    @Component
    public static class ServiceMarkingPostedDirectly {
        void post(FixtureDocument document, String hash) {
            document.markPosted(hash);
        }
    }

    /** Vi phạm: tham chiếu method {@code markSubmitted} cũng là truy cập (lambda hay {@code forEach} không lách được). */
    @Component
    public static class ServiceMarkingByMethodReference {
        void submitAll(List<FixtureDocument> documents) {
            documents.forEach(FixtureDocument::markSubmitted);
        }
    }

    /** Vi phạm: gọi qua biến khai báo kiểu {@code DocumentEntity} (không phải kiểu con) vẫn bị bắt. */
    @Component
    public static class ServiceMarkingThroughBaseType {
        void approve(DocumentEntity document) {
            document.markApproved("DOC-2", null);
        }
    }

    /** Hợp lệ: đi qua {@code DocumentLifecycle} ({@code markPosted} ở đây là hàm của lifecycle, không phải của thực thể). */
    @Component
    public static class ServiceUsingLifecycle {
        private final DocumentLifecycle lifecycle;

        ServiceUsingLifecycle(DocumentLifecycle lifecycle) {
            this.lifecycle = lifecycle;
        }

        void flow(FixtureDocument document) {
            lifecycle.submit(document);
            lifecycle.approve(document);
            lifecycle.markPosted(document);
            lifecycle.returnToDraft(document, "Cần sửa lại");
        }
    }

    /** Vi phạm: đặt "Đã ghi sổ" mà không báo cho giao diện. */
    public static class SilentPostingTarget implements DocumentPostingTarget {
        private final DocumentLifecycle lifecycle;
        private final Function<UUID, FixtureDocument> documents;

        SilentPostingTarget(DocumentLifecycle lifecycle, Function<UUID, FixtureDocument> documents) {
            this.lifecycle = lifecycle;
            this.documents = documents;
        }

        @Override
        public String documentType() {
            return "SILENT";
        }

        @Override
        public void markPosted(UUID documentId) {
            lifecycle.markPosted(documents.apply(documentId));
        }
    }

    /** Hợp lệ: đọc trạng thái và sửa khi còn nháp ({@code requireDraft} của chính thực thể) không phải chuyển trạng thái. */
    @Component
    public static class ServiceReadingDocumentState {
        boolean isApproved(FixtureDocument document) {
            return document.getStatus().name().equals("APPROVED") && document.getDocNo() != null;
        }
    }
}
