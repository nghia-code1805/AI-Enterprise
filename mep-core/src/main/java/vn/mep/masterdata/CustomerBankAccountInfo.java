package vn.mep.masterdata;

import java.time.Instant;
import java.util.UUID;

/**
 * Tài khoản ngân hàng của khách hàng như phiếu chi trả lại tiền nhìn thấy (ADR 0069), cùng nghĩa với {@link SupplierBankAccountInfo}. Tài khoản có từ
 * trước khi theo dõi lúc đổi thì {@code detailsChangedAt} là lần sửa gần nhất.
 */
public record CustomerBankAccountInfo(
        UUID id,
        UUID customerId,
        String bankName,
        String accountNo,
        String accountHolder,
        boolean active,
        Instant detailsChangedAt) {}
