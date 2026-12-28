package vn.mep.masterdata.internal.partner;

import jakarta.persistence.Column;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.MappedSuperclass;
import java.time.Instant;
import java.util.Arrays;
import java.util.Objects;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import org.jspecify.annotations.Nullable;
import vn.mep.masterdata.internal.MasterDataErrorCode;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.TenantEntity;

/**
 * Phần chung của khách hàng và nhà cung cấp: mã, tên, mã số thuế, địa chỉ, điều khoản thanh toán và vòng đời có duyệt
 * (ADR 0028). Mã không đổi sau khi tạo. Tạo mới ở {@link PartnerStatus#DRAFT}; người duyệt phải khác người tạo và khác người
 * sửa cuối (chặn cứng, không có ngoại lệ của Giám đốc: đây là danh mục, không phải chứng từ). Dùng chung một lớp nên hai
 * bảng không lệch quy tắc; lớp con khai {@code @Entity}, {@code @Table} và {@code @AuditTrail}.
 */
@MappedSuperclass
public abstract class Partner extends TenantEntity {

    @Column(name = "code", nullable = false, updatable = false, length = 50)
    private String code;

    @Column(name = "name", nullable = false, length = 200)
    private String name;

    @Column(name = "tax_code", length = 20)
    private @Nullable String taxCode;

    @Column(name = "address", length = 500)
    private @Nullable String address;

    @Column(name = "payment_term_days", nullable = false)
    private int paymentTermDays;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false)
    private PartnerStatus status;

    /** Chữ để tìm (mã, tên đã bỏ dấu), do database sinh; chỉ dùng trong điều kiện truy vấn (ADR 0072). */
    @Column(name = "search_text", insertable = false, updatable = false)
    private @Nullable String searchText;

    @Column(name = "approved_by")
    private @Nullable UUID approvedBy;

    @Column(name = "approved_at")
    private @Nullable Instant approvedAt;

    /**
     * Mọi người đã tạo hoặc sửa bản ghi khi nó còn {@code DRAFT}. Chỉ so với người sửa cuối thì người sửa giữa chừng duyệt được
     * sau khi người tạo sửa thêm một lần; danh sách này chặn mọi người trong luồng nhập liệu (ADR 0028, ADR 0022 mức FULL).
     */
    @JdbcTypeCode(SqlTypes.ARRAY)
    @Column(name = "draft_editors", nullable = false, columnDefinition = "uuid[]")
    private UUID[] draftEditors = new UUID[0];

    /** Dành cho JPA. */
    protected Partner() {
        this.code = "";
        this.name = "";
        this.status = PartnerStatus.DRAFT;
    }

    protected Partner(
            String code, String name, @Nullable String taxCode, @Nullable String address, int paymentTermDays) {
        this.code = Objects.requireNonNull(code, "code");
        this.name = Objects.requireNonNull(name, "name");
        this.taxCode = taxCode;
        this.address = address;
        this.paymentTermDays = paymentTermDays;
        this.status = PartnerStatus.DRAFT;
    }

    public String getCode() {
        return code;
    }

    public String getName() {
        return name;
    }

    public @Nullable String getTaxCode() {
        return taxCode;
    }

    public @Nullable String getAddress() {
        return address;
    }

    public int getPaymentTermDays() {
        return paymentTermDays;
    }

    public PartnerStatus getStatus() {
        return status;
    }

    public @Nullable UUID getApprovedBy() {
        return approvedBy;
    }

    public @Nullable Instant getApprovedAt() {
        return approvedAt;
    }

    /** Sửa phần chung; lớp con gọi từ hàm sửa của mình. Trạng thái đổi riêng qua {@link #approve}, {@link #deactivate}, {@link #reactivate}. */
    protected void editCommon(
            UUID editor,
            String newName,
            @Nullable String newTaxCode,
            @Nullable String newAddress,
            int newPaymentTermDays) {
        Objects.requireNonNull(editor, "editor");
        assertEditable(newName, newTaxCode);
        if (status == PartnerStatus.DRAFT) {
            noteDraftEditor(editor);
        }
        this.name = Objects.requireNonNull(newName, "newName");
        this.taxCode = newTaxCode;
        this.address = newAddress;
        this.paymentTermDays = newPaymentTermDays;
    }

    /**
     * Kiểm tên và mã số thuế mới có được phép không: chỉ bản nháp đổi được; từ lúc duyệt, đổi tên hay mã số thuế là thành một
     * công ty khác nên phải đi qua đề nghị có người khác duyệt (ADR 0069). Bản đã hủy không sửa gì. Service gọi hàm này
     * trước khi kiểm trùng mã số thuế, để lỗi đúng nguyên nhân.
     */
    public void assertEditable(String newName, @Nullable String newTaxCode) {
        if (status == PartnerStatus.CANCELLED) {
            throw new BusinessException(
                    MasterDataErrorCode.INVALID_STATE, "Bản nháp đã hủy không sửa được (" + code + ")");
        }
        if (status != PartnerStatus.DRAFT && (!name.equals(newName) || !Objects.equals(taxCode, newTaxCode))) {
            throw new BusinessException(
                    MasterDataErrorCode.FIELD_LOCKED,
                    "Tên và mã số thuế của \"" + code
                            + "\" không sửa thẳng được sau khi đã duyệt; hãy lập đề nghị sửa thông tin");
        }
    }

    /** Đổi tên, mã số thuế theo đề nghị đã duyệt (ADR 0069); chỉ {@link PartnerIdentityChangeService} gọi, sau khi đã kiểm. */
    void changeIdentity(String newName, @Nullable String newTaxCode) {
        if (status == PartnerStatus.DRAFT || status == PartnerStatus.CANCELLED) {
            throw new BusinessException(
                    MasterDataErrorCode.INVALID_STATE,
                    "Đề nghị sửa thông tin chỉ dành cho bản ghi đã duyệt (" + code + ")");
        }
        this.name = Objects.requireNonNull(newName, "newName");
        this.taxCode = newTaxCode;
    }

    /** Ghi nhận người tạo hoặc sửa bản ghi nháp; lớp con gọi từ hàm dựng với người tạo. */
    protected final void noteDraftEditor(UUID editor) {
        if (!Arrays.asList(draftEditors).contains(editor)) {
            UUID[] grown = Arrays.copyOf(draftEditors, draftEditors.length + 1);
            grown[draftEditors.length] = editor;
            this.draftEditors = grown;
        }
    }

    /**
     * Duyệt bản ghi {@code DRAFT}. Người duyệt không được là người tạo, người sửa cuối ({@code updatedBy} còn là giá trị của
     * lần ghi trước, vì lần ghi của chính việc duyệt chưa chạy) hay bất kỳ ai đã sửa khi còn nháp ({@code draftEditors}).
     */
    public void approve(UUID approver, Instant at) {
        Objects.requireNonNull(approver, "approver");
        if (status != PartnerStatus.DRAFT) {
            throw new BusinessException(
                    MasterDataErrorCode.INVALID_STATE, "Chỉ duyệt được bản ghi đang chờ duyệt (" + code + ")");
        }
        if (approver.equals(getCreatedBy())
                || approver.equals(getUpdatedBy())
                || Arrays.asList(draftEditors).contains(approver)) {
            throw new BusinessException(
                    MasterDataErrorCode.SELF_APPROVAL,
                    "Người đã tạo hoặc sửa \"" + code + "\" không được duyệt; cần người khác duyệt");
        }
        this.status = PartnerStatus.ACTIVE;
        this.approvedBy = approver;
        this.approvedAt = Objects.requireNonNull(at, "at");
    }

    /** Hủy bản nháp (lập sai hoặc không được duyệt): {@code DRAFT} sang {@code CANCELLED}, không có đường quay lại. */
    public void cancel() {
        if (status != PartnerStatus.DRAFT) {
            throw new BusinessException(
                    MasterDataErrorCode.INVALID_STATE, "Chỉ hủy được bản nháp chưa duyệt (" + code + ")");
        }
        this.status = PartnerStatus.CANCELLED;
    }

    /** Ngừng dùng bản ghi đang {@code ACTIVE}. Bản ghi chờ duyệt không ngừng dùng được (chưa từng dùng). */
    public void deactivate() {
        if (status != PartnerStatus.ACTIVE) {
            throw new BusinessException(
                    MasterDataErrorCode.INVALID_STATE, "Chỉ ngừng dùng được bản ghi đang dùng (" + code + ")");
        }
        this.status = PartnerStatus.INACTIVE;
    }

    /** Dùng lại bản ghi đã ngừng dùng; không duyệt lại vì đã được duyệt một lần. */
    public void reactivate() {
        if (status != PartnerStatus.INACTIVE) {
            throw new BusinessException(
                    MasterDataErrorCode.INVALID_STATE, "Chỉ dùng lại được bản ghi đã ngừng dùng (" + code + ")");
        }
        this.status = PartnerStatus.ACTIVE;
    }
}
