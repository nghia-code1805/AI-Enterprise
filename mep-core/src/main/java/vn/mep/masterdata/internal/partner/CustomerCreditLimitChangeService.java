package vn.mep.masterdata.internal.partner;

import java.time.Clock;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.masterdata.internal.MasterDataErrorCode;
import vn.mep.masterdata.internal.MasterDataNotFound;
import vn.mep.platform.PlatformApi;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.CurrentUser;
import vn.mep.platform.kernel.ETags;
import vn.mep.platform.kernel.FieldViolation;

/**
 * Duyệt, từ chối, hủy đề nghị tăng hạn mức công nợ (ADR 0050). Đề nghị tạo ở {@code CustomerService.setCreditLimit}. Mọi thao tác
 * khóa dòng khách hàng {@code FOR UPDATE} trước rồi mới khóa dòng đề nghị, cùng thứ tự với lúc tạo đề nghị, nên không bế tắc.
 */
@Service
public class CustomerCreditLimitChangeService {

    static final String TOPIC = "md.customer_credit_limit_change";
    private static final int NOTE_MIN = 10;
    private static final int NOTE_MAX = 500;

    private final CustomerCreditLimitChangeRepository changes;
    private final CustomerRepository customers;
    private final Clock clock;
    private final PlatformApi platform;

    CustomerCreditLimitChangeService(
            CustomerCreditLimitChangeRepository changes,
            CustomerRepository customers,
            Clock clock,
            PlatformApi platform) {
        this.changes = changes;
        this.customers = customers;
        this.clock = clock;
        this.platform = platform;
    }

    @PreAuthorize(
            "hasAnyAuthority('masterdata.customer-credit-limit:update', 'masterdata.customer-credit-limit:approve')")
    @Transactional(readOnly = true)
    public Page<CustomerCreditLimitChange> page(
            @Nullable CreditLimitChangeStatus status, @Nullable UUID customerId, Pageable pageable) {
        return changes.search(status, customerId, pageable);
    }

    @PreAuthorize(
            "hasAnyAuthority('masterdata.customer-credit-limit:update', 'masterdata.customer-credit-limit:approve')")
    @Transactional(readOnly = true)
    public CustomerCreditLimitChange get(UUID id) {
        return changes.findById(id).orElseThrow(() -> notFound(id));
    }

    /**
     * Duyệt: đặt hạn mức của khách hàng bằng số đề nghị. Hạn mức đã khác số lúc đề nghị (người khác đã giảm hay đặt lại) thì
     * {@code 409 MEP-MD-CREDIT-LIMIT-CHANGE-STALE}: đề nghị dựa trên số cũ, lập đề nghị mới.
     */
    @PreAuthorize("hasAuthority('masterdata.customer-credit-limit:approve')")
    @Transactional
    public CustomerCreditLimitChange approve(UUID id, long expectedVersion, @Nullable String note) {
        @Nullable String comment = optionalNote(note);
        Locked locked = lock(id, expectedVersion);
        UUID approver = CurrentUser.require().userId();
        locked.change().requireDecider(approver);
        if (locked.customer().getCreditLimit().compareTo(locked.change().getPreviousLimit()) != 0) {
            throw new BusinessException(
                    MasterDataErrorCode.CREDIT_LIMIT_CHANGE_STALE,
                    "Hạn mức của khách hàng " + locked.customer().getCode() + " đã đổi từ "
                            + locked.change().getPreviousLimit().toPlainString() + " thành "
                            + locked.customer().getCreditLimit().toPlainString() + " kể từ lúc đề nghị");
        }
        locked.customer().changeCreditLimit(locked.change().getRequestedLimit());
        locked.change().approve(approver, clock.instant(), comment);
        customers.saveAndFlush(locked.customer());
        platform.notifyChange("md.customer", locked.customer().requireId());
        return save(locked.change());
    }

    /** Từ chối kèm lý do 10–500 ký tự; người từ chối khác người đề nghị. */
    @PreAuthorize("hasAuthority('masterdata.customer-credit-limit:approve')")
    @Transactional
    public CustomerCreditLimitChange reject(UUID id, long expectedVersion, @Nullable String note) {
        String why = requireNote(note, "note", "Lý do từ chối");
        Locked locked = lock(id, expectedVersion);
        locked.change().reject(CurrentUser.require().userId(), clock.instant(), why);
        return save(locked.change());
    }

    /** Người đề nghị hủy đề nghị đang chờ của mình. */
    @PreAuthorize("hasAuthority('masterdata.customer-credit-limit:update')")
    @Transactional
    public CustomerCreditLimitChange cancel(UUID id, long expectedVersion) {
        Locked locked = lock(id, expectedVersion);
        locked.change().cancel(CurrentUser.require().userId(), clock.instant());
        return save(locked.change());
    }

    /**
     * Ghi chú bắt buộc 10–500 ký tự sau khi cắt khoảng trắng (như lý do ở các chỗ khác của MEP); thiếu hoặc sai độ dài là
     * {@code 400 MEP-API-VALIDATION} ở {@code field}.
     */
    static String requireNote(@Nullable String text, String field, String label) {
        String stripped = text == null ? "" : text.strip();
        if (stripped.length() < NOTE_MIN || stripped.length() > NOTE_MAX) {
            throw new BusinessException(
                    CommonErrorCode.VALIDATION,
                    label + " phải có từ " + NOTE_MIN + " đến " + NOTE_MAX + " ký tự.",
                    List.of(new FieldViolation(
                            field, label + " phải có từ " + NOTE_MIN + " đến " + NOTE_MAX + " ký tự.")));
        }
        return stripped;
    }

    private static @Nullable String optionalNote(@Nullable String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        String stripped = text.strip();
        if (stripped.length() > NOTE_MAX) {
            throw new BusinessException(
                    CommonErrorCode.VALIDATION,
                    "Ý kiến tối đa " + NOTE_MAX + " ký tự.",
                    List.of(new FieldViolation("note", "Ý kiến tối đa " + NOTE_MAX + " ký tự.")));
        }
        return stripped;
    }

    private record Locked(Customer customer, CustomerCreditLimitChange change) {}

    private Locked lock(UUID id, long expectedVersion) {
        UUID customerId = changes.customerIdOf(id).orElseThrow(() -> notFound(id));
        Customer customer =
                customers.findForUpdate(customerId).orElseThrow(() -> MasterDataNotFound.of("khách hàng", customerId));
        CustomerCreditLimitChange change = changes.findForUpdate(id).orElseThrow(() -> notFound(id));
        ETags.requireVersion(change, expectedVersion);
        return new Locked(customer, change);
    }

    private CustomerCreditLimitChange save(CustomerCreditLimitChange change) {
        CustomerCreditLimitChange saved = changes.saveAndFlush(change);
        platform.notifyChange(TOPIC, saved.requireId());
        return saved;
    }

    private static BusinessException notFound(UUID id) {
        return MasterDataNotFound.of("đề nghị tăng hạn mức", id);
    }
}
