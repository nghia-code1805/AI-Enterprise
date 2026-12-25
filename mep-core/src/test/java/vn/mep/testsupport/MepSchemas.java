package vn.mep.testsupport;

import java.util.List;

/** Danh sách schema của 12 module, theo thứ tự khai báo ở {@code spring.flyway.schemas}. */
public final class MepSchemas {

    /** Mỗi module một schema; {@code plt} đứng đầu vì chứa bảng lịch sử Flyway. */
    public static final List<String> MODULE_SCHEMAS =
            List.of("plt", "md", "sal", "pur", "inv", "mfg", "qms", "hr", "acc", "fin", "bi", "mnt");

    private MepSchemas() {}
}
