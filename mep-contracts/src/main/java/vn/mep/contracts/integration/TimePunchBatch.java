package vn.mep.contracts.integration;

import java.time.Instant;
import java.util.List;

/**
 * Lượt quẹt thẻ gateway chuyển từ một máy chấm công về lõi (ADR 0062). Không có trường nào chứa được dữ liệu sinh trắc.
 *
 * @param deviceKeySha256 SHA-256 của khóa máy (chuỗi khóa, UTF-8), dạng 64 chữ số hex viết thường; lõi tra ra máy và doanh nghiệp từ đây
 * @param punches         tối đa {@value #MAX_PUNCHES} lượt; rỗng là máy chỉ thử khóa
 */
public record TimePunchBatch(String deviceKeySha256, List<DevicePunch> punches) {

    public static final int MAX_PUNCHES = 1000;

    /** Một lượt: mã thẻ và giờ quẹt. */
    public record DevicePunch(String cardNo, Instant punchedAt) {}
}
