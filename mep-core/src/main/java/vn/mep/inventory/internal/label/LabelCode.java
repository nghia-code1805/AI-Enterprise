package vn.mep.inventory.internal.label;

import java.util.Optional;

/**
 * Nội dung mã QR trên tem của MEP: {@code I|<mã hàng>}, {@code L|<mã hàng>|<số lô>}, {@code V|<mã kho>|<mã vị trí>}. Mã danh mục không có
 * dấu {@code |} và không đổi sau khi tạo nên tem không hết hiệu lực; số lô là chữ tự do nên đứng cuối. Tem đã dán thì không gọi lại được:
 * đừng đổi dạng này.
 */
sealed interface LabelCode {

    /** Tem mặt hàng. */
    record ItemLabel(String itemCode) implements LabelCode {}

    /** Tem lô hoặc serial. */
    record LotLabel(String itemCode, String lotNo) implements LabelCode {}

    /** Tem vị trí. */
    record LocationLabel(String warehouseCode, String locationCode) implements LabelCode {}

    default String text() {
        return switch (this) {
            case ItemLabel item -> "I|" + item.itemCode();
            case LotLabel lot -> "L|" + lot.itemCode() + "|" + lot.lotNo();
            case LocationLabel location -> "V|" + location.warehouseCode() + "|" + location.locationCode();
        };
    }

    /** Đọc nội dung vừa quét; rỗng khi không có dạng tem của MEP. */
    static Optional<LabelCode> parse(String scanned) {
        if (scanned.length() < 3 || scanned.charAt(1) != '|') {
            return Optional.empty();
        }
        String rest = scanned.substring(2);
        int bar = rest.indexOf('|');
        return switch (scanned.charAt(0)) {
            case 'I' -> Optional.of(new ItemLabel(rest));
            case 'L' ->
                bar < 0 ? Optional.empty() : Optional.of(new LotLabel(rest.substring(0, bar), rest.substring(bar + 1)));
            case 'V' ->
                bar < 0
                        ? Optional.empty()
                        : Optional.of(new LocationLabel(rest.substring(0, bar), rest.substring(bar + 1)));
            default -> Optional.empty();
        };
    }
}
