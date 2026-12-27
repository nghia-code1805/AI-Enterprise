package vn.mep.accounting.internal.disposal;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.accounting.internal.AccountingErrorCode;
import vn.mep.accounting.internal.allocation.DeferredExpense;
import vn.mep.accounting.internal.allocation.DeferredExpenseStatus;
import vn.mep.accounting.internal.allocation.ExpenseWriteOffs;
import vn.mep.accounting.internal.asset.AssetWriteOffs;
import vn.mep.accounting.internal.asset.FixedAsset;
import vn.mep.accounting.internal.asset.FixedAssetStatus;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.FieldViolation;

/**
 * Tính dòng ghi giảm từ thẻ và đóng, mở lại thẻ (ADR 0070, thiết kế lát 4 mục 4 và 5). Mọi điều kiện của thẻ nằm ở đây; lỗi được gom, mỗi lý do
 * một dòng {@code errors[]}.
 */
@Component
@Transactional(propagation = Propagation.MANDATORY)
class DisposalCards {

    static final String OTHER_EXPENSE = "811";
    private static final String MISSING_ASSET = "1381";

    /** Thẻ người lập chọn; {@code writeOffAccount} trống thì lấy mặc định. */
    record Selection(
            @Nullable UUID fixedAssetId,
            @Nullable UUID deferredExpenseId,
            @Nullable String writeOffAccount) {}

    private final AssetWriteOffs assets;
    private final ExpenseWriteOffs expenses;
    private final JdbcClient jdbc;

    DisposalCards(AssetWriteOffs assets, ExpenseWriteOffs expenses, JdbcClient jdbc) {
        this.assets = assets;
        this.expenses = expenses;
        this.jdbc = jdbc;
    }

    /** Thẻ của các dòng đã lập, để tính lại. Tài khoản mặc định của thẻ 242 đi theo thẻ, tài khoản người lập chọn thì giữ. */
    static List<Selection> selectionsOf(AssetDisposal disposal) {
        return disposal.sortedLines().stream()
                .map(line -> new Selection(
                        line.getFixedAssetId(),
                        line.getDeferredExpenseId(),
                        line.getDeferredExpenseId() == null
                                        || line.getWriteOffAccount().startsWith(OTHER_EXPENSE)
                                ? line.getWriteOffAccount()
                                : null))
                .toList();
    }

    /**
     * Tính dòng cho các thẻ được chọn; {@code locked} thì khóa thẻ trước khi đọc.
     *
     * @throws BusinessException {@code ASSET_DISPOSAL_INVALID}
     */
    List<AssetDisposalLine.Content> compute(
            AssetDisposalKind kind, LocalDate docDate, List<Selection> selections, boolean locked) {
        List<FieldViolation> violations = new ArrayList<>();
        requireOneCardEach(selections, violations);
        if (!violations.isEmpty()) {
            throw invalid(violations);
        }
        Set<UUID> assetIds = ids(selections, Selection::fixedAssetId);
        Set<UUID> expenseIds = ids(selections, Selection::deferredExpenseId);
        Map<UUID, FixedAsset> assetCards = assetsById(assetIds, locked);
        Map<UUID, DeferredExpense> expenseCards = expensesById(expenseIds, locked);
        YearMonth month = YearMonth.from(docDate);
        Set<UUID> depreciatedLater = assets.depreciatedAfter(assetIds, month);
        Set<UUID> allocatedLater = expenses.allocatedAfter(expenseIds, month);
        Map<UUID, LocalDate> bookedOn = bookedOn(assetCards.values(), expenseCards.values());

        List<AssetDisposalLine.Content> lines = new ArrayList<>();
        for (int i = 0; i < selections.size(); i++) {
            Selection selection = selections.get(i);
            List<String> problems = new ArrayList<>();
            if (selection.fixedAssetId() != null) {
                FixedAsset card = assetCards.get(selection.fixedAssetId());
                if (card == null) {
                    problems.add("Không có thẻ tài sản cố định này.");
                } else {
                    check(card, docDate, depreciatedLater, bookedOn, problems);
                    lines.add(line(card, kind, month, selection.writeOffAccount(), problems));
                }
            } else {
                DeferredExpense card = expenseCards.get(selection.deferredExpenseId());
                if (card == null) {
                    problems.add("Không có thẻ chi phí chờ phân bổ này.");
                } else {
                    check(card, docDate, allocatedLater, bookedOn, problems);
                    lines.add(line(card, selection.writeOffAccount(), problems));
                }
            }
            String field = "lines[" + i + "]";
            problems.forEach(problem -> violations.add(new FieldViolation(field, problem)));
        }
        if (!violations.isEmpty()) {
            throw invalid(violations);
        }
        return lines;
    }

    /** Đóng các thẻ của chứng từ vừa duyệt; thẻ đã khóa và kiểm ở {@link #compute}. */
    void close(AssetDisposal disposal) {
        Map<UUID, FixedAsset> assetCards = assetsById(ids(disposal, AssetDisposalLine::getFixedAssetId), true);
        Map<UUID, DeferredExpense> expenseCards =
                expensesById(ids(disposal, AssetDisposalLine::getDeferredExpenseId), true);
        for (AssetDisposalLine line : disposal.sortedLines()) {
            UUID assetId = line.getFixedAssetId();
            if (assetId != null) {
                assets.dispose(
                        Objects.requireNonNull(assetCards.get(assetId), "card"),
                        disposal.getDocDate(),
                        disposal.requireId(),
                        line.getDepreciationAmount());
            } else {
                expenses.end(
                        Objects.requireNonNull(expenseCards.get(line.getDeferredExpenseId()), "card"),
                        disposal.getDocDate(),
                        disposal.requireId());
            }
        }
    }

    /** Mở lại các thẻ mà {@code original} đã đóng. */
    void reopen(AssetDisposal original) {
        Map<UUID, FixedAsset> assetCards = assetsById(ids(original, AssetDisposalLine::getFixedAssetId), true);
        Map<UUID, DeferredExpense> expenseCards =
                expensesById(ids(original, AssetDisposalLine::getDeferredExpenseId), true);
        for (AssetDisposalLine line : original.sortedLines()) {
            UUID assetId = line.getFixedAssetId();
            if (assetId != null) {
                assets.restore(
                        Objects.requireNonNull(assetCards.get(assetId), "card"),
                        original.requireId(),
                        line.getDepreciationAmount());
            } else {
                expenses.restore(
                        Objects.requireNonNull(expenseCards.get(line.getDeferredExpenseId()), "card"),
                        original.requireId());
            }
        }
    }

    /** Lý do chưa đảo được {@code original}: tháng đã chạy khấu hao, phân bổ sẽ thiếu phần của thẻ dùng lại. */
    List<String> reversalProblems(AssetDisposal original, boolean locked) {
        Map<UUID, FixedAsset> assetCards = assetsById(ids(original, AssetDisposalLine::getFixedAssetId), locked);
        Map<UUID, DeferredExpense> expenseCards =
                expensesById(ids(original, AssetDisposalLine::getDeferredExpenseId), locked);
        List<String> problems = new ArrayList<>();
        for (AssetDisposalLine line : original.sortedLines()) {
            UUID assetId = line.getFixedAssetId();
            if (assetId != null) {
                FixedAsset card = Objects.requireNonNull(assetCards.get(assetId), "card");
                assets.runWithoutCard(card, line.getAccumulatedBefore())
                        .ifPresent(month -> problems.add("Thẻ tài sản " + card.getCode()
                                + " chưa có khấu hao trong bảng tháng " + text(month)
                                + " đã ghi sổ; đảo chứng từ khấu hao tháng đó trước."));
            } else {
                DeferredExpense card = Objects.requireNonNull(expenseCards.get(line.getDeferredExpenseId()), "card");
                expenses.runWithoutCard(card)
                        .ifPresent(month -> problems.add("Thẻ chi phí " + card.getCode()
                                + " chưa có phân bổ trong bảng tháng " + text(month)
                                + " đã ghi sổ; đảo chứng từ phân bổ tháng đó trước."));
            }
        }
        return problems;
    }

    private static void requireOneCardEach(List<Selection> selections, List<FieldViolation> violations) {
        Set<UUID> seen = new HashSet<>();
        for (int i = 0; i < selections.size(); i++) {
            UUID assetId = selections.get(i).fixedAssetId();
            UUID expenseId = selections.get(i).deferredExpenseId();
            if ((assetId == null) == (expenseId == null)) {
                violations.add(new FieldViolation(
                        "lines[" + i + "]", "Mỗi dòng chọn đúng một thẻ: tài sản cố định hoặc chi phí chờ phân bổ."));
            } else if (!seen.add(assetId != null ? assetId : Objects.requireNonNull(expenseId))) {
                violations.add(new FieldViolation("lines[" + i + "]", "Thẻ này đã có ở dòng khác."));
            }
        }
    }

    private static void check(
            FixedAsset card,
            LocalDate docDate,
            Set<UUID> depreciatedLater,
            Map<UUID, LocalDate> bookedOn,
            List<String> problems) {
        String name = "Thẻ tài sản " + card.getCode();
        if (card.getStatus() != FixedAssetStatus.ACTIVE) {
            problems.add(name + (card.getStatus() == FixedAssetStatus.CANCELLED ? " đã hủy." : " đã ghi giảm."));
            return;
        }
        LocalDate booked = bookedOn.get(card.requireId());
        LocalDate from = booked != null && booked.isAfter(card.getInServiceDate()) ? booked : card.getInServiceDate();
        if (docDate.isBefore(from)) {
            problems.add(
                    name + " được đưa vào sử dụng và ghi sổ từ " + from + "; ngày ghi giảm không được trước ngày đó.");
        }
        if (depreciatedLater.contains(card.requireId())) {
            problems.add(name + " đã khấu hao tháng sau ngày ghi giảm; đảo chứng từ khấu hao tháng đó trước.");
        }
    }

    private static void check(
            DeferredExpense card,
            LocalDate docDate,
            Set<UUID> allocatedLater,
            Map<UUID, LocalDate> bookedOn,
            List<String> problems) {
        String name = "Thẻ chi phí " + card.getCode();
        if (card.getStatus() != DeferredExpenseStatus.ACTIVE) {
            problems.add(name + (card.getStatus() == DeferredExpenseStatus.CANCELLED ? " đã hủy." : " đã kết thúc."));
            return;
        }
        LocalDate booked = bookedOn.get(card.requireId());
        if (booked != null && docDate.isBefore(booked)) {
            problems.add(name + " được ghi nhận từ " + booked + "; ngày ghi giảm không được trước ngày đó.");
        }
        if (card.getRemainingAmount().signum() == 0) {
            problems.add(name + " đã phân bổ hết, không còn gì để ghi giảm.");
        }
        if (allocatedLater.contains(card.requireId())) {
            problems.add(name + " đã phân bổ tháng sau ngày ghi giảm; đảo chứng từ phân bổ tháng đó trước.");
        }
    }

    private AssetDisposalLine.Content line(
            FixedAsset card,
            AssetDisposalKind kind,
            YearMonth month,
            @Nullable String chosenAccount,
            List<String> problems) {
        String account = chosenAccount == null ? OTHER_EXPENSE : chosenAccount;
        if (!account.startsWith(OTHER_EXPENSE)
                && !(kind == AssetDisposalKind.LOSS && account.startsWith(MISSING_ASSET))) {
            problems.add("Giá trị còn lại của tài sản ghi vào 811, hoặc 1381 khi mất chưa rõ nguyên nhân.");
        }
        BigDecimal missing = assets.missingDepreciation(card, month);
        return new AssetDisposalLine.Content(
                card.requireId(),
                null,
                card.getOriginalCost(),
                card.getAccumulatedDepreciation(),
                missing,
                card.getNetBookValue().subtract(missing),
                account,
                card.getAssetAccount(),
                card.getAccumulatedAccount(),
                card.getExpenseAccount(),
                card.getOrgUnitId());
    }

    private static AssetDisposalLine.Content line(
            DeferredExpense card, @Nullable String chosenAccount, List<String> problems) {
        String account = chosenAccount == null ? card.getExpenseAccount() : chosenAccount;
        if (!account.startsWith(OTHER_EXPENSE) && !account.equals(card.getExpenseAccount())) {
            problems.add(
                    "Phần chưa phân bổ ghi vào tài khoản chi phí của thẻ (" + card.getExpenseAccount() + ") hoặc 811.");
        }
        return new AssetDisposalLine.Content(
                null,
                card.requireId(),
                card.getTotalAmount(),
                card.getAllocatedAmount(),
                BigDecimal.ZERO,
                card.getRemainingAmount(),
                account,
                card.getDeferredAccount(),
                null,
                card.getExpenseAccount(),
                card.getOrgUnitId());
    }

    /** Ngày chứng từ sinh ra thẻ vào sổ cái, theo id thẻ: ghi giảm trước ngày đó thì tài khoản của thẻ âm. */
    private Map<UUID, LocalDate> bookedOn(Collection<FixedAsset> assetCards, Collection<DeferredExpense> expenseCards) {
        Map<UUID, @Nullable UUID> sources = new HashMap<>();
        for (FixedAsset card : assetCards) {
            sources.put(card.requireId(), first(card.getAcquisitionId(), card.getSourceDocId()));
        }
        for (DeferredExpense card : expenseCards) {
            sources.put(card.requireId(), first(card.getRecognitionId(), card.getSourceDocId()));
        }
        Set<UUID> docs = sources.values().stream().filter(Objects::nonNull).collect(Collectors.toSet());
        Map<UUID, LocalDate> dates = new HashMap<>();
        if (!docs.isEmpty()) {
            jdbc.sql("""
                            select source_doc_id, min(entry_date) as booked_on from acc.journal_entry
                            where source_doc_id in (:docs) group by source_doc_id
                            """).param("docs", docs).query(row -> {
                dates.put(row.getObject("source_doc_id", UUID.class), row.getObject("booked_on", LocalDate.class));
            });
        }
        // Thẻ không có chứng từ nguồn là thẻ nhập số dư đầu kỳ.
        LocalDate opening = jdbc.sql("select entry_date from acc.journal_entry where source_type = 'OPENING'")
                .query(LocalDate.class)
                .optional()
                .orElse(null);
        Map<UUID, LocalDate> bookedOn = new HashMap<>();
        sources.forEach((card, doc) -> {
            LocalDate date = doc == null ? opening : dates.get(doc);
            if (date != null) {
                bookedOn.put(card, date);
            }
        });
        return bookedOn;
    }

    private static @Nullable UUID first(@Nullable UUID own, @Nullable UUID other) {
        return own != null ? own : other;
    }

    private Map<UUID, FixedAsset> assetsById(Set<UUID> ids, boolean locked) {
        return (locked ? assets.cardsForUpdate(ids) : assets.cards(ids))
                .stream().collect(Collectors.toMap(FixedAsset::requireId, Function.identity()));
    }

    private Map<UUID, DeferredExpense> expensesById(Set<UUID> ids, boolean locked) {
        return (locked ? expenses.cardsForUpdate(ids) : expenses.cards(ids))
                .stream().collect(Collectors.toMap(DeferredExpense::requireId, Function.identity()));
    }

    private static Set<UUID> ids(AssetDisposal disposal, Function<AssetDisposalLine, @Nullable UUID> id) {
        return ids(disposal.sortedLines(), id);
    }

    private static <T> Set<UUID> ids(List<T> items, Function<T, @Nullable UUID> id) {
        Set<UUID> ids = new HashSet<>();
        for (T item : items) {
            UUID value = id.apply(item);
            if (value != null) {
                ids.add(value);
            }
        }
        return ids;
    }

    private static String text(YearMonth month) {
        return month.getMonthValue() + "/" + month.getYear();
    }

    private static BusinessException invalid(List<FieldViolation> violations) {
        return new BusinessException(
                AccountingErrorCode.ASSET_DISPOSAL_INVALID, "Chứng từ ghi giảm không hợp lệ.", violations);
    }
}
