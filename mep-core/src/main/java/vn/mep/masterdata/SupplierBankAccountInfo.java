package vn.mep.masterdata;

import java.time.Instant;
import java.util.UUID;

/**
 * Tài khoản ngân hàng của nhà cung cấp như module khác nhìn thấy (ADR 0036): đủ để chứng từ thanh toán chép bản chụp và kiểm lại
 * rằng tài khoản chưa đổi từ lúc lập. {@code detailsChangedAt} đổi khi thêm tài khoản hoặc đổi ngân hàng, số tài khoản, chủ tài
 * khoản; không đổi khi ngừng dùng hoặc dùng lại.
 */
public record SupplierBankAccountInfo(
        UUID id,
        UUID supplierId,
        String bankName,
        String accountNo,
        String accountHolder,
        boolean active,
        Instant detailsChangedAt) {}
