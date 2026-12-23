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
 * @param settleDocType  loại chứng từ mà dòng đóng (khớp đích danh công nợ, ADR 0034), cùng có hoặc cùng không với
 *     {@code settleDocField}
 * @param settleDocField đường dẫn trường id của chứng từ được đóng; trường trống trong sự kiện thì dòng không chỉ đích danh
 */
public record PostingRuleLineSpec(
        PostingSide side,
        @Nullable String accountCode,
        @Nullable String accountField,
        String amountField,
        @Nullable String foreachField,
        @Nullable PartnerType partnerType,
        @Nullable String partnerField,
        @Nullable String orgUnitField,
        @Nullable String settleDocType,
        @Nullable String settleDocField,
        @Nullable String productionOrderField) {

    /** Dòng không theo dõi theo lệnh sản xuất. */
    public PostingRuleLineSpec(
            PostingSide side,
            @Nullable String accountCode,
            @Nullable String accountField,
            String amountField,
            @Nullable String foreachField,
            @Nullable PartnerType partnerType,
            @Nullable String partnerField,
            @Nullable String orgUnitField,
            @Nullable String settleDocType,
            @Nullable String settleDocField) {
        this(
                side,
                accountCode,
                accountField,
                amountField,
                foreachField,
                partnerType,
                partnerField,
                orgUnitField,
                settleDocType,
                settleDocField,
                null);
    }

    /** Dòng không chỉ đích danh chứng từ được đóng. */
    public PostingRuleLineSpec(
            PostingSide side,
            @Nullable String accountCode,
            @Nullable String accountField,
            String amountField,
            @Nullable String foreachField,
            @Nullable PartnerType partnerType,
            @Nullable String partnerField,
            @Nullable String orgUnitField) {
        this(
                side,
                accountCode,
                accountField,
                amountField,
                foreachField,
                partnerType,
                partnerField,
                orgUnitField,
                null,
                null);
    }

    public PostingRuleLineSpec {
        Objects.requireNonNull(side, "side");
        Objects.requireNonNull(amountField, "amountField");
    }
}
