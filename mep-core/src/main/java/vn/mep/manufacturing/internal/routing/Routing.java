package vn.mep.manufacturing.internal.routing;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Entity;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import vn.mep.manufacturing.internal.DefinitionVersion;
import vn.mep.platform.kernel.AuditTrail;

/** Phiên bản quy trình công đoạn của một mặt hàng, ánh xạ {@code mfg.routing}; công đoạn ở {@link RoutingOp}, đánh số từ 1. */
@Entity
@Table(schema = "mfg", name = "routing")
@AuditTrail
public class Routing extends DefinitionVersion {

    @OneToMany(mappedBy = "routing", cascade = CascadeType.ALL, orphanRemoval = true)
    private List<RoutingOp> operations = new ArrayList<>();

    /** Dành cho JPA. */
    protected Routing() {}

    Routing(UUID itemId, int versionNo, LocalDate effectiveFrom, List<RoutingOp.Content> operations) {
        super(itemId, versionNo, effectiveFrom);
        replaceOperations(operations);
    }

    public List<RoutingOp> sortedOperations() {
        List<RoutingOp> sorted = new ArrayList<>(operations);
        sorted.sort(Comparator.comparingInt(RoutingOp::getOpNo));
        return Collections.unmodifiableList(sorted);
    }

    void change(LocalDate effectiveFrom, List<RoutingOp.Content> newOperations) {
        requireDraft();
        changeEffectiveFrom(effectiveFrom);
        replaceOperations(newOperations);
    }

    /** Thay cả bộ công đoạn theo vị trí: công đoạn thứ i có số i + 1, phần thừa bị xóa. */
    private void replaceOperations(List<RoutingOp.Content> newOperations) {
        List<RoutingOp> current = new ArrayList<>(sortedOperations());
        for (int i = 0; i < newOperations.size(); i++) {
            if (i < current.size()) {
                current.get(i).change(newOperations.get(i));
            } else {
                operations.add(new RoutingOp(this, i + 1, newOperations.get(i)));
            }
        }
        for (int i = newOperations.size(); i < current.size(); i++) {
            operations.remove(current.get(i));
        }
    }
}
