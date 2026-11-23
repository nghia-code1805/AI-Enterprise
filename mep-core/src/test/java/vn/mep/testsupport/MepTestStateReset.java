package vn.mep.testsupport;

import org.junit.jupiter.api.extension.BeforeEachCallback;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.springframework.test.context.junit.jupiter.SpringExtension;

/**
 * Đưa trạng thái dùng chung của test tích hợp về ban đầu trước mỗi test: {@link MutableClock} về thời điểm khởi tạo
 * và {@link SqlCounter} về 0. Context Spring (kèm bean {@code MutableClock}) và PostgreSQL dùng chung cả lượt chạy,
 * nên không đặt lại thì một test đặt đồng hồ hoặc để lại số đếm là làm lệch test chạy sau nó, và lỗi chỉ lộ ra khi
 * thứ tự chạy đổi.
 * <p>
 * Gắn sẵn trong {@link MepIntegrationTest}; không cần khai báo ở từng test.
 */
public final class MepTestStateReset implements BeforeEachCallback {

    @Override
    public void beforeEach(ExtensionContext context) {
        SpringExtension.getApplicationContext(context)
                .getBean(MutableClock.class)
                .reset();
        SqlCounter.reset();
    }
}
