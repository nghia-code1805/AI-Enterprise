package vn.mep.accounting.internal.opening;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.accounting.internal.AccountingErrorCode;
import vn.mep.accounting.internal.AccountingLocks;
import vn.mep.accounting.internal.allocation.OpeningDeferredExpenses;
import vn.mep.accounting.internal.asset.OpeningAssetCards;
import vn.mep.accounting.internal.gl.GeneralLedger;
import vn.mep.accounting.internal.gl.LedgerLine;
import vn.mep.accounting.internal.gl.LedgerPosting;
import vn.mep.accounting.internal.gl.LedgerSource;
import vn.mep.accounting.internal.gl.OpenItemOrigin;
import vn.mep.inventory.InventoryApi;
import vn.mep.manufacturing.ManufacturingApi;
import vn.mep.manufacturing.ProductionOrderInfo;
import vn.mep.masterdata.AccountingGroup;
import vn.mep.platform.DocumentHistoryEntry;
import vn.mep.platform.DocumentLifecycle;
import vn.mep.platform.PlatformApi;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.DocumentErrorCode;
import vn.mep.platform.kernel.DocumentStatus;
import vn.mep.platform.kernel.ETags;
import vn.mep.platform.kernel.FieldViolation;

/**
 * Chứng từ số dư đầu kỳ (ADR 0045, mục 11.2): lập, nạp tệp từng phần, trình, xóa nháp ({@code accounting.opening-balance:create}),
 * duyệt và trả về ({@code :approve}), xem ({@code :read}). Duyệt đủ cấp thì cùng transaction: ghi bút toán {@code OPENING} ngày
 * chuyển đổi (dòng 131/331 thay bằng từng hóa đơn có đối tượng, nên mỗi hóa đơn thành một khoản công nợ mở mang số, ngày, hạn của
 * nó), tạo thẻ TSCĐ và thẻ 242, rồi {@code POSTED}. Không có phiếu đảo: sai sau khi ghi sổ thì điều chỉnh bằng phiếu kế toán.
 */
@Service
public class OpeningBalanceService {

    static final String TOPIC = "acc.opening_balance";

    private static final Pattern LEDGER_FIELD = Pattern.compile("^lines\\[(\\d+)]\\.(.+)$");

    private final OpeningBalanceRepository documents;
    private final OpeningAccountLineRepository accountLines;
    private final OpeningOpenItemLineRepository openItemLines;
    private final OpeningAssetLineRepository assetLines;
    private final OpeningDeferredLineRepository deferredLines;
    private final OpeningWipLineRepository wipLines;
    private final DocumentLifecycle lifecycle;
    private final GeneralLedger ledger;
    private final AccountingLocks locks;
    private final OpeningAssetCards assetCards;
    private final OpeningDeferredExpenses deferredCards;
    private final InventoryApi inventory;
    private final ManufacturingApi manufacturing;
    private final PlatformApi platform;

    OpeningBalanceService(
            OpeningBalanceRepository documents,
            OpeningAccountLineRepository accountLines,
            OpeningOpenItemLineRepository openItemLines,
            OpeningAssetLineRepository assetLines,
            OpeningDeferredLineRepository deferredLines,
            OpeningWipLineRepository wipLines,
            DocumentLifecycle lifecycle,
            GeneralLedger ledger,
            AccountingLocks locks,
            OpeningAssetCards assetCards,
            OpeningDeferredExpenses deferredCards,
            InventoryApi inventory,
            ManufacturingApi manufacturing,
            PlatformApi platform) {
        this.documents = documents;
        this.accountLines = accountLines;
        this.openItemLines = openItemLines;
        this.assetLines = assetLines;
        this.deferredLines = deferredLines;
        this.wipLines = wipLines;
        this.lifecycle = lifecycle;
        this.ledger = ledger;
        this.locks = locks;
        this.assetCards = assetCards;
        this.deferredCards = deferredCards;
        this.inventory = inventory;
        this.manufacturing = manufacturing;
        this.platform = platform;
    }

    /** Chứng từ số dư đầu kỳ của tenant, nếu đã lập. */
    @PreAuthorize("hasAuthority('accounting.opening-balance:read')")
    @Transactional(readOnly = true)
    public Optional<OpeningBalance> current() {
        return documents.findOfTenant();
    }

    @PreAuthorize("hasAuthority('accounting.opening-balance:read')")
    @Transactional(readOnly = true)
    public OpeningBalance get(UUID id) {
        return find(id);
    }

    /** Số dòng từng phần và kết quả đối chiếu của chứng từ. */
    @PreAuthorize("hasAuthority('accounting.opening-balance:read')")
    @Transactional(readOnly = true)
    public Summary summary(UUID id) {
        OpeningBalance document = find(id);
        return new Summary(document.lineCounts(), reconcile(document));
    }

    /** Số dòng từng phần và kết quả đối chiếu. */
    public record Summary(Map<OpeningSection, Integer> lineCounts, OpeningReconciliation.Result reconciliation) {}

    @PreAuthorize("hasAuthority('accounting.opening-balance:read')")
    @Transactional(readOnly = true)
    public Page<OpeningAccountLine> accountLines(UUID id, Pageable pageable) {
        return accountLines.page(find(id).requireId(), pageable);
    }

    @PreAuthorize("hasAuthority('accounting.opening-balance:read')")
    @Transactional(readOnly = true)
    public Page<OpeningOpenItemLine> openItemLines(UUID id, Pageable pageable) {
        return openItemLines.page(find(id).requireId(), pageable);
    }

    @PreAuthorize("hasAuthority('accounting.opening-balance:read')")
    @Transactional(readOnly = true)
    public Page<OpeningAssetLine> assetLines(UUID id, Pageable pageable) {
        return assetLines.page(find(id).requireId(), pageable);
    }

    @PreAuthorize("hasAuthority('accounting.opening-balance:read')")
    @Transactional(readOnly = true)
    public Page<OpeningDeferredLine> deferredLines(UUID id, Pageable pageable) {
        return deferredLines.page(find(id).requireId(), pageable);
    }

    @PreAuthorize("hasAuthority('accounting.opening-balance:read')")
    @Transactional(readOnly = true)
    public Page<OpeningWipLine> wipLines(UUID id, Pageable pageable) {
        return wipLines.page(find(id).requireId(), pageable);
    }

    @PreAuthorize("hasAuthority('accounting.opening-balance:read')")
    @Transactional(readOnly = true)
    public List<DocumentHistoryEntry> history(UUID id) {
        return lifecycle.history(find(id));
    }

    /**
     * Lập chứng từ nháp (chưa có dòng). Ngày chuyển đổi là ngày đầu tháng, tenant chưa có chứng từ số dư đầu kỳ và sổ cái chưa có bút
     * toán nào trước ngày đó.
     *
     * @throws BusinessException {@code OPENING_BALANCE_INVALID}
     */
    @PreAuthorize("hasAuthority('accounting.opening-balance:create')")
    @Transactional
    public OpeningBalance create(UUID orgUnitId, LocalDate conversionDate, String description) {
        if (conversionDate.getDayOfMonth() != 1) {
            throw invalid("Ngày chuyển đổi phải là ngày đầu một tháng.", "docDate", "Phải là ngày đầu tháng.");
        }
        locks.exclusiveRecord(TOPIC);
        if (documents.findOfTenant().isPresent()) {
            throw invalid(
                    "Doanh nghiệp đã có chứng từ số dư đầu kỳ; muốn làm lại thì xóa bản nháp.",
                    "docDate",
                    "Đã có chứng từ số dư đầu kỳ.");
        }
        requireNoEntriesBefore(conversionDate);
        OpeningBalance saved =
                documents.saveAndFlush(new OpeningBalance(orgUnitId, conversionDate, description.strip()));
        platform.notifyChange(TOPIC, saved.requireId());
        return saved;
    }

    /** Thay phần số dư tài khoản của chứng từ nháp (xem {@link #replace}). */
    @PreAuthorize("hasAuthority('accounting.opening-balance:create')")
    @Transactional
    public OpeningBalance replaceAccounts(List<OpeningBalance.AccountBalance> lines) {
        return replace(OpeningSection.ACCOUNT, document -> document.addAccounts(lines));
    }

    /** Thay phần công nợ theo hóa đơn của chứng từ nháp. */
    @PreAuthorize("hasAuthority('accounting.opening-balance:create')")
    @Transactional
    public OpeningBalance replaceOpenItems(List<OpeningBalance.OpenItem> lines) {
        return replace(OpeningSection.OPEN_ITEM, document -> document.addOpenItems(lines));
    }

    /** Thay phần thẻ TSCĐ của chứng từ nháp. */
    @PreAuthorize("hasAuthority('accounting.opening-balance:create')")
    @Transactional
    public OpeningBalance replaceAssets(List<OpeningBalance.Asset> lines) {
        return replace(OpeningSection.FIXED_ASSET, document -> document.addAssets(lines));
    }

    /** Thay phần thẻ chi phí chờ phân bổ của chứng từ nháp. */
    @PreAuthorize("hasAuthority('accounting.opening-balance:create')")
    @Transactional
    public OpeningBalance replaceDeferredItems(List<OpeningBalance.DeferredItem> lines) {
        return replace(OpeningSection.DEFERRED_EXPENSE, document -> document.addDeferredItems(lines));
    }

    /** Thay phần chi phí dở dang theo lệnh của chứng từ nháp. */
    @PreAuthorize("hasAuthority('accounting.opening-balance:create')")
    @Transactional
    public OpeningBalance replaceWipItems(List<OpeningBalance.WipItem> lines) {
        return replace(OpeningSection.WORK_IN_PROGRESS, document -> document.addWipItems(lines));
    }

    /**
     * Thay cả một phần của chứng từ nháp bằng các dòng mới (một lô nhập ghi chính thức, ADR 0045); mẫu nhập gọi trong transaction
     * ghi lô của {@code platform}. Nạp gốc bằng {@code PESSIMISTIC_FORCE_INCREMENT} trước khi đụng dòng (ETag tăng, hai lô đồng thời
     * xếp hàng).
     *
     * @throws BusinessException {@code OPENING_BALANCE_INVALID} khi chưa có chứng từ hoặc dòng sai dạng,
     *     {@code DOCUMENT_INVALID_STATE} khi chứng từ không còn nháp
     */
    private OpeningBalance replace(OpeningSection section, Consumer<OpeningBalance> fill) {
        OpeningBalance draft = requireDraftOfTenant();
        OpeningBalance locked = documents
                .findForLineEdit(draft.requireId())
                .orElseThrow(() -> new IllegalStateException("Chứng từ số dư đầu kỳ vừa mất"));
        locked.clear(section);
        documents.flush();
        fill.accept(locked);
        requireWellFormed(locked);
        OpeningBalance saved = documents.saveAndFlush(locked);
        platform.notifyChange(TOPIC, saved.requireId());
        return saved;
    }

    /**
     * Xóa chứng từ nháp cùng mọi dòng, để làm lại từ đầu.
     *
     * @throws BusinessException {@code CONFLICT}, {@code DOCUMENT_INVALID_STATE}
     */
    @PreAuthorize("hasAuthority('accounting.opening-balance:create')")
    @Transactional
    public void delete(UUID id, long expectedVersion) {
        OpeningBalance document = find(id);
        ETags.requireVersion(document, expectedVersion);
        if (document.getStatus() != DocumentStatus.DRAFT) {
            throw new BusinessException(
                    DocumentErrorCode.DOCUMENT_INVALID_STATE, "Chỉ xóa được chứng từ số dư đầu kỳ còn nháp.");
        }
        documents.delete(document);
        documents.flush();
        platform.notifyChange(TOPIC, id);
    }

    /**
     * Trình duyệt: đúng dạng, đối chiếu khớp, kiểm như lúc ghi sổ (tài khoản hạch toán được ở ngày chuyển đổi, đối tượng và đơn vị dùng
     * được, kỳ đang mở) và mã thẻ chưa có.
     *
     * @throws BusinessException {@code OPENING_BALANCE_INVALID}, {@code OPENING_BALANCE_MISMATCH}, các lỗi của sổ cái,
     *     {@code DOCUMENT_INVALID_STATE}
     */
    @PreAuthorize("hasAuthority('accounting.opening-balance:create')")
    @Transactional
    public OpeningBalance submit(UUID id, @Nullable String comment) {
        OpeningBalance document = find(id);
        requireReady(document);
        lifecycle.submit(document, comment);
        OpeningBalance saved = documents.saveAndFlush(document);
        platform.notifyChange(TOPIC, id);
        return saved;
    }

    /**
     * Duyệt một cấp. Duyệt đủ cấp thì kiểm lại như lúc trình dưới khóa độc quyền cây tài khoản (không bút toán nào lọt vào trước
     * ngày chuyển đổi giữa lúc kiểm và lúc ghi), ghi bút toán, tạo thẻ và chuyển {@code POSTED}.
     *
     * @throws BusinessException như {@link #submit}, {@code CONFLICT} và các lỗi của khung chứng từ
     */
    @PreAuthorize("hasAuthority('accounting.opening-balance:approve')")
    @Transactional
    public OpeningBalance approve(
            UUID id, long expectedVersion, @Nullable String comment, @Nullable String exceptionReason) {
        OpeningBalance document = find(id);
        ETags.requireVersion(document, expectedVersion);
        DocumentStatus status = lifecycle.approve(document, comment, exceptionReason);
        OpeningBalance saved = documents.saveAndFlush(document);
        if (status == DocumentStatus.APPROVED) {
            locks.exclusive(AccountingLocks.ACCOUNT_TREE);
            requireReady(saved);
            Posting posting = posting(saved);
            ledger.post(new LedgerPosting(
                    saved.getOrgUnitId(),
                    saved.getDocDate(),
                    LedgerSource.OPENING,
                    OpeningBalance.DOCUMENT_TYPE,
                    saved.requireId(),
                    saved.getDocNo(),
                    null,
                    null,
                    saved.getDescription(),
                    posting.lines(),
                    null,
                    posting.origins()));
            assetCards.create(
                    saved.getDocDate(),
                    saved.assets().stream().map(OpeningBalanceService::card).toList());
            deferredCards.create(
                    saved.getDocDate(),
                    saved.deferredItems().stream()
                            .map(OpeningBalanceService::card)
                            .toList());
            lifecycle.markPosted(saved);
            saved = documents.saveAndFlush(saved);
        }
        platform.notifyChange(TOPIC, id);
        return saved;
    }

    /**
     * Trả chứng từ đang chờ duyệt về nháp; ý kiến bắt buộc (ADR 0026).
     *
     * @throws BusinessException {@code CONFLICT}, {@code VALIDATION}, {@code DOCUMENT_INVALID_STATE}
     */
    @PreAuthorize("hasAuthority('accounting.opening-balance:approve')")
    @Transactional
    public OpeningBalance returnToDraft(UUID id, long expectedVersion, @Nullable String comment) {
        OpeningBalance document = find(id);
        ETags.requireVersion(document, expectedVersion);
        lifecycle.returnToDraft(document, comment);
        OpeningBalance saved = documents.saveAndFlush(document);
        platform.notifyChange(TOPIC, id);
        return saved;
    }

    /** Mọi điều kiện để ghi sổ, trừ quyền và vòng duyệt (dùng lúc trình và lúc duyệt cấp cuối). */
    private void requireReady(OpeningBalance document) {
        requireWellFormed(document);
        if (document.accounts().isEmpty()) {
            throw invalid("Chưa có số dư tài khoản nào.", "accounts", "Nạp tệp số dư tài khoản trước khi trình.");
        }
        OpeningReconciliation.Result reconciliation = reconcile(document);
        if (!reconciliation.ok()) {
            throw new BusinessException(
                    AccountingErrorCode.OPENING_BALANCE_MISMATCH,
                    "Số dư đầu kỳ chưa khớp: sửa tệp rồi nạp lại phần bị lệch.",
                    reconciliation.violations());
        }
        requireNoEntriesBefore(document.getDocDate());
        Posting posting = posting(document);
        requireLedgerAccepts(document, posting.lines(), posting.sources());
        requireCardsPostable(document);
        List<FieldViolation> taken = new ArrayList<>();
        List<OpeningBalance.Asset> assets = document.assets();
        for (int i = 0; i < assets.size(); i++) {
            if (assetCards.codeTaken(assets.get(i).code())) {
                taken.add(new FieldViolation("assets[" + i + "].code", "Đã có thẻ TSCĐ mã này."));
            }
        }
        List<OpeningBalance.DeferredItem> deferred = document.deferredItems();
        for (int i = 0; i < deferred.size(); i++) {
            if (deferredCards.codeTaken(deferred.get(i).code())) {
                taken.add(new FieldViolation("deferredItems[" + i + "].code", "Đã có thẻ chi phí chờ phân bổ mã này."));
            }
        }
        if (!taken.isEmpty()) {
            throw new BusinessException(AccountingErrorCode.OPENING_BALANCE_INVALID, "Có mã thẻ đã được dùng.", taken);
        }
    }

    /** Đối chiếu, với giá trị bán thành phẩm của phiếu nhập tồn đầu kỳ đã ghi sổ ở ngày chuyển đổi. */
    private OpeningReconciliation.Result reconcile(OpeningBalance document) {
        return OpeningReconciliation.of(
                document, inventory.openingValue(AccountingGroup.SEMI_FINISHED, document.getDocDate()));
    }

    private static void requireWellFormed(OpeningBalance document) {
        List<FieldViolation> problems = OpeningRules.problems(document);
        if (!problems.isEmpty()) {
            throw new BusinessException(
                    AccountingErrorCode.OPENING_BALANCE_INVALID, "Chứng từ số dư đầu kỳ có dòng sai.", problems);
        }
    }

    private void requireNoEntriesBefore(LocalDate conversionDate) {
        if (ledger.hasEntriesBefore(conversionDate)) {
            throw invalid(
                    "Sổ cái đã có bút toán trước ngày chuyển đổi " + conversionDate
                            + ": số dư đầu kỳ phải là bút toán đầu tiên của sổ cái.",
                    "docDate",
                    "Đã có bút toán trước ngày này.");
        }
    }

    /**
     * Kiểm bút toán như lúc ghi sổ nhưng nhận lỗi thay vì để nó ném qua proxy (ném qua proxy đánh dấu transaction phải rollback, ADR
     * 0033), rồi đổi trường {@code lines[i]} của sổ cái về dòng của chứng từ để người dùng biết sửa dòng nào.
     */
    private void requireLedgerAccepts(OpeningBalance document, List<LedgerLine> lines, List<String> sources) {
        Optional<BusinessException> problem = ledger.problemsOf(document.getOrgUnitId(), document.getDocDate(), lines);
        if (problem.isPresent()) {
            BusinessException e = problem.get();
            List<FieldViolation> mapped = new ArrayList<>();
            for (FieldViolation v : e.violations()) {
                Matcher m = LEDGER_FIELD.matcher(v.field());
                mapped.add(
                        m.matches()
                                ? new FieldViolation(
                                        field(sources.get(Integer.parseInt(m.group(1))), m.group(2)), v.message())
                                : v);
            }
            throw new BusinessException(e.errorCode(), e.detail(), mapped);
        }
    }

    /**
     * Tài khoản chi phí và bộ phận của thẻ phải hạch toán được, tài khoản hao mòn và 242 phải hạch toán được: kiểm bằng một bút toán
     * thử (Nợ chi phí, Có hao mòn hoặc 242, mỗi thẻ 1 đồng), như chứng từ ghi tăng và ghi nhận. Không kiểm thì thẻ tạo ra không
     * khấu hao, phân bổ được mà không có đường sửa.
     */
    private void requireCardsPostable(OpeningBalance document) {
        List<LedgerLine> lines = new ArrayList<>();
        List<String> sources = new ArrayList<>();
        List<OpeningBalance.Asset> assets = document.assets();
        for (int i = 0; i < assets.size(); i++) {
            OpeningBalance.Asset asset = assets.get(i);
            lines.add(trial(asset.expenseAccount(), true, asset.orgUnitId()));
            sources.add("assets[" + i + "].expenseAccount");
            lines.add(trial(asset.accumulatedAccount(), false, null));
            sources.add("assets[" + i + "].accumulatedAccount");
        }
        List<OpeningBalance.DeferredItem> deferred = document.deferredItems();
        for (int i = 0; i < deferred.size(); i++) {
            OpeningBalance.DeferredItem item = deferred.get(i);
            lines.add(trial(item.expenseAccount(), true, item.orgUnitId()));
            sources.add("deferredItems[" + i + "].expenseAccount");
            lines.add(trial(item.deferredAccount(), false, null));
            sources.add("deferredItems[" + i + "].deferredAccount");
        }
        if (!lines.isEmpty()) {
            requireLedgerAccepts(document, lines, sources);
        }
    }

    /**
     * Trường lỗi theo dòng nguồn: nguồn là cả dòng ({@code accounts[3]}) thì nối trường của sổ cái; nguồn đã chỉ một trường của thẻ
     * ({@code assets[0].expenseAccount}, bút toán thử) thì giữ nguyên, để người dùng biết sai tài khoản nào.
     */
    private static String field(String source, String ledgerField) {
        return source.endsWith("]") ? source + "." + ledgerField : source;
    }

    private static LedgerLine trial(String account, boolean debit, @Nullable UUID orgUnitId) {
        return new LedgerLine(
                account,
                debit ? BigDecimal.ONE : BigDecimal.ZERO,
                debit ? BigDecimal.ZERO : BigDecimal.ONE,
                null,
                null,
                null,
                orgUnitId);
    }

    /** Dòng bút toán, nguồn của từng dòng (để báo lỗi) và chứng từ gốc của khoản mở theo vị trí dòng. */
    private record Posting(List<LedgerLine> lines, List<String> sources, Map<Integer, OpenItemOrigin> origins) {}

    /**
     * Số dư tài khoản, trừ 131/331 (thay bằng từng hóa đơn có đối tượng: tổng bằng nhau vì đối chiếu đã khớp). Phần dở dang của 154 tách
     * thành từng dòng theo lệnh ở đơn vị phân xưởng; phần còn lại, không mang lệnh, là bán thành phẩm trong kho.
     */
    private Posting posting(OpeningBalance document) {
        List<LedgerLine> lines = new ArrayList<>();
        List<String> sources = new ArrayList<>();
        Map<Integer, OpenItemOrigin> origins = new HashMap<>();
        String text = document.getDescription();
        List<OpeningBalance.WipItem> wip = document.wipItems();
        Map<String, BigDecimal> wipByAccount = new HashMap<>();
        for (OpeningBalance.WipItem item : wip) {
            wipByAccount.merge(item.accountCode(), item.total(), BigDecimal::add);
        }
        List<OpeningBalance.AccountBalance> accounts = document.accounts();
        for (int i = 0; i < accounts.size(); i++) {
            OpeningBalance.AccountBalance account = accounts.get(i);
            BigDecimal inProgress = wipByAccount.getOrDefault(account.accountCode(), BigDecimal.ZERO);
            boolean allInProgress = inProgress.signum() > 0 && inProgress.compareTo(account.debit()) == 0;
            if (OpeningRules.partnerOf(account.accountCode()) == null && !allInProgress) {
                String description = account.description();
                lines.add(new LedgerLine(
                        account.accountCode(),
                        account.debit().subtract(inProgress),
                        account.credit(),
                        description == null ? text : description,
                        null,
                        null,
                        null));
                sources.add("accounts[" + i + "]");
            }
        }
        List<OpeningBalance.OpenItem> items = document.openItems();
        for (int i = 0; i < items.size(); i++) {
            OpeningBalance.OpenItem item = items.get(i);
            String description = item.description();
            origins.put(lines.size(), new OpenItemOrigin(item.invoiceNo(), item.invoiceDate(), item.dueDate()));
            lines.add(new LedgerLine(
                    item.accountCode(),
                    item.debit(),
                    item.credit(),
                    description == null ? "Hóa đơn " + item.invoiceNo() : description,
                    item.partnerType(),
                    item.partnerId(),
                    null));
            sources.add("openItems[" + i + "]");
        }
        Map<UUID, UUID> workshops = manufacturing
                .orders(wip.stream()
                        .map(OpeningBalance.WipItem::productionOrderId)
                        .collect(Collectors.toSet()))
                .stream()
                .collect(Collectors.toMap(ProductionOrderInfo::id, ProductionOrderInfo::orgUnitId));
        for (int i = 0; i < wip.size(); i++) {
            OpeningBalance.WipItem item = wip.get(i);
            lines.add(new LedgerLine(
                    item.accountCode(),
                    item.total(),
                    BigDecimal.ZERO,
                    "Chi phí dở dang đầu kỳ",
                    null,
                    null,
                    workshops.get(item.productionOrderId()),
                    null,
                    null,
                    item.productionOrderId()));
            sources.add("wipItems[" + i + "]");
        }
        return new Posting(lines, sources, origins);
    }

    private static OpeningAssetCards.OpeningAsset card(OpeningBalance.Asset asset) {
        return new OpeningAssetCards.OpeningAsset(
                asset.code(),
                asset.name(),
                asset.orgUnitId(),
                asset.assetAccount(),
                asset.accumulatedAccount(),
                asset.expenseAccount(),
                asset.originalCost(),
                asset.accumulatedDepreciation(),
                Math.max(1, asset.remainingMonths()),
                asset.inServiceDate());
    }

    private static OpeningDeferredExpenses.OpeningDeferredExpense card(OpeningBalance.DeferredItem item) {
        return new OpeningDeferredExpenses.OpeningDeferredExpense(
                item.code(),
                item.name(),
                item.orgUnitId(),
                item.deferredAccount(),
                item.expenseAccount(),
                item.remainingAmount(),
                item.remainingPeriods());
    }

    private OpeningBalance requireDraftOfTenant() {
        OpeningBalance document = documents
                .findOfTenant()
                .orElseThrow(() -> invalid(
                        "Chưa có chứng từ số dư đầu kỳ: lập chứng từ (ngày chuyển đổi) trước khi nạp tệp.",
                        "docDate",
                        "Chưa lập chứng từ số dư đầu kỳ."));
        if (document.getStatus() != DocumentStatus.DRAFT) {
            throw new BusinessException(
                    DocumentErrorCode.DOCUMENT_INVALID_STATE,
                    "Chứng từ số dư đầu kỳ không còn nháp: chỉ nạp tệp khi còn nháp (trả về nháp trước nếu đang chờ duyệt).");
        }
        return document;
    }

    private static BusinessException invalid(String detail, String field, String message) {
        return new BusinessException(
                AccountingErrorCode.OPENING_BALANCE_INVALID, detail, List.of(new FieldViolation(field, message)));
    }

    private OpeningBalance find(UUID id) {
        return documents
                .findById(id)
                .orElseThrow(() ->
                        new BusinessException(CommonErrorCode.NOT_FOUND, "Không tìm thấy chứng từ số dư đầu kỳ " + id));
    }
}
