package vn.mep.inventory;

import java.math.BigDecimal;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Gợi ý phiếu kho từ chứng từ nguồn ({@link StockMoveSource#draft}): kho, đối tác và phần còn lại của từng dòng nguồn.
 *
 * @param warehouseId kho nhập hoặc xuất theo chứng từ nguồn
 * @param partnerType loại đối tác ghi trên phiếu (thông tin); trống nếu không có
 * @param partnerId   đối tác
 * @param lines       các dòng còn lại
 * @param origin      số và đơn vị của chứng từ nguồn; trống thì chỉ người có quyền ở đơn vị của kho lập được phiếu
 */
public record SourceDraft(
        UUID warehouseId,
        @Nullable StockPartnerType partnerType,
        @Nullable UUID partnerId,
        List<Line> lines,
        @Nullable Origin origin) {

    public SourceDraft {
        Objects.requireNonNull(warehouseId, "warehouseId");
        lines = List.copyOf(lines);
    }

    /** Nguồn không nêu số và đơn vị. */
    public SourceDraft(
            UUID warehouseId, @Nullable StockPartnerType partnerType, @Nullable UUID partnerId, List<Line> lines) {
        this(warehouseId, partnerType, partnerId, lines, null);
    }

    /**
     * Chứng từ nguồn của phiếu.
     *
     * @param docNo     số chứng từ, vào ghi chú của phiếu khi người lập để trống
     * @param orgUnitId đơn vị của chứng từ: người có quyền ở đó lập và xem được phiếu, dù kho thuộc đơn vị khác (ADR 0074)
     */
    public record Origin(String docNo, UUID orgUnitId) {

        public Origin {
            Objects.requireNonNull(docNo, "docNo");
            Objects.requireNonNull(orgUnitId, "orgUnitId");
        }
    }

    /**
     * Một dòng nguồn còn phần chưa nhập hoặc chưa xuất.
     *
     * @param sourceLineId id dòng nguồn
     * @param itemId       mặt hàng
     * @param uomId        đơn vị của dòng nguồn
     * @param quantity     phần còn lại theo đơn vị đó
     * @param unitCost     đơn giá nhập theo đơn vị đó (VND, scale 4) cho phiếu nhập; trống với phiếu xuất (giá do kho tính)
     * @param expenseAccount   tài khoản chi phí gợi ý, chỉ với phiếu xuất dùng chung; người lập phiếu đổi được
     * @param expenseOrgUnitId đơn vị chịu chi phí gợi ý, chỉ dùng khi có tài khoản
     * @param baseQuantity     phần còn lại theo đơn vị cơ sở, không mất phần lẻ khi quy đổi; trống thì quy đổi từ {@code quantity}
     * @param lotId            lô hoặc serial bắt buộc của dòng xuất (trả hàng phải đúng lô đã nhận); trống thì người lập phiếu chọn
     */
    public record Line(
            UUID sourceLineId,
            UUID itemId,
            UUID uomId,
            BigDecimal quantity,
            @Nullable BigDecimal unitCost,
            @Nullable String expenseAccount,
            @Nullable UUID expenseOrgUnitId,
            @Nullable BigDecimal baseQuantity,
            @Nullable UUID lotId) {

        /** Dòng gợi ý nơi chịu chi phí. */
        public Line(
                UUID sourceLineId,
                UUID itemId,
                UUID uomId,
                BigDecimal quantity,
                @Nullable BigDecimal unitCost,
                @Nullable String expenseAccount,
                @Nullable UUID expenseOrgUnitId) {
            this(sourceLineId, itemId, uomId, quantity, unitCost, expenseAccount, expenseOrgUnitId, null, null);
        }

        /** Dòng xuất kèm phần còn lại theo đơn vị cơ sở. */
        public static Line ofIssue(
                UUID sourceLineId, UUID itemId, UUID uomId, BigDecimal quantity, BigDecimal baseQuantity) {
            return new Line(sourceLineId, itemId, uomId, quantity, null, null, null, baseQuantity, null);
        }

        /** Dòng không gợi ý nơi chịu chi phí. */
        public Line(UUID sourceLineId, UUID itemId, UUID uomId, BigDecimal quantity, @Nullable BigDecimal unitCost) {
            this(sourceLineId, itemId, uomId, quantity, unitCost, null, null, null, null);
        }
    }
}
