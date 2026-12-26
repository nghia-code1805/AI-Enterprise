package vn.mep.sales.internal;

import java.util.List;
import org.jspecify.annotations.Nullable;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.FieldViolation;

/** Lý do bắt buộc của việc hủy và thay thế hóa đơn: 10–500 ký tự sau khi cắt khoảng trắng. */
public final class SalesReasons {

    private static final int MIN = 10;
    private static final int MAX = 500;

    private SalesReasons() {}

    /** @throws BusinessException {@code VALIDATION} */
    public static String require(@Nullable String reason) {
        String text = reason == null ? "" : reason.strip();
        if (text.length() < MIN || text.length() > MAX) {
            throw new BusinessException(
                    CommonErrorCode.VALIDATION,
                    "Lý do không hợp lệ.",
                    List.of(new FieldViolation("reason", "Lý do từ " + MIN + " đến " + MAX + " ký tự.")));
        }
        return text;
    }
}
