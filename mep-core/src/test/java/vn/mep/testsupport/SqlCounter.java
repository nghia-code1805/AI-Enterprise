package vn.mep.testsupport;

import net.ttddyy.dsproxy.QueryCount;
import net.ttddyy.dsproxy.QueryCountHolder;

/**
 * Đếm số câu SQL mà luồng hiện tại đã gửi tới database, theo loại, để test bắt lỗi N+1 (nạp lười lặp lại) và các
 * câu thừa. Số đếm lấy từ {@code datasource-proxy}: {@link MepTestDatabaseConfiguration} bọc {@code DataSource} của
 * test tích hợp bằng proxy đếm câu lệnh, nên dùng được trong mọi test gắn {@link MepIntegrationTest}.
 * <p>
 * Cách dùng: gọi {@link #reset()}, chạy đoạn code cần kiểm, rồi gọi {@code assert...Count}. Số đếm gắn với luồng
 * ({@code ThreadLocal}) nên chỉ tính câu lệnh của luồng gọi, không lẫn với luồng khác.
 * <p>
 * <b>Gọi {@link #reset()} bên trong transaction</b>, sau khi transaction đã mở: mỗi transaction đặt
 * {@code app.tenant_id} bằng một câu {@code select set_config(...)} lúc bắt đầu (ADR 0004), và câu này cũng được đếm
 * là một SELECT. Gọi {@code reset()} trước khi mở transaction thì mọi số đếm SELECT lệch thêm một.
 */
public final class SqlCounter {

    private SqlCounter() {}

    /** Xóa số đếm của luồng hiện tại; từ đây chỉ đếm câu lệnh gửi sau lần gọi này. */
    public static void reset() {
        QueryCountHolder.clear();
    }

    /** Khẳng định đã gửi đúng {@code expected} câu SELECT kể từ lần {@link #reset()} gần nhất. */
    public static void assertSelectCount(long expected) {
        assertCount("SELECT", expected, QueryCountHolder.getGrandTotal().getSelect());
    }

    /** Khẳng định đã gửi đúng {@code expected} câu INSERT kể từ lần {@link #reset()} gần nhất. */
    public static void assertInsertCount(long expected) {
        assertCount("INSERT", expected, QueryCountHolder.getGrandTotal().getInsert());
    }

    /** Khẳng định đã gửi đúng {@code expected} câu UPDATE kể từ lần {@link #reset()} gần nhất. */
    public static void assertUpdateCount(long expected) {
        assertCount("UPDATE", expected, QueryCountHolder.getGrandTotal().getUpdate());
    }

    /** Khẳng định đã gửi đúng {@code expected} câu DELETE kể từ lần {@link #reset()} gần nhất. */
    public static void assertDeleteCount(long expected) {
        assertCount("DELETE", expected, QueryCountHolder.getGrandTotal().getDelete());
    }

    /** Khẳng định tổng số câu lệnh (mọi loại) kể từ lần {@link #reset()} gần nhất đúng bằng {@code expected}. */
    public static void assertTotalCount(long expected) {
        assertCount("tổng", expected, QueryCountHolder.getGrandTotal().getTotal());
    }

    private static void assertCount(String kind, long expected, long actual) {
        if (expected != actual) {
            QueryCount all = QueryCountHolder.getGrandTotal();
            throw new AssertionError("Số câu " + kind + " mong đợi " + expected + " nhưng thực tế " + actual
                    + " (select=" + all.getSelect() + ", insert=" + all.getInsert() + ", update=" + all.getUpdate()
                    + ", delete=" + all.getDelete() + ", khác=" + all.getOther() + ", tổng=" + all.getTotal() + ")");
        }
    }
}
