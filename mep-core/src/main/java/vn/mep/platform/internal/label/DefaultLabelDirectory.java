package vn.mep.platform.internal.label;

import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.platform.kernel.EntityLabel;
import vn.mep.platform.kernel.LabelDirectory;
import vn.mep.platform.kernel.LabelSource;

@Component
class DefaultLabelDirectory implements LabelDirectory {

    private final Map<String, LabelSource> sources = new HashMap<>();

    /** Trùng loại đã bị {@link EntityLabelService} chặn lúc khởi động. */
    DefaultLabelDirectory(List<LabelSource> sources) {
        sources.forEach(source -> this.sources.put(source.kind(), source));
    }

    @Override
    @Transactional(readOnly = true)
    public Map<UUID, EntityLabel> labels(String kind, Collection<UUID> ids) {
        LabelSource source = sources.get(kind);
        if (source == null || source.requiredPermission() != null) {
            throw new IllegalArgumentException("Không tra được nhãn loại " + kind + " trong lõi.");
        }
        Map<UUID, EntityLabel> found = new HashMap<>();
        if (!ids.isEmpty()) {
            source.labels(new HashSet<>(ids)).forEach(label -> found.put(label.id(), label));
        }
        return found;
    }
}
