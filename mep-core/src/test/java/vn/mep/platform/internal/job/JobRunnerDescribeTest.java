package vn.mep.platform.internal.job;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.SQLException;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;

/**
 * {@link JobRunner#describe}: nội dung ghi vào {@code plt.job_run.error_message}, bảng chung không có RLS. Thông điệp lỗi
 * SQL có thể chứa giá trị dòng của một tenant nên không được ghi (ADR 0017).
 */
class JobRunnerDescribeTest {

    @Test
    void plainFailureKeepsClassNameAndMessage() {
        String text = JobRunner.describe(new IllegalStateException("không kết nối được ngân hàng"));

        assertThat(text).isEqualTo("java.lang.IllegalStateException: không kết nối được ngân hàng");
    }

    @Test
    void failureWithoutMessageIsJustTheClassName() {
        assertThat(JobRunner.describe(new IllegalStateException())).isEqualTo("java.lang.IllegalStateException");
    }

    @Test
    void sqlExceptionInTheCauseChainKeepsOnlyClassNameAndSqlState() {
        SQLException sql = new SQLException(
                "ERROR: null value in column \"amount\" violates not-null constraint\n"
                        + "Detail: Failing row contains (0193a000, Công ty ABC, 5000000)",
                "23502");
        DataIntegrityViolationException failure = new DataIntegrityViolationException(
                "could not execute statement [Failing row contains (Công ty ABC)]", sql);

        String text = JobRunner.describe(failure);

        assertThat(text).isEqualTo("org.springframework.dao.DataIntegrityViolationException (SQLState 23502)");
        assertThat(text)
                .doesNotContain("Công ty ABC")
                .doesNotContain("Failing row")
                .doesNotContain("5000000");
    }

    @Test
    void sqlExceptionThatIsTheFailureItselfKeepsOnlyClassNameAndSqlState() {
        String text = JobRunner.describe(new SQLException("ERROR: Key (code)=(KH001) already exists.", "23505"));

        assertThat(text).isEqualTo("java.sql.SQLException (SQLState 23505)");
    }

    @Test
    void sqlExceptionWithoutSqlStateSaysUnknown() {
        String text = JobRunner.describe(new RuntimeException("bọc ngoài", new SQLException("bí mật")));

        assertThat(text).isEqualTo("java.lang.RuntimeException (SQLState không rõ)");
    }

    @Test
    void cyclicCauseChainTerminates() {
        RuntimeException first = new RuntimeException("một");
        RuntimeException second = new RuntimeException("hai");
        first.initCause(second);
        second.initCause(first);

        assertThat(JobRunner.describe(first)).isEqualTo("java.lang.RuntimeException: một");
    }

    @Test
    void nulCharactersAreReplacedAndLongTextIsCut() {
        String text = JobRunner.describe(new IllegalStateException("a\u0000b" + "x".repeat(5000)));

        assertThat(text).hasSize(JobRunner.ERROR_MESSAGE_MAX_LENGTH).doesNotContain("\u0000");
        assertThat(text).startsWith("java.lang.IllegalStateException: a b");
    }
}
