package vn.mep.inventory.internal.movement;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.inventory.MoveDirection;
import vn.mep.inventory.MoveType;
import vn.mep.inventory.PendingSource;
import vn.mep.inventory.StockMoveSource;
import vn.mep.masterdata.MasterDataApi;
import vn.mep.masterdata.WarehouseInfo;
import vn.mep.platform.kernel.DataScopes;

/**
 * Việc của kho (thiết kế C2 mục 4.3): chứng từ đã duyệt đang chờ nhập hoặc chờ xuất ở các kho mà người xem lập được phiếu. Mỗi module
 * nguồn tự khai phần của mình ({@link StockMoveSource#pending}); không có giá và không đòi quyền xem chứng từ nguồn.
 */
@Service
public class StockWorkService {

    /** Số chứng từ tối đa của mỗi loại phiếu. */
    static final int MAX_PER_TYPE = 200;

    private static final String CREATE = "inventory.stock-move:create";

    private final StockMoveSources sources;
    private final StockMoveRepository moves;
    private final MasterDataApi masterData;
    private final DataScopes scopes;

    StockWorkService(StockMoveSources sources, StockMoveRepository moves, MasterDataApi masterData, DataScopes scopes) {
        this.sources = sources;
        this.moves = moves;
        this.masterData = masterData;
        this.scopes = scopes;
    }

    /** Một chứng từ chờ, kèm các phiếu kho đang làm dở cho nó. */
    public record Work(String sourceDocType, MoveType moveType, PendingSource source, List<StockMove> unfinished) {}

    /** {@code more}: có loại phiếu còn nhiều chứng từ hơn số trả về. */
    public record StockWork(List<Work> items, boolean more) {}

    /** Hẹn sớm nhất trước, chứng từ không hẹn ngày sau cùng. Kho ngoài phạm vi thì danh sách trống. */
    @PreAuthorize("hasAuthority('inventory.stock-move:create')")
    @Transactional(readOnly = true)
    public StockWork of(@Nullable MoveDirection direction, @Nullable UUID warehouseId) {
        List<UUID> warehouses = masterData.warehousesWithin(scopes.of(CREATE)).stream()
                .filter(WarehouseInfo::active)
                .map(WarehouseInfo::id)
                .filter(id -> warehouseId == null || warehouseId.equals(id))
                .toList();
        if (warehouses.isEmpty()) {
            return new StockWork(List.of(), false);
        }
        List<Work> found = new ArrayList<>();
        boolean more = false;
        for (StockMoveSource source : sources.all()) {
            if (direction != null && source.moveType().direction() != direction) {
                continue;
            }
            List<PendingSource> pending = source.pending(warehouses, MAX_PER_TYPE + 1);
            more |= pending.size() > MAX_PER_TYPE;
            pending.stream()
                    .limit(MAX_PER_TYPE)
                    .forEach(doc -> found.add(new Work(source.sourceDocType(), source.moveType(), doc, List.of())));
        }
        if (found.isEmpty()) {
            return new StockWork(List.of(), false);
        }
        Map<UUID, List<StockMove>> unfinished = new HashMap<>();
        moves.findUnfinished(found.stream().map(work -> work.source().docId()).toList())
                .forEach(move -> unfinished
                        .computeIfAbsent(move.getSourceDocId(), id -> new ArrayList<>())
                        .add(move));
        List<Work> items = found.stream()
                .map(work -> new Work(
                        work.sourceDocType(),
                        work.moveType(),
                        work.source(),
                        unfinished.getOrDefault(work.source().docId(), List.of()).stream()
                                .filter(move -> move.getMoveType() == work.moveType())
                                .toList()))
                .sorted(Comparator.comparing(
                                (Work work) -> work.source().dueOn(), Comparator.nullsLast(Comparator.naturalOrder()))
                        .thenComparing(work -> work.source().docNo()))
                .toList();
        return new StockWork(items, more);
    }
}
