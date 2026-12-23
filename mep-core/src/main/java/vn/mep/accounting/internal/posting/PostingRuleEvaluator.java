package vn.mep.accounting.internal.posting;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;
import vn.mep.accounting.internal.AccountingErrorCode;
import vn.mep.accounting.internal.gl.LedgerLine;
import vn.mep.accounting.internal.gl.PartnerType;
import vn.mep.accounting.internal.gl.SettledDocument;

/**
 * Dựng các dòng sổ cái từ dòng quy tắc và nội dung sự kiện (ADR 0033, mục 3). Không chạm database: tài khoản hạch toán được, kỳ,
 * đối tượng và cân Nợ/Có do {@code GeneralLedger} kiểm sau.
 * <p>
 * Số tiền là chuỗi hoặc số nguyên JSON, VND nguyên không âm; số thực (dễ đã mất chính xác), số lẻ hay âm là lỗi. Dòng có số tiền 0
 * bị bỏ (thuế 0%…).
 */
final class PostingRuleEvaluator {

    /** Số chữ số tối đa của số tiền ({@code numeric(19,0)}); chặn trước khi dựng số, kể cả dạng số mũ ({@code 1e999999999}). */
    private static final int MAX_DIGITS = 19;

    private PostingRuleEvaluator() {}

    /**
     * @throws PostingFailure {@code POSTING_FIELD_INVALID} khi một trường mà quy tắc trỏ tới thiếu hoặc sai
     */
    static List<LedgerLine> evaluate(List<PostingRuleLineSpec> rule, JsonNode payload) {
        List<LedgerLine> lines = new ArrayList<>();
        for (int i = 0; i < rule.size(); i++) {
            PostingRuleLineSpec spec = rule.get(i);
            String where = "dòng quy tắc " + (i + 1);
            String foreach = spec.foreachField();
            if (foreach == null) {
                add(lines, spec, payload, null, where);
                continue;
            }
            JsonNode list = FieldPaths.resolve(payload, null, foreach);
            if (list == null || !list.isArray()) {
                throw invalid(where + ": trường " + foreach + " không phải danh sách.");
            }
            int index = 0;
            for (JsonNode element : list.values()) {
                add(lines, spec, payload, element, where + ", phần tử " + index + " của " + foreach);
                index++;
            }
        }
        return lines;
    }

    private static void add(
            List<LedgerLine> lines, PostingRuleLineSpec spec, JsonNode root, @Nullable JsonNode line, String where) {
        BigDecimal amount = amount(root, line, spec.amountField(), where);
        if (amount.signum() == 0) {
            return;
        }
        String account = account(root, line, spec, where);
        PartnerType partnerType = spec.partnerType();
        String partnerField = spec.partnerField();
        UUID partnerId = partnerField == null ? null : uuid(root, line, partnerField, where);
        String orgUnitField = spec.orgUnitField();
        UUID orgUnitId = orgUnitField == null ? null : uuid(root, line, orgUnitField, where);
        String orderField = spec.productionOrderField();
        UUID productionOrderId = orderField == null ? null : uuid(root, line, orderField, where);
        BigDecimal debit = spec.side() == PostingSide.DEBIT ? amount : BigDecimal.ZERO;
        BigDecimal credit = spec.side() == PostingSide.CREDIT ? amount : BigDecimal.ZERO;
        lines.add(new LedgerLine(
                account,
                debit,
                credit,
                null,
                partnerId == null ? null : partnerType,
                partnerId,
                orgUnitId,
                settles(root, line, spec, where),
                null,
                productionOrderId));
    }

    /**
     * Chứng từ được đóng (ADR 0034): trường id trống hoặc {@code null} là dòng không chỉ đích danh (thu tiền chưa rõ hóa đơn);
     * trường vắng hẳn (quy tắc gõ sai tên trường) hoặc không phải UUID là lỗi, để sự kiện vào hàng đợi lỗi thay vì ghi sổ mà
     * không bao giờ tự khớp.
     */
    private static @Nullable SettledDocument settles(
            JsonNode root, @Nullable JsonNode line, PostingRuleLineSpec spec, String where) {
        String type = spec.settleDocType();
        String field = spec.settleDocField();
        if (type == null || field == null) {
            return null;
        }
        if (!FieldPaths.isPresent(root, line, field)) {
            throw invalid(where + ": thiếu trường " + field + " (chứng từ được đóng; không rõ thì gửi null).");
        }
        JsonNode node = FieldPaths.resolve(root, line, field);
        if (node == null || (node.isString() && node.stringValue().isBlank())) {
            return null;
        }
        return new SettledDocument(type, uuid(root, line, field, where));
    }

    private static String account(JsonNode root, @Nullable JsonNode line, PostingRuleLineSpec spec, String where) {
        String fixed = spec.accountCode();
        if (fixed != null) {
            return fixed;
        }
        String field = String.valueOf(spec.accountField());
        JsonNode node = FieldPaths.resolve(root, line, field);
        if (node == null
                || !node.isString()
                || node.stringValue().isBlank()
                || node.stringValue().strip().length() > 20) {
            throw invalid(where + ": trường " + field + " không phải số hiệu tài khoản.");
        }
        return node.stringValue().strip();
    }

    private static BigDecimal amount(JsonNode root, @Nullable JsonNode line, String field, String where) {
        JsonNode node = FieldPaths.resolve(root, line, field);
        if (node == null) {
            throw invalid(where + ": thiếu trường số tiền " + field + ".");
        }
        BigDecimal value;
        if (node.isString()) {
            try {
                value = new BigDecimal(node.stringValue().strip());
            } catch (NumberFormatException e) {
                throw invalid(where + ": trường " + field + " không phải số: " + node.stringValue() + ".");
            }
        } else if (node.isIntegralNumber()) {
            value = new BigDecimal(node.bigIntegerValue());
        } else {
            throw invalid(where + ": trường " + field + " phải là chuỗi số hoặc số nguyên (không nhận số thực).");
        }
        if (value.precision() - value.scale() > MAX_DIGITS || value.scale() > MAX_DIGITS) {
            throw invalid(where + ": số tiền " + field + " vượt " + MAX_DIGITS + " chữ số.");
        }
        if (value.signum() < 0) {
            throw invalid(where + ": số tiền " + field + " âm.");
        }
        BigDecimal stripped = value.stripTrailingZeros();
        if (stripped.scale() > 0) {
            throw invalid(where + ": số tiền " + field + " không phải số VND nguyên: " + value.toPlainString() + ".");
        }
        return stripped.setScale(0);
    }

    private static UUID uuid(JsonNode root, @Nullable JsonNode line, String field, String where) {
        JsonNode node = FieldPaths.resolve(root, line, field);
        if (node == null || !node.isString()) {
            throw invalid(where + ": thiếu trường " + field + ".");
        }
        try {
            return UUID.fromString(node.stringValue().strip());
        } catch (IllegalArgumentException e) {
            throw invalid(where + ": trường " + field + " không phải UUID.");
        }
    }

    private static PostingFailure invalid(String detail) {
        return new PostingFailure(AccountingErrorCode.POSTING_FIELD_INVALID, detail);
    }
}
