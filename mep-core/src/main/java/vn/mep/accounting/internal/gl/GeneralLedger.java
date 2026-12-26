package vn.mep.accounting.internal.gl;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.accounting.internal.AccountingErrorCode;
import vn.mep.accounting.internal.AccountingLocks;
import vn.mep.manufacturing.ManufacturingApi;
import vn.mep.masterdata.CurrencyInfo;
import vn.mep.masterdata.MasterDataApi;
import vn.mep.platform.PlatformApi;
import vn.mep.platform.kernel.Amounts;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.FieldViolation;
import vn.mep.platform.kernel.Ids;
import vn.mep.platform.kernel.OrgUnitDirectory;
import vn.mep.platform.kernel.TenantContext;

/**
 * Cửa duy nhất ghi vào sổ cái {@code acc.journal_entry}/{@code journal_line} (ADR 0032, mục 6 "Quy tắc hạch toán mẫu"). Trước khi
 * ghi kiểm: ít nhất hai dòng, mỗi dòng đúng một bên dương và là số VND nguyên, tổng Nợ = tổng Có ({@code UNBALANCED}); tài khoản
 * hạch toán được tại ngày hạch toán ({@code ACCOUNT_NOT_POSTABLE}); đơn vị và đối tượng công nợ có thật, đang dùng; kỳ chứa ngày
 * hạch toán đang mở ({@code PERIOD_NOT_OPEN}, khóa dòng kỳ {@code FOR SHARE}); dòng 131 có khách hàng, dòng 331 có nhà
 * cung cấp ({@code PARTNER_REQUIRED}, ADR 0034). Database chặn lần cuối bằng trigger ({@code MEP06}, {@code MEP07}). Ghi xong
 * báo các {@link PostedEntryListener} (công nợ mở) trong cùng transaction.
 * <p>
 * <b>Không kiểm quyền</b>: người gọi là service đã có {@code @PreAuthorize} (phiếu kế toán) hoặc handler của worker dưới quyền nó
 * khai. Mọi hàm chạy trong transaction của người gọi ({@code MANDATORY}): bút toán và chứng từ nguồn cùng ghi hoặc cùng mất.
 */
@Component
public class GeneralLedger {

    static final String TOPIC = "acc.journal_entry";

    /** Số năm lưu sổ cái (R10, mục 12.1). */
    private static final int RETENTION_YEARS = 10;

    /** Bút toán đã kiểm: kỳ (đã khóa chia sẻ) và các dòng với số hiệu đã chuẩn hóa. */
    public record Checked(FiscalPeriod period, List<ResolvedLine> lines) {}

    public record ResolvedLine(LedgerLine line, String accountCode, String systemCode) {}

    private final LedgerAccounts accounts;
    private final FiscalPeriodService periods;
    private final AccountingLocks locks;
    private final OrgUnitDirectory orgUnits;
    private final MasterDataApi masterData;
    private final ManufacturingApi manufacturing;
    private final PlatformApi platform;
    private final JdbcClient jdbc;
    private final Clock clock;
    private final List<PostedEntryListener> listeners;

    GeneralLedger(
            LedgerAccounts accounts,
            FiscalPeriodService periods,
            AccountingLocks locks,
            OrgUnitDirectory orgUnits,
            MasterDataApi masterData,
            ManufacturingApi manufacturing,
            PlatformApi platform,
            JdbcClient jdbc,
            Clock clock,
            List<PostedEntryListener> listeners) {
        this.accounts = accounts;
        this.periods = periods;
        this.locks = locks;
        this.orgUnits = orgUnits;
        this.masterData = masterData;
        this.manufacturing = manufacturing;
        this.platform = platform;
        this.jdbc = jdbc;
        this.clock = clock;
        this.listeners = List.copyOf(listeners);
    }

    /**
     * Loại đối tượng bắt buộc của dòng trên tài khoản cấp 1 {@code systemCode}: khách hàng với 131, nhà cung cấp với 331; các
     * tài khoản khác không buộc (ADR 0034). Dòng 131/331 có đối tượng là một khoản công nợ mở.
     */
    public static @Nullable PartnerType receivablePartnerOf(String systemCode) {
        return switch (systemCode) {
            case "131" -> PartnerType.CUSTOMER;
            case "331" -> PartnerType.SUPPLIER;
            default -> null;
        };
    }

    /**
     * Kiểm một bút toán như lúc ghi sổ mà không ghi (dùng khi trình phiếu kế toán để báo lỗi sớm). Giữ khóa chia sẻ trên cây tài
     * khoản và trên kỳ tới hết transaction.
     *
     * <p>
     * {@code reversal}: bút toán đảo, dòng là ảnh đổi bên của bút toán gốc đã ghi sổ. Khi đó đơn vị và đối tượng công nợ chỉ cần
     * có trong tenant (đã ngừng dùng vẫn được), vì phiếu đảo là đường sửa sai duy nhất và không được bị chặn chỉ vì đối tượng
     * của bút toán gốc nay đã ngừng dùng (ADR 0032). {@link #post} kiểm dòng đảo đúng là ảnh của bút toán gốc.
     *
     * @throws BusinessException {@code VALIDATION} (dòng sai dạng, đơn vị hay đối tượng không dùng được), {@code UNBALANCED},
     *     {@code ACCOUNT_NOT_POSTABLE}, {@code PERIOD_NOT_OPEN}
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Checked check(UUID orgUnitId, LocalDate entryDate, List<LedgerLine> lines, boolean reversal) {
        return check(orgUnitId, entryDate, lines, reversal, false, reversal);
    }

    /**
     * Như {@link #check} cho bút toán của chứng từ đánh giá lại ngoại tệ ACC-FX (ADR 0041, bước 4c): mọi dòng mang ngoại tệ là
     * dòng điều chỉnh, số ngoại tệ bằng 0 (VND đổi mà số ngoại tệ không đổi) và tỷ giá là tỷ giá đánh giá lại; ngoại tệ chỉ cần có
     * (loại tiền đã ngừng dùng vẫn phải đánh giá lại được số dư còn lại). Chỉ chứng từ ACC-FX gọi đường này.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Checked checkFxRevaluation(UUID orgUnitId, LocalDate entryDate, List<LedgerLine> lines, boolean reversal) {
        return check(orgUnitId, entryDate, lines, reversal, true, reversal);
    }

    /** {@code anyPartner}: đối tượng công nợ chỉ cần có trong tenant, đã ngừng dùng vẫn được. */
    private Checked check(
            UUID orgUnitId,
            LocalDate entryDate,
            List<LedgerLine> lines,
            boolean reversal,
            boolean fxRevaluation,
            boolean anyPartner) {
        requireWellFormed(lines, fxRevaluation);
        requireBalanced(lines);
        locks.shared(AccountingLocks.ACCOUNT_TREE);
        List<ResolvedLine> resolved = new ArrayList<>(lines.size());
        List<FieldViolation> notPostable = new ArrayList<>();
        for (int i = 0; i < lines.size(); i++) {
            LedgerLine line = lines.get(i);
            LedgerAccounts.Resolution resolution = accounts.resolve(line.accountCode(), entryDate);
            LedgerAccounts.Postable account = resolution.account();
            if (account == null) {
                notPostable.add(new FieldViolation(field(i, "accountCode"), String.valueOf(resolution.problem())));
            } else {
                resolved.add(new ResolvedLine(line, account.code(), account.systemCode()));
            }
        }
        if (!notPostable.isEmpty()) {
            throw new BusinessException(
                    AccountingErrorCode.ACCOUNT_NOT_POSTABLE,
                    "Có tài khoản không hạch toán được vào ngày " + entryDate + ".",
                    notPostable);
        }
        if (!reversal) {
            // Bút toán đảo là ảnh của bút toán gốc; bút toán ghi trước ADR 0034 có thể không có đối tượng nên không
            // buộc.
            requirePartners(resolved);
            requireProductionOrders(resolved);
        }
        requireReferences(orgUnitId, lines, reversal, anyPartner);
        requireForeign(resolved, reversal || fxRevaluation);
        // openPeriod trả lý do thay vì ném qua proxy của FiscalPeriodService: lỗi nghiệp vụ chỉ ném ở chính lớp này, để
        // problemsOf bắt được mà không đánh dấu transaction của người gọi phải rollback (ADR 0033).
        FiscalPeriodService.OpenPeriod open = periods.openPeriod(entryDate);
        FiscalPeriod period = open.period();
        if (period == null) {
            throw new BusinessException(AccountingErrorCode.PERIOD_NOT_OPEN, String.valueOf(open.problem()));
        }
        requireNotBeforeOpening(entryDate);
        return new Checked(period, resolved);
    }

    /**
     * Như {@link #check} (bút toán thường, không đảo) nhưng trả lỗi nghiệp vụ thay vì ném: bộ hạch toán ghi lỗi vào hàng đợi
     * {@code acc.posting_event} rồi commit (ADR 0033). Ngoại lệ ném qua proxy transaction đánh dấu transaction của người gọi phải
     * rollback, nên lỗi được bắt ngay trong lớp này. Lỗi kỹ thuật (database) vẫn ném. Khóa đã lấy được giữ tới hết transaction.
     *
     * @return lỗi nghiệp vụ đầu tiên, hoặc rỗng nếu ghi được
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<BusinessException> problemsOf(UUID orgUnitId, LocalDate entryDate, List<LedgerLine> lines) {
        return problemsOf(orgUnitId, entryDate, lines, false, false);
    }

    /** Như {@link #problemsOf} cho bút toán đảo: đối tượng đã ngừng dùng vẫn đảo được. */
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<BusinessException> problemsOfReversal(UUID orgUnitId, LocalDate entryDate, List<LedgerLine> lines) {
        return problemsOf(orgUnitId, entryDate, lines, true, true);
    }

    /**
     * Như {@link #problemsOf} cho bút toán của sự kiện: đối tượng công nợ đã ngừng dùng vẫn ghi được, vì chứng từ nguồn đã tự quyết định có
     * nhận đối tượng đó không (nhà cung cấp ngừng giao dịch vẫn hoàn tiền, ADR 0068). {@link #post} áp cùng luật cho nguồn {@code EVENT}.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<BusinessException> problemsOfEvent(UUID orgUnitId, LocalDate entryDate, List<LedgerLine> lines) {
        return problemsOf(orgUnitId, entryDate, lines, false, true);
    }

    private Optional<BusinessException> problemsOf(
            UUID orgUnitId, LocalDate entryDate, List<LedgerLine> lines, boolean reversal, boolean anyPartner) {
        try {
            check(orgUnitId, entryDate, lines, reversal, false, anyPartner);
            return Optional.empty();
        } catch (BusinessException problem) {
            return Optional.of(problem);
        }
    }

    /**
     * Ghi một bút toán vào sổ cái. Báo giao diện qua change feed ({@value #TOPIC}).
     *
     * @return id của bút toán vừa ghi
     * @throws BusinessException như {@link #check}
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public UUID post(LedgerPosting posting) {
        return post(posting, false);
    }

    /**
     * Ghi bút toán của chứng từ đánh giá lại ngoại tệ ACC-FX (kể cả phiếu đảo của nó): như {@link #post} nhưng kiểm dòng ngoại tệ
     * theo {@link #checkFxRevaluation}. Chỉ nhận bút toán {@code MANUAL} của loại chứng từ {@value #FX_REVALUATION_DOCUMENT_TYPE}:
     * nguồn khác gọi nhầm đường này là lỗi lập trình, không phải lỗi nghiệp vụ.
     *
     * @throws IllegalStateException khi bút toán không phải của chứng từ đánh giá lại ngoại tệ
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public UUID postFxRevaluation(LedgerPosting posting) {
        if (posting.source() != LedgerSource.MANUAL || !FX_REVALUATION_DOCUMENT_TYPE.equals(posting.sourceDocType())) {
            throw new IllegalStateException(
                    "Chỉ chứng từ đánh giá lại ngoại tệ ghi được dòng điều chỉnh số ngoại tệ 0; nhận "
                            + posting.source() + " " + posting.sourceDocType() + ".");
        }
        return post(posting, true);
    }

    /**
     * Loại chứng từ duy nhất được ghi qua {@link #postFxRevaluation} ({@code FxRevaluationRun.DOCUMENT_TYPE}; chép chuỗi để gói
     * {@code gl} không phụ thuộc gói {@code fx}).
     */
    public static final String FX_REVALUATION_DOCUMENT_TYPE = "FX_REVALUATION_RUN";

    private UUID post(LedgerPosting posting, boolean fxRevaluation) {
        UUID reversalOf = posting.reversalOfEntryId();
        if (reversalOf != null) {
            requireMirrorOf(reversalOf, posting);
        }
        Checked checked = check(
                posting.orgUnitId(),
                posting.entryDate(),
                posting.lines(),
                reversalOf != null,
                fxRevaluation,
                reversalOf != null || posting.source() == LedgerSource.EVENT);
        UUID tenant = TenantContext.requireTenantId();
        UUID actor = TenantContext.currentUserId().orElse(TenantContext.SYSTEM_USER_ID);
        Timestamp now = Timestamp.from(clock.instant());
        UUID entryId = Ids.newId();
        BigDecimal total = posting.lines().stream().map(LedgerLine::debit).reduce(BigDecimal.ZERO, BigDecimal::add);
        jdbc.sql("""
                        insert into acc.journal_entry (id, tenant_id, org_unit_id, entry_date, fiscal_period_id, source_type,
                            source_doc_type, source_doc_id, source_doc_no, source_event_id, reversal_of_id, description,
                            total_amount, retention_until, created_at, created_by)
                        values (:id, :tenant, :orgUnit, :entryDate, :period, :sourceType, :docType, :docId, :docNo, :eventId,
                            :reversalOf, :description, :total, :retentionUntil, :now, :actor)
                        """)
                .param("id", entryId)
                .param("tenant", tenant)
                .param("orgUnit", posting.orgUnitId())
                .param("entryDate", posting.entryDate())
                .param("period", checked.period().requireId())
                .param("sourceType", posting.source().name())
                .param("docType", posting.sourceDocType())
                .param("docId", posting.sourceDocId())
                .param("docNo", posting.sourceDocNo())
                .param("eventId", posting.sourceEventId())
                .param("reversalOf", posting.reversalOfEntryId())
                .param("description", posting.description())
                .param("total", total)
                .param("retentionUntil", LocalDate.of(posting.entryDate().getYear() + RETENTION_YEARS, 12, 31))
                .param("now", now)
                .param("actor", actor)
                .update();
        int lineNo = 0;
        List<PostedEntryListener.PostedLine> posted =
                new ArrayList<>(checked.lines().size());
        for (ResolvedLine line : checked.lines()) {
            lineNo++;
            PartnerType partnerType = line.line().partnerType();
            ForeignAmount foreign = line.line().foreign();
            UUID lineId = Ids.newId();
            jdbc.sql("""
                            insert into acc.journal_line (id, tenant_id, journal_entry_id, line_no, account_code, system_code,
                                debit, credit, description, partner_type, partner_id, org_unit_id, currency, fx_amount, fx_rate,
                                production_order_id, created_at, created_by)
                            values (:id, :tenant, :entry, :lineNo, :account, :system, :debit, :credit, :description,
                                :partnerType, :partnerId, :orgUnit, :currency, :fxAmount, :fxRate, :productionOrder,
                                :now, :actor)
                            """)
                    .param("id", lineId)
                    .param("tenant", tenant)
                    .param("entry", entryId)
                    .param("lineNo", lineNo)
                    .param("account", line.accountCode())
                    .param("system", line.systemCode())
                    .param("debit", line.line().debit())
                    .param("credit", line.line().credit())
                    .param("description", line.line().description())
                    .param("partnerType", partnerType == null ? null : partnerType.name())
                    .param("partnerId", line.line().partnerId())
                    .param("orgUnit", line.line().orgUnitId())
                    .param("currency", foreign == null ? null : foreign.currency())
                    .param("fxAmount", foreign == null ? null : foreign.amount())
                    .param("fxRate", foreign == null ? null : foreign.rate())
                    .param("productionOrder", line.line().productionOrderId())
                    .param("now", now)
                    .param("actor", actor)
                    .update();
            posted.add(new PostedEntryListener.PostedLine(lineId, line.accountCode(), line.systemCode(), line.line()));
        }
        PostedEntryListener.PostedEntry entry = new PostedEntryListener.PostedEntry(entryId, posting, posted);
        for (PostedEntryListener listener : listeners) {
            listener.posted(entry);
        }
        platform.notifyChange(TOPIC, entryId);
        return entryId;
    }

    /**
     * Ngày chuyển đổi của số dư đầu kỳ đã ghi sổ (ngày của bút toán {@code OPENING}, mỗi tenant tối đa một, chỉ mục
     * {@code journal_entry_opening_uq}), nếu có (ADR 0045).
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<LocalDate> openingDate() {
        return jdbc.sql("select entry_date from acc.journal_entry where source_type = 'OPENING'")
                .query(LocalDate.class)
                .optional();
    }

    /** Sổ cái đã có bút toán (mọi nguồn) hạch toán trước ngày {@code date} (ADR 0045: số dư đầu kỳ không đứng sau bút toán nào). */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean hasEntriesBefore(LocalDate date) {
        return jdbc.sql("select exists (select 1 from acc.journal_entry where entry_date < :date)")
                .param("date", date)
                .query(Boolean.class)
                .single();
    }

    /**
     * Sổ cái của tenant bắt đầu từ ngày chuyển đổi: không ghi bút toán trước ngày đó, nếu không số dư đầu kỳ (số cuối ngày hôm
     * trước của hệ thống cũ) bị cộng thêm và báo cáo sai (ADR 0045). Duyệt số dư đầu kỳ giữ khóa độc quyền {@code ACCOUNT_TREE}
     * nên bút toán đang ghi (khóa chia sẻ) không lọt giữa lúc kiểm và lúc ghi.
     */
    private void requireNotBeforeOpening(LocalDate entryDate) {
        Optional<LocalDate> opening = openingDate();
        if (opening.isPresent() && entryDate.isBefore(opening.get())) {
            throw new BusinessException(
                    AccountingErrorCode.ENTRY_BEFORE_OPENING,
                    "Ngày hạch toán " + entryDate + " trước ngày chuyển đổi số dư đầu kỳ " + opening.get()
                            + ": sổ cái bắt đầu từ ngày chuyển đổi.");
        }
    }

    /** Bút toán đã ghi cho chứng từ nguồn {@code (docType, docId)} của nguồn {@link LedgerSource#MANUAL}, nếu có. */
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<UUID> manualEntryOf(String docType, UUID docId) {
        return entryOf(LedgerSource.MANUAL, docType, docId);
    }

    /**
     * Bút toán đã ghi cho chứng từ nguồn {@code (docType, docId)} của nguồn {@code source} ({@link LedgerSource#MANUAL} hoặc
     * {@link LedgerSource#CLOSING}; mỗi chứng từ một bút toán, chỉ mục duy nhất theo nguồn), nếu có. Bỏ qua bút toán đảo: hóa đơn thay
     * thế là nguồn của cả bút toán của nó lẫn ảnh đổi bên của hóa đơn cũ (ADR 0069), còn phiếu đảo thì không ai đảo tiếp.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<UUID> entryOf(LedgerSource source, String docType, UUID docId) {
        return jdbc.sql("""
                        select id from acc.journal_entry
                        where source_type = :source and source_doc_type = :docType and source_doc_id = :docId
                          and reversal_of_id is null
                        """)
                .param("source", source.name())
                .param("docType", docType)
                .param("docId", docId)
                .query(UUID.class)
                .optional();
    }

    /** Các dòng của bút toán đã đổi bên, theo số dòng: nội dung của bút toán đảo nó. */
    @Transactional(propagation = Propagation.MANDATORY)
    public List<LedgerLine> mirrorOf(UUID entryId) {
        return jdbc
                .sql("""
                        select account_code, debit, credit, description, partner_type, partner_id, org_unit_id, currency, fx_amount,
                            fx_rate, production_order_id
                        from acc.journal_line where journal_entry_id = :id order by line_no
                        """)
                .param("id", entryId)
                .query((row, n) -> {
                    String partnerType = row.getString("partner_type");
                    String currency = row.getString("currency");
                    return new LedgerLine(
                            row.getString("account_code"),
                            row.getBigDecimal("debit"),
                            row.getBigDecimal("credit"),
                            row.getString("description"),
                            partnerType == null ? null : PartnerType.valueOf(partnerType),
                            row.getObject("partner_id", UUID.class),
                            row.getObject("org_unit_id", UUID.class),
                            null,
                            currency == null
                                    ? null
                                    : new ForeignAmount(
                                            currency, row.getBigDecimal("fx_amount"), row.getBigDecimal("fx_rate")),
                            row.getObject("production_order_id", UUID.class));
                })
                .list()
                .stream()
                .map(LedgerLine::reversed)
                .toList();
    }

    /** Số chữ số lẻ tối đa của số ngoại tệ (khớp {@code numeric(19,3)}). */
    private static final int MAX_FOREIGN_SCALE = 3;

    /** Số lớn nhất vừa cột tiền VND {@code numeric(19,0)}: dòng và tổng vượt số này thì database tràn số (22003). */
    private static final BigDecimal MAX_VND = new BigDecimal("9999999999999999999");

    /**
     * Mỗi dòng đúng một bên dương, là số VND nguyên (không làm tròn ngầm) tối đa 19 chữ số, tổng Nợ và tổng Có cũng vậy;
     * đối tượng công nợ đủ cặp.
     *
     * @throws BusinessException {@code VALIDATION} kèm lỗi theo dòng
     */
    public static void requireWellFormed(List<LedgerLine> lines) {
        requireWellFormed(lines, false);
    }

    private static void requireWellFormed(List<LedgerLine> lines, boolean fxRevaluation) {
        List<FieldViolation> violations = new ArrayList<>();
        for (int i = 0; i < lines.size(); i++) {
            LedgerLine line = lines.get(i);
            if (line.accountCode().isBlank()) {
                violations.add(new FieldViolation(field(i, "accountCode"), "Chưa chọn tài khoản."));
            }
            boolean debit = line.debit().signum() > 0;
            boolean credit = line.credit().signum() > 0;
            if (line.debit().signum() < 0 || line.credit().signum() < 0 || debit == credit) {
                violations.add(new FieldViolation(
                        field(i, "debit"), "Mỗi dòng ghi đúng một bên: Nợ hoặc Có lớn hơn 0, bên kia bằng 0."));
            }
            if (!isWholeVnd(line.debit())) {
                violations.add(new FieldViolation(field(i, "debit"), "Số tiền VND không có phần lẻ."));
            }
            if (!isWholeVnd(line.credit())) {
                violations.add(new FieldViolation(field(i, "credit"), "Số tiền VND không có phần lẻ."));
            }
            if (line.debit().compareTo(MAX_VND) > 0) {
                violations.add(new FieldViolation(field(i, "debit"), "Số tiền tối đa 19 chữ số."));
            }
            if (line.credit().compareTo(MAX_VND) > 0) {
                violations.add(new FieldViolation(field(i, "credit"), "Số tiền tối đa 19 chữ số."));
            }
            requireForeignShape(i, line, fxRevaluation, violations);
            if ((line.partnerType() == null) != (line.partnerId() == null)) {
                violations.add(new FieldViolation(
                        field(i, "partnerId"), "Đối tượng công nợ cần đủ loại và mã, hoặc bỏ trống cả hai."));
            }
        }
        if (violations.isEmpty()) {
            BigDecimal debit = lines.stream().map(LedgerLine::debit).reduce(BigDecimal.ZERO, BigDecimal::add);
            BigDecimal credit = lines.stream().map(LedgerLine::credit).reduce(BigDecimal.ZERO, BigDecimal::add);
            if (debit.compareTo(MAX_VND) > 0 || credit.compareTo(MAX_VND) > 0) {
                violations.add(new FieldViolation("lines", "Tổng Nợ và tổng Có tối đa 19 chữ số."));
            }
        }
        if (!violations.isEmpty()) {
            throw new BusinessException(CommonErrorCode.VALIDATION, "Dòng bút toán không hợp lệ.", violations);
        }
    }

    /**
     * Ít nhất hai dòng và tổng Nợ = tổng Có (so bằng {@code compareTo}).
     *
     * @throws BusinessException {@code UNBALANCED}
     */
    public static void requireBalanced(List<LedgerLine> lines) {
        if (lines.size() < 2) {
            throw new BusinessException(AccountingErrorCode.UNBALANCED, "Bút toán cần ít nhất hai dòng.");
        }
        BigDecimal debit = lines.stream().map(LedgerLine::debit).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal credit = lines.stream().map(LedgerLine::credit).reduce(BigDecimal.ZERO, BigDecimal::add);
        if (debit.compareTo(credit) != 0) {
            throw new BusinessException(
                    AccountingErrorCode.UNBALANCED,
                    "Tổng Nợ " + debit.toPlainString() + " khác tổng Có " + credit.toPlainString() + ".");
        }
    }

    /**
     * Bút toán đảo phải là ảnh đổi bên của bút toán gốc: cùng đơn vị, cùng tập dòng (tài khoản, đối tượng, đơn vị chịu chi phí)
     * với Nợ và Có đổi chỗ. Đây là điều kiện để {@link #check} nới kiểm đối tượng cho bút toán đảo; người gọi dựng sai là lỗi
     * lập trình.
     */
    private void requireMirrorOf(UUID originalEntryId, LedgerPosting posting) {
        UUID originalOrgUnit = jdbc.sql("select org_unit_id from acc.journal_entry where id = :id")
                .param("id", originalEntryId)
                .query(UUID.class)
                .optional()
                .orElseThrow(() -> new IllegalStateException("Không có bút toán gốc " + originalEntryId));
        List<String> original = jdbc
                .sql("""
                        select lower(account_code), credit, debit, partner_type, partner_id, org_unit_id, currency, fx_amount, fx_rate,
                            production_order_id
                        from acc.journal_line where journal_entry_id = :id
                        """)
                .param("id", originalEntryId)
                .query((row, n) -> lineKey(
                        row.getString(1),
                        row.getBigDecimal(2),
                        row.getBigDecimal(3),
                        row.getString(4),
                        row.getObject(5, UUID.class),
                        row.getObject(6, UUID.class),
                        row.getString(7),
                        row.getBigDecimal(8),
                        row.getBigDecimal(9),
                        row.getObject(10, UUID.class)))
                .list()
                .stream()
                .sorted()
                .toList();
        List<String> mirror = posting.lines().stream()
                .map(line -> {
                    PartnerType type = line.partnerType();
                    return lineKey(
                            line.accountCode().toLowerCase(Locale.ROOT),
                            line.debit(),
                            line.credit(),
                            type == null ? null : type.name(),
                            line.partnerId(),
                            line.orgUnitId(),
                            line.foreign() == null ? null : line.foreign().currency(),
                            line.foreign() == null ? null : line.foreign().amount(),
                            line.foreign() == null ? null : line.foreign().rate(),
                            line.productionOrderId());
                })
                .sorted()
                .toList();
        if (!originalOrgUnit.equals(posting.orgUnitId()) || !original.equals(mirror)) {
            throw new IllegalStateException("Bút toán đảo không phải ảnh đổi bên của bút toán gốc " + originalEntryId);
        }
    }

    private static String lineKey(
            String account,
            BigDecimal debit,
            BigDecimal credit,
            @Nullable String partnerType,
            @Nullable UUID partnerId,
            @Nullable UUID orgUnit,
            @Nullable String currency,
            @Nullable BigDecimal fxAmount,
            @Nullable BigDecimal fxRate,
            @Nullable UUID productionOrder) {
        return String.join(
                "|",
                account,
                debit.stripTrailingZeros().toPlainString(),
                credit.stripTrailingZeros().toPlainString(),
                String.valueOf(partnerType),
                String.valueOf(partnerId),
                String.valueOf(orgUnit),
                String.valueOf(currency),
                fxAmount == null ? "null" : fxAmount.stripTrailingZeros().toPlainString(),
                fxRate == null ? "null" : fxRate.stripTrailingZeros().toPlainString(),
                String.valueOf(productionOrder));
    }

    private void requireReferences(UUID orgUnitId, List<LedgerLine> lines, boolean reversal, boolean anyPartner) {
        List<FieldViolation> violations = new ArrayList<>();
        if (!(reversal ? orgUnits.exists(orgUnitId) : orgUnits.existsActive(orgUnitId))) {
            violations.add(new FieldViolation("orgUnitId", "Đơn vị không có hoặc đã ngừng dùng."));
        }
        for (int i = 0; i < lines.size(); i++) {
            LedgerLine line = lines.get(i);
            UUID partnerId = line.partnerId();
            PartnerType partnerType = line.partnerType();
            if (partnerId != null && partnerType != null && !partnerAccepted(partnerType, partnerId, anyPartner)) {
                violations.add(new FieldViolation(
                        field(i, "partnerId"),
                        (partnerType == PartnerType.CUSTOMER ? "Khách hàng" : "Nhà cung cấp")
                                + " không có, chưa được duyệt hoặc đã ngừng dùng."));
            }
            UUID lineOrgUnit = line.orgUnitId();
            if (lineOrgUnit != null
                    && !(reversal ? orgUnits.exists(lineOrgUnit) : orgUnits.existsActive(lineOrgUnit))) {
                violations.add(new FieldViolation(field(i, "orgUnitId"), "Đơn vị không có hoặc đã ngừng dùng."));
            }
        }
        if (!violations.isEmpty()) {
            throw new BusinessException(
                    CommonErrorCode.VALIDATION, "Bút toán tham chiếu dữ liệu không dùng được.", violations);
        }
    }

    /**
     * Dạng của chiều ngoại tệ (ADR 0041): mã ISO viết hoa không phải VND, số ngoại tệ lớn hơn 0 tối đa ba số lẻ, tỷ giá dương tối
     * đa bốn số lẻ, và số VND của dòng bằng số ngoại tệ nhân tỷ giá làm tròn một lần. Số ngoại tệ 0 chỉ có ở dòng điều chỉnh
     * chênh lệch tỷ giá của chứng từ ACC-FX ({@code fxRevaluation}), và ở đường đó <b>mọi</b> dòng ngoại tệ phải là dòng điều
     * chỉnh. Phiếu tay không nhận số 0 để không ghi thẳng được một dòng "chỉ đổi VND" của một cặp (tài khoản, ngoại tệ); điều chỉnh
     * tay vẫn làm được bằng hai dòng cùng cặp khác tỷ giá (tỷ giá trên phiếu không đối chiếu bảng tỷ giá) và chỉ dựa vào luồng
     * duyệt của phiếu kế toán (ADR 0041, cập nhật 4c).
     */
    private static void requireForeignShape(
            int index, LedgerLine line, boolean fxRevaluation, List<FieldViolation> violations) {
        ForeignAmount foreign = line.foreign();
        if (foreign == null) {
            return;
        }
        List<FieldViolation> own = new ArrayList<>();
        if (!foreign.currency().matches("[A-Z]{3}") || foreign.currency().equals("VND")) {
            own.add(new FieldViolation(
                    field(index, "currency"), "Mã ngoại tệ gồm ba chữ cái viết hoa, không phải VND."));
        }
        if (fxRevaluation) {
            if (foreign.amount().signum() != 0) {
                own.add(new FieldViolation(
                        field(index, "fxAmount"), "Dòng điều chỉnh chênh lệch tỷ giá không đổi số ngoại tệ."));
            }
        } else if (foreign.amount().signum() <= 0
                || foreign.amount().stripTrailingZeros().scale() > MAX_FOREIGN_SCALE) {
            own.add(new FieldViolation(field(index, "fxAmount"), "Số ngoại tệ lớn hơn 0, tối đa 3 chữ số lẻ."));
        }
        if (foreign.rate().signum() <= 0 || foreign.rate().stripTrailingZeros().scale() > Amounts.EXCHANGE_RATE_SCALE) {
            own.add(new FieldViolation(field(index, "fxRate"), "Tỷ giá lớn hơn 0, tối đa 4 chữ số lẻ."));
        }
        if (!own.isEmpty()) {
            violations.addAll(own);
            return;
        }
        if (fxRevaluation) {
            return;
        }
        BigDecimal vnd = line.debit().signum() > 0 ? line.debit() : line.credit();
        if (foreign.vnd().compareTo(vnd) != 0) {
            violations.add(new FieldViolation(
                    field(index, "fxAmount"),
                    "Số VND " + vnd.toPlainString() + " lệch số ngoại tệ nhân tỷ giá ("
                            + foreign.vnd().toPlainString() + ")."));
        }
    }

    /**
     * Dòng mang ngoại tệ: không trên tài khoản 131/331 (chưa theo dõi công nợ ngoại tệ, ADR 0041), ngoại tệ có thật và đang
     * dùng (bút toán đảo và bút toán đánh giá lại chỉ cần có: loại tiền đã ngừng dùng vẫn đảo, đánh giá lại được) và số lẻ không vượt số chữ số lẻ của loại tiền.
     */
    private void requireForeign(List<ResolvedLine> lines, boolean anyStatus) {
        List<FieldViolation> violations = new ArrayList<>();
        for (int i = 0; i < lines.size(); i++) {
            ResolvedLine resolved = lines.get(i);
            ForeignAmount foreign = resolved.line().foreign();
            if (foreign == null) {
                continue;
            }
            if (receivablePartnerOf(resolved.systemCode()) != null) {
                violations.add(
                        new FieldViolation(field(i, "currency"), "Công nợ 131/331 bằng ngoại tệ chưa được hỗ trợ."));
                continue;
            }
            Optional<CurrencyInfo> info =
                    anyStatus ? masterData.currency(foreign.currency()) : masterData.usableCurrency(foreign.currency());
            if (info.isEmpty()) {
                violations.add(new FieldViolation(field(i, "currency"), "Ngoại tệ không có hoặc đã ngừng dùng."));
            } else if (foreign.amount().stripTrailingZeros().scale()
                    > info.get().minorUnits()) {
                violations.add(new FieldViolation(
                        field(i, "fxAmount"),
                        "Số ngoại tệ tối đa " + info.get().minorUnits() + " chữ số lẻ với " + foreign.currency()
                                + "."));
            }
        }
        if (!violations.isEmpty()) {
            throw new BusinessException(
                    AccountingErrorCode.FX_NOT_SUPPORTED, "Dòng ngoại tệ không hợp lệ.", violations);
        }
    }

    private static void requirePartners(List<ResolvedLine> lines) {
        List<FieldViolation> violations = new ArrayList<>();
        for (int i = 0; i < lines.size(); i++) {
            ResolvedLine line = lines.get(i);
            PartnerType expected = receivablePartnerOf(line.systemCode());
            if (expected != null && line.line().partnerType() != expected) {
                violations.add(new FieldViolation(
                        field(i, "partnerId"),
                        "Dòng tài khoản " + line.systemCode() + " phải có "
                                + (expected == PartnerType.CUSTOMER ? "khách hàng." : "nhà cung cấp.")));
            }
        }
        if (!violations.isEmpty()) {
            throw new BusinessException(
                    AccountingErrorCode.PARTNER_REQUIRED, "Dòng công nợ phải theo dõi theo đối tượng.", violations);
        }
    }

    /** Tài khoản cấp 1 mang được lệnh sản xuất: chi phí sản xuất và chi phí dở dang (thiết kế GĐ 3 mục 9.1). */
    private static final Set<String> PRODUCTION_ORDER_ACCOUNTS = Set.of("154", "621", "622", "627");

    /** Chi phí nguyên vật liệu trực tiếp luôn tập hợp theo lệnh, nếu không cuối kỳ không kết chuyển được vào 154 của lệnh nào. */
    private static final String DIRECT_MATERIAL_ACCOUNT = "621";

    private void requireProductionOrders(List<ResolvedLine> lines) {
        List<FieldViolation> violations = new ArrayList<>();
        Map<UUID, Boolean> known = new HashMap<>();
        for (int i = 0; i < lines.size(); i++) {
            ResolvedLine line = lines.get(i);
            UUID order = line.line().productionOrderId();
            if (order == null) {
                if (DIRECT_MATERIAL_ACCOUNT.equals(line.systemCode())) {
                    violations.add(new FieldViolation(
                            field(i, "productionOrderId"), "Dòng tài khoản 621 phải chọn lệnh sản xuất."));
                }
            } else if (!PRODUCTION_ORDER_ACCOUNTS.contains(line.systemCode())) {
                violations.add(new FieldViolation(
                        field(i, "productionOrderId"),
                        "Chỉ dòng tài khoản 154, 621, 622, 627 theo dõi theo lệnh sản xuất."));
            } else if (!known.computeIfAbsent(order, manufacturing::orderExists)) {
                violations.add(new FieldViolation(
                        field(i, "productionOrderId"), "Lệnh sản xuất không có hoặc chưa được duyệt."));
            }
        }
        if (!violations.isEmpty()) {
            throw new BusinessException(
                    AccountingErrorCode.PRODUCTION_ORDER_INVALID,
                    "Lệnh sản xuất trên dòng bút toán không hợp lệ.",
                    violations);
        }
    }

    private boolean partnerAccepted(PartnerType type, UUID id, boolean anyPartner) {
        if (anyPartner) {
            return type == PartnerType.CUSTOMER ? masterData.customerExists(id) : masterData.supplierExists(id);
        }
        return type == PartnerType.CUSTOMER ? masterData.customerUsable(id) : masterData.supplierUsable(id);
    }

    private static boolean isWholeVnd(@Nullable BigDecimal amount) {
        return amount == null || amount.stripTrailingZeros().scale() <= 0;
    }

    private static String field(int index, String name) {
        return "lines[" + index + "]." + name;
    }
}
