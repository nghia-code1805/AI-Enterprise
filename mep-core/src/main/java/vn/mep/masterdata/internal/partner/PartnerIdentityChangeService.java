package vn.mep.masterdata.internal.partner;

import jakarta.persistence.EntityManager;
import java.time.Clock;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.masterdata.internal.MasterDataErrorCode;
import vn.mep.masterdata.internal.MasterDataLocks;
import vn.mep.masterdata.internal.MasterDataNotFound;
import vn.mep.platform.PlatformApi;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.CurrentUser;
import vn.mep.platform.kernel.ETags;
import vn.mep.platform.kernel.FieldViolation;
import vn.mep.platform.kernel.StepUp;

/**
 * Đề nghị sửa tên, mã số thuế của khách hàng, nhà cung cấp đã duyệt (ADR 0069, TK-153, TK-154). Đề nghị cần quyền {@code :update} của loại
 * đối tác, duyệt cần {@code :approve}, khác người đề nghị và đăng nhập hai lớp: đổi tên nhà cung cấp là một đường lừa đảo quen thuộc.
 * <p>
 * Mọi thao tác khóa theo cùng thứ tự: khóa advisory của bảng đối tác (tính duy nhất của mã số thuế), dòng đối tác, rồi dòng đề nghị. Việc lập
 * và duyệt liên kết bù trừ cũng khóa dòng đối tác, nên không ai nối liên kết theo mã số thuế cũ giữa lúc duyệt.
 */
@Service
public class PartnerIdentityChangeService {

    static final String TOPIC = "md.partner_identity_change";

    private static final String ANY_UPDATE_OR_APPROVE =
            "hasAnyAuthority('masterdata.customer:update', 'masterdata.customer:approve',"
                    + " 'masterdata.supplier:update', 'masterdata.supplier:approve')";
    private static final String ANY_UPDATE =
            "hasAnyAuthority('masterdata.customer:update', 'masterdata.supplier:update')";
    private static final String ANY_APPROVE =
            "hasAnyAuthority('masterdata.customer:approve', 'masterdata.supplier:approve')";

    private final PartnerIdentityChangeRepository changes;
    private final CustomerRepository customers;
    private final SupplierRepository suppliers;
    private final CustomerSupplierLinkRepository links;
    private final MasterDataLocks locks;
    private final EntityManager entityManager;
    private final Clock clock;
    private final PlatformApi platform;
    private final StepUp stepUp;

    PartnerIdentityChangeService(
            PartnerIdentityChangeRepository changes,
            CustomerRepository customers,
            SupplierRepository suppliers,
            CustomerSupplierLinkRepository links,
            MasterDataLocks locks,
            EntityManager entityManager,
            Clock clock,
            PlatformApi platform,
            StepUp stepUp) {
        this.changes = changes;
        this.customers = customers;
        this.suppliers = suppliers;
        this.links = links;
        this.locks = locks;
        this.entityManager = entityManager;
        this.clock = clock;
        this.platform = platform;
        this.stepUp = stepUp;
    }

    /** Chỉ đề nghị của loại đối tác mà người xem được sửa hoặc duyệt. */
    @PreAuthorize(ANY_UPDATE_OR_APPROVE)
    @Transactional(readOnly = true)
    public Page<PartnerIdentityChange> page(
            @Nullable IdentityChangeStatus status, @Nullable UUID partnerId, Pageable pageable) {
        return changes.search(
                status, partnerId, visible(PartnerKind.CUSTOMER), visible(PartnerKind.SUPPLIER), pageable);
    }

    @PreAuthorize(ANY_UPDATE_OR_APPROVE)
    @Transactional(readOnly = true)
    public PartnerIdentityChange get(UUID id) {
        PartnerIdentityChange change = changes.findById(id).orElseThrow(() -> notFound(id));
        if (!visible(change.getPartnerKind())) {
            throw notFound(id);
        }
        return change;
    }

    /**
     * Lập đề nghị; đối tác chưa đổi gì.
     *
     * @throws BusinessException {@code VALIDATION} khi không có gì khác, {@code INVALID_STATE} khi đối tác còn nháp hoặc đã hủy,
     *     {@code IDENTITY_CHANGE_PENDING}, {@code TAX_CODE_TAKEN}, {@code IN_USE} khi còn liên kết bù trừ theo mã số thuế cũ
     */
    @PreAuthorize(ANY_UPDATE)
    @Transactional
    public PartnerIdentityChange create(
            PartnerKind kind, UUID partnerId, String name, @Nullable String taxCode, @Nullable String reason) {
        requirePermission(kind, "update");
        String why = CustomerCreditLimitChangeService.requireNote(reason, "reason", "Lý do sửa thông tin");
        Partner partner = lockPartner(kind, partnerId);
        if (partner.getStatus() == PartnerStatus.DRAFT || partner.getStatus() == PartnerStatus.CANCELLED) {
            throw new BusinessException(
                    MasterDataErrorCode.INVALID_STATE,
                    partner.getStatus() == PartnerStatus.DRAFT
                            ? "Bản nháp \"" + partner.getCode() + "\" sửa thẳng được, không cần đề nghị"
                            : "Bản nháp đã hủy không sửa được (" + partner.getCode() + ")");
        }
        if (partner.getName().equals(name) && Objects.equals(partner.getTaxCode(), taxCode)) {
            throw new BusinessException(
                    CommonErrorCode.VALIDATION,
                    "Đề nghị không đổi gì.",
                    List.of(new FieldViolation("name", "Tên và mã số thuế giống hiện tại.")));
        }
        if (changes.existsPending(partnerId)) {
            throw new BusinessException(
                    MasterDataErrorCode.IDENTITY_CHANGE_PENDING,
                    "\"" + partner.getCode() + "\" đã có đề nghị sửa thông tin đang chờ duyệt");
        }
        requireApplicable(kind, partner, taxCode);
        return save(new PartnerIdentityChange(kind, partner, name, taxCode, why));
    }

    /**
     * Duyệt: đổi tên, mã số thuế của đối tác cùng transaction.
     *
     * @throws BusinessException {@code SELF_APPROVAL}, {@code INVALID_STATE}, {@code IDENTITY_CHANGE_STALE}, {@code TAX_CODE_TAKEN},
     *     {@code IN_USE}
     */
    @PreAuthorize(ANY_APPROVE)
    @Transactional
    public PartnerIdentityChange approve(UUID id, long expectedVersion, @Nullable String note) {
        String comment = CustomerCreditLimitChangeService.optionalNote(note);
        PartnerIdentityChange known = requireKnown(id, "approve");
        stepUp.require();
        PartnerKind kind = known.getPartnerKind();
        Partner partner = lockPartner(kind, known.getPartnerId());
        PartnerIdentityChange change = lockChange(known, expectedVersion);
        UUID approver = CurrentUser.require().userId();
        change.requireDecider(approver);
        if (!change.isBasedOn(partner)) {
            throw new BusinessException(
                    MasterDataErrorCode.IDENTITY_CHANGE_STALE,
                    "Tên hoặc mã số thuế của \"" + partner.getCode() + "\" đã đổi kể từ lúc đề nghị");
        }
        requireApplicable(kind, partner, change.getRequestedTaxCode());
        partner.changeIdentity(change.getRequestedName(), change.getRequestedTaxCode());
        change.approve(approver, clock.instant(), comment);
        PartnerIdentityChange saved = save(change);
        platform.notifyChange(tableOf(kind), partner.requireId());
        return saved;
    }

    /** Từ chối kèm lý do 10–500 ký tự; người từ chối khác người đề nghị. */
    @PreAuthorize(ANY_APPROVE)
    @Transactional
    public PartnerIdentityChange reject(UUID id, long expectedVersion, @Nullable String note) {
        String why = CustomerCreditLimitChangeService.requireNote(note, "note", "Lý do từ chối");
        PartnerIdentityChange change = lockChange(requireKnown(id, "approve"), expectedVersion);
        change.reject(CurrentUser.require().userId(), clock.instant(), why);
        return save(change);
    }

    /** Người đề nghị hủy đề nghị đang chờ của mình. */
    @PreAuthorize(ANY_UPDATE)
    @Transactional
    public PartnerIdentityChange cancel(UUID id, long expectedVersion) {
        PartnerIdentityChange change = lockChange(requireKnown(id, "update"), expectedVersion);
        change.cancel(CurrentUser.require().userId(), clock.instant());
        return save(change);
    }

    /** Mã số thuế mới chưa ai dùng, và liên kết bù trừ đang mở (nếu có) vẫn đúng mã số thuế gốc. */
    private void requireApplicable(PartnerKind kind, Partner partner, @Nullable String taxCode) {
        if (Objects.equals(partner.getTaxCode(), taxCode)) {
            return;
        }
        UUID id = partner.requireId();
        boolean customer = kind == PartnerKind.CUSTOMER;
        if (taxCode != null
                && (customer
                        ? customers.existsByTaxCodeAndIdNotAndStatusNot(taxCode, id, PartnerStatus.CANCELLED)
                        : suppliers.existsByTaxCodeAndIdNotAndStatusNot(taxCode, id, PartnerStatus.CANCELLED))) {
            throw new BusinessException(
                    MasterDataErrorCode.TAX_CODE_TAKEN,
                    "Mã số thuế " + taxCode + " đã có ở một " + kind.label() + " khác");
        }
        boolean sameRoot = Objects.equals(
                CustomerSupplierLinkService.taxRoot(partner.getTaxCode()),
                CustomerSupplierLinkService.taxRoot(taxCode));
        if (!sameRoot
                && (customer
                        ? links.existsByCustomerIdAndStatusIn(id, CustomerSupplierLinkService.OPEN)
                        : links.existsBySupplierIdAndStatusIn(id, CustomerSupplierLinkService.OPEN))) {
            throw new BusinessException(
                    MasterDataErrorCode.IN_USE,
                    "\"" + partner.getCode()
                            + "\" đang có liên kết bù trừ theo mã số thuế cũ. Ngừng hoặc hủy liên kết đó trước.");
        }
    }

    private Partner lockPartner(PartnerKind kind, UUID id) {
        locks.lock(tableOf(kind));
        return kind == PartnerKind.CUSTOMER
                ? customers.findForUpdate(id).orElseThrow(() -> MasterDataNotFound.of(kind.label(), id))
                : suppliers.findForUpdate(id).orElseThrow(() -> MasterDataNotFound.of(kind.label(), id));
    }

    /** Nạp không khóa để biết loại đối tác, rồi kiểm quyền theo loại đó. */
    private PartnerIdentityChange requireKnown(UUID id, String action) {
        PartnerIdentityChange change = changes.findById(id).orElseThrow(() -> notFound(id));
        requirePermission(change.getPartnerKind(), action);
        return change;
    }

    private PartnerIdentityChange lockChange(PartnerIdentityChange known, long expectedVersion) {
        UUID id = known.requireId();
        // Bản nạp trước khi khóa có thể đã cũ; bỏ nó để truy vấn có khóa đọc lại dòng.
        entityManager.detach(known);
        PartnerIdentityChange change = changes.findForUpdate(id).orElseThrow(() -> notFound(id));
        ETags.requireVersion(change, expectedVersion);
        return change;
    }

    private PartnerIdentityChange save(PartnerIdentityChange change) {
        PartnerIdentityChange saved = changes.saveAndFlush(change);
        platform.notifyChange(TOPIC, saved.requireId());
        return saved;
    }

    private static boolean visible(PartnerKind kind) {
        CurrentUser user = CurrentUser.require();
        return user.hasPermission(kind.permission("update")) || user.hasPermission(kind.permission("approve"));
    }

    private static void requirePermission(PartnerKind kind, String action) {
        if (!CurrentUser.require().hasPermission(kind.permission(action))) {
            throw new BusinessException(
                    CommonErrorCode.FORBIDDEN, "Cần quyền " + kind.permission(action) + " để làm việc này");
        }
    }

    private static String tableOf(PartnerKind kind) {
        return kind == PartnerKind.CUSTOMER ? "md.customer" : "md.supplier";
    }

    private static BusinessException notFound(UUID id) {
        return MasterDataNotFound.of("đề nghị sửa thông tin", id);
    }
}
