package vn.mep.platform.internal.tenant;

import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/** Đi qua mọi tenant đang hoạt động theo trang; dùng cho job chạy theo từng tenant. */
@Component
@Profile("worker")
public class TenantSweep {

    private final TenantDirectory directory;

    TenantSweep(TenantDirectory directory) {
        this.directory = directory;
    }

    public void forEachActive(Consumer<UUID> action) {
        UUID after = null;
        while (true) {
            List<UUID> tenants = directory.activeTenantIds(after, TenantDirectory.MAX_BATCH);
            tenants.forEach(action);
            if (tenants.size() < TenantDirectory.MAX_BATCH) {
                return;
            }
            after = tenants.getLast();
        }
    }
}
