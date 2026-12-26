package vn.mep.finance.internal.bank;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.finance.internal.FinanceLocks;
import vn.mep.finance.internal.bank.MatchableDocuments.Document;
import vn.mep.platform.PlatformApi;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.CurrentUser;

/**
 * Tự khớp các dòng chưa xử lý của một sao kê khi có dấu hiệu chắc chắn: nội dung có số phiếu, hoặc số tham chiếu ngân hàng trùng số ghi
 * trên phiếu thu, và chỉ đúng một phiếu thỏa. Không bao giờ đoán theo số tiền và ngày; dòng còn lại trả kèm lý do để khớp tay.
 */
@Service
public class BankAutoMatchService {

    private final BankStatementRepository statements;
    private final BankStatementLineRepository lines;
    private final MatchableDocuments documents;
    private final FinanceLocks locks;
    private final PlatformApi platform;
    private final Clock clock;

    BankAutoMatchService(
            BankStatementRepository statements,
            BankStatementLineRepository lines,
            MatchableDocuments documents,
            FinanceLocks locks,
            PlatformApi platform,
            Clock clock) {
        this.statements = statements;
        this.lines = lines;
        this.documents = documents;
        this.locks = locks;
        this.platform = platform;
        this.clock = clock;
    }

    /** Dòng chưa khớp được và lý do. */
    public record Remaining(UUID lineId, int lineNo, AutoMatchReason reason) {}

    public record Result(int matched, List<Remaining> remaining) {}

    private record Pick(BankStatementLine line, Document document) {}

    /**
     * Chạy lại nhiều lần được: chỉ xét dòng chưa xử lý.
     *
     * @throws BusinessException {@code NOT_FOUND}
     */
    @PreAuthorize("hasAuthority('finance.bank-statement:update')")
    @Transactional
    public Result autoMatch(UUID statementId) {
        locks.lock(FinanceLocks.BANK_SETTLEMENT);
        BankStatement statement = statements
                .findById(statementId)
                .orElseThrow(
                        () -> new BusinessException(CommonErrorCode.NOT_FOUND, "Không tìm thấy sao kê " + statementId));
        List<BankStatementLine> open = lines.findUnmatchedForUpdate(statementId);
        Map<BankStatementLine, AutoMatchReason> remaining =
                new TreeMap<>(Comparator.comparingInt(BankStatementLine::getLineNo));
        List<Pick> picks = new ArrayList<>();
        for (BankDirection direction : BankDirection.values()) {
            List<BankStatementLine> side = open.stream()
                    .filter(line -> line.getDirection() == direction)
                    .toList();
            pick(statement.getCashAccountId(), direction, side, picks, remaining);
        }
        int matched = apply(picks, remaining);
        if (matched > 0) {
            platform.notifyChange(BankStatementService.TOPIC, statementId);
        }
        return new Result(
                matched,
                remaining.entrySet().stream()
                        .map(entry -> new Remaining(
                                entry.getKey().requireId(), entry.getKey().getLineNo(), entry.getValue()))
                        .toList());
    }

    private void pick(
            UUID cash,
            BankDirection direction,
            List<BankStatementLine> side,
            List<Pick> picks,
            Map<BankStatementLine, AutoMatchReason> remaining) {
        Set<BankMatchDocType> hidden = direction.docTypes().stream()
                .filter(type -> !CurrentUser.require().hasPermission(type.readPermission()))
                .collect(Collectors.toSet());
        Map<UUID, Set<String>> numbers = new HashMap<>();
        Set<String> allRefs = new TreeSet<>();
        for (BankStatementLine line : side) {
            numbers.put(line.requireId(), DocumentNumbers.in(line.getDescription()));
            if (direction == BankDirection.IN
                    && !hidden.contains(BankMatchDocType.RECEIPT)
                    && line.getBankRef() != null) {
                allRefs.add(lower(line.getBankRef()));
            }
        }
        Map<String, Document> byNumber = new HashMap<>();
        for (BankMatchDocType type : direction.docTypes()) {
            if (hidden.contains(type)) {
                continue;
            }
            Set<String> ofType = numbers.values().stream()
                    .flatMap(found -> of(type, found).stream())
                    .collect(Collectors.toCollection(TreeSet::new));
            documents
                    .byNumbers(type, ofType)
                    .forEach(document -> Stream.of(document.docNo(), document.originalNo())
                            .filter(Objects::nonNull)
                            .forEach(number -> byNumber.put(number, document)));
        }
        Map<String, List<Document>> byRef = documents.byBankRefs(cash, allRefs).stream()
                .collect(Collectors.groupingBy(document -> lower(Objects.requireNonNull(document.bankRef()))));
        for (BankStatementLine line : side) {
            Set<String> found = Objects.requireNonNull(numbers.get(line.requireId()));
            List<Document> sameRef =
                    line.getBankRef() == null ? List.of() : byRef.getOrDefault(lower(line.getBankRef()), List.of());
            AutoMatchReason reason = pickOne(cash, direction, line, found, byNumber, sameRef, picks);
            if (reason != null) {
                remaining.put(
                        line, isHidden(hidden, direction, found, reason) ? AutoMatchReason.NO_PERMISSION : reason);
            }
        }
    }

    /** Không tìm thấy phiếu vì người bấm không được xem loại phiếu mà dòng nêu, hoặc loại phiếu thường gặp của chiều này. */
    private static boolean isHidden(
            Set<BankMatchDocType> hidden, BankDirection direction, Set<String> found, AutoMatchReason reason) {
        if (reason != AutoMatchReason.DOCUMENT_NOT_FOUND && reason != AutoMatchReason.NO_REFERENCE) {
            return false;
        }
        return hidden.contains(direction.docTypes().get(0))
                || hidden.stream().anyMatch(type -> !of(type, found).isEmpty());
    }

    /** Thêm vào {@code picks} khi chỉ có đúng một phiếu; không thì trả lý do. */
    private static @Nullable AutoMatchReason pickOne(
            UUID cash,
            BankDirection direction,
            BankStatementLine line,
            Set<String> found,
            Map<String, Document> byNumber,
            List<Document> sameRef,
            List<Pick> picks) {
        List<Document> numbered = new ArrayList<>();
        boolean mentioned = false;
        for (BankMatchDocType type : direction.docTypes()) {
            Set<String> ofType = of(type, found);
            // Phiếu đảo được nêu bằng cả số của nó lẫn số phiếu gốc thì vẫn là một phiếu.
            Set<@Nullable Document> named = new HashSet<>();
            ofType.forEach(number -> named.add(byNumber.get(number)));
            if (named.size() > 1) {
                return AutoMatchReason.AMBIGUOUS;
            }
            mentioned |= !ofType.isEmpty();
            named.stream().filter(Objects::nonNull).forEach(numbered::add);
        }
        if (numbered.isEmpty() && sameRef.isEmpty()) {
            return mentioned ? AutoMatchReason.DOCUMENT_NOT_FOUND : AutoMatchReason.NO_REFERENCE;
        }
        // Các dấu hiệu chỉ hai nơi khác nhau: phiếu chi không nằm trong lệnh được nêu, hoặc số tham chiếu của phiếu
        // khác.
        for (Document order : numbered) {
            if (order.type() == BankMatchDocType.TRANSFER_ORDER
                    && numbered.stream()
                            .anyMatch(payment -> payment.type() == BankMatchDocType.PAYMENT
                                    && !order.id().equals(payment.orderId()))) {
                return AutoMatchReason.AMBIGUOUS;
            }
        }
        if (!numbered.isEmpty()
                && sameRef.stream()
                        .anyMatch(other -> numbered.stream()
                                .noneMatch(document -> document.id().equals(other.id())))) {
            return AutoMatchReason.AMBIGUOUS;
        }
        List<Document> candidates = numbered.isEmpty() ? sameRef : numbered;
        List<Document> usable = candidates.stream()
                .filter(document -> document.problem(cash, line.getAmount()) == null)
                .toList();
        if (usable.isEmpty()) {
            return candidates.get(0).problem(cash, line.getAmount());
        }
        // Nêu cả phiếu và lệnh của nó mà cả hai cùng vừa số tiền thì lệnh chỉ có một phiếu: khớp phiếu.
        if (usable.size() > 1 && numbered.isEmpty()) {
            return AutoMatchReason.AMBIGUOUS;
        }
        picks.add(new Pick(line, usable.get(0)));
        return null;
    }

    private static Set<String> of(BankMatchDocType type, Set<String> numbers) {
        return numbers.stream()
                .filter(number -> number.startsWith(type.prefix() + "-"))
                .collect(Collectors.toSet());
    }

    /** Các dòng cùng trỏ một phiếu phải vừa với phiếu đó, nếu không thì không dòng nào trong nhóm được khớp. */
    private int apply(List<Pick> picks, Map<BankStatementLine, AutoMatchReason> remaining) {
        UUID by = CurrentUser.require().userId();
        Instant at = Instant.now(clock);
        List<BankStatementLine> changed = new ArrayList<>();
        Map<UUID, List<Pick>> byDocument = picks.stream()
                .collect(Collectors.groupingBy(pick -> pick.document().id()));
        Set<UUID> ordersOfPayments = picks.stream()
                .map(pick -> pick.document().orderId())
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        for (List<Pick> group : byDocument.values()) {
            Document document = group.get(0).document();
            boolean orderAndItsPayment = ordersOfPayments.contains(document.id())
                    || (document.orderId() != null && byDocument.containsKey(document.orderId()));
            AutoMatchReason problem = orderAndItsPayment ? AutoMatchReason.AMBIGUOUS : groupProblem(group);
            for (Pick pick : group) {
                if (problem == null) {
                    pick.line()
                            .match(
                                    pick.document().type(),
                                    pick.document().id(),
                                    pick.document().shared(),
                                    BankMatchMethod.AUTO,
                                    by,
                                    at);
                    changed.add(pick.line());
                } else {
                    remaining.put(pick.line(), problem);
                }
            }
        }
        lines.saveAllAndFlush(changed);
        return changed.size();
    }

    private static @Nullable AutoMatchReason groupProblem(List<Pick> group) {
        Document document = group.get(0).document();
        if (!document.shared()) {
            return group.size() == 1 ? null : AutoMatchReason.AMBIGUOUS;
        }
        BigDecimal total = group.stream().map(pick -> pick.line().getAmount()).reduce(BigDecimal.ZERO, BigDecimal::add);
        return total.compareTo(document.remaining()) <= 0 ? null : AutoMatchReason.AMOUNT_DIFFERS;
    }

    private static String lower(String value) {
        return value.toLowerCase(Locale.ROOT);
    }
}
