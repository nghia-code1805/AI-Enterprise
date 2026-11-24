package vn.mep;

import static org.assertj.core.api.Assertions.assertThat;
import static vn.mep.MepArchitectureRules.CONTROLLERS_DO_NOT_USE_REPOSITORIES;
import static vn.mep.MepArchitectureRules.CONTROLLERS_ONLY_IN_API_PROFILE;
import static vn.mep.MepArchitectureRules.EVERY_PACKAGE_NULL_MARKED;
import static vn.mep.MepArchitectureRules.NO_ASYNC_REQUEST_HANDLING;
import static vn.mep.MepArchitectureRules.NO_BIGDECIMAL_FROM_DOUBLE;
import static vn.mep.MepArchitectureRules.NO_DIVIDE_WITHOUT_SCALE;
import static vn.mep.MepArchitectureRules.NO_FIELD_INJECTION;
import static vn.mep.MepArchitectureRules.NO_FLOATING_POINT;
import static vn.mep.MepArchitectureRules.NO_SPRING_DATA_PAGING_IN_CONTROLLERS;
import static vn.mep.MepArchitectureRules.NO_SYSTEM_CLOCK;
import static vn.mep.MepArchitectureRules.SCHEDULED_ONLY_IN_WORKER_PROFILE;
import static vn.mep.MepArchitectureRules.TENANT_NOT_FROM_REQUEST;
import static vn.mep.MepArchitectureRules.TENANT_SCOPE_ONLY_IN_ENTRY_POINTS;

import archfixtures.ArchFixtures.BigDecimalDoubleValueCall;
import archfixtures.ArchFixtures.BigDecimalFromDouble;
import archfixtures.ArchFixtures.BigDecimalFromDoubleWithContext;
import archfixtures.ArchFixtures.BigDecimalFromExactValues;
import archfixtures.ArchFixtures.BigDecimalFromString;
import archfixtures.ArchFixtures.BigDecimalToDoubleReference;
import archfixtures.ArchFixtures.BigDecimalValueOfDouble;
import archfixtures.ArchFixtures.ClockConfiguration;
import archfixtures.ArchFixtures.ComposedApiController;
import archfixtures.ArchFixtures.ComposedClockConfiguration;
import archfixtures.ArchFixtures.ComposedWorkerJobScopingTenant;
import archfixtures.ArchFixtures.ConfigurationUsingCurrentTimeMillis;
import archfixtures.ArchFixtures.ConstructorInjected;
import archfixtures.ArchFixtures.ConstructorValueInjected;
import archfixtures.ArchFixtures.ControllerInApiAndDev;
import archfixtures.ArchFixtures.ControllerInheritingApiProfile;
import archfixtures.ArchFixtures.ControllerInheritingAsyncHandler;
import archfixtures.ArchFixtures.ControllerInheritingPageableHandler;
import archfixtures.ArchFixtures.ControllerNotInWorker;
import archfixtures.ArchFixtures.ControllerReturningCallable;
import archfixtures.ArchFixtures.ControllerReturningCompletableFuture;
import archfixtures.ArchFixtures.ControllerReturningDeferredResult;
import archfixtures.ArchFixtures.ControllerReturningPlainResponseEntity;
import archfixtures.ArchFixtures.ControllerReturningSseEmitter;
import archfixtures.ArchFixtures.ControllerReturningStreamingBody;
import archfixtures.ArchFixtures.ControllerReturningWebAsyncTask;
import archfixtures.ArchFixtures.ControllerTakingPageQuery;
import archfixtures.ArchFixtures.ControllerTakingPageRequest;
import archfixtures.ArchFixtures.ControllerTakingPageable;
import archfixtures.ArchFixtures.ControllerTakingSort;
import archfixtures.ArchFixtures.ControllerUsingComposedRepository;
import archfixtures.ArchFixtures.ControllerUsingJdbcClient;
import archfixtures.ArchFixtures.ControllerUsingJdbcRepository;
import archfixtures.ArchFixtures.ControllerUsingRepository;
import archfixtures.ArchFixtures.ControllerUsingService;
import archfixtures.ArchFixtures.ControllerWithoutProfile;
import archfixtures.ArchFixtures.CurrentTimeMillisUser;
import archfixtures.ArchFixtures.DivideWithScale;
import archfixtures.ArchFixtures.DivideWithoutScale;
import archfixtures.ArchFixtures.FieldInjected;
import archfixtures.ArchFixtures.InjectFieldInjected;
import archfixtures.ArchFixtures.InjectedClockUser;
import archfixtures.ArchFixtures.JobInWorker;
import archfixtures.ArchFixtures.JobWithoutProfile;
import archfixtures.ArchFixtures.LambdaReturningDouble;
import archfixtures.ArchFixtures.MethodReturningDouble;
import archfixtures.ArchFixtures.MethodWithBoxedFloatParameter;
import archfixtures.ArchFixtures.MoneyWithBigDecimal;
import archfixtures.ArchFixtures.MoneyWithDouble;
import archfixtures.ArchFixtures.NanoTimeUser;
import archfixtures.ArchFixtures.NonTenantRequestBindings;
import archfixtures.ArchFixtures.RecordWithValueComponent;
import archfixtures.ArchFixtures.ResourceFieldInjected;
import archfixtures.ArchFixtures.ServiceReturningCompletableFuture;
import archfixtures.ArchFixtures.ServiceTakingPageable;
import archfixtures.ArchFixtures.SystemClockMethodReference;
import archfixtures.ArchFixtures.SystemClockUser;
import archfixtures.ArchFixtures.SystemDefaultZoneClockUser;
import archfixtures.ArchFixtures.SystemUtcClockUser;
import archfixtures.ArchFixtures.SystemZoneClockUser;
import archfixtures.ArchFixtures.TenantFromHeader;
import archfixtures.ArchFixtures.TenantFromImplicitPathVariable;
import archfixtures.ArchFixtures.TenantFromMatrixVariable;
import archfixtures.ArchFixtures.TenantFromRequestParam;
import archfixtures.ArchFixtures.TenantSwitchFromHeaderService;
import archfixtures.ArchFixtures.TenantSwitchInApiProfile;
import archfixtures.ArchFixtures.TenantSwitchMethodReference;
import archfixtures.ArchFixtures.ValueFieldInjected;
import archfixtures.ArchFixtures.WorkerJobScopingTenant;
import archfixtures.marked.MarkedClass;
import archfixtures.unmarked.UnmarkedClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.lang.ArchRule;
import java.util.stream.Stream;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;
import vn.mep.platform.internal.security.fixture.SecurityEntryPointFixture;

/**
 * Chặn build khi code của lõi vi phạm quy tắc kỹ thuật bắt buộc của dự án ({@link MepArchitectureRules}):
 * tiền không dùng số thực, giờ lấy từ {@code Clock}, controller/job gắn đúng profile, tenant không đến từ
 * request và chỉ filter bảo mật hay job worker mới mở phạm vi tenant, controller không trả kiểu bất đồng bộ và không
 * nhận {@code Pageable}/{@code Sort} của Spring Data, mọi gói đều {@code @NullMarked}.
 * <p>
 * Có hai nhóm test. {@link #productionCodeFollowsEveryRule()} chạy từng quy tắc trên code thật ({@code vn.mep},
 * không tính test). Các test còn lại chạy quy tắc trên lớp mẫu trong {@code archfixtures}: mỗi quy tắc có một
 * mẫu vi phạm và một mẫu hợp lệ, nên quy tắc viết sai (bắt thiếu hoặc bắt nhầm) sẽ lộ ra ở đây, không phải đợi
 * đến khi có code thật để phát hiện.
 */
class ArchitectureRulesTest {

    private static final JavaClasses PRODUCTION = new ClassFileImporter()
            .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
            .importPackages("vn.mep");

    @TestFactory
    Stream<DynamicTest> productionCodeFollowsEveryRule() {
        return MepArchitectureRules.ALL.stream()
                .map(rule -> DynamicTest.dynamicTest(rule.getDescription(), () -> rule.check(PRODUCTION)));
    }

    @Test
    void floatingPointFieldIsRejected() {
        assertThat(violates(NO_FLOATING_POINT, MoneyWithDouble.class)).isTrue();
    }

    @Test
    void bigDecimalFieldIsAccepted() {
        assertThat(violates(NO_FLOATING_POINT, MoneyWithBigDecimal.class)).isFalse();
    }

    @Test
    void floatingPointRuleIgnoresSyntheticLambdaMethods() {
        assertThat(violates(NO_FLOATING_POINT, LambdaReturningDouble.class)).isFalse();
    }

    @Test
    void bigDecimalDoubleValueMethodReferenceIsRejected() {
        assertThat(violates(NO_FLOATING_POINT, BigDecimalToDoubleReference.class))
                .isTrue();
    }

    @Test
    void floatingPointReturnTypeIsRejected() {
        assertThat(violates(NO_FLOATING_POINT, MethodReturningDouble.class)).isTrue();
    }

    @Test
    void boxedFloatParameterIsRejected() {
        assertThat(violates(NO_FLOATING_POINT, MethodWithBoxedFloatParameter.class))
                .isTrue();
    }

    @Test
    void bigDecimalDoubleValueCallIsRejected() {
        assertThat(violates(NO_FLOATING_POINT, BigDecimalDoubleValueCall.class)).isTrue();
    }

    @Test
    void bigDecimalFromDoubleIsRejected() {
        assertThat(violates(NO_BIGDECIMAL_FROM_DOUBLE, BigDecimalFromDouble.class))
                .isTrue();
    }

    @Test
    void bigDecimalFromDoubleWithMathContextIsRejected() {
        assertThat(violates(NO_BIGDECIMAL_FROM_DOUBLE, BigDecimalFromDoubleWithContext.class))
                .isTrue();
    }

    @Test
    void bigDecimalValueOfDoubleIsRejected() {
        assertThat(violates(NO_BIGDECIMAL_FROM_DOUBLE, BigDecimalValueOfDouble.class))
                .isTrue();
    }

    @Test
    void bigDecimalFromExactValuesIsAccepted() {
        assertThat(violates(NO_BIGDECIMAL_FROM_DOUBLE, BigDecimalFromExactValues.class))
                .isFalse();
    }

    @Test
    void bigDecimalFromStringIsAccepted() {
        assertThat(violates(NO_BIGDECIMAL_FROM_DOUBLE, BigDecimalFromString.class))
                .isFalse();
    }

    @Test
    void divideWithoutScaleIsRejected() {
        assertThat(violates(NO_DIVIDE_WITHOUT_SCALE, DivideWithoutScale.class)).isTrue();
    }

    @Test
    void divideWithScaleAndRoundingIsAccepted() {
        assertThat(violates(NO_DIVIDE_WITHOUT_SCALE, DivideWithScale.class)).isFalse();
    }

    @Test
    void systemClockIsRejected() {
        assertThat(violates(NO_SYSTEM_CLOCK, SystemClockUser.class)).isTrue();
    }

    @Test
    void systemClockMethodReferenceIsRejected() {
        assertThat(violates(NO_SYSTEM_CLOCK, SystemClockMethodReference.class)).isTrue();
    }

    @Test
    void injectedClockIsAccepted() {
        assertThat(violates(NO_SYSTEM_CLOCK, InjectedClockUser.class)).isFalse();
    }

    @Test
    void currentTimeMillisIsRejected() {
        assertThat(violates(NO_SYSTEM_CLOCK, CurrentTimeMillisUser.class)).isTrue();
    }

    @Test
    void currentTimeMillisIsRejectedEvenInConfigurationClass() {
        assertThat(violates(NO_SYSTEM_CLOCK, ConfigurationUsingCurrentTimeMillis.class))
                .isTrue();
    }

    @Test
    void systemUtcClockOutsideConfigurationIsRejected() {
        assertThat(violates(NO_SYSTEM_CLOCK, SystemUtcClockUser.class)).isTrue();
    }

    @Test
    void systemDefaultZoneClockOutsideConfigurationIsRejected() {
        assertThat(violates(NO_SYSTEM_CLOCK, SystemDefaultZoneClockUser.class)).isTrue();
    }

    @Test
    void systemClockWithZoneOutsideConfigurationIsRejected() {
        assertThat(violates(NO_SYSTEM_CLOCK, SystemZoneClockUser.class)).isTrue();
    }

    @Test
    void systemClockInConfigurationClassIsAccepted() {
        assertThat(violates(NO_SYSTEM_CLOCK, ClockConfiguration.class)).isFalse();
    }

    @Test
    void systemClockInComposedConfigurationClassIsAccepted() {
        assertThat(violates(NO_SYSTEM_CLOCK, ComposedClockConfiguration.class)).isFalse();
    }

    @Test
    void nanoTimeIsAccepted() {
        assertThat(violates(NO_SYSTEM_CLOCK, NanoTimeUser.class)).isFalse();
    }

    @Test
    void controllerWithoutProfileIsRejected() {
        assertThat(violates(CONTROLLERS_ONLY_IN_API_PROFILE, ControllerWithoutProfile.class))
                .isTrue();
    }

    @Test
    void controllerWithNegatedWorkerProfileIsRejected() {
        assertThat(violates(CONTROLLERS_ONLY_IN_API_PROFILE, ControllerNotInWorker.class))
                .isTrue();
    }

    @Test
    void controllerWithApiAmongProfilesIsAccepted() {
        assertThat(violates(CONTROLLERS_ONLY_IN_API_PROFILE, ControllerInApiAndDev.class))
                .isFalse();
    }

    @Test
    void controllerWithComposedApiAnnotationIsAccepted() {
        assertThat(violates(CONTROLLERS_ONLY_IN_API_PROFILE, ComposedApiController.class))
                .isFalse();
    }

    @Test
    void controllerInheritingProfileFromSuperclassIsRejected() {
        assertThat(violates(CONTROLLERS_ONLY_IN_API_PROFILE, ControllerInheritingApiProfile.class))
                .isTrue();
    }

    @Test
    void scheduledJobWithoutWorkerProfileIsRejected() {
        assertThat(violates(SCHEDULED_ONLY_IN_WORKER_PROFILE, JobWithoutProfile.class))
                .isTrue();
    }

    @Test
    void scheduledJobInWorkerProfileIsAccepted() {
        assertThat(violates(SCHEDULED_ONLY_IN_WORKER_PROFILE, JobInWorker.class))
                .isFalse();
    }

    @Test
    void controllerUsingRepositoryIsRejected() {
        assertThat(violates(CONTROLLERS_DO_NOT_USE_REPOSITORIES, ControllerUsingRepository.class))
                .isTrue();
    }

    @Test
    void controllerUsingServiceIsAccepted() {
        assertThat(violates(CONTROLLERS_DO_NOT_USE_REPOSITORIES, ControllerUsingService.class))
                .isFalse();
    }

    @Test
    void controllerUsingCustomRepositoryWithJdbcClientIsRejected() {
        assertThat(violates(CONTROLLERS_DO_NOT_USE_REPOSITORIES, ControllerUsingJdbcRepository.class))
                .isTrue();
    }

    @Test
    void controllerUsingComposedRepositoryAnnotationIsRejected() {
        assertThat(violates(CONTROLLERS_DO_NOT_USE_REPOSITORIES, ControllerUsingComposedRepository.class))
                .isTrue();
    }

    @Test
    void controllerUsingJdbcClientDirectlyIsRejected() {
        assertThat(violates(CONTROLLERS_DO_NOT_USE_REPOSITORIES, ControllerUsingJdbcClient.class))
                .isTrue();
    }

    @Test
    void controllerReturningCallableIsRejected() {
        assertThat(violates(NO_ASYNC_REQUEST_HANDLING, ControllerReturningCallable.class))
                .isTrue();
    }

    @Test
    void controllerReturningStreamingResponseBodyInResponseEntityIsRejected() {
        assertThat(violates(NO_ASYNC_REQUEST_HANDLING, ControllerReturningStreamingBody.class))
                .isTrue();
    }

    @Test
    void controllerReturningCompletionStageIsRejected() {
        assertThat(violates(NO_ASYNC_REQUEST_HANDLING, ControllerReturningCompletableFuture.class))
                .isTrue();
    }

    @Test
    void controllerReturningDeferredResultIsRejected() {
        assertThat(violates(NO_ASYNC_REQUEST_HANDLING, ControllerReturningDeferredResult.class))
                .isTrue();
    }

    @Test
    void controllerReturningWebAsyncTaskIsRejected() {
        assertThat(violates(NO_ASYNC_REQUEST_HANDLING, ControllerReturningWebAsyncTask.class))
                .isTrue();
    }

    @Test
    void controllerReturningSseEmitterIsRejected() {
        assertThat(violates(NO_ASYNC_REQUEST_HANDLING, ControllerReturningSseEmitter.class))
                .isTrue();
    }

    @Test
    void controllerInheritingAsyncHandlerIsRejected() {
        assertThat(violates(NO_ASYNC_REQUEST_HANDLING, ControllerInheritingAsyncHandler.class))
                .isTrue();
    }

    @Test
    void controllerReturningPlainResponseEntityIsAccepted() {
        assertThat(violates(NO_ASYNC_REQUEST_HANDLING, ControllerReturningPlainResponseEntity.class))
                .isFalse();
    }

    @Test
    void asyncReturnTypeInNonControllerIsAccepted() {
        assertThat(violates(NO_ASYNC_REQUEST_HANDLING, ServiceReturningCompletableFuture.class))
                .isFalse();
    }

    @Test
    void controllerTakingSpringDataPageableIsRejected() {
        assertThat(violates(NO_SPRING_DATA_PAGING_IN_CONTROLLERS, ControllerTakingPageable.class))
                .isTrue();
    }

    @Test
    void controllerTakingSpringDataSortIsRejected() {
        assertThat(violates(NO_SPRING_DATA_PAGING_IN_CONTROLLERS, ControllerTakingSort.class))
                .isTrue();
    }

    @Test
    void controllerTakingPageableSubtypeIsRejected() {
        assertThat(violates(NO_SPRING_DATA_PAGING_IN_CONTROLLERS, ControllerTakingPageRequest.class))
                .isTrue();
    }

    @Test
    void controllerInheritingPageableHandlerIsRejected() {
        assertThat(violates(NO_SPRING_DATA_PAGING_IN_CONTROLLERS, ControllerInheritingPageableHandler.class))
                .isTrue();
    }

    @Test
    void controllerTakingPageQueryIsAccepted() {
        assertThat(violates(NO_SPRING_DATA_PAGING_IN_CONTROLLERS, ControllerTakingPageQuery.class))
                .isFalse();
    }

    @Test
    void springDataPagingInNonControllerIsAccepted() {
        assertThat(violates(NO_SPRING_DATA_PAGING_IN_CONTROLLERS, ServiceTakingPageable.class))
                .isFalse();
    }

    @Test
    void fieldInjectionIsRejected() {
        assertThat(violates(NO_FIELD_INJECTION, FieldInjected.class)).isTrue();
    }

    @Test
    void constructorInjectionIsAccepted() {
        assertThat(violates(NO_FIELD_INJECTION, ConstructorInjected.class)).isFalse();
    }

    @Test
    void valueFieldIsRejected() {
        assertThat(violates(NO_FIELD_INJECTION, ValueFieldInjected.class)).isTrue();
    }

    @Test
    void injectFieldIsRejected() {
        assertThat(violates(NO_FIELD_INJECTION, InjectFieldInjected.class)).isTrue();
    }

    @Test
    void resourceFieldIsRejected() {
        assertThat(violates(NO_FIELD_INJECTION, ResourceFieldInjected.class)).isTrue();
    }

    @Test
    void valueOnRecordComponentIsAccepted() {
        assertThat(violates(NO_FIELD_INJECTION, RecordWithValueComponent.class)).isFalse();
    }

    @Test
    void valueOnConstructorParameterIsAccepted() {
        assertThat(violates(NO_FIELD_INJECTION, ConstructorValueInjected.class)).isFalse();
    }

    @Test
    void tenantRequestParamIsRejected() {
        assertThat(violates(TENANT_NOT_FROM_REQUEST, TenantFromRequestParam.class))
                .isTrue();
    }

    @Test
    void tenantRequestHeaderIsRejected() {
        assertThat(violates(TENANT_NOT_FROM_REQUEST, TenantFromHeader.class)).isTrue();
    }

    @Test
    void tenantImplicitPathVariableIsRejected() {
        assertThat(violates(TENANT_NOT_FROM_REQUEST, TenantFromImplicitPathVariable.class))
                .isTrue();
    }

    @Test
    void tenantMatrixVariableIsRejected() {
        assertThat(violates(TENANT_NOT_FROM_REQUEST, TenantFromMatrixVariable.class))
                .isTrue();
    }

    @Test
    void nonTenantRequestBindingsAreAccepted() {
        assertThat(violates(TENANT_NOT_FROM_REQUEST, NonTenantRequestBindings.class))
                .isFalse();
    }

    @Test
    void tenantSwitchInServiceIsRejected() {
        assertThat(violates(TENANT_SCOPE_ONLY_IN_ENTRY_POINTS, TenantSwitchFromHeaderService.class))
                .isTrue();
    }

    @Test
    void tenantSwitchByMethodReferenceIsRejected() {
        assertThat(violates(TENANT_SCOPE_ONLY_IN_ENTRY_POINTS, TenantSwitchMethodReference.class))
                .isTrue();
    }

    @Test
    void tenantSwitchInApiProfileIsRejected() {
        assertThat(violates(TENANT_SCOPE_ONLY_IN_ENTRY_POINTS, TenantSwitchInApiProfile.class))
                .isTrue();
    }

    @Test
    void tenantSwitchInWorkerJobIsAccepted() {
        assertThat(violates(TENANT_SCOPE_ONLY_IN_ENTRY_POINTS, WorkerJobScopingTenant.class))
                .isFalse();
    }

    @Test
    void tenantSwitchInComposedWorkerJobIsAccepted() {
        assertThat(violates(TENANT_SCOPE_ONLY_IN_ENTRY_POINTS, ComposedWorkerJobScopingTenant.class))
                .isFalse();
    }

    @Test
    void tenantSwitchInSecurityPackageIsAccepted() {
        assertThat(violates(TENANT_SCOPE_ONLY_IN_ENTRY_POINTS, SecurityEntryPointFixture.class))
                .isFalse();
    }

    @Test
    void classInUnmarkedPackageIsRejected() {
        assertThat(violates(EVERY_PACKAGE_NULL_MARKED, UnmarkedClass.class)).isTrue();
    }

    @Test
    void classInNullMarkedPackageIsAccepted() {
        assertThat(violates(EVERY_PACKAGE_NULL_MARKED, MarkedClass.class)).isFalse();
    }

    private static boolean violates(ArchRule rule, Class<?>... classes) {
        return rule.evaluate(new ClassFileImporter().importClasses(classes)).hasViolation();
    }
}
