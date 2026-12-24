package vn.mep.quality.internal.inspection;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.masterdata.ItemInfo;
import vn.mep.masterdata.MasterDataApi;
import vn.mep.platform.PlatformApi;
import vn.mep.platform.kernel.Amounts;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.ETags;
import vn.mep.platform.kernel.FieldViolation;
import vn.mep.platform.kernel.TenantContext;
import vn.mep.quality.internal.QualityErrorCode;

/**
 * Tiêu chuẩn kiểm tra theo mặt hàng và khâu (ADR 0055): lập nháp, đưa vào dùng (bản đang dùng trước đó ngừng cùng lúc, nên không có khoảng
 * nào mặt hàng không được kiểm), ngừng dùng. Đưa vào dùng có hiệu lực ngay, kể cả với phiếu nhập đang chờ duyệt.
 */
@Service
public class InspectionPlanService {

    static final String TOPIC = "qms.inspection_plan";

    private final InspectionPlanRepository plans;
    private final MasterDataApi masterData;
    private final PlatformApi platform;
    private final JdbcClient jdbc;

    InspectionPlanService(
            InspectionPlanRepository plans, MasterDataApi masterData, PlatformApi platform, JdbcClient jdbc) {
        this.plans = plans;
        this.masterData = masterData;
        this.platform = platform;
        this.jdbc = jdbc;
    }

    /** Nội dung khi lập hoặc sửa; {@code sampleSize} theo đơn vị cơ sở. */
    public record Content(BigDecimal sampleSize, @Nullable String note, List<Criterion> criteria) {

        public Content {
            criteria = List.copyOf(criteria);
        }
    }

    @PreAuthorize("hasAuthority('quality.inspection-plan:read')")
    @Transactional(readOnly = true)
    public Page<InspectionPlan> page(
            @Nullable UUID itemId, @Nullable InspectionStage stage, @Nullable PlanStatus status, Pageable pageable) {
        return plans.search(itemId, stage, status, pageable);
    }

    @PreAuthorize("hasAuthority('quality.inspection-plan:read')")
    @Transactional(readOnly = true)
    public InspectionPlan get(UUID id) {
        return loaded(plans.findById(id).orElseThrow(() -> notFound(id)));
    }

    /** @throws BusinessException {@code PLAN_INVALID} */
    @PreAuthorize("hasAuthority('quality.inspection-plan:create')")
    @Transactional
    public InspectionPlan create(UUID itemId, InspectionStage stage, Content content) {
        Content checked = checked(itemId, content);
        lock();
        return saved(new InspectionPlan(
                itemId,
                stage,
                plans.lastVersionNo(itemId, stage) + 1,
                checked.sampleSize(),
                checked.note(),
                checked.criteria()));
    }

    /** @throws BusinessException {@code PLAN_INVALID}, {@code PLAN_INVALID_STATE}, {@code CONFLICT} */
    @PreAuthorize("hasAuthority('quality.inspection-plan:update')")
    @Transactional
    public InspectionPlan update(UUID id, long expectedVersion, Content content) {
        InspectionPlan plan = plans.findForLineEdit(id).orElseThrow(() -> notFound(id));
        ETags.requireVersion(plan, expectedVersion + 1);
        plan.requireDraft();
        Content checked = checked(plan.getItemId(), content);
        plan.change(checked.sampleSize(), checked.note(), checked.criteria());
        return saved(plan);
    }

    /** Xóa bản nháp. @throws BusinessException {@code PLAN_INVALID_STATE}, {@code CONFLICT} */
    @PreAuthorize("hasAuthority('quality.inspection-plan:update')")
    @Transactional
    public void delete(UUID id, long expectedVersion) {
        InspectionPlan plan = forUpdate(id, expectedVersion);
        plan.requireDraft();
        plans.delete(plan);
        plans.flush();
        platform.notifyChange(TOPIC, id);
    }

    /**
     * Đưa bản nháp vào dùng thay bản đang dùng.
     *
     * @throws BusinessException {@code PLAN_INVALID}, {@code PLAN_INVALID_STATE}, {@code CONFLICT}
     */
    @PreAuthorize("hasAuthority('quality.inspection-plan:update')")
    @Transactional
    public InspectionPlan activate(UUID id, long expectedVersion) {
        lock();
        InspectionPlan plan = forUpdate(id, expectedVersion);
        plan.requireDraft();
        checked(
                plan.getItemId(),
                new Content(
                        plan.getSampleSize(),
                        plan.getNote(),
                        plan.sortedCriteria().stream()
                                .map(InspectionPlanCriterion::content)
                                .toList()));
        plans.findByItemIdAndStageAndStatus(plan.getItemId(), plan.getStage(), PlanStatus.ACTIVE)
                .ifPresent(previous -> {
                    previous.deactivate();
                    saved(previous);
                });
        plan.activate();
        return saved(plan);
    }

    /** Ngừng dùng: mặt hàng không còn bị kiểm ở khâu này. @throws BusinessException {@code PLAN_INVALID_STATE}, {@code CONFLICT} */
    @PreAuthorize("hasAuthority('quality.inspection-plan:update')")
    @Transactional
    public InspectionPlan deactivate(UUID id, long expectedVersion) {
        lock();
        InspectionPlan plan = forUpdate(id, expectedVersion);
        plan.deactivate();
        return saved(plan);
    }

    private InspectionPlan forUpdate(UUID id, long expectedVersion) {
        InspectionPlan plan = plans.findForUpdate(id).orElseThrow(() -> notFound(id));
        ETags.requireVersion(plan, expectedVersion);
        return plan;
    }

    /** Số phiên bản và "một bản đang dùng" xếp hàng ở khóa advisory theo tenant. */
    private void lock() {
        jdbc.sql("select pg_advisory_xact_lock(hashtext(:resource), hashtext(cast(:tenant as text)))")
                .param("resource", TOPIC)
                .param("tenant", TenantContext.requireTenantId())
                .query(resultSet -> {});
    }

    private InspectionPlan saved(InspectionPlan plan) {
        InspectionPlan saved = plans.saveAndFlush(plan);
        platform.notifyChange(TOPIC, saved.requireId());
        return loaded(saved);
    }

    private Content checked(UUID itemId, Content content) {
        List<FieldViolation> violations = new ArrayList<>();
        ItemInfo item = masterData.item(itemId).orElse(null);
        if (item == null || !item.active() || !item.stocked()) {
            violations.add(new FieldViolation("itemId", "Mặt hàng không có, đã ngừng dùng hoặc không lưu kho."));
        }
        if (content.sampleSize().signum() <= 0 || !fits(content.sampleSize())) {
            violations.add(new FieldViolation("sampleSize", "Cỡ mẫu lớn hơn 0, tối đa bốn chữ số lẻ."));
        }
        if (content.criteria().isEmpty()) {
            violations.add(new FieldViolation("criteria", "Tiêu chuẩn cần ít nhất một chỉ tiêu."));
        }
        List<Criterion> criteria = new ArrayList<>();
        for (int i = 0; i < content.criteria().size(); i++) {
            Criterion criterion = content.criteria().get(i);
            String path = "criteria[" + i + "].";
            BigDecimal lower = criterion.lowerLimit();
            BigDecimal upper = criterion.upperLimit();
            if (criterion.kind() == CriterionKind.PASS_FAIL) {
                if (lower != null || upper != null) {
                    violations.add(new FieldViolation(path + "lowerLimit", "Chỉ tiêu đạt/không đạt không có ngưỡng."));
                }
            } else if (lower == null && upper == null) {
                violations.add(new FieldViolation(
                        path + "lowerLimit", "Chỉ tiêu đo cần ít nhất ngưỡng dưới hoặc ngưỡng trên."));
            } else if ((lower != null && !fits(lower)) || (upper != null && !fits(upper))) {
                violations.add(new FieldViolation(path + "lowerLimit", "Ngưỡng tối đa bốn chữ số lẻ."));
            } else if (lower != null && upper != null && lower.compareTo(upper) > 0) {
                violations.add(new FieldViolation(path + "upperLimit", "Ngưỡng trên không nhỏ hơn ngưỡng dưới."));
            }
            criteria.add(new Criterion(criterion.name().strip(), criterion.kind(), lower, upper));
        }
        if (!violations.isEmpty()) {
            throw new BusinessException(QualityErrorCode.PLAN_INVALID, "Tiêu chuẩn kiểm tra không hợp lệ.", violations);
        }
        return new Content(Amounts.quantity(content.sampleSize()), content.note(), criteria);
    }

    private static boolean fits(BigDecimal value) {
        return value.stripTrailingZeros().scale() <= Amounts.QUANTITY_SCALE;
    }

    private static InspectionPlan loaded(InspectionPlan plan) {
        plan.sortedCriteria();
        return plan;
    }

    private static BusinessException notFound(UUID id) {
        return new BusinessException(CommonErrorCode.NOT_FOUND, "Không tìm thấy tiêu chuẩn kiểm tra " + id);
    }
}
