package vn.mep.platform.internal.legalparam;

import java.time.Instant;
import java.util.UUID;
import vn.mep.platform.LegalParamValue;

/**
 * Một dòng của {@code plt.legal_param} kèm dấu vết ghi (cho lịch sử): giá trị, id, thứ tự ghi, người thêm và lúc thêm.
 *
 * @param seq thứ tự ghi; cùng khóa, vùng, ngày hiệu lực thì dòng {@code seq} lớn hơn thay dòng ghi trước
 */
public record LegalParamEntry(LegalParamValue value, UUID id, long seq, String actor, Instant createdAt) {}
