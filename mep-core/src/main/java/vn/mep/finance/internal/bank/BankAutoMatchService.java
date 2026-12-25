package vn.mep.finance.internal.bank;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;
import java.util.stream.Collectors;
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
        locks.lock(BankStatementService.MATCH_LOCK);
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
            if (CurrentUser.require().hasPermission(BankStatementService.readPermission(direction))) {
                pick(statement.getCashAccountId(), direction.docType(), side, picks, remaining);
            } else {
                side.forEach(line -> remaining.put(line, AutoMatchReason.NO_PERMISSION));
            }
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
            BankMatchDocType type,
            List<BankStatementLine> side,
            List<Pick> picks,
            Map<BankStatementLine, AutoMatchReason> remaining) {
        Map<UUID, Set<String>> numbers = new HashMap<>();
        Set<String> allNumbers = new TreeSet<>();
        Set<String> allRefs = new TreeSet<>();
        for (BankStatementLine line : side) {
            Set<String> found = DocumentNumbers.in(line.getDescription());
            numbers.put(line.requireId(), found);
            allNumbers.addAll(found);
            if (type == BankMatchDocType.RECEIPT && line.getBankRef() != null) {
                allRefs.add(lower(line.getBankRef()));
            }
        }
        Map<String, Document> byNumber = documents.byNumbers(type, allNumbers).stream()
                .collect(Collectors.toMap(document -> Objects.requireNonNull(document.docNo()), document -> document));
        Map<String, List<Document>> byRef = documents.byBankRefs(cash, allRefs).stream()
                .collect(Collectors.groupingBy(document -> lower(Objects.requireNonNull(document.bankRef()))));
        for (BankStatementLine line : side) {
            Set<String> found = Objects.requireNonNull(numbers.get(line.requireId()));
            if (found.size() > 1) {
                remaining.put(line, AutoMatchReason.AMBIGUOUS);
                continue;
            }
            Map<UUID, Document> candidates = new LinkedHashMap<>();
            found.stream()
                    .map(byNumber::get)
                    .filter(Objects::nonNull)
                    .forEach(document -> candidates.put(document.id(), document));
            boolean numbered = !candidates.isEmpty();
            if (line.getBankRef() != null) {
                byRef.getOrDefault(lower(line.getBankRef()), List.of())
                        .forEach(document -> candidates.put(document.id(), document));
            }
            if (candidates.isEmpty()) {
                remaining.put(
                        line, found.isEmpty() ? AutoMatchReason.NO_REFERENCE : AutoMatchReason.DOCUMENT_NOT_FOUND);
                continue;
            }
            // Số phiếu chỉ một phiếu, số tham chiếu chỉ phiếu khác: hai dấu hiệu trái nhau thì để người dùng quyết.
            if (numbered && candidates.size() > 1) {
                remaining.put(line, AutoMatchReason.AMBIGUOUS);
                continue;
            }
            List<Document> usable = candidates.values().stream()
                    .filter(document -> document.problem(cash, line.getAmount()) == null)
                    .toList();
            if (usable.size() == 1) {
                picks.add(new Pick(line, usable.get(0)));
            } else {
                AutoMatchReason first = candidates.values().iterator().next().problem(cash, line.getAmount());
                remaining.put(line, usable.isEmpty() && first != null ? first : AutoMatchReason.AMBIGUOUS);
            }
        }
    }

    /** Các dòng cùng trỏ một phiếu phải vừa với phiếu đó, nếu không thì không dòng nào trong nhóm được khớp. */
    private int apply(List<Pick> picks, Map<BankStatementLine, AutoMatchReason> remaining) {
        UUID by = CurrentUser.require().userId();
        Instant at = Instant.now(clock);
        List<BankStatementLine> changed = new ArrayList<>();
        Map<UUID, List<Pick>> byDocument = picks.stream()
                .collect(Collectors.groupingBy(pick -> pick.document().id()));
        for (List<Pick> group : byDocument.values()) {
            AutoMatchReason problem = groupProblem(group);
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
