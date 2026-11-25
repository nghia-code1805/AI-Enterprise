package vn.mep.testsupport.sample;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * Nội dung sự kiện {@code tst.SampleVoucherApproved} mà {@link SampleVoucherService#approve} ghi vào outbox khi chứng từ mẫu
 * được duyệt đủ cấp. Chỉ mang id, số chứng từ và số tiền (số tiền là chuỗi trong JSON), như sự kiện của module nghiệp vụ thật.
 *
 * @param voucherId id chứng từ mẫu
 * @param docNo     số chứng từ vừa cấp lúc duyệt
 * @param amount    tổng tiền của chứng từ (VND, scale 0)
 */
public record SampleVoucherApproved(UUID voucherId, String docNo, BigDecimal amount) {}
