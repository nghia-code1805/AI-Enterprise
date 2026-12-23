package vn.mep.platform.internal.integration;

import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import vn.mep.platform.internal.tenant.TenantDirectory;

/** Đi qua mọi tenant đang hoạt động theo trang. */
@Component
@Profile("worker")
class TenantSweep {

    private final TenantDirectory directory;

    TenantSweep(TenantDirectory directory) {
        this.directory = directory;
    }

    void forEachActive(Consumer<UUID> action) {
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
