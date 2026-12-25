package vn.mep.integration.job;

import java.sql.Timestamp;
import java.time.Clock;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Nhật ký gửi/nhận {@code gw.exchange_log} của mọi loại việc. Gọi trong transaction của bước đang làm. Không ghi số tài khoản, nội dung giao
 * dịch hay bí mật vào {@code detail}.
 */
@Component
public class ExchangeLog {

    /** Độ dài tối đa của một câu lỗi hay chi tiết. */
    public static final int DETAIL_MAX_LENGTH = 500;

    private final JdbcClient jdbc;
    private final Clock clock;

    ExchangeLog(JdbcClient jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /** Ghi một bước: {@code RECEIVED} nhận việc, {@code PROVIDER} gọi hệ thống ngoài, {@code CALLBACK} báo kết quả về lõi. */
    public void write(UUID jobId, String step, String outcome, @Nullable String detail) {
        jdbc.sql("""
                        insert into gw.exchange_log (job_id, step, outcome, detail, logged_at)
                        values (:job, :step, :outcome, cast(:detail as text), :now)
                        """)
                .param("job", jobId)
                .param("step", step)
                .param("outcome", outcome)
                .param("detail", detail == null ? null : truncate(detail))
                .param("now", Timestamp.from(clock.instant()))
                .update();
    }

    /** Cắt cho vừa cột lỗi của việc và cột chi tiết của nhật ký. */
    public static String truncate(String text) {
        return text.length() <= DETAIL_MAX_LENGTH ? text : text.substring(0, DETAIL_MAX_LENGTH);
    }
}
