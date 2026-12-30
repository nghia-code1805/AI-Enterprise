package vn.mep;

import static com.tngtech.archunit.core.domain.JavaClass.Predicates.assignableTo;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.equivalentTo;
import static com.tngtech.archunit.core.domain.properties.CanBeAnnotated.Predicates.metaAnnotatedWith;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noCodeUnits;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noFields;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noMethods;

import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.AccessTarget;
import com.tngtech.archunit.core.domain.JavaAccess;
import com.tngtech.archunit.core.domain.JavaAnnotation;
import com.tngtech.archunit.core.domain.JavaCall;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaCodeUnit;
import com.tngtech.archunit.core.domain.JavaField;
import com.tngtech.archunit.core.domain.JavaMethod;
import com.tngtech.archunit.core.domain.JavaModifier;
import com.tngtech.archunit.core.domain.JavaParameter;
import com.tngtech.archunit.core.domain.JavaParameterizedType;
import com.tngtech.archunit.core.domain.JavaType;
import com.tngtech.archunit.core.domain.properties.CanBeAnnotated;
import com.tngtech.archunit.core.domain.properties.HasName;
import com.tngtech.archunit.core.domain.properties.HasOwner;
import com.tngtech.archunit.lang.ArchCondition;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.CompositeArchRule;
import com.tngtech.archunit.lang.ConditionEvents;
import com.tngtech.archunit.lang.SimpleConditionEvent;
import jakarta.persistence.EntityManager;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToOne;
import java.lang.reflect.Executable;
import java.lang.reflect.Parameter;
import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.MonthDay;
import java.time.OffsetDateTime;
import java.time.OffsetTime;
import java.time.Year;
import java.time.YearMonth;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletionStage;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.repository.Repository;
import org.springframework.http.HttpEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.scheduling.annotation.Schedules;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.MatrixVariable;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.context.request.async.DeferredResult;
import org.springframework.web.context.request.async.WebAsyncTask;
import org.springframework.web.servlet.mvc.method.annotation.ResponseBodyEmitter;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;
import vn.mep.platform.PlatformApi;
import vn.mep.platform.kernel.Amounts;
import vn.mep.platform.kernel.DocumentEntity;
import vn.mep.platform.kernel.DocumentLine;
import vn.mep.platform.kernel.DocumentPostingTarget;
import vn.mep.platform.kernel.TenantContext;

/**
 * Quy tắc kỹ thuật bắt buộc của dự án (CLAUDE.md, {@code .claude/rules/java-backend.md}) viết thành ArchUnit,
 * để build hỏng khi vi phạm thay vì chỉ nhắc ở hook soát code. {@link #ALL} gom đủ các quy tắc;
 * {@code ArchitectureRulesTest} chạy từng quy tắc trên code thật và trên lớp mẫu.
 * <p>
 * Mọi quy tắc có {@code allowEmptyShould(true)}: ArchUnit 1.x mặc định báo lỗi khi quy tắc không kiểm được lớp nào,
 * mà hiện chưa có controller hay job nào. Mốc sau thêm quy tắc mới vào lớp này, kèm một mẫu vi phạm và một mẫu hợp lệ
 * trong {@code archfixtures.ArchFixtures}.
 */
public final class MepArchitectureRules {

    private MepArchitectureRules() {}

    private static final DescribedPredicate<JavaClass> FLOATING_POINT_TYPE = equivalentTo(double.class)
            .or(equivalentTo(float.class))
            .or(equivalentTo(Double.class))
            .or(equivalentTo(Float.class))
            .as("double, float, Double hoặc Float");

    /** Các kiểu java.time có {@code now(...)} lấy giờ hệ thống nếu không truyền {@link Clock}. */
    private static final Set<String> TIME_TYPES_WITH_NOW = Stream.of(
                    LocalDate.class,
                    LocalDateTime.class,
                    LocalTime.class,
                    Instant.class,
                    ZonedDateTime.class,
                    OffsetDateTime.class,
                    OffsetTime.class,
                    Year.class,
                    YearMonth.class,
                    MonthDay.class)
            .map(Class::getName)
            .collect(Collectors.toUnmodifiableSet());

    /**
     * Phương thức của {@code Clock} dựng đồng hồ hệ thống; chỉ lớp {@code @Configuration} được gọi để khai báo bean.
     * {@code tickMillis/tickSeconds/tickMinutes(ZoneId)} cũng dựng đồng hồ hệ thống (làm tròn theo mili giây, giây, phút);
     * {@code tick(Clock, Duration)} thì không, vì nó bọc một {@code Clock} có sẵn.
     */
    private static final Set<String> SYSTEM_CLOCK_FACTORIES =
            Set.of("systemUTC", "systemDefaultZone", "system", "tickMillis", "tickSeconds", "tickMinutes");

    /**
     * Annotation tiêm giá trị vào field. So theo tên chứ không theo {@code Class}: {@code jakarta.inject} và
     * {@code jakarta.annotation} không phải phụ thuộc biên dịch của code main.
     */
    private static final Set<String> FIELD_INJECTION_ANNOTATIONS = Set.of(
            Autowired.class.getName(), Value.class.getName(), "jakarta.inject.Inject", "jakarta.annotation.Resource");

    /**
     * Lớp truy cập dữ liệu mà controller không được dùng trực tiếp: repository Spring Data, lớp {@code @Repository}
     * (kể cả qua meta-annotation, như repository tự viết bằng JdbcClient) và các API truy vấn mức thấp.
     */
    private static final DescribedPredicate<JavaClass> DATA_ACCESS_TYPE = assignableTo(Repository.class)
            .or(metaAnnotatedWith(org.springframework.stereotype.Repository.class))
            .or(assignableTo(JdbcClient.class))
            .or(assignableTo(JdbcTemplate.class))
            .or(assignableTo(NamedParameterJdbcTemplate.class))
            .or(assignableTo(EntityManager.class))
            .as("repository, lớp @Repository, JdbcClient, JdbcTemplate, NamedParameterJdbcTemplate hoặc EntityManager");

    /**
     * Kiểu trả về làm Spring MVC chạy phần còn lại của request ở luồng khác (xem {@link #NO_ASYNC_REQUEST_HANDLING}).
     * {@code assignableTo} nên kiểu con cũng bị bắt: {@code WebAsyncTask} tự nó không phải {@code Callable} nên liệt kê
     * riêng.
     */
    private static final DescribedPredicate<JavaClass> ASYNC_RESULT_TYPE = assignableTo(Callable.class)
            .or(assignableTo(WebAsyncTask.class))
            .or(assignableTo(DeferredResult.class))
            .or(assignableTo(CompletionStage.class))
            .or(assignableTo(StreamingResponseBody.class))
            .or(assignableTo(ResponseBodyEmitter.class))
            .as("Callable, WebAsyncTask, DeferredResult, CompletionStage, StreamingResponseBody hoặc"
                    + " ResponseBodyEmitter");

    /** Kiểu phân trang và sắp xếp của Spring Data, thay bằng {@code PageQuery} + {@code @SortableBy} ở controller. */
    private static final DescribedPredicate<JavaClass> SPRING_DATA_PAGING_TYPE =
            assignableTo(Pageable.class).or(assignableTo(Sort.class)).as("Pageable hoặc Sort của Spring Data");

    /** Gói của filter bảo mật, nơi tenant và người dùng được đặt từ claim JWT đã kiểm chứng. */
    private static final String SECURITY_PACKAGE = "vn.mep.platform.internal.security..";

    /** Gói của khung chứng từ ({@code DefaultDocumentLifecycle}), nơi duy nhất được chuyển trạng thái chứng từ. */
    private static final String DOCUMENT_PACKAGE = "vn.mep.platform.internal.document..";

    /** Bốn hàm chuyển trạng thái của {@link DocumentEntity}, chỉ khung chứng từ được gọi. */
    private static final Set<String> DOCUMENT_TRANSITION_METHODS =
            Set.of("markSubmitted", "markApproved", "markReturnedToDraft", "markPosted");

    /** Bốn hàm chuyển trạng thái cùng {@code requireDraft}: tên mà lớp con của {@code DocumentEntity} không được khai lại. */
    private static final Set<String> DOCUMENT_BASE_METHODS =
            Set.of("markSubmitted", "markApproved", "markReturnedToDraft", "markPosted", "requireDraft");

    /** Annotation gắn vào tham số controller để nhận giá trị từ request. */
    private static final Set<String> REQUEST_BINDING_ANNOTATIONS = Stream.of(
                    RequestParam.class,
                    PathVariable.class,
                    RequestHeader.class,
                    CookieValue.class,
                    MatrixVariable.class)
            .map(Class::getName)
            .collect(Collectors.toUnmodifiableSet());

    /**
     * Mục 9.4 và rules/java-backend.md: tiền và số lượng là BigDecimal, không dùng số thực nhị phân. Cấm {@code double},
     * {@code float}, {@code Double}, {@code Float} ở field, tham số và kiểu trả về, kể cả khi "dính" vào kiểu khác: mảng
     * ({@code double[]}, {@code Double[][]}) và tham số kiểu ({@code List<Double>}, {@code Map<String, Float>},
     * {@code List<? extends Double>}, lồng nhiều tầng).
     */
    public static final ArchRule NO_FLOATING_POINT = CompositeArchRule.of(
                    noFields().should(haveFloatingPointInType()))
            .and(noCodeUnits().that().doNotHaveModifier(JavaModifier.SYNTHETIC).should(haveFloatingPointInSignature()))
            .and(noClasses().should().accessTargetWhere(bigDecimalToFloatingPoint()))
            .because("tiền và số lượng dùng BigDecimal, số thực nhị phân double/float làm lệch số tiền"
                    + " (mục 9.4, quy tắc kỹ thuật bắt buộc)")
            .allowEmptyShould(true);

    /**
     * Tạo BigDecimal từ double giữ nguyên sai số nhị phân (0.1 thành 0.1000000000000000055...), kể cả khi kèm
     * {@code MathContext}: {@code new BigDecimal(double)}, {@code new BigDecimal(double, MathContext)} và
     * {@code BigDecimal.valueOf(double)}.
     */
    public static final ArchRule NO_BIGDECIMAL_FROM_DOUBLE = noClasses()
            .should()
            .accessTargetWhere(bigDecimalFromDouble())
            .because(
                    "BigDecimal tạo từ double mang sai số nhị phân; dùng chuỗi hoặc số nguyên:"
                            + " new BigDecimal(\"0.1\"), BigDecimal.valueOf(100L) (rules/java-backend.md, mục Tiền và số lượng)")
            .allowEmptyShould(true);

    /**
     * Chỉ cho phép {@code divide(BigDecimal, int, RoundingMode)}, và dạng đó cũng chỉ được gọi trong {@link Amounts}
     * ({@link #ROUNDING_ONLY_IN_AMOUNTS}).
     */
    public static final ArchRule NO_DIVIDE_WITHOUT_SCALE = noClasses()
            .should()
            .accessTargetWhere(divideOtherThanScaleAndRoundingMode())
            .because("BigDecimal.divide phải ghi rõ scale và RoundingMode: chia không hết thì ném ArithmeticException,"
                    + " còn dạng MathContext làm mất scale quy định (VND scale 0, đơn giá/số lượng scale 4;"
                    + " rules/java-backend.md, mục Tiền và số lượng)")
            .allowEmptyShould(true);

    /**
     * Làm tròn {@code BigDecimal} chỉ ở {@link Amounts}: ngoài lớp đó không ai được gọi hoặc tham chiếu một phương thức
     * hay constructor của {@code BigDecimal} có tham số {@link RoundingMode} hoặc {@link MathContext}
     * ({@code setScale(int, RoundingMode)}, {@code divide(BigDecimal, int, RoundingMode)},
     * {@code divide(BigDecimal, RoundingMode)}, {@code divide(BigDecimal, MathContext)}, {@code round(MathContext)}, và
     * cả {@code multiply}/{@code add}/{@code sqrt}/constructor có {@code MathContext}), hay dạng cũ làm tròn bằng hằng số
     * nguyên ({@code setScale(int, int)}, {@code divide(BigDecimal, int, int)}, {@code divide(BigDecimal, int)}).
     * {@code setScale(int)} không kèm chế độ làm tròn vẫn dùng được: nó ném lỗi khi phải bỏ chữ số khác 0 chứ không tự
     * làm tròn.
     */
    public static final ArchRule ROUNDING_ONLY_IN_AMOUNTS = noClasses()
            .that()
            .doNotHaveFullyQualifiedName(Amounts.class.getName())
            .should()
            .accessTargetWhere(bigDecimalRounding())
            .because(
                    "làm tròn tiền và số lượng chỉ ở Amounts (HALF_UP, VND scale 0, đơn giá và số lượng scale 4, làm tròn"
                            + " một lần ở cuối phép tính): mỗi nơi tự chọn RoundingMode hay làm tròn từng bước thì cùng một"
                            + " phép tính ra số khác nhau từng đồng giữa các module (ADR 0015)")
            .allowEmptyShould(true);

    /**
     * Không lấy giờ hệ thống ngoài bean {@link Clock}: {@code now(...)} không truyền {@code Clock} và
     * {@code System.currentTimeMillis()} bị cấm ở mọi nơi; {@code Clock.systemUTC()}, {@code systemDefaultZone()},
     * {@code system(ZoneId)} và {@code tickMillis/tickSeconds/tickMinutes(ZoneId)} chỉ được gọi trong lớp
     * {@code @Configuration} (kể cả qua meta-annotation) để khai báo bean. {@code System.nanoTime()} vẫn dùng được vì chỉ đo khoảng thời gian.
     */
    public static final ArchRule NO_SYSTEM_CLOCK = CompositeArchRule.of(
                    noClasses().should().accessTargetWhere(nowWithoutClock().or(currentTimeMillis())))
            .and(noClasses()
                    .that()
                    .areNotMetaAnnotatedWith(Configuration.class)
                    .should()
                    .accessTargetWhere(systemClockFactory()))
            .because("inject java.time.Clock để test cố định được thời điểm (ca chuyển giao tham số pháp lý,"
                    + " kỳ kế toán); ngày chứng từ quyết định kỳ kế toán, không phải ngày hệ thống;"
                    + " Clock hệ thống chỉ được dựng một lần ở lớp @Configuration để khai báo bean"
                    + " (rules/java-backend.md, mục Ngày giờ; ADR 0006)")
            .allowEmptyShould(true);

    /** Controller chỉ chạy ở tiến trình api. */
    public static final ArchRule CONTROLLERS_ONLY_IN_API_PROFILE = classes()
            .that()
            .areMetaAnnotatedWith(Controller.class)
            .should(haveMergedProfile("api"))
            .because("controller REST chỉ chạy ở tiến trình api, không chạy ở worker (mục 9.2:"
                    + " một JAR hai profile api và worker)")
            .allowEmptyShould(true);

    /**
     * Job {@code @Scheduled} chỉ chạy ở tiến trình worker. Tính cả {@code @Schedules}: gắn hai {@code @Scheduled} lên
     * một phương thức thì trình biên dịch gói chúng vào {@code @Schedules} và bytecode không còn {@code @Scheduled}
     * nào, nên chỉ kiểm {@code @Scheduled} thì job nhiều lịch lọt qua.
     */
    public static final ArchRule SCHEDULED_ONLY_IN_WORKER_PROFILE = classes()
            .that()
            .containAnyMethodsThat(CanBeAnnotated.Predicates.metaAnnotatedWith(Scheduled.class)
                    .or(CanBeAnnotated.Predicates.metaAnnotatedWith(Schedules.class)))
            .should(haveMergedProfile("worker"))
            .because(
                    "job và poller outbox chỉ chạy ở tiến trình worker; nếu chạy cả ở api thì mỗi bản api cũng chạy job"
                            + " (mục 9.2; ADR 0002)")
            .allowEmptyShould(true);

    /** Module nghiệp vụ khai việc theo lịch qua {@code ScheduledTenantTask}, không tự đặt lịch (ADR 0064). */
    public static final ArchRule SCHEDULED_ONLY_IN_PLATFORM = noMethods()
            .that()
            .areDeclaredInClassesThat()
            .resideOutsideOfPackage("vn.mep.platform..")
            .should()
            .beMetaAnnotatedWith(Scheduled.class)
            .orShould()
            .beMetaAnnotatedWith(Schedules.class)
            .because("job tự viết ở module dễ thiếu khóa, job_run, danh tính hệ thống hay phạm vi tenant;"
                    + " cài platform.kernel.ScheduledTenantTask để platform chạy hộ (ADR 0064)")
            .allowEmptyShould(true);

    /**
     * Mọi lịch {@code @Scheduled} có {@code cron} phải khai {@code zone} không rỗng. Không khai thì Spring dùng múi giờ
     * của JVM: worker chạy trong container UTC sẽ chạy job "02:30 hằng ngày" lúc 09:30 giờ Việt Nam, giữa giờ làm việc.
     * Lịch theo khoảng cách ({@code fixedDelay}, {@code fixedRate}) không có múi giờ nên không bị kiểm. Duyệt cả lịch nằm
     * trong {@code @Schedules} (hai {@code @Scheduled} trên một phương thức được gói thành {@code @Schedules}, mỗi lịch
     * phải đủ {@code zone}) và lịch đi vào qua meta-annotation.
     */
    public static final ArchRule SCHEDULED_CRON_HAS_ZONE = classes()
            .should(haveZoneOnEveryCronSchedule())
            .because("cron không có zone chạy theo múi giờ của JVM; ngày nghiệp vụ của MEP là Asia/Ho_Chi_Minh nên khai"
                    + " zone = \"${mep.jobs.zone:Asia/Ho_Chi_Minh}\" để job chạy đúng giờ ở mọi máy chủ (M6, ADR 0017)")
            .allowEmptyShould(true);

    /** Controller đi qua service, không gọi thẳng repository hay API truy vấn dữ liệu mức thấp. */
    public static final ArchRule CONTROLLERS_DO_NOT_USE_REPOSITORIES = noClasses()
            .that()
            .areMetaAnnotatedWith(Controller.class)
            .should()
            .dependOnClassesThat(DATA_ACCESS_TYPE)
            .because("controller đi qua service: quyền kiểm ở tầng service và transaction cũng bắt đầu ở đó,"
                    + " gọi thẳng repository (kể cả repository tự viết bằng JdbcClient) hay"
                    + " JdbcClient/JdbcTemplate/EntityManager thì bỏ qua cả hai"
                    + " (rules/java-backend.md, mục Multi-tenant và phân quyền)")
            .allowEmptyShould(true);

    /**
     * Tiêm phụ thuộc và cấu hình qua constructor: cấm field gắn {@code @Autowired}, {@code @Value}, {@code @Inject}
     * hay {@code @Resource}. Field của {@code record} được loại trừ: annotation đặt trên component của record có
     * đích FIELD nên lan xuống field private do trình biên dịch sinh ra, còn giá trị thật sự đến qua constructor.
     */
    public static final ArchRule NO_FIELD_INJECTION = noFields()
            .that(notDeclaredInRecord())
            .should()
            .beAnnotatedWith(fieldInjectionAnnotation())
            .because(
                    "tiêm phụ thuộc và cấu hình (@Autowired, @Value, @Inject, @Resource) qua constructor để lớp bất biến"
                            + " và dựng được trong unit test không cần Spring")
            .allowEmptyShould(true);

    /** Tenant lấy từ claim JWT (security context), không từ request. */
    public static final ArchRule TENANT_NOT_FROM_REQUEST = noCodeUnits()
            .should(haveTenantBoundFromRequest())
            .because("tenant_id lấy từ claim trong JWT, không nhận từ path, query, header hay cookie:"
                    + " client gửi tenant lên là cách vượt cách ly dữ liệu (mục 9.4; ADR 0004;"
                    + " rules/java-backend.md, mục Multi-tenant và phân quyền)")
            .allowEmptyShould(true);

    /**
     * Mở, đổi hoặc gỡ phạm vi tenant ({@code TenantContext.callAs}/{@code runAs}/{@code callWithoutTenant}, kể cả tham
     * chiếu method) chỉ ở ba nơi: chính {@code TenantContext}, gói {@code vn.mep.platform.internal.security..} (filter
     * bảo mật, đặt tenant từ JWT đã kiểm chứng; có {@code TenantContextFilter}) và lớp gắn {@code @Profile("worker")}
     * (job tự mở phạm vi cho từng tenant; hiện là {@code WorkerScope}).
     * <p>
     * Ba điểm chính xác của nơi thứ ba:
     * <ul>
     *   <li>chỉ lớp có {@code @Profile} gộp <b>đúng</b> {@code {"worker"}} được miễn; {@code @Profile({"api", "worker"})}
     *       thì không, vì lớp đó cũng chạy ở tiến trình api (không dùng "chứa" như quy tắc
     *       {@link #SCHEDULED_ONLY_IN_WORKER_PROFILE});</li>
     *   <li>lớp ẩn danh, lớp cục bộ và lớp lồng không {@code static} được miễn khi một lớp bao ngoài của chúng được miễn
     *       (chúng là lớp riêng trong bytecode, không mang {@code @Profile}, nhưng chỉ chạy khi lớp bao ngoài chạy);</li>
     *   <li>lớp lồng {@code static} <b>không</b> đi theo lớp bao ngoài: nó là lớp độc lập, ai cũng dùng được, nên phải tự có
     *       {@code @Profile("worker")}.</li>
     * </ul>
     */
    public static final ArchRule TENANT_SCOPE_ONLY_IN_ENTRY_POINTS = noClasses()
            .that()
            .doNotHaveFullyQualifiedName(TenantContext.class.getName())
            .and()
            .resideOutsideOfPackage(SECURITY_PACKAGE)
            .and(notInWorkerOnlyClass())
            .should()
            .accessTargetWhere(tenantScopeSwitch())
            .because("tenant của request chỉ do filter bảo mật đặt từ JWT, job worker tự mở phạm vi;"
                    + " code khác đổi tenant là cách vượt cách ly dữ liệu (ADR 0011; review cuối M2)")
            .allowEmptyShould(true);

    /**
     * Chuyển trạng thái chứng từ ({@code DocumentEntity.markSubmitted/markApproved/markReturnedToDraft/markPosted}, kể cả tham
     * chiếu method và gọi qua lớp con của {@code DocumentEntity}) chỉ ở gói {@code vn.mep.platform.internal.document..} và chính
     * {@code DocumentEntity}. Gọi thẳng từ chỗ khác bỏ qua luồng duyệt, kiểm tra trạng thái nguồn, chặn tự duyệt, cấp số và mã
     * băm; module nghiệp vụ đi qua {@code DocumentLifecycle}.
     */
    public static final ArchRule DOCUMENT_TRANSITIONS_ONLY_VIA_LIFECYCLE = noClasses()
            .that()
            .doNotHaveFullyQualifiedName(DocumentEntity.class.getName())
            .and()
            .resideOutsideOfPackage(DOCUMENT_PACKAGE)
            .should()
            .accessTargetWhere(documentTransition())
            .because(
                    "trạng thái chứng từ chỉ đổi qua DocumentLifecycle: gọi mark… trực tiếp bỏ qua luồng duyệt, chặn người lập"
                            + " tự duyệt, cấp số khi duyệt và mã băm lúc ghi sổ (mục 12.2, ADR 0017)")
            .allowEmptyShould(true);

    /**
     * Lớp con của {@code DocumentEntity} không khai phương thức tên {@code markSubmitted}, {@code markApproved},
     * {@code markReturnedToDraft}, {@code markPosted} hay {@code requireDraft} (ghi đè hay nạp chồng). Các hàm này không
     * {@code final} vì proxy lười của Hibernate không chặn được hàm {@code final}; một hàm trùng tên ở lớp con vẫn lách qua
     * kiểm tra trạng thái của lớp nền (ví dụ ghi đè {@code requireDraft} thành hàm rỗng thì sửa được chứng từ đã duyệt), nên
     * quy tắc này chặn ngay lúc build.
     */
    public static final ArchRule DOCUMENT_ENTITY_SUBCLASSES_DO_NOT_SHADOW_LIFECYCLE = noMethods()
            .that()
            .areDeclaredInClassesThat(
                    assignableTo(DocumentEntity.class).and(DescribedPredicate.not(equivalentTo(DocumentEntity.class))))
            .should()
            .haveNameMatching(String.join("|", DOCUMENT_BASE_METHODS))
            .because("lớp con khai hàm trùng tên mark…/requireDraft lách qua kiểm tra trạng thái của DocumentEntity"
                    + " (mục 12.2, ADR 0017)")
            .allowEmptyShould(true);

    /**
     * Thực thể có {@code @ManyToOne} tới một thực thể kế thừa {@code DocumentEntity} (dòng con của chứng từ) phải khai
     * {@code DocumentLine}. Lịch sử "ai đã sửa chứng từ" ({@code plt.document_event}, ADR 0022) ghi dòng {@code EDIT} khi
     * một dòng con được thêm, sửa hay xóa, và chỉ nhận ra dòng con qua giao diện đánh dấu này; thiếu nó thì người sửa dòng
     * không bị tính là người đã sửa chứng từ và lọt qua kiểm tra tách nhiệm của người duyệt.
     */
    public static final ArchRule DOCUMENT_LINES_DECLARE_DOCUMENT_LINE = classes()
            .should(declareDocumentLineWhenPointingAtDocument())
            .because(
                    "dòng con của chứng từ không khai DocumentLine thì việc sửa nó không vào lịch sử, người đã sửa dòng"
                            + " vẫn duyệt được chứng từ (mục 10.3, ADR 0022)")
            .allowEmptyShould(true);

    /**
     * Cài đặt {@code DocumentPostingTarget} phải gọi {@code PlatformApi.notifyChange}: ghi sổ do worker làm sau khi duyệt, không báo thì
     * trang đang mở đứng mãi ở "Đã duyệt".
     */
    public static final ArchRule POSTING_TARGETS_NOTIFY_CHANGE = classes()
            .that()
            .areAssignableTo(DocumentPostingTarget.class)
            .and()
            .areNotInterfaces()
            .should()
            .callMethodWhere(JavaCall.Predicates.target(HasName.Predicates.name("notifyChange"))
                    .and(JavaCall.Predicates.target(
                            HasOwner.Predicates.With.<JavaClass>owner(assignableTo(PlatformApi.class)))))
            .because("chứng từ sang POSTED ở worker; thiếu notifyChange thì giao diện không biết để tải lại (ADR 0033)")
            .allowEmptyShould(true);

    /** Mọi gói đều khai báo không-null mặc định. */
    public static final ArchRule EVERY_PACKAGE_NULL_MARKED = classes()
            .should(resideInNullMarkedPackage())
            .because(
                    "mọi gói có @NullMarked: đó là khai báo JSpecify cho IDE và công cụ, còn NullAway chặn null lúc build"
                            + " theo AnnotatedPackages=vn.mep chứ không đọc @NullMarked (ADR 0009;"
                            + " rules/java-backend.md, mục Null); gói mới cần package-info.java")
            .allowEmptyShould(true);

    /**
     * Controller không trả kiểu làm Spring MVC chuyển việc sang luồng khác: {@code Callable} (kể cả
     * {@code WebAsyncTask}), {@code DeferredResult}, {@code CompletionStage} và kiểu con (như {@code CompletableFuture}),
     * {@code StreamingResponseBody}, {@code ResponseBodyEmitter} và kiểu con (như {@code SseEmitter}); cũng không trả
     * {@code ResponseEntity} (hay {@code HttpEntity}) có tham số kiểu là một trong số đó. Xét mọi phương thức của lớp,
     * kể cả phương thức thừa hưởng, trừ phương thức synthetic (lambda, bridge).
     * <p>
     * Các kiểu trả về reactive ({@code Mono}, {@code Flux}, {@code Flow.Publisher}) chưa được liệt kê vì lõi không có
     * thư viện reactive; thêm thư viện đó thì thêm kiểu vào đây.
     */
    public static final ArchRule NO_ASYNC_REQUEST_HANDLING = classes()
            .that()
            .areMetaAnnotatedWith(Controller.class)
            .should(haveNoAsyncHandlerMethod())
            .because("TenantContextFilter chỉ bọc lần dispatch đầu của request: phần chạy bất đồng bộ không có"
                    + " TenantContext nên truy cập bảng có RLS thấy 0 dòng mà không báo lỗi (lệch spec số 4,"
                    + " ADR 0014); xuất file làm đồng bộ, cho tới khi có cách truyền tenant sang luồng async")
            .allowEmptyShould(true);

    /**
     * Controller không nhận {@code Pageable} hay {@code Sort} của Spring Data (kể cả kiểu con như {@code PageRequest}) ở
     * tham số phương thức nào, kể cả phương thức thừa hưởng, trừ phương thức synthetic. Danh sách phân trang nhận
     * {@code PageQuery} kèm {@code @SortableBy}.
     */
    public static final ArchRule NO_SPRING_DATA_PAGING_IN_CONTROLLERS = classes()
            .that()
            .areMetaAnnotatedWith(Controller.class)
            .should(haveNoSpringDataPagingParameter())
            .because(
                    "Pageable của Spring Data nhận sort theo mọi thuộc tính, kể cả thuộc tính lồng: client dò được thứ tự"
                            + " theo thuộc tính không được phép xem (sort oracle) và thuộc tính lạ ra 500; dùng PageQuery +"
                            + " @SortableBy để chỉ nhận thuộc tính trong danh sách cho phép (ADR 0014)")
            .allowEmptyShould(true);

    /** Toàn bộ quy tắc, theo thứ tự ở bảng trong kế hoạch M1. */
    public static final List<ArchRule> ALL = List.of(
            NO_FLOATING_POINT,
            NO_BIGDECIMAL_FROM_DOUBLE,
            NO_DIVIDE_WITHOUT_SCALE,
            ROUNDING_ONLY_IN_AMOUNTS,
            NO_SYSTEM_CLOCK,
            CONTROLLERS_ONLY_IN_API_PROFILE,
            SCHEDULED_ONLY_IN_WORKER_PROFILE,
            SCHEDULED_ONLY_IN_PLATFORM,
            SCHEDULED_CRON_HAS_ZONE,
            CONTROLLERS_DO_NOT_USE_REPOSITORIES,
            NO_FIELD_INJECTION,
            TENANT_NOT_FROM_REQUEST,
            TENANT_SCOPE_ONLY_IN_ENTRY_POINTS,
            DOCUMENT_TRANSITIONS_ONLY_VIA_LIFECYCLE,
            DOCUMENT_ENTITY_SUBCLASSES_DO_NOT_SHADOW_LIFECYCLE,
            DOCUMENT_LINES_DECLARE_DOCUMENT_LINE,
            POSTING_TARGETS_NOTIFY_CHANGE,
            EVERY_PACKAGE_NULL_MARKED,
            NO_ASYNC_REQUEST_HANDLING,
            NO_SPRING_DATA_PAGING_IN_CONTROLLERS);

    /** Lớp không có lịch {@code @Scheduled} nào mang {@code cron} mà thiếu {@code zone}, xem {@link #SCHEDULED_CRON_HAS_ZONE}. */
    private static ArchCondition<JavaClass> haveZoneOnEveryCronSchedule() {
        return new ArchCondition<>("khai zone cho mọi lịch @Scheduled có cron") {
            @Override
            public void check(JavaClass javaClass, ConditionEvents events) {
                for (JavaMethod method : javaClass.getMethods()) {
                    List<JavaAnnotation<?>> schedules = new ArrayList<>();
                    Set<String> visited = new HashSet<>();
                    for (JavaAnnotation<?> annotation : method.getAnnotations()) {
                        collectSchedules(annotation, schedules, visited);
                    }
                    for (JavaAnnotation<?> schedule : schedules) {
                        if (!stringValue(schedule, "cron").isBlank()
                                && stringValue(schedule, "zone").isBlank()) {
                            events.add(SimpleConditionEvent.violated(
                                    method,
                                    method.getFullName() + " có @Scheduled(cron = \"" + stringValue(schedule, "cron")
                                            + "\") nhưng không khai zone"));
                        }
                    }
                }
            }
        };
    }

    /**
     * Gom mọi {@code @Scheduled} mà {@code annotation} đem lại: chính nó, từng phần tử của {@code @Schedules}, hoặc nằm
     * trong meta-annotation (đi sâu, bỏ qua annotation của {@code java.lang.annotation} và kiểu đã đi qua).
     */
    private static void collectSchedules(
            JavaAnnotation<?> annotation, List<JavaAnnotation<?>> found, Set<String> visited) {
        String type = annotation.getRawType().getName();
        if (type.equals(Scheduled.class.getName())) {
            found.add(annotation);
        } else if (type.equals(Schedules.class.getName())) {
            annotation.get("value").ifPresent(value -> {
                for (Object element : (Object[]) value) {
                    collectSchedules((JavaAnnotation<?>) element, found, visited);
                }
            });
        } else if (!type.startsWith("java.lang.annotation.") && visited.add(type)) {
            for (JavaAnnotation<?> meta : annotation.getRawType().getAnnotations()) {
                collectSchedules(meta, found, visited);
            }
        }
    }

    /** Giá trị chuỗi của một thuộc tính annotation; rỗng khi không khai (mặc định của {@code @Scheduled} là chuỗi rỗng). */
    private static String stringValue(JavaAnnotation<?> annotation, String property) {
        return annotation.get(property).map(Object::toString).orElse("");
    }

    /** Lớp không có phương thức nào (kể cả thừa hưởng) nhận tham số {@code Pageable} hoặc {@code Sort} của Spring Data. */
    private static ArchCondition<JavaClass> haveNoSpringDataPagingParameter() {
        return new ArchCondition<>("không có phương thức nhận Pageable hoặc Sort của Spring Data") {
            @Override
            public void check(JavaClass javaClass, ConditionEvents events) {
                for (JavaMethod method : javaClass.getAllMethods()) {
                    if (method.getModifiers().contains(JavaModifier.SYNTHETIC)) {
                        continue;
                    }
                    for (JavaClass parameterType : method.getRawParameterTypes()) {
                        if (SPRING_DATA_PAGING_TYPE.test(parameterType)) {
                            events.add(SimpleConditionEvent.violated(
                                    method,
                                    method.getFullName() + " nhận tham số " + parameterType.getName()
                                            + ", dùng PageQuery + @SortableBy"));
                        }
                    }
                }
            }
        };
    }

    /** Lớp có {@code @ManyToOne} tới thực thể chứng từ thì phải là {@code DocumentLine}, xem {@link #DOCUMENT_LINES_DECLARE_DOCUMENT_LINE}. */
    private static ArchCondition<JavaClass> declareDocumentLineWhenPointingAtDocument() {
        return new ArchCondition<>("khai DocumentLine khi có @ManyToOne tới một chứng từ") {
            @Override
            public void check(JavaClass javaClass, ConditionEvents events) {
                if (javaClass.isAssignableTo(DocumentLine.class)) {
                    return;
                }
                for (JavaField field : javaClass.getAllFields()) {
                    if ((field.isAnnotatedWith(ManyToOne.class) || field.isAnnotatedWith(OneToOne.class))
                            && field.getRawType().isAssignableTo(DocumentEntity.class)) {
                        events.add(SimpleConditionEvent.violated(
                                field,
                                field.getFullName() + " trỏ tới chứng từ "
                                        + field.getRawType().getName() + " nhưng " + javaClass.getName()
                                        + " không khai DocumentLine"));
                    }
                }
            }
        };
    }

    /** Lớp không có phương thức nào (kể cả thừa hưởng) trả về kiểu bất đồng bộ, xem {@link #returnsAsyncResult}. */
    private static ArchCondition<JavaClass> haveNoAsyncHandlerMethod() {
        return new ArchCondition<>("không có phương thức trả về kiểu bất đồng bộ") {
            @Override
            public void check(JavaClass javaClass, ConditionEvents events) {
                for (JavaMethod method : javaClass.getAllMethods()) {
                    if (!method.getModifiers().contains(JavaModifier.SYNTHETIC) && returnsAsyncResult(method)) {
                        events.add(SimpleConditionEvent.violated(
                                method,
                                method.getFullName() + " trả về "
                                        + method.getReturnType().getName()
                                        + ", Spring MVC sẽ chạy nó ở luồng khác không có TenantContext"));
                    }
                }
            }
        };
    }

    /**
     * Kiểu trả về là kiểu bất đồng bộ, hoặc là {@code HttpEntity} ({@code ResponseEntity} là kiểu con) có tham số kiểu
     * là kiểu bất đồng bộ. Tham số kiểu dạng wildcard ({@code ? extends StreamingResponseBody}) xét theo cận trên.
     */
    private static boolean returnsAsyncResult(JavaMethod method) {
        if (ASYNC_RESULT_TYPE.test(method.getRawReturnType())) {
            return true;
        }
        return method.getRawReturnType().isAssignableTo(HttpEntity.class)
                && method.getReturnType() instanceof JavaParameterizedType parameterized
                && parameterized.getActualTypeArguments().stream()
                        .map(JavaType::toErasure)
                        .anyMatch(ASYNC_RESULT_TYPE);
    }

    /**
     * Kiểu có dính số thực: chính nó, phần tử cơ sở của mảng, hoặc một kiểu nào trong tham số kiểu (kể cả cận của
     * wildcard và type variable). {@code getAllInvolvedRawTypes} bỏ qua mảng của kiểu nguyên thủy
     * ({@code double[]} chỉ cho ra chính {@code double[]}) nên mỗi kiểu thô còn phải lấy thành phần cơ sở.
     */
    private static boolean involvesFloatingPoint(JavaType type) {
        return type.getAllInvolvedRawTypes().stream()
                .map(JavaClass::getBaseComponentType)
                .anyMatch(FLOATING_POINT_TYPE);
    }

    /** Field có kiểu dính số thực (đặt sau {@code no...should} nên bắt vi phạm), xem {@link #involvesFloatingPoint}. */
    private static ArchCondition<JavaField> haveFloatingPointInType() {
        return new ArchCondition<>("có kiểu double/float, kể cả mảng và tham số kiểu") {
            @Override
            public void check(JavaField field, ConditionEvents events) {
                events.add(new SimpleConditionEvent(
                        field,
                        involvesFloatingPoint(field.getType()),
                        field.getDescription() + " có kiểu liên quan tới double/float"));
            }
        };
    }

    /**
     * Method/constructor có tham số hoặc kiểu trả về dính số thực (đặt sau {@code no...should} nên bắt vi phạm), xem
     * {@link #involvesFloatingPoint}.
     */
    private static ArchCondition<JavaCodeUnit> haveFloatingPointInSignature() {
        return new ArchCondition<>("có tham số hoặc kiểu trả về double/float, kể cả mảng và tham số kiểu") {
            @Override
            public void check(JavaCodeUnit codeUnit, ConditionEvents events) {
                boolean floatingPoint = Stream.concat(
                                codeUnit.getParameterTypes().stream(), Stream.of(codeUnit.getReturnType()))
                        .anyMatch(MepArchitectureRules::involvesFloatingPoint);
                events.add(new SimpleConditionEvent(
                        codeUnit,
                        floatingPoint,
                        codeUnit.getDescription() + " có tham số hoặc kiểu trả về liên quan tới double/float"));
            }
        };
    }

    /*
     * Các predicate dưới đây xét JavaAccess chứ không chỉ JavaMethodCall: ArchUnit nạp tham chiếu method
     * (LocalDate::now, BigDecimal::doubleValue, orElseGet(LocalDate::now)) thành JavaMethodReference, và
     * callMethod/callMethodWhere không thấy loại này. accessTargetWhere duyệt getAccessesFromSelf() nên thấy cả
     * lời gọi lẫn tham chiếu (và tham chiếu constructor BigDecimal::new).
     */

    /** Truy cập (gọi hoặc tham chiếu) {@code BigDecimal.doubleValue()} hoặc {@code floatValue()}. */
    private static DescribedPredicate<JavaAccess<?>> bigDecimalToFloatingPoint() {
        return DescribedPredicate.describe(
                "gọi hoặc tham chiếu BigDecimal.doubleValue()/floatValue()",
                access -> isCodeUnitAccess(access)
                        && access.getTargetOwner().isEquivalentTo(BigDecimal.class)
                        && Set.of("doubleValue", "floatValue")
                                .contains(access.getTarget().getName()));
    }

    /**
     * Truy cập constructor hoặc {@code valueOf} của BigDecimal có tham số <b>đầu tiên</b> là {@code double}, kể cả
     * dạng tham chiếu. Xét tham số đầu chứ không xét cả danh sách: {@code BigDecimal(double, MathContext)} mang cùng
     * sai số nhị phân với {@code BigDecimal(double)}, còn {@code valueOf(long)} và {@code valueOf(long, int)} hợp lệ.
     */
    private static DescribedPredicate<JavaAccess<?>> bigDecimalFromDouble() {
        return DescribedPredicate.describe(
                "gọi hoặc tham chiếu BigDecimal(double, ...)/BigDecimal.valueOf(double)",
                access -> isCodeUnitAccess(access)
                        && access.getTargetOwner().isEquivalentTo(BigDecimal.class)
                        && Set.of("<init>", "valueOf")
                                .contains(access.getTarget().getName())
                        && parameterTypeNames(access).stream()
                                .findFirst()
                                .filter("double"::equals)
                                .isPresent());
    }

    /** Truy cập {@code BigDecimal.divide} ở dạng khác {@code (BigDecimal, int, RoundingMode)}. */
    private static DescribedPredicate<JavaAccess<?>> divideOtherThanScaleAndRoundingMode() {
        List<String> allowed = List.of(BigDecimal.class.getName(), "int", RoundingMode.class.getName());
        return DescribedPredicate.describe(
                "BigDecimal.divide không phải dạng (BigDecimal, int, RoundingMode)",
                access -> isCodeUnitAccess(access)
                        && access.getTargetOwner().isEquivalentTo(BigDecimal.class)
                        && access.getTarget().getName().equals("divide")
                        && !parameterTypeNames(access).equals(allowed));
    }

    /**
     * Truy cập (gọi hoặc tham chiếu) method hay constructor của {@code BigDecimal} làm tròn: có tham số
     * {@link RoundingMode} hoặc {@link MathContext}, hoặc là dạng cũ làm tròn bằng hằng {@code int}
     * ({@code setScale(int, int)}, {@code divide} có nhiều hơn một tham số mà không có {@code RoundingMode}).
     * {@code divide(BigDecimal)} không làm tròn và do {@link #NO_DIVIDE_WITHOUT_SCALE} lo.
     */
    private static DescribedPredicate<JavaAccess<?>> bigDecimalRounding() {
        Set<String> roundingTypes = Set.of(RoundingMode.class.getName(), MathContext.class.getName());
        return DescribedPredicate.describe(
                "làm tròn BigDecimal: có tham số RoundingMode/MathContext, hoặc setScale(int, int)/divide(BigDecimal, int[, int])",
                access -> {
                    if (!isCodeUnitAccess(access) || !access.getTargetOwner().isEquivalentTo(BigDecimal.class)) {
                        return false;
                    }
                    List<String> parameters = parameterTypeNames(access);
                    String name = access.getTarget().getName();
                    return parameters.stream().anyMatch(roundingTypes::contains)
                            || (name.equals("setScale") && parameters.size() == 2)
                            || (name.equals("divide") && parameters.size() > 1);
                });
    }

    /** Truy cập {@code now(...)} của kiểu java.time mà không truyền {@link Clock}, kể cả {@code LocalDate::now}. */
    private static DescribedPredicate<JavaAccess<?>> nowWithoutClock() {
        return DescribedPredicate.describe(
                "java.time.*.now(...) không có tham số Clock",
                access -> isCodeUnitAccess(access)
                        && TIME_TYPES_WITH_NOW.contains(access.getTargetOwner().getName())
                        && access.getTarget().getName().equals("now")
                        && !parameterTypeNames(access).contains(Clock.class.getName()));
    }

    /** Truy cập {@code System.currentTimeMillis()}, kể cả dạng tham chiếu method. */
    private static DescribedPredicate<JavaAccess<?>> currentTimeMillis() {
        return DescribedPredicate.describe(
                "System.currentTimeMillis()",
                access -> isCodeUnitAccess(access)
                        && access.getTargetOwner().isEquivalentTo(System.class)
                        && access.getTarget().getName().equals("currentTimeMillis"));
    }

    /**
     * Truy cập {@code Clock.systemUTC()}, {@code systemDefaultZone()}, {@code system(ZoneId)} hoặc
     * {@code tickMillis/tickSeconds/tickMinutes(ZoneId)} (xem {@link #SYSTEM_CLOCK_FACTORIES}).
     */
    private static DescribedPredicate<JavaAccess<?>> systemClockFactory() {
        return DescribedPredicate.describe(
                "Clock.systemUTC()/systemDefaultZone()/system(ZoneId)/tickMillis(ZoneId)/tickSeconds(ZoneId)/tickMinutes(ZoneId)"
                        + " ngoài lớp @Configuration",
                access -> isCodeUnitAccess(access)
                        && access.getTargetOwner().isEquivalentTo(Clock.class)
                        && SYSTEM_CLOCK_FACTORIES.contains(access.getTarget().getName()));
    }

    /** Truy cập {@code TenantContext.callAs}, {@code runAs} hoặc {@code callWithoutTenant}, kể cả dạng tham chiếu method. */
    private static DescribedPredicate<JavaAccess<?>> tenantScopeSwitch() {
        return DescribedPredicate.describe(
                "TenantContext.callAs(...)/runAs(...)/callWithoutTenant(...)",
                access -> isCodeUnitAccess(access)
                        && access.getTargetOwner().isEquivalentTo(TenantContext.class)
                        && Set.of("callAs", "runAs", "callWithoutTenant")
                                .contains(access.getTarget().getName()));
    }

    /**
     * Truy cập (gọi hoặc tham chiếu) một trong bốn hàm chuyển trạng thái của {@link DocumentEntity}. Xét chủ của đích là kiểu
     * con của {@code DocumentEntity}: bytecode của {@code voucher.markApproved(...)} trỏ vào kiểu khai báo của biến
     * ({@code SampleVoucher}) chứ không phải {@code DocumentEntity}, nên so đúng lớp {@code DocumentEntity} sẽ bỏ sót.
     * {@code DocumentLifecycle.markPosted(...)} không bị bắt vì {@code DocumentLifecycle} không phải kiểu con của nó.
     */
    private static DescribedPredicate<JavaAccess<?>> documentTransition() {
        return DescribedPredicate.describe(
                "DocumentEntity.markSubmitted()/markApproved(...)/markReturnedToDraft()/markPosted(...)",
                access -> isCodeUnitAccess(access)
                        && access.getTargetOwner().isAssignableTo(DocumentEntity.class)
                        && DOCUMENT_TRANSITION_METHODS.contains(
                                access.getTarget().getName()));
    }

    /**
     * Lớp không thuộc phần của một lớp chỉ chạy ở worker: chính nó hay một lớp bao ngoài mà nó "đi theo" (xem
     * {@link #isWorkerOnly}) không có {@code @Profile} gộp đúng là {@code {"worker"}}.
     */
    private static DescribedPredicate<JavaClass> notInWorkerOnlyClass() {
        return DescribedPredicate.describe(
                "không phải lớp @Profile(\"worker\") (hay lớp ẩn danh, lớp cục bộ, lớp lồng không static bên trong một lớp"
                        + " như vậy)",
                javaClass -> !isWorkerOnly(javaClass));
    }

    /**
     * {@code @Profile} gộp của lớp có <b>đúng</b> một giá trị {@code "worker"}, hoặc một lớp bao ngoài mà nó đi theo như
     * vậy.
     * <p>
     * Đúng, không phải "chứa": {@code @Profile({"api", "worker"})} cũng chạy ở tiến trình api, nên không được mở phạm vi
     * tenant. Lớp lồng và lớp ẩn danh là lớp riêng trong bytecode, không mang {@code @Profile} của lớp bao ngoài; Spring
     * cũng không đọc nó từ đó. Chỉ lớp <b>chỉ sống nhờ</b> lớp bao ngoài thì đi theo nó: lớp ẩn danh (như {@code Runnable}
     * dựng trong job), lớp cục bộ và lớp lồng không {@code static} (thuộc một đối tượng của lớp bao ngoài). Lớp lồng
     * {@code static} là một lớp độc lập (khai báo chung chỗ nhưng ai cũng dùng được, có thể là bean riêng hay được gọi từ
     * nơi chạy ở api), nên phải tự có {@code @Profile("worker")}.
     */
    private static boolean isWorkerOnly(JavaClass javaClass) {
        for (Optional<JavaClass> current = Optional.of(javaClass);
                current.isPresent();
                current = current.get().getEnclosingClass()) {
            JavaClass candidate = current.get();
            Profile merged = mergedProfile(candidate);
            if (merged != null && Arrays.equals(merged.value(), new String[] {"worker"})) {
                return true;
            }
            if (!followsEnclosingClass(candidate)) {
                return false;
            }
        }
        return false;
    }

    /** Lớp ẩn danh, lớp cục bộ hoặc lớp lồng không {@code static}: chỉ chạy khi lớp bao ngoài chạy. */
    private static boolean followsEnclosingClass(JavaClass javaClass) {
        return javaClass.isAnonymousClass()
                || javaClass.isLocalClass()
                || (javaClass.isMemberClass() && !javaClass.getModifiers().contains(JavaModifier.STATIC));
    }

    /** Field không thuộc {@code record}. */
    private static DescribedPredicate<JavaField> notDeclaredInRecord() {
        return DescribedPredicate.describe(
                "không khai báo trong record", field -> !field.getOwner().isRecord());
    }

    /** Annotation tiêm giá trị vào field, so theo tên (xem {@link #FIELD_INJECTION_ANNOTATIONS}). */
    private static DescribedPredicate<JavaAnnotation<?>> fieldInjectionAnnotation() {
        return DescribedPredicate.describe(
                "@Autowired, @Value, @Inject hoặc @Resource",
                annotation -> FIELD_INJECTION_ANNOTATIONS.contains(
                        annotation.getRawType().getName()));
    }

    /** Đích truy cập là method hoặc constructor (loại trừ truy cập field). */
    private static boolean isCodeUnitAccess(JavaAccess<?> access) {
        return access.getTarget() instanceof AccessTarget.CodeUnitAccessTarget;
    }

    /** Tên kiểu các tham số của method/constructor được truy cập; chỉ gọi sau khi {@link #isCodeUnitAccess}. */
    private static List<String> parameterTypeNames(JavaAccess<?> access) {
        return ((AccessTarget.CodeUnitAccessTarget) access.getTarget())
                .getRawParameterTypes().stream().map(JavaClass::getName).toList();
    }

    /**
     * Lớp có {@code @Profile} (kể cả qua meta-annotation, như {@code @ApiController} ghép sẵn) mà danh sách profile
     * gộp có đúng phần tử {@code profile}. {@code @Profile("!worker")} không đạt: nó không giới hạn ở tiến trình đó.
     * <p>
     * Dùng {@code getMergedAnnotation} chứ không dùng {@code findMergedAnnotation}: {@code @Profile} không có
     * {@code @Inherited} và Spring chỉ đọc nó từ chính lớp (hoặc meta-annotation của lớp), không đọc từ lớp cha hay
     * interface. {@code find...} sẽ tìm cả lớp cha và cho qua một controller thật ra vẫn chạy ở worker.
     */
    private static ArchCondition<JavaClass> haveMergedProfile(String profile) {
        return new ArchCondition<>("có @Profile chứa đúng \"" + profile + "\"") {
            @Override
            public void check(JavaClass javaClass, ConditionEvents events) {
                if (!hasMergedProfile(javaClass, profile)) {
                    Profile merged = mergedProfile(javaClass);
                    String actual = merged == null ? "không có @Profile" : "@Profile" + Arrays.toString(merged.value());
                    events.add(SimpleConditionEvent.violated(
                            javaClass,
                            javaClass.getName() + " phải gắn @Profile(\"" + profile + "\") nhưng " + actual));
                }
            }
        };
    }

    /** {@code @Profile} gộp của lớp (xem {@link #haveMergedProfile}), {@code null} khi lớp không có. */
    private static @Nullable Profile mergedProfile(JavaClass javaClass) {
        return AnnotatedElementUtils.getMergedAnnotation(javaClass.reflect(), Profile.class);
    }

    /** Lớp có {@code @Profile} gộp mà danh sách giá trị có đúng phần tử {@code profile}. */
    private static boolean hasMergedProfile(JavaClass javaClass, String profile) {
        Profile merged = mergedProfile(javaClass);
        return merged != null && Arrays.asList(merged.value()).contains(profile);
    }

    /**
     * Có tham số gắn annotation nhận giá trị từ request mà tên chứa "tenant". Tên là thuộc tính {@code value} hoặc
     * {@code name} của annotation; khi annotation không ghi tên thì Spring lấy tên tham số (build giữ
     * {@code -parameters}), nên đọc tên đó bằng reflection: {@code @PathVariable UUID tenantId} cũng bị bắt.
     */
    private static ArchCondition<JavaCodeUnit> haveTenantBoundFromRequest() {
        return new ArchCondition<>("có tham số nhận tenant từ request") {
            @Override
            public void check(JavaCodeUnit codeUnit, ConditionEvents events) {
                for (JavaParameter parameter : codeUnit.getParameters()) {
                    for (JavaAnnotation<JavaParameter> annotation : parameter.getAnnotations()) {
                        if (REQUEST_BINDING_ANNOTATIONS.contains(
                                        annotation.getRawType().getName())
                                && bindsTenant(codeUnit, parameter, annotation)) {
                            events.add(SimpleConditionEvent.satisfied(
                                    codeUnit,
                                    codeUnit.getDescription() + " nhận tenant từ request qua @"
                                            + annotation.getRawType().getSimpleName() + " ở tham số thứ "
                                            + parameter.getIndex()));
                        }
                    }
                }
            }
        };
    }

    private static boolean bindsTenant(
            JavaCodeUnit codeUnit, JavaParameter parameter, JavaAnnotation<JavaParameter> annotation) {
        List<String> explicitNames = Stream.of("value", "name")
                .flatMap(property -> annotation.get(property).stream())
                .map(Object::toString)
                .filter(name -> !name.isEmpty())
                .toList();
        if (!explicitNames.isEmpty()) {
            return explicitNames.stream().anyMatch(MepArchitectureRules::mentionsTenant);
        }
        return implicitParameterName(codeUnit, parameter)
                .filter(MepArchitectureRules::mentionsTenant)
                .isPresent();
    }

    /** Tên tham số lấy từ bytecode; chỉ gọi khi annotation không ghi tên, và rỗng nếu build không giữ tên tham số. */
    private static Optional<String> implicitParameterName(JavaCodeUnit codeUnit, JavaParameter parameter) {
        Parameter[] parameters = ((Executable) codeUnit.reflect()).getParameters();
        if (parameter.getIndex() >= parameters.length || !parameters[parameter.getIndex()].isNamePresent()) {
            return Optional.empty();
        }
        return Optional.of(parameters[parameter.getIndex()].getName());
    }

    private static boolean mentionsTenant(String name) {
        return name.toLowerCase(Locale.ROOT).contains("tenant");
    }

    /**
     * Gói của lớp có {@code package-info} gắn {@code @NullMarked}.
     * <p>
     * ArchUnit chỉ biết annotation của gói khi {@code package-info.class} nằm trong tập lớp đã nạp. Khi chạy trên
     * code thật ({@code importPackages}) điều đó đúng; nhưng test mẫu chỉ nạp riêng từng lớp mẫu nên
     * {@code JavaPackage} không thấy annotation dù gói có {@code @NullMarked}. Vì vậy nếu ArchUnit không thấy thì
     * hỏi lại bằng reflection ({@code @NullMarked} giữ đến runtime). Gói thật sự thiếu {@code @NullMarked} thì cả hai
     * đường đều không thấy, quy tắc vẫn báo vi phạm.
     */
    private static ArchCondition<JavaClass> resideInNullMarkedPackage() {
        return new ArchCondition<>("nằm trong gói gắn @NullMarked") {
            @Override
            public void check(JavaClass javaClass, ConditionEvents events) {
                boolean marked = javaClass.getPackage().isAnnotatedWith(NullMarked.class)
                        || javaClass.reflect().getPackage().isAnnotationPresent(NullMarked.class);
                if (!marked) {
                    events.add(SimpleConditionEvent.violated(
                            javaClass,
                            javaClass.getName() + " nằm trong gói " + javaClass.getPackageName()
                                    + " chưa gắn @NullMarked ở package-info.java"));
                }
            }
        };
    }
}
