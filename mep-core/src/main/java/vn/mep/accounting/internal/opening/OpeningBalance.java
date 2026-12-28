package vn.mep.accounting.internal.opening;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.ToIntFunction;
import org.jspecify.annotations.Nullable;
import vn.mep.accounting.internal.gl.PartnerType;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.DocumentEntity;
import vn.mep.platform.kernel.RetentionClass;

/**
 * Chứng từ số dư đầu kỳ, ánh xạ {@code acc.opening_balance} (ADR 0045): loại {@value #DOCUMENT_TYPE}, số {@code SDDK-<năm>-<6 chữ
 * số>} cấp khi duyệt, lưu {@code R10}, tách nhiệm {@code FULL} (người nạp tệp không duyệt được), luồng duyệt theo tổng Nợ của số dư
 * tài khoản. Mỗi tenant một chứng từ; ngày chứng từ là ngày chuyển đổi (ngày đầu tháng). Năm phần dòng, mỗi phần chỉ thay cả phần
 * (một lô nhập ghi chính thức là một lần thay).
 */
@Entity
@Table(schema = "acc", name = "opening_balance")
@AuditTrail
public class OpeningBalance extends DocumentEntity {

    /** Mã loại chứng từ (khóa của bộ cấp số và luồng duyệt). */
    public static final String DOCUMENT_TYPE = "OPENING_BALANCE";

    /** Số dư một tài khoản loại 1–4: đúng một bên dương. */
    public record AccountBalance(
            String accountCode,
            BigDecimal debit,
            BigDecimal credit,
            @Nullable String description) {
        public AccountBalance {
            Objects.requireNonNull(accountCode, "accountCode");
            Objects.requireNonNull(debit, "debit");
            Objects.requireNonNull(credit, "credit");
        }

        /** Nợ trừ Có. */
        public BigDecimal net() {
            return debit.subtract(credit);
        }
    }

    /** Một hóa đơn còn mở của khách hàng (131) hoặc nhà cung cấp (331): số còn phải thu ở bên Nợ, còn phải trả ở bên Có. */
    public record OpenItem(
            String accountCode,
            PartnerType partnerType,
            UUID partnerId,
            String invoiceNo,
            LocalDate invoiceDate,
            @Nullable LocalDate dueDate,
            BigDecimal debit,
            BigDecimal credit,
            @Nullable String description) {
        public OpenItem {
            Objects.requireNonNull(accountCode, "accountCode");
            Objects.requireNonNull(partnerType, "partnerType");
            Objects.requireNonNull(partnerId, "partnerId");
            Objects.requireNonNull(invoiceNo, "invoiceNo");
            Objects.requireNonNull(invoiceDate, "invoiceDate");
            Objects.requireNonNull(debit, "debit");
            Objects.requireNonNull(credit, "credit");
        }

        public BigDecimal net() {
            return debit.subtract(credit);
        }
    }

    /** Một thẻ TSCĐ đầu kỳ; {@code remainingMonths} là số tháng còn khấu hao kể từ tháng chuyển đổi (0 khi đã khấu hao hết). */
    public record Asset(
            String code,
            String name,
            UUID orgUnitId,
            String assetAccount,
            String accumulatedAccount,
            String expenseAccount,
            BigDecimal originalCost,
            BigDecimal accumulatedDepreciation,
            int remainingMonths,
            LocalDate inServiceDate) {
        public Asset {
            Objects.requireNonNull(code, "code");
            Objects.requireNonNull(name, "name");
            Objects.requireNonNull(orgUnitId, "orgUnitId");
            Objects.requireNonNull(assetAccount, "assetAccount");
            Objects.requireNonNull(accumulatedAccount, "accumulatedAccount");
            Objects.requireNonNull(expenseAccount, "expenseAccount");
            Objects.requireNonNull(originalCost, "originalCost");
            Objects.requireNonNull(accumulatedDepreciation, "accumulatedDepreciation");
            Objects.requireNonNull(inServiceDate, "inServiceDate");
        }
    }

    /** Một thẻ chi phí chờ phân bổ đầu kỳ: số còn lại chưa phân bổ và số tháng còn lại. */
    public record DeferredItem(
            String code,
            String name,
            UUID orgUnitId,
            String deferredAccount,
            String expenseAccount,
            BigDecimal remainingAmount,
            int remainingPeriods) {
        public DeferredItem {
            Objects.requireNonNull(code, "code");
            Objects.requireNonNull(name, "name");
            Objects.requireNonNull(orgUnitId, "orgUnitId");
            Objects.requireNonNull(deferredAccount, "deferredAccount");
            Objects.requireNonNull(expenseAccount, "expenseAccount");
            Objects.requireNonNull(remainingAmount, "remainingAmount");
        }
    }

    /** Chi phí dở dang đầu kỳ của một lệnh sản xuất, chia nguyên vật liệu, nhân công, chung (tài khoản 154). */
    public record WipItem(
            UUID productionOrderId,
            String accountCode,
            BigDecimal materialAmount,
            BigDecimal laborAmount,
            BigDecimal overheadAmount) {
        public WipItem {
            Objects.requireNonNull(productionOrderId, "productionOrderId");
            Objects.requireNonNull(accountCode, "accountCode");
            Objects.requireNonNull(materialAmount, "materialAmount");
            Objects.requireNonNull(laborAmount, "laborAmount");
            Objects.requireNonNull(overheadAmount, "overheadAmount");
        }

        public BigDecimal total() {
            return materialAmount.add(laborAmount).add(overheadAmount);
        }
    }

    @Column(name = "description", nullable = false)
    private String description;

    @OneToMany(mappedBy = "openingBalance", cascade = CascadeType.ALL, orphanRemoval = true)
    private List<OpeningAccountLine> accountLines = new ArrayList<>();

    @OneToMany(mappedBy = "openingBalance", cascade = CascadeType.ALL, orphanRemoval = true)
    private List<OpeningOpenItemLine> openItemLines = new ArrayList<>();

    @OneToMany(mappedBy = "openingBalance", cascade = CascadeType.ALL, orphanRemoval = true)
    private List<OpeningAssetLine> assetLines = new ArrayList<>();

    @OneToMany(mappedBy = "openingBalance", cascade = CascadeType.ALL, orphanRemoval = true)
    private List<OpeningDeferredLine> deferredLines = new ArrayList<>();

    @OneToMany(mappedBy = "openingBalance", cascade = CascadeType.ALL, orphanRemoval = true)
    private List<OpeningWipLine> wipLines = new ArrayList<>();

    /** Dành cho JPA. */
    protected OpeningBalance() {
        this.description = "";
    }

    OpeningBalance(UUID orgUnitId, LocalDate conversionDate, String description) {
        super(orgUnitId, conversionDate, RetentionClass.R10);
        this.description = Objects.requireNonNull(description, "description");
    }

    @Override
    public String documentType() {
        return DOCUMENT_TYPE;
    }

    @Override
    public String numberPrefix() {
        return "SDDK";
    }

    @Override
    public String permissionBase() {
        return "accounting.opening-balance";
    }

    @Override
    public String documentSummary() {
        return description;
    }

    @Override
    public BigDecimal approvalAmount() {
        return accounts().stream().map(AccountBalance::debit).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    @Override
    public Object contentForHash() {
        Map<String, @Nullable Object> content = new LinkedHashMap<>();
        content.put("docNo", getDocNo());
        content.put("docDate", getDocDate());
        content.put("orgUnitId", getOrgUnitId());
        content.put("description", description);
        content.put("accounts", accounts());
        content.put("openItems", openItems());
        content.put("assets", assets());
        content.put("deferredItems", deferredItems());
        // Chỉ có mặt khi có dòng, để mã băm của chứng từ ghi sổ trước GĐ 3 không đổi.
        if (!wipLines.isEmpty()) {
            content.put("wipItems", wipItems());
        }
        return content;
    }

    public String getDescription() {
        return description;
    }

    public List<AccountBalance> accounts() {
        return sorted(accountLines, OpeningAccountLine::getLineNo).stream()
                .map(OpeningAccountLine::content)
                .toList();
    }

    public List<OpenItem> openItems() {
        return sorted(openItemLines, OpeningOpenItemLine::getLineNo).stream()
                .map(OpeningOpenItemLine::content)
                .toList();
    }

    public List<Asset> assets() {
        return sorted(assetLines, OpeningAssetLine::getLineNo).stream()
                .map(OpeningAssetLine::content)
                .toList();
    }

    public List<DeferredItem> deferredItems() {
        return sorted(deferredLines, OpeningDeferredLine::getLineNo).stream()
                .map(OpeningDeferredLine::content)
                .toList();
    }

    public List<WipItem> wipItems() {
        return sorted(wipLines, OpeningWipLine::getLineNo).stream()
                .map(OpeningWipLine::content)
                .toList();
    }

    /**
     * Xóa mọi dòng của một phần. Hibernate chèn trước khi xóa trong một lần flush, nên người gọi flush sau bước này rồi mới
     * {@code add…}, không thì số dòng mới đụng chỉ mục duy nhất của số dòng cũ.
     */
    void clear(OpeningSection section) {
        requireDraft();
        switch (section) {
            case ACCOUNT -> accountLines.clear();
            case OPEN_ITEM -> openItemLines.clear();
            case FIXED_ASSET -> assetLines.clear();
            case DEFERRED_EXPENSE -> deferredLines.clear();
            case WORK_IN_PROGRESS -> wipLines.clear();
        }
    }

    void addAccounts(List<AccountBalance> balances) {
        requireDraft();
        for (AccountBalance balance : balances) {
            accountLines.add(new OpeningAccountLine(this, accountLines.size() + 1, balance));
        }
    }

    void addOpenItems(List<OpenItem> items) {
        requireDraft();
        for (OpenItem item : items) {
            openItemLines.add(new OpeningOpenItemLine(this, openItemLines.size() + 1, item));
        }
    }

    void addAssets(List<Asset> assets) {
        requireDraft();
        for (Asset asset : assets) {
            assetLines.add(new OpeningAssetLine(this, assetLines.size() + 1, asset));
        }
    }

    void addDeferredItems(List<DeferredItem> items) {
        requireDraft();
        for (DeferredItem item : items) {
            deferredLines.add(new OpeningDeferredLine(this, deferredLines.size() + 1, item));
        }
    }

    void addWipItems(List<WipItem> items) {
        requireDraft();
        for (WipItem item : items) {
            wipLines.add(new OpeningWipLine(this, wipLines.size() + 1, item));
        }
    }

    /** Số dòng của từng phần (cho phần đầu của chứng từ khi xem). */
    Map<OpeningSection, Integer> lineCounts() {
        Map<OpeningSection, Integer> counts = new LinkedHashMap<>();
        counts.put(OpeningSection.ACCOUNT, accountLines.size());
        counts.put(OpeningSection.OPEN_ITEM, openItemLines.size());
        counts.put(OpeningSection.FIXED_ASSET, assetLines.size());
        counts.put(OpeningSection.DEFERRED_EXPENSE, deferredLines.size());
        counts.put(OpeningSection.WORK_IN_PROGRESS, wipLines.size());
        return counts;
    }

    private static <T> List<T> sorted(List<T> lines, ToIntFunction<T> lineNo) {
        List<T> copy = new ArrayList<>(lines);
        copy.sort(Comparator.comparingInt(lineNo));
        return Collections.unmodifiableList(copy);
    }
}
