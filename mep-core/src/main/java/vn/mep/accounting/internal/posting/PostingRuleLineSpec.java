package vn.mep.accounting.internal.posting;

import java.util.Objects;
import org.jspecify.annotations.Nullable;
import vn.mep.accounting.internal.gl.PartnerType;

/**
 * Nội dung một dòng quy tắc hạch toán (ADR 0033, mục 3), dùng cho cả đầu vào của API lẫn bộ đọc quy tắc.
 *
 * @param side         Nợ hay Có
 * @param accountCode  số hiệu cố định; đúng một trong {@code accountCode} và {@code accountField}
 * @param accountField đường dẫn trường của sự kiện chứa số hiệu
 * @param amountField  đường dẫn trường số tiền
 * @param foreachField đường dẫn trường danh sách để lặp; khi có, đường dẫn bắt đầu bằng {@code line.} đọc trong phần tử
 * @param partnerType  loại đối tượng công nợ, cùng có hoặc cùng không với {@code partnerField}
 * @param partnerField đường dẫn trường id đối tượng công nợ
 * @param orgUnitField đường dẫn trường id đơn vị chịu chi phí
 */
public record PostingRuleLineSpec(
        PostingSide side,
        @Nullable String accountCode,
        @Nullable String accountField,
        String amountField,
        @Nullable String foreachField,
        @Nullable PartnerType partnerType,
        @Nullable String partnerField,
        @Nullable String orgUnitField) {

    public PostingRuleLineSpec {
        Objects.requireNonNull(side, "side");
        Objects.requireNonNull(amountField, "amountField");
    }
}
