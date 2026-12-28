package vn.mep.platform.internal.label;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.CurrentUser;
import vn.mep.platform.kernel.EntityLabel;
import vn.mep.platform.kernel.FieldViolation;
import vn.mep.platform.kernel.LabelSource;

/**
 * Gom các {@link LabelSource} của mọi module. Mọi người dùng đã đăng nhập tra được mã và tên trong doanh nghiệp của mình, trừ loại
 * tự khai quyền (nhân viên).
 */
@Service
public class EntityLabelService {

    /** Số id tối đa mỗi lần tra. */
    static final int MAX_IDS = 100;

    private final Map<String, LabelSource> sources = new TreeMap<>();

    EntityLabelService(List<LabelSource> sources) {
        for (LabelSource source : sources) {
            if (this.sources.put(source.kind(), source) != null) {
                throw new IllegalStateException("Hai LabelSource cùng loại " + source.kind());
            }
        }
    }

    /** @throws BusinessException {@code INVALID_PARAMETER} khi loại không có hoặc quá {@value #MAX_IDS} id */
    @Transactional(readOnly = true)
    public List<EntityLabel> labels(String kind, Collection<UUID> ids) {
        CurrentUser user = CurrentUser.require();
        LabelSource source = sources.get(kind);
        if (source == null) {
            throw invalid("kind", "chỉ nhận: " + String.join(", ", sources.keySet()));
        }
        String permission = source.requiredPermission();
        if (permission != null && !user.hasPermission(permission)) {
            throw new AccessDeniedException("Thiếu quyền tra nhãn loại " + kind);
        }
        Set<UUID> distinct = new TreeSet<>(ids);
        if (distinct.size() > MAX_IDS) {
            throw invalid("ids", "không được quá " + MAX_IDS + " id");
        }
        return distinct.isEmpty() ? List.of() : source.labels(distinct);
    }

    private static BusinessException invalid(String field, String message) {
        return new BusinessException(
                CommonErrorCode.INVALID_PARAMETER,
                "Tham số tra nhãn không hợp lệ.",
                List.of(new FieldViolation(field, message)));
    }
}
