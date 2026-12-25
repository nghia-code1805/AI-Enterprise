package vn.mep.contracts.integration;

import java.time.LocalDate;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Nội dung việc {@link IntegrationJobTypes#BANK_STATEMENT_FETCH}. Thông tin kết nối với ngân hàng của từng doanh nghiệp là cấu hình của
 * gateway, không đi cùng việc.
 *
 * @param cashAccountId id quỹ ngân hàng ở lõi
 * @param bankName      tên ngân hàng khai ở quỹ
 * @param accountNo     số tài khoản
 * @param periodFrom    ngày đầu
 * @param periodTo      ngày cuối, đã qua hết
 */
public record BankStatementFetchRequest(
        UUID cashAccountId, @Nullable String bankName, String accountNo, LocalDate periodFrom, LocalDate periodTo) {}
