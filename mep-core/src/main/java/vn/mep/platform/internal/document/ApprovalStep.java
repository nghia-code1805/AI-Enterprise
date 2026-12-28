package vn.mep.platform.internal.document;

import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Cấp đang chờ duyệt của một chứng từ theo luồng đang cấu hình (ADR 0022, 0073).
 *
 * @param currentLevel cấp đang chờ, từ 1
 * @param totalLevels  tổng số cấp, gồm cấp thêm của chứng từ; nhỏ hơn {@code currentLevel} khi luồng vừa bị rút bớt cấp
 * @param role         vai trò phải giữ; null khi không luồng nào khớp (một cấp mặc định, không kiểm vai trò)
 * @param flowMissing  chứng từ đòi luồng đã cấu hình mà không có luồng nào khớp: không duyệt được
 */
public record ApprovalStep(
        int currentLevel, int totalLevels, @Nullable LevelRole role, boolean flowMissing) {

    /** Vai trò của cấp {@code levelNo} trong luồng {@code flowName}. */
    public record LevelRole(UUID roleId, String roleName, int levelNo, String flowName) {}

    /** Một cấp mặc định cộng các cấp thêm của chứng từ (ADR 0036), khi không có luồng nào khớp. */
    public static ApprovalStep withoutFlow(DocumentRef ref) {
        return new ApprovalStep(ref.currentLevel(), 1 + ref.extraLevels(), null, ref.requiresConfiguredFlow());
    }

    /** Duyệt xong cấp này là đủ. */
    public boolean isLast() {
        return currentLevel >= totalLevels;
    }
}
