package vn.mep.accounting.internal.gl;

import java.math.BigDecimal;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Một dòng cần ghi sổ: số hiệu tài khoản như người gọi đưa (kiểm và chuẩn hóa ở {@link GeneralLedger}), Nợ hoặc Có (VND), diễn
 * giải và chiều phân tích.
 *
 * @param accountCode số hiệu tài khoản (danh mục hoặc chi tiết), không phân biệt hoa thường
 * @param debit       số tiền bên Nợ, {@code 0} nếu dòng ghi Có
 * @param credit      số tiền bên Có, {@code 0} nếu dòng ghi Nợ
 * @param partnerType loại đối tượng công nợ, cùng có hoặc cùng không với {@code partnerId}
 * @param orgUnitId   đơn vị chịu chi phí ({@code md.org_unit})
 * @param settles     chứng từ mà dòng này đóng (khớp đích danh công nợ, ADR 0034), chỉ có nghĩa với dòng 131/331
 * @param foreign     chiều ngoại tệ của dòng (ADR 0041), trống nếu dòng chỉ có VND; chưa dùng được với dòng 131/331
 */
public record LedgerLine(
        String accountCode,
        BigDecimal debit,
        BigDecimal credit,
        @Nullable String description,
        @Nullable PartnerType partnerType,
        @Nullable UUID partnerId,
        @Nullable UUID orgUnitId,
        @Nullable SettledDocument settles,
        @Nullable ForeignAmount foreign,
        @Nullable UUID productionOrderId) {

    /** Dòng không theo dõi theo lệnh sản xuất. */
    public LedgerLine(
            String accountCode,
            BigDecimal debit,
            BigDecimal credit,
            @Nullable String description,
            @Nullable PartnerType partnerType,
            @Nullable UUID partnerId,
            @Nullable UUID orgUnitId,
            @Nullable SettledDocument settles,
            @Nullable ForeignAmount foreign) {
        this(accountCode, debit, credit, description, partnerType, partnerId, orgUnitId, settles, foreign, null);
    }

    /** Dòng không chỉ đích danh chứng từ được đóng. */
    public LedgerLine(
            String accountCode,
            BigDecimal debit,
            BigDecimal credit,
            @Nullable String description,
            @Nullable PartnerType partnerType,
            @Nullable UUID partnerId,
            @Nullable UUID orgUnitId) {
        this(accountCode, debit, credit, description, partnerType, partnerId, orgUnitId, null, null);
    }

    /** Dòng VND có chỉ đích danh chứng từ được đóng. */
    public LedgerLine(
            String accountCode,
            BigDecimal debit,
            BigDecimal credit,
            @Nullable String description,
            @Nullable PartnerType partnerType,
            @Nullable UUID partnerId,
            @Nullable UUID orgUnitId,
            @Nullable SettledDocument settles) {
        this(accountCode, debit, credit, description, partnerType, partnerId, orgUnitId, settles, null);
    }

    public LedgerLine {
        Objects.requireNonNull(accountCode, "accountCode");
        Objects.requireNonNull(debit, "debit");
        Objects.requireNonNull(credit, "credit");
    }

    /**
     * Dòng đảo: đổi bên Nợ và Có, giữ nguyên mọi thứ khác (kể cả số ngoại tệ và tỷ giá) trừ chỉ đích danh (khoản mở của bút toán đảo khớp với khoản của bút
     * toán gốc, ADR 0034).
     */
    public LedgerLine reversed() {
        return new LedgerLine(
                accountCode,
                credit,
                debit,
                description,
                partnerType,
                partnerId,
                orgUnitId,
                null,
                foreign,
                productionOrderId);
    }
}
