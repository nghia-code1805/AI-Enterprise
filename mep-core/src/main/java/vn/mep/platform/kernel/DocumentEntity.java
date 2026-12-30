package vn.mep.platform.kernel;

import jakarta.persistence.Column;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.MappedSuperclass;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import org.jspecify.annotations.Nullable;

/**
 * Lớp nền của mọi chứng từ nghiệp vụ (đơn bán, hóa đơn, phiếu kho, phiếu thu chi…; mục 12.2, ADR 0017): ánh xạ các cột
 * của khung bảng {@code --document} ({@code docs/db/quy-uoc.md}) và giữ <b>vòng đời</b> Nháp → Chờ duyệt → Đã duyệt → Đã
 * ghi sổ ({@link DocumentStatus}).
 * <ul>
 *   <li>{@code org_unit_id}, {@code doc_date}: đơn vị và ngày chứng từ (quyết định kỳ kế toán, tham số pháp lý, hạn lưu);</li>
 *   <li>{@code doc_no}: số chứng từ, <b>chỉ có từ lúc duyệt</b>, do {@code DocumentLifecycle} cấp;</li>
 *   <li>{@code status}: trạng thái; đổi <b>chỉ</b> qua {@code DocumentLifecycle} (các hàm {@code mark…}), không có setter;</li>
 *   <li>{@code reversal_of_id}: chứng từ bị đảo, khi đây là chứng từ đảo ({@link #reverseOf});</li>
 *   <li>{@code retention_class}, {@code retention_until}: lớp lưu trữ và hạn lưu, đặt lúc duyệt;</li>
 *   <li>{@code content_hash}: SHA-256 của {@link #contentForHash()} lúc ghi sổ (mục 12.2).</li>
 * </ul>
 * <b>Cách dùng cho một loại chứng từ:</b>
 * <ol>
 *   <li>kế thừa lớp này, thêm cột nghiệp vụ; mọi hàm <b>sửa</b> dữ liệu nghiệp vụ gọi {@link #requireDraft()} trước khi đổi
 *       (chứng từ không còn là nháp thì {@code DOCUMENT_INVALID_STATE}). Đây là chốt chặn <b>duy nhất</b> cho nội dung của
 *       chứng từ chờ duyệt và đã duyệt: trigger của database ({@code docs/db/quy-uoc.md}, hàm trigger dùng chung) chỉ chặn sửa
 *       chứng từ <b>đã ghi sổ</b> (và dòng của nó), xóa chứng từ không phải nháp và lùi trạng thái đã duyệt. Lớp con không khai
 *       phương thức tên {@code markSubmitted}, {@code markApproved}, {@code markReturnedToDraft}, {@code markPosted} hay
 *       {@code requireDraft}, ghi đè hay nạp chồng đều không (quy tắc kiến trúc
 *       {@code DOCUMENT_ENTITY_SUBCLASSES_DO_NOT_SHADOW_LIFECYCLE} chặn trong build: hàm trùng tên lách qua kiểm tra trạng thái
 *       của lớp nền; các hàm này không {@code final} vì proxy lười của Hibernate không chặn được hàm {@code final});</li>
 *   <li>khai báo {@link #documentType()} (mã loại, ví dụ {@code SALES_ORDER}) và {@link #contentForHash()} (nội dung cần băm:
 *       cột nghiệp vụ và các dòng);</li>
 *   <li>dòng chứng từ là thực thể riêng kế thừa {@link TenantEntity}, <b>sở hữu</b> khóa ngoại về chứng từ ({@code @ManyToOne});
 *       chứng từ chỉ khai phía nghịch đảo {@code @OneToMany(mappedBy = …)} vì nhật ký thay đổi từ chối collection sở hữu
 *       ({@link AuditTrail});</li>
 *   <li>chuyển trạng thái, cấp số, chặn tự duyệt: gọi {@code vn.mep.platform.DocumentLifecycle}, không tự gọi
 *       {@code mark…} (quy tắc kiến trúc {@code DOCUMENT_TRANSITIONS_ONLY_VIA_LIFECYCLE}).</li>
 * </ol>
 * <b>Sửa dòng chứng từ:</b> nạp chứng từ gốc bằng {@code LockModeType.PESSIMISTIC_FORCE_INCREMENT} (ví dụ phương thức
 * repository gắn {@code @Lock(LockModeType.PESSIMISTIC_FORCE_INCREMENT)}) <b>trước</b> khi đụng dòng. Khóa này làm hai việc:
 * tăng {@code version} của gốc để {@code ETag} của chứng từ đổi (xem {@link ETags}: ETag lấy {@code version} của gốc, đổi một
 * dòng con mà gốc đứng yên thì {@code If-Match} cũ vẫn khớp và hai người sửa dòng ghi đè nhau mà không có 409), và xếp hàng
 * các lần sửa dòng của cùng chứng từ trên một khóa dòng ở gốc: nếu không, hai lần sửa dòng đồng thời cùng giữ khóa {@code share}
 * mà trigger chặn dòng lấy trên gốc rồi cùng chờ nhau để tăng {@code version}, và PostgreSQL báo deadlock ({@code 40P01}, ra
 * 503) thay vì để người đến sau nhận {@code ETags.requireVersion} → 409. Vì lần nạp này đã tăng {@code version} của gốc một
 * lần, service so {@code ETags.requireVersion(chứng từ, ifMatchVersion + 1)}, không phải {@code ifMatchVersion}; so không
 * cộng thì mọi lần sửa dòng đều ra 409.
 * <p>
 * Lớp có hàm khởi tạo không đối số dành cho Hibernate; giá trị tạm trong đó bị Hibernate ghi đè khi nạp.
 */
@MappedSuperclass
public abstract class DocumentEntity extends TenantEntity {

    /** Mã loại chứng từ: chữ hoa, số, gạch dưới, 2–30 ký tự, bắt đầu bằng chữ (ví dụ {@code SALES_ORDER}). */
    public static final Pattern DOCUMENT_TYPE_FORMAT = Pattern.compile("^[A-Z][A-Z0-9_]{1,29}$");

    /**
     * Mã loại đứng đầu số chứng từ: chữ hoa, số, gạch dưới, 1–14 ký tự, bắt đầu bằng chữ. Giới hạn 14 để số
     * {@code <mã>-<năm>-<6 chữ số>} (tối đa 26 ký tự) còn chỗ cho dãy vượt 999999 mà không quá {@value #DOC_NO_MAX_LENGTH} ký tự.
     */
    public static final Pattern NUMBER_PREFIX_FORMAT = Pattern.compile("^[A-Z][A-Z0-9_]{0,13}$");

    /** Độ dài tối đa của số chứng từ (cột {@code doc_no varchar(30)}). */
    public static final int DOC_NO_MAX_LENGTH = 30;

    private static final Pattern CONTENT_HASH_FORMAT = Pattern.compile("^[0-9a-f]{64}$");

    @Column(name = "org_unit_id", nullable = false)
    private UUID orgUnitId;

    @Column(name = "doc_date", nullable = false)
    private LocalDate docDate;

    @Column(name = "doc_no", length = DOC_NO_MAX_LENGTH)
    private @Nullable String docNo;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false)
    private DocumentStatus status;

    @Column(name = "reversal_of_id")
    private @Nullable UUID reversalOfId;

    @Enumerated(EnumType.STRING)
    @Column(name = "retention_class", nullable = false, length = 4)
    private RetentionClass retentionClass;

    @Column(name = "retention_until")
    private @Nullable LocalDate retentionUntil;

    @Column(name = "content_hash", length = 64)
    @JdbcTypeCode(SqlTypes.CHAR)
    private @Nullable String contentHash;

    /** Dành cho JPA: Hibernate ghi đè các giá trị tạm này khi nạp. */
    protected DocumentEntity() {
        this.orgUnitId = new UUID(0L, 0L);
        this.docDate = LocalDate.EPOCH;
        this.status = DocumentStatus.DRAFT;
        this.retentionClass = RetentionClass.R10;
    }

    /**
     * Chứng từ nháp mới: chưa có số, chưa có hạn lưu, chưa có mã băm.
     *
     * @param orgUnitId      đơn vị (pháp nhân, chi nhánh) lập chứng từ
     * @param docDate        ngày chứng từ
     * @param retentionClass lớp lưu trữ, quyết định hạn lưu lúc duyệt
     */
    protected DocumentEntity(UUID orgUnitId, LocalDate docDate, RetentionClass retentionClass) {
        this.orgUnitId = Objects.requireNonNull(orgUnitId, "orgUnitId");
        this.docDate = Objects.requireNonNull(docDate, "docDate");
        this.retentionClass = Objects.requireNonNull(retentionClass, "retentionClass");
        this.status = DocumentStatus.DRAFT;
    }

    /**
     * Mã loại chứng từ, khớp {@link #DOCUMENT_TYPE_FORMAT} (ví dụ {@code SALES_ORDER}): khóa của bộ cấp số và của luồng
     * duyệt. Mỗi lớp chứng từ trả một hằng, không đổi theo dữ liệu.
     */
    public abstract String documentType();

    /**
     * Mã loại ngắn đứng đầu số chứng từ, khớp {@link #NUMBER_PREFIX_FORMAT} (ví dụ {@code PXK} cho phiếu xuất kho): số chứng từ
     * có dạng {@code <mã>-<năm>-<6 chữ số>}, như {@code PXK-2026-000123}. Mỗi lớp chứng từ trả một hằng, không đổi theo dữ
     * liệu; mã <b>phải khác nhau giữa các loại chứng từ</b>: bộ đếm tách theo {@link #documentType()}, nên hai loại dùng chung mã sẽ cấp
     * hai số in ra giống hệt nhau trong một tenant ({@code DocumentNumberingIT} kiểm mã của mọi lớp chứng từ).
     */
    public abstract String numberPrefix();

    /**
     * Mã chức năng của loại chứng từ, ví dụ {@code sales.order}: quyền xem là {@code <mã>:read}, quyền duyệt và trả về là
     * {@code <mã>:approve} (ADR 0073). Mỗi lớp trả một hằng, trùng với mã ở {@code @PreAuthorize} của service.
     */
    public abstract String permissionBase();

    /**
     * Đơn vị khác cũng xem được chứng từ (ADR 0074), như đơn vị của đơn bán với phiếu xuất ở kho tổng; {@code null} khi không có. Duyệt và
     * trả về vẫn chỉ theo {@link #getOrgUnitId()}.
     */
    public @Nullable UUID relatedOrgUnitId() {
        return null;
    }

    /** Diễn giải ngắn cho danh sách chung; {@code null} khi loại chứng từ không có. */
    public @Nullable String documentSummary() {
        return null;
    }

    /** Khách hàng, nhà cung cấp, nhân viên hay mặt hàng chính của chứng từ; {@code null} khi không có. */
    public @Nullable DocumentParty documentParty() {
        return null;
    }

    /**
     * Quyền phải có thêm mới thấy {@link #approvalAmount()} ở danh sách chung, ví dụ giá mua; {@code null} là không cần. Mỗi lớp trả
     * một hằng.
     */
    public @Nullable String amountPermission() {
        return null;
    }

    /**
     * {@code true} khi {@link #approvalAmount()} là tiền lương: không chép vào mục lục và không hiện ở danh sách chung cho bất kỳ ai
     * (TK-213). Mỗi lớp trả một hằng.
     */
    public boolean confidentialAmount() {
        return false;
    }

    /**
     * Duyệt chứng từ này đòi đăng nhập hai lớp dù quyền duyệt không đòi: mặc định là phiếu đảo. Chỉ để giao diện báo trước; service
     * của module vẫn tự gọi {@link StepUp#require()}.
     */
    public boolean approvalNeedsStepUp() {
        return reversalOfId != null;
    }

    /**
     * Nội dung được băm lúc ghi sổ (mục 12.2): một record hoặc {@code Map} gồm các cột nghiệp vụ và các dòng, theo thứ tự
     * dòng ổn định (ví dụ theo số dòng). Tuần tự hóa bằng JSON chuẩn tắc của lõi (khóa sắp theo chữ cái, {@code BigDecimal}
     * là chuỗi, ngày ISO-8601), nên thứ tự khai báo field không ảnh hưởng mã băm. Nên gồm số chứng từ ({@link #getDocNo()})
     * vì số nằm trong nội dung chứng từ đã ghi sổ; không gồm {@code id}, {@code version} hay thời điểm tạo/sửa.
     * <p>
     * Mọi giá trị phải bằng giá trị <b>đã lưu</b> ở cột: số tiền, số lượng, đơn giá chuẩn hóa scale bằng {@link Amounts} ngay ở
     * hàm khởi tạo và hàm sửa (không để {@code new BigDecimal("2.5")} nằm trong bộ nhớ khi cột {@code numeric(19,4)} sẽ đọc ra
     * {@code 2.5000}, vì scale là một phần của chuỗi JSON nên hai mã băm khác nhau). Mã băm tính trên thực thể trong bộ nhớ lúc
     * {@code markPosted}, nên service {@code flush} (hoặc {@code saveAndFlush}) mọi thay đổi trước khi gọi {@code markPosted}
     * và không đổi nội dung sau đó (chứng từ đã ghi sổ không sửa được).
     */
    public abstract Object contentForHash();

    /**
     * Mức tách nhiệm khi duyệt chứng từ này (ADR 0022). Mặc định {@link SeparationLevel#FULL}: người đã trình, sửa
     * hay duyệt một cấp khác của chứng từ không được duyệt. Loại chứng từ không liên quan tiền, kho, sổ sách ghi đè bằng
     * mức thấp hơn.
     */
    public SeparationLevel separationLevel() {
        return SeparationLevel.FULL;
    }

    /**
     * Giá trị dùng để chọn luồng duyệt theo hạn mức (VND scale 0; ADR 0022). {@code null} (mặc định) thì chỉ khớp luồng không
     * giới hạn giá trị. Chứng từ có tổng tiền trả tổng đã chuẩn hóa bằng {@link Amounts}.
     * <p>
     * Lớp chứng từ không có giá trị thì <b>không ghi đè</b> hàm này: danh mục loại luồng dựa vào đó để từ chối luồng có ngưỡng tiền,
     * vì luồng như vậy không bao giờ khớp.
     */
    public @Nullable BigDecimal approvalAmount() {
        return null;
    }

    /**
     * Số cấp duyệt <b>thêm</b> sau các cấp của luồng (mặc định 0; ADR 0036). Dùng khi một thuộc tính của chính chứng từ đòi
     * thêm người duyệt, ví dụ thanh toán cho nhà cung cấp mới đổi tài khoản ngân hàng (mục 10.3). Mỗi cấp thêm do người giữ
     * vai trò của <b>cấp cuối</b> của luồng duyệt (luồng không cấu hình thì không kiểm vai trò), và mức tách nhiệm của chứng từ
     * bảo đảm đó là người khác với mọi người đã duyệt cấp trước. Vì vậy chứng từ có cấp thêm phải khai {@link #separationLevel()}
     * là {@code WORKFLOW} hoặc {@code FULL}; mức {@code CREATOR} làm khung ném {@link IllegalStateException}.
     * <p>
     * Giá trị phải <b>ổn định suốt một lượt trình</b>: tính một lần lúc trình rồi lưu vào cột của chứng từ, không tính lại
     * theo giờ hay dữ liệu bên ngoài ở mỗi lần duyệt, kẻo số cấp đổi giữa chừng.
     */
    public int extraApprovalLevels() {
        return 0;
    }

    /**
     * Loại luồng duyệt dùng để chọn {@code plt.approval_flow} (cột {@code doc_type}), khớp {@link #DOCUMENT_TYPE_FORMAT}. Mặc
     * định là {@link #documentType()}. Chứng từ có trường hợp phải duyệt theo luồng khác (ví dụ đơn bán vượt hạn mức công nợ
     * đi luồng {@code SALES_ORDER_EXCEPTION}, GĐ 2 D-9) trả loại luồng riêng; bộ cấp số và lịch sử vẫn theo
     * {@link #documentType()}.
     * <p>
     * Như {@link #extraApprovalLevels()}, giá trị phải <b>ổn định suốt một lượt trình</b>: tính một lần lúc trình rồi lưu vào
     * cột của chứng từ, vì luồng được chọn lại ở mỗi lần duyệt.
     */
    public String approvalFlowType() {
        return documentType();
    }

    /**
     * Mọi loại luồng khác {@link #documentType()} mà {@link #approvalFlowType()} của lớp này có thể trả; các loại đó luôn bắt buộc có
     * luồng cấu hình. Không đổi theo dữ liệu, để màn hình cấu hình luồng liệt kê được.
     */
    public List<String> exceptionFlowTypes() {
        return List.of();
    }

    /**
     * {@code true} khi chứng từ chỉ được trình và duyệt theo một luồng đã cấu hình: tenant chưa có luồng nào khớp
     * {@link #approvalFlowType()} và giá trị thì {@code 422 MEP-PLT-APPROVAL-FLOW-MISSING}, thay vì rơi về một cấp duyệt
     * không kiểm vai trò. Mặc định {@code false}. Cũng phải ổn định suốt một lượt trình.
     */
    public boolean requiresConfiguredFlow() {
        return false;
    }

    public UUID getOrgUnitId() {
        return orgUnitId;
    }

    public LocalDate getDocDate() {
        return docDate;
    }

    /** Số chứng từ; {@code null} cho tới khi được duyệt. */
    public @Nullable String getDocNo() {
        return docNo;
    }

    public DocumentStatus getStatus() {
        return status;
    }

    /** Chứng từ bị đảo khi đây là chứng từ đảo; {@code null} với chứng từ thường. */
    public @Nullable UUID getReversalOfId() {
        return reversalOfId;
    }

    public RetentionClass getRetentionClass() {
        return retentionClass;
    }

    /** Hạn lưu (cuối năm dương lịch chứa ngày chứng từ cộng số năm lưu); {@code null} khi chưa duyệt hoặc lưu vĩnh viễn. */
    public @Nullable LocalDate getRetentionUntil() {
        return retentionUntil;
    }

    /** SHA-256 (64 ký tự hex thường) của nội dung lúc ghi sổ; {@code null} cho tới khi ghi sổ. */
    public @Nullable String getContentHash() {
        return contentHash;
    }

    /**
     * Mọi hàm sửa dữ liệu nghiệp vụ của chứng từ gọi hàm này trước khi đổi: chỉ chứng từ nháp mới sửa được.
     *
     * @throws BusinessException {@code DOCUMENT_INVALID_STATE} khi chứng từ không còn là nháp
     */
    protected void requireDraft() {
        if (status != DocumentStatus.DRAFT) {
            throw new BusinessException(
                    DocumentErrorCode.DOCUMENT_INVALID_STATE,
                    "Chứng từ đang ở trạng thái " + status.label()
                            + " nên không sửa được. Chỉ chứng từ nháp mới sửa được; chứng từ đã duyệt thì lập chứng từ đảo.");
        }
    }

    /** Đổi đơn vị lập chứng từ; chỉ khi còn là nháp. */
    protected void changeOrgUnit(UUID newOrgUnitId) {
        requireDraft();
        this.orgUnitId = Objects.requireNonNull(newOrgUnitId, "newOrgUnitId");
    }

    /** Đổi ngày chứng từ; chỉ khi còn là nháp (hạn lưu tính lại lúc duyệt theo ngày mới). */
    protected void changeDocDate(LocalDate newDocDate) {
        requireDraft();
        this.docDate = Objects.requireNonNull(newDocDate, "newDocDate");
    }

    /** Đánh dấu đây là chứng từ đảo của {@code originalId}; chỉ khi còn là nháp. */
    protected void reverseOf(UUID originalId) {
        requireDraft();
        this.reversalOfId = Objects.requireNonNull(originalId, "originalId");
    }

    /**
     * Nháp → Chờ duyệt. <b>Chỉ {@code DocumentLifecycle} gọi</b> (quy tắc {@code DOCUMENT_TRANSITIONS_ONLY_VIA_LIFECYCLE}): gọi
     * thẳng bỏ qua luồng duyệt, cấp số và kiểm tra người duyệt.
     *
     * @throws IllegalStateException khi trạng thái hiện tại không chuyển sang Chờ duyệt được
     */
    public void markSubmitted() {
        transitionTo(DocumentStatus.PENDING_APPROVAL);
    }

    /**
     * Nháp hoặc Chờ duyệt → Đã duyệt, kèm số chứng từ và hạn lưu. <b>Chỉ {@code DocumentLifecycle} gọi.</b>
     *
     * @param docNo          số chứng từ vừa cấp, 1 đến {@value #DOC_NO_MAX_LENGTH} ký tự
     * @param retentionUntil hạn lưu; {@code null} khi lưu vĩnh viễn
     * @throws IllegalStateException    khi trạng thái hiện tại không chuyển sang Đã duyệt được
     * @throws IllegalArgumentException khi số chứng từ rỗng hoặc dài quá {@value #DOC_NO_MAX_LENGTH} ký tự
     */
    public void markApproved(String docNo, @Nullable LocalDate retentionUntil) {
        Objects.requireNonNull(docNo, "docNo");
        if (docNo.isBlank() || docNo.length() > DOC_NO_MAX_LENGTH) {
            throw new IllegalArgumentException(
                    "Số chứng từ phải có từ 1 đến " + DOC_NO_MAX_LENGTH + " ký tự, nhận " + docNo.length() + " ký tự.");
        }
        transitionTo(DocumentStatus.APPROVED);
        this.docNo = docNo;
        this.retentionUntil = retentionUntil;
    }

    /**
     * Chờ duyệt → Nháp (người duyệt trả về để sửa). <b>Chỉ {@code DocumentLifecycle} gọi.</b>
     *
     * @throws IllegalStateException khi chứng từ không đang chờ duyệt
     */
    public void markReturnedToDraft() {
        transitionTo(DocumentStatus.DRAFT);
    }

    /**
     * Đã duyệt → Đã ghi sổ, kèm mã băm nội dung. <b>Chỉ {@code DocumentLifecycle} gọi.</b>
     *
     * @param contentHash SHA-256 dạng 64 ký tự hex thường
     * @throws IllegalStateException    khi chứng từ chưa được duyệt hoặc đã ghi sổ
     * @throws IllegalArgumentException khi {@code contentHash} không phải 64 ký tự hex thường
     */
    public void markPosted(String contentHash) {
        Objects.requireNonNull(contentHash, "contentHash");
        if (!CONTENT_HASH_FORMAT.matcher(contentHash).matches()) {
            throw new IllegalArgumentException("Mã băm nội dung phải là SHA-256 dạng 64 ký tự hex thường.");
        }
        transitionTo(DocumentStatus.POSTED);
        this.contentHash = contentHash;
    }

    private void transitionTo(DocumentStatus target) {
        if (!status.canTransitionTo(target)) {
            throw new IllegalStateException(
                    "Chứng từ " + documentType() + " không chuyển được từ " + status + " sang " + target + ".");
        }
        this.status = target;
    }
}
