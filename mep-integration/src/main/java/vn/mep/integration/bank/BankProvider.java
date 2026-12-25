package vn.mep.integration.bank;

import java.util.UUID;
import vn.mep.contracts.integration.BankStatementFetchRequest;
import vn.mep.contracts.integration.BankStatementFetched;

/**
 * Kết nối với ngân hàng. Tối đa một bean trong một bản gateway. Chỉ có việc đọc: gateway hỏi lại sau mọi lỗi, nên bản cài không được làm
 * thay đổi gì ở ngân hàng.
 */
public interface BankProvider {

    /**
     * Lấy sao kê của một tài khoản trong một khoảng ngày.
     *
     * @throws BankUnavailableException ngân hàng tạm thời không trả lời: gateway hỏi lại
     */
    Outcome fetchStatement(UUID tenantId, BankStatementFetchRequest request);

    /** Kết quả của một lần hỏi. */
    sealed interface Outcome {

        /** Đã lấy được. */
        record Fetched(BankStatementFetched statement) implements Outcome {}

        /** Ngân hàng từ chối, hỏi lại cũng vậy; ví dụ tài khoản chưa đăng ký dịch vụ. */
        record Rejected(String reason) implements Outcome {}
    }
}
