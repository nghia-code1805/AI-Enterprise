package vn.mep.platform.internal.label;

import java.util.List;
import java.util.UUID;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vn.mep.platform.kernel.EntityLabel;

/**
 * Tra mã, tên theo id ({@code /api/labels/{kind}?ids=a,b}, ADR 0072). Là {@code GET} vì {@code POST} đòi
 * {@code Idempotency-Key} và giữ lại phản hồi. Quyền kiểm ở {@link EntityLabelService}.
 */
@RestController
@Profile("api")
@RequestMapping("/api/labels")
public class EntityLabelController {

    private final EntityLabelService service;

    EntityLabelController(EntityLabelService service) {
        this.service = service;
    }

    @GetMapping("/{kind}")
    public List<EntityLabel> entityLabels(@PathVariable String kind, @RequestParam List<UUID> ids) {
        return service.labels(kind, ids);
    }
}
