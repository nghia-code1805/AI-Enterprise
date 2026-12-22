package vn.mep.inventory.events;

import java.math.BigDecimal;
import java.util.Map;
import java.util.Objects;
import vn.mep.platform.kernel.Amounts;

/**
 * Số tiền của một sự kiện kho chia theo nhóm hạch toán (GĐ 2 D-6): quy tắc hạch toán không có phép tính và {@code md} chỉ lưu
 * nhãn nhóm, nên sự kiện mang đủ năm nhóm (nhóm không có hàng là 0) và quy tắc mặc định có một dòng mỗi nhóm trỏ tài khoản của
 * nhóm (152, 154, 155, 156, 153); dòng 0 đồng bị bỏ. Tên thành phần là đường dẫn trường của quy tắc ({@code byGroup.rawMaterial}…),
 * đổi tên là đổi hợp đồng với {@code acc.posting_rule}.
 *
 * @param rawMaterial   nguyên liệu, vật liệu ({@code RAW_MATERIAL}, 152)
 * @param semiFinished  bán thành phẩm ({@code SEMI_FINISHED}, 154)
 * @param finishedGoods thành phẩm ({@code FINISHED_GOODS}, 155)
 * @param merchandise   hàng hóa ({@code MERCHANDISE}, 156)
 * @param tools         công cụ, dụng cụ ({@code TOOLS}, 153)
 */
public record GroupAmounts(
        BigDecimal rawMaterial,
        BigDecimal semiFinished,
        BigDecimal finishedGoods,
        BigDecimal merchandise,
        BigDecimal tools) {

    public GroupAmounts {
        rawMaterial = Amounts.vnd(Objects.requireNonNull(rawMaterial, "rawMaterial"));
        semiFinished = Amounts.vnd(Objects.requireNonNull(semiFinished, "semiFinished"));
        finishedGoods = Amounts.vnd(Objects.requireNonNull(finishedGoods, "finishedGoods"));
        merchandise = Amounts.vnd(Objects.requireNonNull(merchandise, "merchandise"));
        tools = Amounts.vnd(Objects.requireNonNull(tools, "tools"));
    }

    /**
     * Từ tổng theo tên nhóm ({@code RAW_MATERIAL}, …); nhóm vắng là 0.
     *
     * @throws IllegalArgumentException khi có nhóm không lưu kho ({@code SERVICE}) hay tên lạ
     */
    public static GroupAmounts of(Map<String, BigDecimal> byGroupName) {
        for (String name : byGroupName.keySet()) {
            if (!java.util.Set.of("RAW_MATERIAL", "SEMI_FINISHED", "FINISHED_GOODS", "MERCHANDISE", "TOOLS")
                    .contains(name)) {
                throw new IllegalArgumentException("Nhóm hạch toán không lưu kho: " + name);
            }
        }
        return new GroupAmounts(
                byGroupName.getOrDefault("RAW_MATERIAL", BigDecimal.ZERO),
                byGroupName.getOrDefault("SEMI_FINISHED", BigDecimal.ZERO),
                byGroupName.getOrDefault("FINISHED_GOODS", BigDecimal.ZERO),
                byGroupName.getOrDefault("MERCHANDISE", BigDecimal.ZERO),
                byGroupName.getOrDefault("TOOLS", BigDecimal.ZERO));
    }

    /** Tổng năm nhóm. */
    public BigDecimal total() {
        return rawMaterial.add(semiFinished).add(finishedGoods).add(merchandise).add(tools);
    }
}
