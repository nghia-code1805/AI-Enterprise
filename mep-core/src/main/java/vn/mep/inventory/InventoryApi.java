package vn.mep.inventory;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import vn.mep.masterdata.AccountingGroup;
import vn.mep.platform.kernel.DocumentStatus;

/**
 * API công khai của module <b>Kho</b>: module khác chỉ được dùng interface này, các kiểu ở gói gốc và gói {@code events},
 * không chạm vào {@code internal}. Tồn chỉ đổi qua phiếu kho ({@code inv.stock_move}, nguyên tắc 3); chứng từ nguồn của phiếu
 * kho cài {@link StockMoveSource}.
 * <p>
 * Các hàm giữ hàng chạy trong transaction của người gọi (bắt buộc có) và không kiểm quyền: service của người gọi đã kiểm.
 * Số lượng là đơn vị cơ sở của mặt hàng.
 */
public interface InventoryApi {

    /** Số có thể bán = tồn − đang giữ của mặt hàng ở kho; không khóa (để hiển thị). Chưa có tồn thì 0. */
    BigDecimal atp(UUID itemId, UUID warehouseId);

    /** Tồn và giá trị tồn hiện tại của mặt hàng ở kho; không khóa. Chưa có tồn thì cả hai bằng 0. Không kiểm quyền xem giá vốn. */
    StockOnHand onHand(UUID itemId, UUID warehouseId);

    /**
     * Tồn hiện tại của mọi mặt hàng, cộng trên các kho thường ({@code STANDARD}); không khóa, không trừ phần đang giữ. Mặt hàng hết hàng
     * không có mặt. MRP dùng làm nguồn đầu kỳ (ADR 0053).
     */
    Map<UUID, BigDecimal> standardStock();

    /** Một dòng phiếu kho (mọi trạng thái, mọi loại); trống khi tenant không có dòng này. Chất lượng lập phiếu kiểm tra từ dòng nhập. */
    Optional<MoveLine> moveLine(UUID stockMoveLineId);

    /** Còn phiếu kho (kể cả nháp và phiếu đảo) của chứng từ nguồn chưa ghi sổ; dùng khi đóng chứng từ nguồn. */
    boolean hasUnpostedMoves(String sourceDocType, UUID sourceDocId);

    /**
     * Giữ hàng cho các dòng của chứng từ nguồn: khóa dòng tồn theo thứ tự (mặt hàng, kho), mỗi dòng giữ phần nhỏ hơn giữa số
     * xin và số có thể bán (GĐ 2 D-5). Gọi lại với cùng dòng thì đặt lại phần đang giữ của dòng đó, không cộng thêm.
     *
     * @return số đang giữ của từng dòng sau lần gọi, theo thứ tự {@code lines}
     */
    List<Reserved> reserve(String sourceDocType, UUID sourceDocId, List<ReserveLine> lines);

    /** Nhả mọi phần còn giữ của chứng từ nguồn (đóng hoặc hủy đơn). Không có gì đang giữ thì không làm gì. */
    void releaseReservation(String sourceDocType, UUID sourceDocId);

    /**
     * Điều chỉnh giá trị tồn theo chênh lệch giá của chứng từ nguồn (hóa đơn mua so với giá tạm của phiếu nhập; thiết kế GĐ 2
     * mục 4.3, D-4, ADR 0048): khóa dòng tồn theo thứ tự (mặt hàng, kho), mỗi dòng chia chênh lệch thành phần còn tồn (cộng vào
     * giá trị tồn, FIFO cộng cả vào lớp giá của dòng nhập) và phần của hàng đã xuất (bên gọi ghi 632), rồi ghi
     * {@code inv.cost_adjustment}. Mỗi dòng chứng từ nguồn chỉ điều chỉnh một lần.
     *
     * @param date ngày chứng từ nguồn
     * @return kết quả từng dòng theo thứ tự {@code lines}
     * @throws IllegalArgumentException khi một dòng không trỏ dòng nhập của phiếu đã ghi sổ (bên gọi đã kiểm)
     */
    List<CostAdjusted> adjustCost(String sourceDocType, UUID sourceDocId, LocalDate date, List<CostAdjustment> lines);

    /**
     * Giá trị tồn ở cuối ngày {@code date} theo nhóm hạch toán, đơn vị của kho và có phải kho hàng gửi bán không (thiết kế GĐ 2 D-18):
     * tồn hiện tại trừ lùi mọi phiếu kho, điều chỉnh giá trị và biên bản kiểm kê đã ghi sổ có ngày chứng từ sau {@code date}. Nhóm bằng
     * 0 không có mặt. {@code accounting} dùng để đối chiếu tồn với sổ cái; không kiểm quyền xem giá vốn, người gọi đã kiểm quyền của
     * mình. Gọi trong transaction không chỉ đọc (đọc kho kèm khóa chia sẻ).
     */
    List<StockValue> valuation(LocalDate date);

    /**
     * Giá trị các phiếu nhập tồn đầu kỳ ({@code OPENING}) ngày {@code date} đã ghi sổ và chưa bị đảo, của mặt hàng thuộc nhóm hạch toán
     * {@code group}. {@code accounting} dùng để đối chiếu số dư 154 đầu kỳ (thiết kế GĐ 3 mục 10); không kiểm quyền xem giá vốn.
     */
    BigDecimal openingValue(AccountingGroup group, LocalDate date);

    /**
     * Dòng chảy của các mặt hàng trong tháng {@code month}, cho giá thành (thiết kế GĐ 3 mục 9.4): tồn cuối tháng theo từng kho và số
     * xuất ròng trong tháng theo nơi đi. Chuyển kho không phải là xuất; phiếu đảo và hàng trả lại trừ vào nơi đi của nó. Số lượng theo
     * đơn vị cơ sở; kho hết hàng và nơi đi bằng 0 không có mặt. Mỗi mặt hàng xin một phần tử.
     */
    List<ProductionFlow> productionFlows(YearMonth month, Set<UUID> itemIds);

    /**
     * Đưa chênh lệch giá thành vào giá trị tồn (thiết kế GĐ 3 mục 9.5): {@code parts} là phần của hàng còn tồn cuối ngày {@code date} ở
     * từng kho, ghi đủ ở ngày đó. Phần của hàng đã rời kho từ sau {@code date} tới nay chuyển tiếp theo hàng ở ngày {@code today}: sang
     * kho đã nhận chuyển, lệnh đã nhận hoặc giá vốn. Người gọi phải đang giữ khóa chốt ngày độc quyền ({@code StockDateGuard}), để không
     * phiếu kho nào ghi sổ xen giữa.
     *
     * @return các thay đổi ở ngày {@code today}, tổng mỗi mặt hàng bằng 0; rỗng khi chưa có hàng nào rời kho
     */
    List<VarianceMoved> applyProductionVariance(
            String sourceDocType, UUID sourceDocId, LocalDate date, LocalDate today, List<ProductionVariance> parts);

    /**
     * Chênh lệch giá thành của hàng còn tồn cuối tháng ở một kho; mỗi (mặt hàng, kho) một phần.
     *
     * @param quantity số tồn cuối tháng, lớn hơn 0
     * @param produced số nhập kho từ sản xuất trong tháng của mặt hàng, trên mọi kho, lớn hơn 0; với FIFO chênh lệch chỉ thuộc về
     *                 chừng đó hàng mới nhất của mỗi kho, vì hàng cũ hơn đã có giá thành của tháng trước
     * @param amount   chênh lệch VND (âm hoặc dương)
     */
    record ProductionVariance(
            UUID itemId, UUID warehouseId, BigDecimal quantity, BigDecimal produced, BigDecimal amount) {}

    /**
     * Một thay đổi sau cuối tháng. Có kho: giá trị tồn của kho đó đổi thêm {@code amount}. Có lệnh: vào nguyên vật liệu của lệnh. Không
     * có cả hai: vào giá vốn.
     */
    record VarianceMoved(
            UUID itemId,
            @Nullable UUID warehouseId,
            @Nullable UUID productionOrderId,
            BigDecimal amount) {}

    /** Tồn cuối tháng và nơi đi trong tháng của một mặt hàng. */
    record ProductionFlow(UUID itemId, List<ClosingStock> closing, List<Issued> issued) {}

    /**
     * Tồn cuối tháng ở một kho.
     *
     * @param orgUnitId   đơn vị của kho
     * @param consignment kho hàng gửi bán (tài khoản 157)
     */
    record ClosingStock(UUID warehouseId, UUID orgUnitId, boolean consignment, BigDecimal quantity) {}

    /**
     * Số xuất ròng trong tháng tới một nơi đi.
     *
     * @param productionOrderId lệnh sản xuất đã nhận; trống là bán, xuất dùng chung và thiếu khi kiểm kê
     */
    record Issued(@Nullable UUID productionOrderId, BigDecimal quantity) {}

    /**
     * Giá trị tồn của một nhóm hạch toán ở một đơn vị.
     *
     * @param accountingGroup nhóm hạch toán của mặt hàng
     * @param orgUnitId       đơn vị của kho
     * @param consignment     hàng đang ở kho hàng gửi bán (tài khoản 157 thay cho tài khoản của nhóm)
     * @param value           giá trị (VND)
     */
    record StockValue(AccountingGroup accountingGroup, UUID orgUnitId, boolean consignment, BigDecimal value) {}

    /**
     * Một dòng điều chỉnh giá trị.
     *
     * @param sourceLineId    dòng của chứng từ nguồn (dòng hóa đơn)
     * @param stockMoveLineId dòng phiếu nhập đã ghi sổ được điều chỉnh
     * @param delta           chênh lệch VND (âm hoặc dương)
     * @param quantity        số lượng (đơn vị cơ sở) mà chênh lệch trải đều lên: phần còn tồn chia cho số này thì vào giá trị tồn. Bên gọi
     *     bỏ ra phần của dòng nhập đã trả lại nơi bán (ADR 0068); 0 là không còn gì trong kho
     */
    record CostAdjustment(UUID sourceLineId, UUID stockMoveLineId, BigDecimal delta, BigDecimal quantity) {

        public CostAdjustment {
            Objects.requireNonNull(sourceLineId, "sourceLineId");
            Objects.requireNonNull(stockMoveLineId, "stockMoveLineId");
            Objects.requireNonNull(delta, "delta");
        }
    }

    /**
     * Kết quả điều chỉnh một dòng.
     *
     * @param sourceLineId    dòng của chứng từ nguồn
     * @param itemId          mặt hàng
     * @param accountingGroup nhóm hạch toán của mặt hàng
     * @param warehouseId     kho của dòng nhập
     * @param stockAmount     phần vào giá trị tồn (tài khoản của nhóm)
     * @param issuedAmount    phần của hàng đã xuất (632)
     */
    record CostAdjusted(
            UUID sourceLineId,
            UUID itemId,
            AccountingGroup accountingGroup,
            UUID warehouseId,
            BigDecimal stockAmount,
            BigDecimal issuedAmount) {}

    /**
     * Một dòng xin giữ hàng.
     *
     * @param sourceLineId dòng của chứng từ nguồn (khóa của phần giữ)
     * @param itemId       mặt hàng
     * @param warehouseId  kho
     * @param quantity     số xin giữ (đơn vị cơ sở, lớn hơn hoặc bằng 0)
     */
    record ReserveLine(UUID sourceLineId, UUID itemId, UUID warehouseId, BigDecimal quantity) {

        public ReserveLine {
            Objects.requireNonNull(sourceLineId, "sourceLineId");
            Objects.requireNonNull(itemId, "itemId");
            Objects.requireNonNull(warehouseId, "warehouseId");
            Objects.requireNonNull(quantity, "quantity");
        }
    }

    /**
     * Tồn hiện tại.
     *
     * @param quantity số lượng theo đơn vị cơ sở
     * @param value    giá trị (VND)
     */
    record StockOnHand(BigDecimal quantity, BigDecimal value) {}

    /**
     * Một dòng phiếu kho.
     *
     * @param reversal          dòng của phiếu đảo
     * @param quantity          số lượng theo đơn vị của dòng (dòng nhập: số đạt)
     * @param rejectedQuantity  số không đạt theo đơn vị của dòng; 0 khi không có
     * @param totalBaseQuantity số đạt cộng số không đạt theo đơn vị cơ sở
     * @param lotId             lô hoặc serial; trống khi mặt hàng không theo dõi lô
     */
    record MoveLine(
            UUID id,
            UUID stockMoveId,
            MoveType moveType,
            DocumentStatus status,
            boolean reversal,
            UUID itemId,
            UUID uomId,
            BigDecimal quantity,
            BigDecimal rejectedQuantity,
            BigDecimal totalBaseQuantity,
            @Nullable UUID lotId) {}

    /** Số đang giữ của một dòng nguồn. */
    record Reserved(UUID sourceLineId, BigDecimal quantity) {}
}
