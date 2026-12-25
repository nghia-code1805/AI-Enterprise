package vn.mep.inventory.internal.stock;

import java.time.LocalDate;
import java.util.Comparator;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Tuổi của một lô, đủ để biết lô nào lấy trước: hạn gần nhất trước, rồi lô nhập trước.
 *
 * @param lotId      lô
 * @param lotNo      số lô hoặc serial
 * @param serial     là serial
 * @param expiryDate hạn dùng; hàng còn dùng được tới hết ngày này
 * @param receivedOn ngày phiếu nhập đầu tiên còn hiệu lực của lô ở bất kỳ kho nào; lô chỉ có từ kiểm kê thì là ngày tạo lô
 */
public record LotAge(
        UUID lotId, String lotNo, boolean serial, @Nullable LocalDate expiryDate, LocalDate receivedOn) {

    /** Lô nào phải lấy trước; hai lô cùng hạn, cùng ngày nhập thì ngang nhau. */
    public static final Comparator<LotAge> TAKE_FIRST = Comparator.comparing(
                    LotAge::expiryDate, Comparator.nullsLast(Comparator.<LocalDate>naturalOrder()))
            .thenComparing(LotAge::receivedOn);

    public boolean expiredOn(LocalDate date) {
        return expiryDate != null && expiryDate.isBefore(date);
    }
}
