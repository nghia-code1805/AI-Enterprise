package vn.mep.manufacturing.internal.mrp;

import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import vn.mep.manufacturing.internal.planning.ProcurementType;

/** Đề xuất của MRP của tenant hiện tại. Gọi trong transaction của service. */
interface MrpSuggestionRepository extends JpaRepository<MrpSuggestion, UUID> {

    Page<MrpSuggestion> findByStatus(SuggestionStatus status, Pageable pageable);

    Page<MrpSuggestion> findByStatusAndKind(SuggestionStatus status, ProcurementType kind, Pageable pageable);
}
