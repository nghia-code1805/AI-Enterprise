package vn.mep.inventory.internal.movement;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.inventory.CheckPhase;
import vn.mep.inventory.MoveDirection;
import vn.mep.inventory.MoveType;
import vn.mep.inventory.PostedLine;
import vn.mep.inventory.ReceiptInspection;
import vn.mep.inventory.SourceDraft;
import vn.mep.inventory.StockMoveSource;
import vn.mep.inventory.StockMoveView;
import vn.mep.inventory.internal.InventoryErrorCode;
import vn.mep.inventory.internal.stock.Lot;
import vn.mep.inventory.internal.stock.LotIssue;
import vn.mep.inventory.internal.stock.Lots;
import vn.mep.masterdata.AccountingGroup;
import vn.mep.masterdata.ItemInfo;
import vn.mep.masterdata.ItemTracking;
import vn.mep.masterdata.LocationInfo;
import vn.mep.masterdata.MasterDataApi;
import vn.mep.masterdata.WarehouseInfo;
import vn.mep.masterdata.WarehouseType;
import vn.mep.platform.DocumentHistoryEntry;
import vn.mep.platform.DocumentLifecycle;
import vn.mep.platform.PlatformApi;
import vn.mep.platform.kernel.Amounts;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.CursorPage;
import vn.mep.platform.kernel.CursorQuery;
import vn.mep.platform.kernel.DataScope;
import vn.mep.platform.kernel.DataScopes;
import vn.mep.platform.kernel.DocumentErrorCode;
import vn.mep.platform.kernel.DocumentStatus;
import vn.mep.platform.kernel.ETags;
import vn.mep.platform.kernel.FieldViolation;
import vn.mep.platform.kernel.OrgUnitDirectory;
import vn.mep.platform.kernel.StepUp;
import vn.mep.platform.kernel.TextSearch;

/**
 * Phiếu kho (ADR 0046, thiết kế GĐ 2 mục 4): lập, sửa, trình, duyệt (duyệt đủ cấp là ghi sổ tồn, {@link StockMovePosting}),
 * trả về, đảo. Phiếu lập tay chỉ có nhập tồn đầu kỳ và chuyển kho; nhập mua, xuất bán… lập từ chứng từ nguồn qua cổng
 * {@link StockMoveSource} của module nguồn, đơn giá nhập lấy từ nguồn. Mọi thao tác ghi kiểm phạm vi đơn vị của kho (thủ kho chỉ
 * làm ở kho được giao, {@code MasterDataApi.requireWriteScope}). Giá trị dòng ẩn ở controller khi thiếu quyền xem giá vốn.
 */
@Service
public class StockMoveService {

    /** Chủ đề change feed và loại aggregate của outbox. */
    static final String TOPIC = "inv.stock_move";

    private static final String READ = "inventory.stock-move:read";
    private static final String CREATE = "inventory.stock-move:create";
    private static final String UPDATE = "inventory.stock-move:update";
    private static final String APPROVE = "inventory.stock-move:approve";

    private static final int MAX_LINES = 500;

    private final StockMoveRepository moves;
    private final StockMovePosting posting;
    private final StockMoveSources sources;
    private final ObjectProvider<ReceiptInspection> inspection;
    private final MasterDataApi masterData;
    private final Lots lots;
    private final LotChecks lotChecks;
    private final DocumentLifecycle lifecycle;
    private final PlatformApi platform;
    private final StepUp stepUp;
    private final OrgUnitDirectory orgUnits;
    private final DataScopes scopes;
    private final Clock clock;

    StockMoveService(
            StockMoveRepository moves,
            StockMovePosting posting,
            StockMoveSources sources,
            ObjectProvider<ReceiptInspection> inspection,
            MasterDataApi masterData,
            Lots lots,
            LotChecks lotChecks,
            DocumentLifecycle lifecycle,
            PlatformApi platform,
            StepUp stepUp,
            OrgUnitDirectory orgUnits,
            DataScopes scopes,
            Clock clock) {
        this.moves = moves;
        this.posting = posting;
        this.sources = sources;
        this.inspection = inspection;
        this.masterData = masterData;
        this.lots = lots;
        this.lotChecks = lotChecks;
        this.lifecycle = lifecycle;
        this.platform = platform;
        this.stepUp = stepUp;
        this.orgUnits = orgUnits;
        this.scopes = scopes;
        this.clock = clock;
    }

    /**
     * Một dòng do người dùng gửi. Phiếu lập tay: {@code itemId}, {@code uomId} bắt buộc, {@code sourceLineId} trống; phiếu lập
     * từ nguồn: {@code sourceLineId} bắt buộc, mặt hàng, đơn vị và đơn giá lấy từ nguồn (gửi kèm thì bị từ chối), trừ dòng xuất được nêu
     * {@code uomId} là đơn vị cơ sở của mặt hàng.
     *
     * @param unitCost chỉ cho dòng nhập tồn đầu kỳ, và dòng phế liệu của lệnh sản xuất khi muốn đổi giá ước tính
     * @param lotNo    số lô hoặc serial; dòng nhập tạo lô mới khi chưa có, dòng xuất và chuyển phải trỏ lô đã có
     * @param rejectedQuantity số không đạt kiểm tra đầu vào theo đơn vị của dòng, chỉ dòng nhập mua (D-8) và nhập sản phẩm: không vào
     *     kho, chứng từ nguồn trừ vào phần còn lại
     * @param inspectionNote   ghi chú kiểm tra đầu vào
     * @param overhead         nơi chịu chi phí, bắt buộc và chỉ có ở dòng xuất dùng chung
     * @param amount           giá trị dòng (VND) nhập thẳng thay cho đơn giá, chỉ dòng tồn đầu kỳ: giá trị sổ cũ giữ đúng tới đồng,
     *     đơn giá suy ra
     */
    public record LineInput(
            @Nullable UUID sourceLineId,
            @Nullable UUID itemId,
            @Nullable UUID uomId,
            BigDecimal quantity,
            @Nullable BigDecimal unitCost,
            @Nullable UUID locationId,
            @Nullable UUID toLocationId,
            @Nullable String lotNo,
            @Nullable LocalDate expiryDate,
            @Nullable LocalDate manufacturedOn,
            @Nullable BigDecimal rejectedQuantity,
            @Nullable String inspectionNote,
            @Nullable OverheadUse overhead,
            @Nullable BigDecimal amount) {

        /** Dòng theo đơn giá (không nhập thẳng giá trị). */
        public LineInput(
                @Nullable UUID sourceLineId,
                @Nullable UUID itemId,
                @Nullable UUID uomId,
                BigDecimal quantity,
                @Nullable BigDecimal unitCost,
                @Nullable UUID locationId,
                @Nullable UUID toLocationId,
                @Nullable String lotNo,
                @Nullable LocalDate expiryDate,
                @Nullable LocalDate manufacturedOn,
                @Nullable BigDecimal rejectedQuantity,
                @Nullable String inspectionNote,
                @Nullable OverheadUse overhead) {
            this(
                    sourceLineId,
                    itemId,
                    uomId,
                    quantity,
                    unitCost,
                    locationId,
                    toLocationId,
                    lotNo,
                    expiryDate,
                    manufacturedOn,
                    rejectedQuantity,
                    inspectionNote,
                    overhead,
                    null);
        }

        /** Dòng không có kiểm tra đầu vào. */
        public LineInput(
                @Nullable UUID sourceLineId,
                @Nullable UUID itemId,
                @Nullable UUID uomId,
                BigDecimal quantity,
                @Nullable BigDecimal unitCost,
                @Nullable UUID locationId,
                @Nullable UUID toLocationId,
                @Nullable String lotNo,
                @Nullable LocalDate expiryDate,
                @Nullable LocalDate manufacturedOn) {
            this(
                    sourceLineId,
                    itemId,
                    uomId,
                    quantity,
                    unitCost,
                    locationId,
                    toLocationId,
                    lotNo,
                    expiryDate,
                    manufacturedOn,
                    null,
                    null,
                    null);
        }
    }

    /**
     * Điều kiện của danh sách; trống là không lọc.
     *
     * @param moveType    nêu thì bỏ qua {@code direction}
     * @param warehouseId kho đi hoặc kho đến
     * @param sourceDocId phiếu lập từ chứng từ nguồn này
     */
    public record Filter(
            @Nullable String q,
            @Nullable MoveDirection direction,
            @Nullable MoveType moveType,
            @Nullable DocumentStatus status,
            @Nullable UUID warehouseId,
            @Nullable UUID partnerId,
            @Nullable UUID sourceDocId) {}

    /** Phiếu lập tay. */
    public record ManualInput(
            MoveType moveType,
            LocalDate docDate,
            UUID warehouseId,
            @Nullable UUID toWarehouseId,
            @Nullable String note,
            List<LineInput> lines) {}

    /**
     * Phiếu lập từ chứng từ nguồn; {@code lines} trống là lấy mọi dòng nguồn còn lại, {@code moveType} trống được khi nguồn chỉ có một
     * loại phiếu.
     */
    public record SourceInput(
            String sourceDocType,
            UUID sourceDocId,
            @Nullable MoveType moveType,
            LocalDate docDate,
            @Nullable String note,
            @Nullable List<LineInput> lines) {

        /** Nguồn chỉ có một loại phiếu. */
        public SourceInput(
                String sourceDocType,
                UUID sourceDocId,
                LocalDate docDate,
                @Nullable String note,
                @Nullable List<LineInput> lines) {
            this(sourceDocType, sourceDocId, null, docDate, note, lines);
        }
    }

    /** Sửa phiếu nháp: thay ngày, ghi chú, kho (phiếu lập tay) và cả bộ dòng. */
    public record UpdateInput(
            LocalDate docDate,
            @Nullable UUID warehouseId,
            @Nullable UUID toWarehouseId,
            @Nullable String note,
            List<LineInput> lines) {}

    @PreAuthorize("hasAuthority('inventory.stock-move:read')")
    @Transactional(readOnly = true)
    public Page<StockMove> page(LocalDate from, LocalDate to, Filter filter, Pageable pageable) {
        requireRange(from, to);
        Specification<StockMove> inRange = (root, query, cb) -> cb.between(root.get("docDate"), from, to);
        MoveType moveType = filter.moveType();
        MoveDirection direction = moveType == null ? filter.direction() : moveType.direction();
        return moves.findAll(
                inRange.and(visible(scopes.of(READ)))
                        .and(TextSearch.equal("directionColumn", direction == null ? null : direction.name()))
                        .and(TextSearch.equal("moveType", moveType == null ? null : moveType.column()))
                        .and(TextSearch.equal("status", filter.status()))
                        .and(atWarehouse(filter.warehouseId()))
                        .and(TextSearch.equal("partnerId", filter.partnerId()))
                        .and(TextSearch.equal("sourceDocId", filter.sourceDocId()))
                        .and(TextSearch.of(filter.q()).in("docNo", "note")),
                pageable);
    }

    /** Phiếu của đơn vị trong phạm vi, hoặc có chứng từ nguồn hay kho đến thuộc đơn vị trong phạm vi (ADR 0074). */
    private static Specification<StockMove> visible(DataScope scope) {
        Specification<StockMove> own = scope.in("orgUnitId");
        return own.or(scope.in("relatedOrgUnitId"));
    }

    private static Specification<StockMove> atWarehouse(@Nullable UUID warehouseId) {
        Specification<StockMove> from = TextSearch.equal("warehouseId", warehouseId);
        return from.or(TextSearch.equal("toWarehouseId", warehouseId));
    }

    @PreAuthorize("hasAuthority('inventory.stock-move:read')")
    @Transactional(readOnly = true)
    public StockMove get(UUID id) {
        return loaded(readable(id));
    }

    /**
     * Lập phiếu tay: nhập tồn đầu kỳ ({@code OPENING}, đơn giá do người lập nhập), chuyển kho ({@code TRANSFER}) hoặc xuất dùng chung
     * ({@code OVERHEAD}, mỗi dòng nêu tài khoản và đơn vị chịu chi phí).
     *
     * @throws BusinessException {@code STOCK_MOVE_INVALID}, {@code FORBIDDEN} (kho ngoài phạm vi)
     */
    @PreAuthorize("hasAuthority('inventory.stock-move:create')")
    @Transactional
    public StockMove create(ManualInput input) {
        List<FieldViolation> violations = new ArrayList<>();
        MoveType moveType = input.moveType();
        if (moveType != MoveType.OPENING && moveType != MoveType.TRANSFER && moveType != MoveType.OVERHEAD) {
            violations.add(new FieldViolation("moveType", manualTypeMessage(moveType)));
            throw invalid(violations);
        }
        Warehouses warehouses =
                warehouses(moveType.direction(), input.warehouseId(), input.toWarehouseId(), violations);
        throwIfAny(violations);
        masterData.requireWriteScope(
                "inventory.stock-move:create",
                warehouses.from().orgUnitId(),
                "kho " + warehouses.from().code());
        List<StockMoveLine.Content> lines =
                resolveLines(null, moveType, input.docDate(), warehouses, null, input.lines(), violations);
        throwIfAny(violations);
        StockMove move = StockMove.create(
                new StockMove.Header(
                        warehouses.from().orgUnitId(),
                        input.docDate(),
                        moveType,
                        warehouses.from().id(),
                        warehouses.to() == null ? null : warehouses.to().id(),
                        null,
                        null,
                        null,
                        null,
                        blankToNull(input.note()),
                        warehouses.to() == null ? null : warehouses.to().orgUnitId()),
                lines);
        StockMove saved = moves.saveAndFlush(move);
        platform.notifyChange(TOPIC, saved.requireId());
        return loaded(saved);
    }

    /**
     * Lập phiếu từ chứng từ nguồn: loại phiếu, kho và đối tác theo nguồn; mỗi dòng trỏ một dòng nguồn, số lượng không vượt
     * phần còn lại.
     *
     * @throws BusinessException {@code SOURCE_UNAVAILABLE}, {@code STOCK_MOVE_INVALID}, {@code FORBIDDEN}, lỗi của nguồn
     */
    @PreAuthorize("hasAuthority('inventory.stock-move:create')")
    @Transactional
    public StockMove createFromSource(SourceInput input) {
        StockMoveSource source = sources.require(input.sourceDocType(), input.moveType());
        SourceDraft draft = source.draft(input.sourceDocId());
        MoveType moveType = source.moveType();
        if (moveType.direction() == MoveDirection.TRANSFER) {
            throw new IllegalStateException("Nguồn " + input.sourceDocType() + " không được lập phiếu chuyển kho.");
        }
        List<FieldViolation> violations = new ArrayList<>();
        Warehouses warehouses = warehouses(moveType.direction(), draft.warehouseId(), null, violations);
        throwIfAny(violations);
        requireAuthorScope(CREATE, warehouses.from().orgUnitId(), originUnit(draft), warehouses.from());
        List<LineInput> requested = input.lines() == null || input.lines().isEmpty()
                ? draft.lines().stream()
                        .filter(line -> line.quantity().signum() > 0)
                        .map(line -> new LineInput(
                                line.sourceLineId(), null, null, line.quantity(), null, null, null, null, null, null))
                        .toList()
                : input.lines();
        List<StockMoveLine.Content> lines =
                resolveLines(null, moveType, input.docDate(), warehouses, draft, requested, violations);
        throwIfAny(violations);
        StockMove move = StockMove.create(
                new StockMove.Header(
                        warehouses.from().orgUnitId(),
                        input.docDate(),
                        moveType,
                        warehouses.from().id(),
                        null,
                        input.sourceDocType(),
                        input.sourceDocId(),
                        draft.partnerType(),
                        draft.partnerId(),
                        noteOf(input.note(), moveType, draft),
                        originUnit(draft)),
                lines);
        StockMove saved = moves.saveAndFlush(move);
        platform.notifyChange(TOPIC, saved.requireId());
        return loaded(saved);
    }

    /**
     * Sửa phiếu nháp: thay ngày, ghi chú, kho (chỉ phiếu lập tay) và cả bộ dòng. Phiếu đảo không sửa được.
     *
     * @throws BusinessException {@code CONFLICT}, {@code STOCK_MOVE_INVALID}, {@code DOCUMENT_INVALID_STATE}, {@code FORBIDDEN}
     */
    @PreAuthorize("hasAuthority('inventory.stock-move:update')")
    @Transactional
    public StockMove update(UUID id, long expectedVersion, UpdateInput input) {
        StockMove move = moves.findForLineEdit(id).orElseThrow(() -> notFound(id));
        ETags.requireVersion(move, expectedVersion + 1);
        if (move.isReversal()) {
            throw new BusinessException(
                    DocumentErrorCode.DOCUMENT_INVALID_STATE, "Phiếu đảo chép dòng của phiếu gốc, không sửa được.");
        }
        if (move.getStatus() != DocumentStatus.DRAFT) {
            throw new BusinessException(DocumentErrorCode.DOCUMENT_INVALID_STATE, "Chỉ sửa được phiếu kho nháp.");
        }
        requireAuthorScope(UPDATE, move);
        List<FieldViolation> violations = new ArrayList<>();
        String sourceDocType = move.getSourceDocType();
        SourceDraft draft = null;
        UUID warehouseId = input.warehouseId() == null ? move.getWarehouseId() : input.warehouseId();
        UUID toWarehouseId = input.toWarehouseId() == null ? move.getToWarehouseId() : input.toWarehouseId();
        if (sourceDocType != null) {
            draft = sources.require(sourceDocType, move.getMoveType())
                    .draft(Objects.requireNonNull(move.getSourceDocId(), "sourceDocId"));
            if (!warehouseId.equals(move.getWarehouseId())) {
                violations.add(new FieldViolation("warehouseId", "Kho của phiếu lập từ chứng từ nguồn theo nguồn."));
            }
        }
        Warehouses warehouses = warehouses(move.direction(), warehouseId, toWarehouseId, violations);
        throwIfAny(violations);
        UUID relatedUnit = draft == null
                ? (warehouses.to() == null ? null : warehouses.to().orgUnitId())
                : originUnit(draft);
        requireAuthorScope(
                UPDATE, warehouses.from().orgUnitId(), draft == null ? null : relatedUnit, warehouses.from());
        List<StockMoveLine.Content> lines =
                resolveLines(id, move.getMoveType(), input.docDate(), warehouses, draft, input.lines(), violations);
        throwIfAny(violations);
        move.changeHeader(
                warehouses.from().orgUnitId(),
                input.docDate(),
                warehouses.from().id(),
                warehouses.to() == null ? null : warehouses.to().id(),
                draft == null ? blankToNull(input.note()) : noteOf(input.note(), move.getMoveType(), draft),
                relatedUnit);
        move.replaceLines(lines);
        StockMove saved = moves.saveAndFlush(move);
        platform.notifyChange(TOPIC, id);
        return loaded(saved);
    }

    /**
     * Xóa phiếu nháp (lô đã tạo khi lưu dòng nhập vẫn còn, không xóa).
     *
     * @throws BusinessException {@code CONFLICT}, {@code DOCUMENT_INVALID_STATE}, {@code FORBIDDEN}
     */
    @PreAuthorize("hasAuthority('inventory.stock-move:create')")
    @Transactional
    public void delete(UUID id, long expectedVersion) {
        StockMove move = moves.findForUpdate(id).orElseThrow(() -> notFound(id));
        ETags.requireVersion(move, expectedVersion);
        if (move.getStatus() != DocumentStatus.DRAFT) {
            throw new BusinessException(DocumentErrorCode.DOCUMENT_INVALID_STATE, "Chỉ xóa được phiếu kho nháp.");
        }
        requireAuthorScope(CREATE, move);
        moves.delete(move);
        moves.flush();
        platform.notifyChange(TOPIC, id);
    }

    /**
     * Trình phiếu: kiểm lại mặt hàng và kho còn dùng, chứng từ nguồn kiểm phần còn lại, rồi chuyển sang chờ duyệt.
     *
     * @throws BusinessException {@code STOCK_MOVE_INVALID}, lỗi của nguồn, {@code DOCUMENT_INVALID_STATE}, {@code FORBIDDEN}
     */
    @PreAuthorize("hasAuthority('inventory.stock-move:create')")
    @Transactional
    public StockMove submit(UUID id, @Nullable String comment) {
        StockMove move = find(id);
        requireAuthorScope(CREATE, move);
        if (!move.isReversal()) {
            requireUsable(move);
            source(move).ifPresent(source -> {
                move.recordSourceException(false);
                StockMoveView view = view(move);
                source.check(view, CheckPhase.SUBMIT);
                inspect(view, CheckPhase.SUBMIT);
                move.recordSourceException(source.needsException(view));
            });
        }
        lifecycle.submit(move, comment);
        StockMove saved = moves.saveAndFlush(move);
        platform.notifyChange(TOPIC, id);
        return loaded(saved);
    }

    /**
     * Duyệt (xác nhận) một cấp. Duyệt đủ cấp thì ghi sổ tồn, báo chứng từ nguồn và chuyển phiếu sang {@code POSTED} trong cùng
     * transaction (lỗi ghi sổ hỏng cả lần duyệt). Duyệt phiếu đảo đòi đăng nhập hai lớp ở mọi cấp (không có quyền riêng cho
     * việc đảo, như phiếu kế toán).
     *
     * @throws BusinessException {@code CONFLICT}, {@code INSUFFICIENT_STOCK}, {@code REVERSAL_NOT_POSSIBLE},
     *     {@code LOT_INVALID}, lỗi của khung chứng từ và của nguồn, {@code FORBIDDEN}
     */
    @PreAuthorize("hasAuthority('inventory.stock-move:approve')")
    @Transactional
    public StockMove approve(
            UUID id, long expectedVersion, @Nullable String comment, @Nullable String exceptionReason) {
        StockMove move = find(id);
        ETags.requireVersion(move, expectedVersion);
        requireKeeperScope(move);
        if (move.isReversal()) {
            stepUp.require();
            source(move).ifPresent(source -> source.check(view(move), CheckPhase.REVERSE));
        } else {
            source(move).ifPresent(source -> {
                StockMoveView view = view(move);
                source.check(view, CheckPhase.APPROVE);
                inspect(view, CheckPhase.APPROVE);
            });
        }
        DocumentStatus status = lifecycle.approve(move, comment, exceptionReason);
        StockMove saved = moves.saveAndFlush(move);
        if (status == DocumentStatus.APPROVED) {
            if (!saved.isReversal()) {
                requireUsable(saved);
                applyReceiptAmounts(saved);
            }
            List<PostedLine> posted = posting.post(saved);
            saved = moves.saveAndFlush(saved);
            StockMove done = saved;
            source(done).ifPresent(source -> {
                if (done.isReversal()) {
                    source.reversed(view(done), posted);
                } else {
                    source.posted(view(done), posted);
                }
            });
            lifecycle.markPosted(saved);
            saved = moves.saveAndFlush(saved);
        }
        platform.notifyChange(TOPIC, id);
        return loaded(saved);
    }

    /**
     * Trả phiếu chờ duyệt về nháp; ý kiến bắt buộc (ADR 0026).
     *
     * @throws BusinessException {@code CONFLICT}, {@code VALIDATION}, {@code DOCUMENT_INVALID_STATE}, {@code FORBIDDEN}
     */
    @PreAuthorize("hasAuthority('inventory.stock-move:approve')")
    @Transactional
    public StockMove returnToDraft(UUID id, long expectedVersion, @Nullable String comment) {
        StockMove move = find(id);
        ETags.requireVersion(move, expectedVersion);
        requireKeeperScope(move);
        lifecycle.returnToDraft(move, comment);
        StockMove saved = moves.saveAndFlush(move);
        platform.notifyChange(TOPIC, id);
        return loaded(saved);
    }

    /**
     * Lập phiếu đảo nháp của phiếu đã ghi sổ: cùng loại, cùng kho, dòng chép dòng gốc, ngày {@code docDate} (mặc định hôm nay).
     * Ghi sổ phiếu đảo hoàn đúng số lượng và giá trị của phiếu gốc; bị chặn khi hàng đã xuất ({@code REVERSAL_NOT_POSSIBLE}).
     *
     * @throws BusinessException {@code NOT_REVERSIBLE}, {@code ALREADY_REVERSED}, {@code FORBIDDEN}
     */
    @PreAuthorize("hasAuthority('inventory.stock-move:create')")
    @Transactional
    public StockMove reverse(UUID id, @Nullable LocalDate docDate, @Nullable String note) {
        StockMove original = moves.findForUpdate(id).orElseThrow(() -> notFound(id));
        requireAuthorScope(CREATE, original);
        if (original.getStatus() != DocumentStatus.POSTED) {
            throw new BusinessException(InventoryErrorCode.NOT_REVERSIBLE, "Chỉ đảo được phiếu kho đã ghi sổ.");
        }
        if (original.isReversal()) {
            throw new BusinessException(
                    InventoryErrorCode.NOT_REVERSIBLE,
                    "Phiếu " + original.getDocNo() + " là phiếu đảo; không đảo phiếu đảo.");
        }
        if (original.sortedLines().stream()
                .map(StockMoveLine::getOverhead)
                .anyMatch(overhead -> overhead != null && overhead.deferred())) {
            throw new BusinessException(
                    InventoryErrorCode.NOT_REVERSIBLE,
                    "Phiếu " + original.getDocNo()
                            + " đã tạo thẻ chi phí chờ phân bổ (242): điều chỉnh bằng phiếu kế toán, không đảo phiếu kho.");
        }
        moves.findByReversalOfId(id).ifPresent(existing -> {
            throw new BusinessException(
                    InventoryErrorCode.ALREADY_REVERSED,
                    "Phiếu " + original.getDocNo() + " đã có phiếu đảo " + existing.requireId() + ".");
        });
        String text = note == null || note.isBlank() ? "Đảo phiếu " + original.getDocNo() : note.strip();
        StockMove saved = moves.saveAndFlush(
                StockMove.reversalOf(original, docDate == null ? LocalDate.now(clock) : docDate, text));
        platform.notifyChange(TOPIC, saved.requireId());
        return loaded(saved);
    }

    /** Lịch sử sửa, trình, trả về và duyệt của phiếu. */
    @PreAuthorize("hasAuthority('inventory.stock-move:read')")
    @Transactional(readOnly = true)
    public List<DocumentHistoryEntry> history(UUID id) {
        return lifecycle.history(readable(id));
    }

    /** Một dòng xuất lấy lô khác lô phải lấy trước. */
    public record LotCheck(
            UUID lineId,
            int lineNo,
            LotIssue issue,
            @Nullable UUID skippedLotId,
            @Nullable String skippedLotNo) {}

    /**
     * Các dòng của phiếu xuất lấy lô khác lô phải lấy trước, cho người duyệt xem; chỉ cảnh báo. Phiếu đã ghi sổ thì trả điều đã ghi nhận
     * lúc đó, không xét lại.
     */
    @PreAuthorize("hasAuthority('inventory.stock-move:read')")
    @Transactional(readOnly = true)
    public List<LotCheck> lotChecks(UUID id) {
        StockMove move = readable(id);
        if (move.getStatus() == DocumentStatus.POSTED) {
            List<LotCheck> recorded = new ArrayList<>();
            for (StockMoveLine line : move.sortedLines()) {
                LotIssue issue = line.getLotIssue();
                if (issue != null) {
                    UUID skipped = line.getSkippedLotId();
                    recorded.add(new LotCheck(
                            line.requireId(),
                            line.getLineNo(),
                            issue,
                            skipped,
                            skipped == null
                                    ? null
                                    : lots.byId(skipped).map(Lot::getLotNo).orElse(null)));
                }
            }
            return recorded;
        }
        return lotChecks.of(move, false).stream()
                .map(finding -> new LotCheck(
                        finding.line().requireId(),
                        finding.line().getLineNo(),
                        finding.issue(),
                        finding.skipped() == null ? null : finding.skipped().lotId(),
                        finding.skipped() == null ? null : finding.skipped().lotNo()))
                .toList();
    }

    /** Dòng xuất đã ghi sổ mà lấy lô khác lô phải lấy trước, ngày phiếu trong {@code [from, to]}, theo thứ tự lập. */
    @PreAuthorize("hasAuthority('inventory.stock-move:read')")
    @Transactional(readOnly = true)
    public CursorPage<LotDeviation> lotDeviations(
            LocalDate from, LocalDate to, @Nullable UUID warehouseId, CursorQuery cursor) {
        requireRange(from, to);
        DataScope scope = scopes.of(READ);
        Set<UUID> units = scope.units();
        return CursorPage.of(
                moves.lotDeviations(
                        from,
                        to,
                        warehouseId,
                        scope.isAll(),
                        units == null ? Set.of() : units,
                        cursor.after(),
                        cursor.limitPlusOne()),
                cursor.size(),
                LotDeviation::lineId);
    }

    /** Phiếu đảo (ở mọi trạng thái) của phiếu đã ghi sổ; trống khi chưa có. */
    @PreAuthorize("hasAuthority('inventory.stock-move:read')")
    @Transactional(readOnly = true)
    public Optional<UUID> reversalOf(StockMove move) {
        return move.getStatus() == DocumentStatus.POSTED && !move.isReversal()
                ? moves.findByReversalOfId(move.requireId()).map(StockMove::requireId)
                : Optional.empty();
    }

    /** Phần còn lại của chứng từ nguồn, để điền sẵn phiếu sắp lập, và các phiếu đang làm dở cho chính nó. */
    public record SourceRemainder(StockMoveSource source, SourceDraft draft, List<StockMove> unfinished) {}

    /**
     * Đọc chứng từ nguồn trước khi lập phiếu. Transaction không khai chỉ đọc vì nguồn tra danh mục bằng khóa chia sẻ.
     *
     * @throws BusinessException {@code SOURCE_UNAVAILABLE}, {@code FORBIDDEN} (không lập được phiếu cho chứng từ này), lỗi của nguồn
     */
    @PreAuthorize("hasAuthority('inventory.stock-move:create')")
    @Transactional
    public SourceRemainder remainder(String sourceDocType, UUID sourceDocId, @Nullable MoveType moveType) {
        StockMoveSource source = sources.require(sourceDocType, moveType);
        SourceDraft draft = source.draft(sourceDocId);
        WarehouseInfo warehouse = masterData.warehouse(draft.warehouseId()).orElseThrow();
        requireAuthorScope(CREATE, warehouse.orgUnitId(), originUnit(draft), warehouse);
        return new SourceRemainder(
                source,
                draft,
                moves.findUnfinished(List.of(sourceDocId)).stream()
                        .filter(move -> move.getMoveType() == source.moveType())
                        .toList());
    }

    /** Các lô của phiếu theo id, cho phản hồi. */
    @PreAuthorize("hasAuthority('inventory.stock-move:read')")
    @Transactional(readOnly = true)
    public Map<UUID, Lot> lotsOf(StockMove move) {
        return lots.byIds(move.sortedLines().stream()
                .map(StockMoveLine::getLotId)
                .filter(Objects::nonNull)
                .distinct()
                .toList());
    }

    private record Warehouses(WarehouseInfo from, @Nullable WarehouseInfo to) {}

    private Warehouses warehouses(
            MoveDirection direction, UUID warehouseId, @Nullable UUID toWarehouseId, List<FieldViolation> violations) {
        WarehouseInfo from = usableWarehouse(warehouseId, "warehouseId", violations);
        WarehouseInfo to = null;
        if (direction == MoveDirection.TRANSFER) {
            if (toWarehouseId == null) {
                violations.add(new FieldViolation("toWarehouseId", "Phiếu chuyển kho cần kho đến."));
            } else if (toWarehouseId.equals(warehouseId)) {
                violations.add(new FieldViolation("toWarehouseId", "Kho đến phải khác kho đi."));
            } else {
                to = usableWarehouse(toWarehouseId, "toWarehouseId", violations);
            }
            if (from != null
                    && to != null
                    && from.type() == WarehouseType.CONSIGNMENT
                    && to.type() == WarehouseType.CONSIGNMENT) {
                violations.add(new FieldViolation(
                        "toWarehouseId", "Không chuyển thẳng giữa hai kho hàng gửi bán: chuyển về kho thường trước."));
            }
        } else {
            if (toWarehouseId != null) {
                violations.add(new FieldViolation("toWarehouseId", "Chỉ phiếu chuyển kho có kho đến."));
            }
            if (direction == MoveDirection.RECEIPT && from != null && from.type() == WarehouseType.CONSIGNMENT) {
                violations.add(new FieldViolation(
                        "warehouseId", "Hàng vào kho hàng gửi bán chỉ qua phiếu chuyển kho (tài khoản 157)."));
            }
        }
        if (from == null) {
            return new Warehouses(placeholder(warehouseId), null);
        }
        return new Warehouses(from, to);
    }

    private @Nullable WarehouseInfo usableWarehouse(UUID id, String field, List<FieldViolation> violations) {
        Optional<WarehouseInfo> warehouse = masterData.warehouse(id);
        if (warehouse.isEmpty()) {
            violations.add(new FieldViolation(field, "Không có kho này."));
            return null;
        }
        if (!warehouse.get().active()) {
            violations.add(new FieldViolation(field, "Kho " + warehouse.get().code() + " đã ngừng dùng."));
            return null;
        }
        return warehouse.get();
    }

    private static WarehouseInfo placeholder(UUID id) {
        return new WarehouseInfo(id, "", WarehouseType.STANDARD, new UUID(0, 0), false);
    }

    /**
     * Kiểm và quy đổi các dòng. Dòng nhập tạo lô mới khi cần (trong transaction đang chạy; lỗi ở dòng sau thì lô bị rollback
     * cùng).
     */
    private List<StockMoveLine.Content> resolveLines(
            @Nullable UUID moveId,
            MoveType moveType,
            LocalDate docDate,
            Warehouses warehouses,
            @Nullable SourceDraft draft,
            List<LineInput> inputs,
            List<FieldViolation> violations) {
        if (inputs.isEmpty()) {
            violations.add(new FieldViolation("lines", "Phiếu kho cần ít nhất một dòng."));
            return List.of();
        }
        if (inputs.size() > MAX_LINES) {
            violations.add(new FieldViolation("lines", "Phiếu kho tối đa " + MAX_LINES + " dòng."));
            return List.of();
        }
        Map<UUID, SourceDraft.Line> sourceLines = new HashMap<>();
        if (draft != null) {
            for (SourceDraft.Line line : draft.lines()) {
                sourceLines.put(line.sourceLineId(), line);
            }
        }
        List<StockMoveLine.Content> result = new ArrayList<>();
        SavedLots savedLots = new SavedLots(moveId, new HashSet<>());
        for (int i = 0; i < inputs.size(); i++) {
            StockMoveLine.Content content = resolveLine(
                    "lines[" + i + "].",
                    moveType,
                    docDate,
                    warehouses,
                    draft,
                    sourceLines,
                    inputs.get(i),
                    savedLots,
                    violations);
            if (content != null) {
                result.add(content);
            }
        }
        return result;
    }

    private StockMoveLine.@Nullable Content resolveLine(
            String path,
            MoveType moveType,
            LocalDate docDate,
            Warehouses warehouses,
            @Nullable SourceDraft draft,
            Map<UUID, SourceDraft.Line> sourceLines,
            LineInput input,
            SavedLots savedLots,
            List<FieldViolation> violations) {
        MoveDirection direction = moveType.direction();
        int before = violations.size();
        UUID itemId = input.itemId();
        UUID uomId = input.uomId();
        BigDecimal unitCost = input.unitCost();
        UUID sourceLineId = input.sourceLineId();
        BigDecimal givenAmount = input.amount();
        if (givenAmount != null) {
            if (moveType != MoveType.OPENING) {
                violations.add(new FieldViolation(path + "amount", "Chỉ dòng tồn đầu kỳ nhập thẳng giá trị."));
            } else if (unitCost != null) {
                violations.add(
                        new FieldViolation(path + "amount", "Nhập đơn giá hoặc giá trị của dòng, không nhập cả hai."));
            } else if (givenAmount.signum() < 0
                    || givenAmount.stripTrailingZeros().scale() > 0) {
                violations.add(new FieldViolation(path + "amount", "Giá trị là số VND nguyên không âm."));
            }
        }
        if (draft != null) {
            SourceDraft.Line sourceLine = sourceLineId == null ? null : sourceLines.get(sourceLineId);
            if (sourceLine == null) {
                violations.add(new FieldViolation(path + "sourceLineId", "Không có dòng này trên chứng từ nguồn."));
                return null;
            }
            boolean ownCost = moveType == MoveType.PRODUCTION_SCRAP;
            boolean inBaseUom = uomId != null && issuesInBaseUom(direction, uomId, sourceLine);
            if (itemId != null || (uomId != null && !inBaseUom) || (unitCost != null && !ownCost)) {
                violations.add(new FieldViolation(
                        path + "itemId", "Mặt hàng, đơn vị tính và đơn giá của dòng lấy từ chứng từ nguồn."));
            }
            BigDecimal remaining = inBaseUom ? remainingBase(sourceLine) : sourceLine.quantity();
            if (cappedBySource(moveType) && input.quantity().compareTo(remaining) > 0) {
                violations.add(new FieldViolation(
                        path + "quantity", "Vượt phần còn lại của dòng nguồn (" + remaining.toPlainString() + ")."));
            }
            itemId = sourceLine.itemId();
            if (!inBaseUom) {
                uomId = sourceLine.uomId();
            }
            if (!ownCost || unitCost == null) {
                unitCost = sourceLine.unitCost();
            } else if (unitCost.signum() <= 0) {
                violations.add(new FieldViolation(path + "unitCost", "Giá ước tính của phế liệu phải lớn hơn 0."));
            }
            if (direction == MoveDirection.RECEIPT && unitCost == null) {
                violations.add(new FieldViolation(path + "sourceLineId", "Chứng từ nguồn chưa có đơn giá nhập."));
            }
        } else {
            if (sourceLineId != null) {
                violations.add(new FieldViolation(path + "sourceLineId", "Phiếu lập tay không trỏ dòng nguồn."));
            }
            if (itemId == null) {
                violations.add(new FieldViolation(path + "itemId", "Chọn mặt hàng."));
            }
            if (uomId == null) {
                violations.add(new FieldViolation(path + "uomId", "Chọn đơn vị tính."));
            }
            if (direction == MoveDirection.RECEIPT) {
                if (givenAmount == null && (unitCost == null || unitCost.signum() < 0)) {
                    violations.add(new FieldViolation(path + "unitCost", "Nhập đơn giá không âm."));
                }
            } else if (unitCost != null) {
                violations.add(new FieldViolation(
                        path + "unitCost", "Giá xuất và giá chuyển do kho tính lúc ghi sổ, không nhập."));
            }
        }
        if (input.quantity().signum() <= 0) {
            violations.add(new FieldViolation(path + "quantity", "Số lượng phải lớn hơn 0."));
        }
        if (itemId == null || uomId == null) {
            return null;
        }
        ItemInfo item = masterData.item(itemId).orElse(null);
        if (item == null) {
            violations.add(new FieldViolation(path + "itemId", "Không có mặt hàng này."));
            return null;
        }
        if (!item.active()) {
            violations.add(new FieldViolation(path + "itemId", "Mặt hàng " + item.code() + " đã ngừng dùng."));
        }
        if (!item.stocked()) {
            violations.add(new FieldViolation(path + "itemId", "Dịch vụ " + item.code() + " không nhập xuất kho."));
        }
        BigDecimal factor = masterData.uomFactor(itemId, uomId).orElse(null);
        BigDecimal baseQuantity = BigDecimal.ZERO;
        if (factor == null) {
            violations.add(new FieldViolation(
                    path + "uomId", "Đơn vị tính không quy đổi được về đơn vị cơ sở của " + item.code() + "."));
        } else {
            baseQuantity = Amounts.quantity(input.quantity().multiply(factor));
            if (baseQuantity.signum() <= 0) {
                violations.add(new FieldViolation(path + "quantity", "Số lượng quy đổi về đơn vị cơ sở bằng 0."));
            }
        }
        UUID locationId = input.locationId();
        if (locationId != null) {
            checkLocation(path + "locationId", locationId, warehouses.from(), violations);
        }
        UUID toLocationId = input.toLocationId();
        if (toLocationId != null) {
            if (direction != MoveDirection.TRANSFER || warehouses.to() == null) {
                violations.add(new FieldViolation(path + "toLocationId", "Chỉ phiếu chuyển kho có vị trí đến."));
            } else {
                checkLocation(path + "toLocationId", toLocationId, warehouses.to(), violations);
            }
        }
        SourceDraft.Line fromSource = sourceLineId == null ? null : sourceLines.get(sourceLineId);
        UUID lotId = resolveLot(
                path,
                direction,
                item,
                baseQuantity,
                input,
                fromSource == null ? null : fromSource.lotId(),
                savedLots,
                violations);
        OverheadUse overhead = input.overhead();
        if (overhead == null && moveType == MoveType.OVERHEAD && sourceLineId != null) {
            overhead = suggestedUse(sourceLines.get(sourceLineId));
        }
        if (moveType == MoveType.OVERHEAD) {
            checkOverhead(path, docDate, overhead, item, warehouses.from(), violations);
        } else if (overhead != null) {
            violations.add(new FieldViolation(
                    path + "expenseAccountCode", "Chỉ phiếu xuất dùng chung nêu tài khoản và đơn vị chịu chi phí."));
        }
        BigDecimal rejected = input.rejectedQuantity();
        BigDecimal rejectedBase = null;
        String inspectionNote = blankToNull(input.inspectionNote());
        if (rejected != null && rejected.signum() == 0) {
            rejected = null;
        }
        if (rejected != null || inspectionNote != null) {
            if (draft == null || (moveType != MoveType.PURCHASE && moveType != MoveType.PRODUCTION_RECEIPT)) {
                violations.add(new FieldViolation(
                        path + "rejectedQuantity", "Chỉ dòng nhập mua và nhập sản phẩm ghi số không đạt."));
            } else if (rejected != null) {
                if (rejected.signum() < 0) {
                    violations.add(new FieldViolation(path + "rejectedQuantity", "Số không đạt không được âm."));
                } else if (factor != null) {
                    rejectedBase = Amounts.quantity(rejected.multiply(factor));
                    SourceDraft.Line sourceLine = sourceLines.get(sourceLineId);
                    if (sourceLine != null
                            && cappedBySource(moveType)
                            && input.quantity().add(rejected).compareTo(sourceLine.quantity()) > 0) {
                        violations.add(new FieldViolation(
                                path + "rejectedQuantity",
                                "Số đạt cộng số không đạt vượt phần còn lại của dòng nguồn ("
                                        + sourceLine.quantity().toPlainString() + ")."));
                    }
                }
            }
            if (inspectionNote != null && inspectionNote.length() > 500) {
                violations.add(new FieldViolation(path + "inspectionNote", "Ghi chú kiểm tra tối đa 500 ký tự."));
            }
        }
        if (violations.size() > before) {
            return null;
        }
        BigDecimal amount = null;
        if (givenAmount != null) {
            amount = givenAmount;
            unitCost = Amounts.divide(givenAmount, input.quantity(), Amounts.UNIT_PRICE_SCALE);
        } else if (direction == MoveDirection.RECEIPT) {
            amount = Amounts.lineAmount(input.quantity(), Objects.requireNonNull(unitCost, "unitCost"));
            if (moveType == MoveType.PRODUCTION_SCRAP && amount.signum() == 0) {
                violations.add(new FieldViolation(path + "unitCost", "Giá trị phế liệu thu hồi phải lớn hơn 0."));
                return null;
            }
        }
        return new StockMoveLine.Content(
                itemId,
                uomId,
                input.quantity(),
                baseQuantity,
                locationId,
                toLocationId,
                lotId,
                direction == MoveDirection.RECEIPT ? unitCost : null,
                amount,
                sourceLineId,
                null,
                rejected,
                rejectedBase,
                inspectionNote,
                overhead);
    }

    /** Dòng xuất dùng chung (thiết kế mục 4.7): vật tư hoặc CCDC từ kho thường, tài khoản chi phí, và lịch phân bổ khi qua 242. */
    private void checkOverhead(
            String path,
            LocalDate docDate,
            @Nullable OverheadUse overhead,
            ItemInfo item,
            WarehouseInfo from,
            List<FieldViolation> violations) {
        if (from.type() == WarehouseType.CONSIGNMENT) {
            violations.add(new FieldViolation("warehouseId", "Không xuất dùng chung từ kho hàng gửi bán."));
        }
        if (item.accountingGroup() != AccountingGroup.RAW_MATERIAL && item.accountingGroup() != AccountingGroup.TOOLS) {
            violations.add(new FieldViolation(
                    path + "itemId", "Chỉ xuất dùng chung nguyên vật liệu và công cụ dụng cụ: " + item.code() + "."));
        }
        if (overhead == null) {
            violations.add(new FieldViolation(
                    path + "expenseAccountCode", "Nhập tài khoản và đơn vị chịu chi phí của dòng xuất dùng chung."));
            return;
        }
        if (!overhead.deferred() && !isExpenseAccount(overhead.expenseAccount())) {
            violations.add(new FieldViolation(
                    path + "expenseAccountCode", "Tài khoản phải bắt đầu bằng 627, 641, 642, hoặc 242 khi phân bổ."));
        }
        if (!orgUnits.existsActive(overhead.orgUnitId())) {
            violations.add(new FieldViolation(
                    path + "expenseOrgUnitId", "Đơn vị đã ngừng dùng hoặc không có trong doanh nghiệp."));
        }
        Integer months = overhead.allocationMonths();
        String target = overhead.allocationExpenseAccount();
        boolean schedule = months != null || overhead.allocationStart() != null || target != null;
        if (!overhead.deferred()) {
            if (schedule) {
                violations.add(new FieldViolation(path + "allocationMonths", "Chỉ dòng xuất qua 242 có lịch phân bổ."));
            }
            return;
        }
        if (months == null || months < 2 || months > 120 || overhead.allocationStart() == null) {
            violations.add(new FieldViolation(
                    path + "allocationMonths", "Xuất qua 242: nhập số tháng phân bổ (2 đến 120) và tháng bắt đầu."));
        }
        LocalDate start = overhead.allocationStart();
        if (start != null && YearMonth.from(start).isBefore(YearMonth.from(docDate))) {
            violations.add(new FieldViolation(
                    path + "allocationStart", "Tháng bắt đầu phân bổ không được trước tháng của ngày chứng từ."));
        }
        if (target == null || !isExpenseAccount(target)) {
            violations.add(new FieldViolation(
                    path + "allocationExpenseAccountCode",
                    "Xuất qua 242: nhập tài khoản chi phí được phân bổ vào (627, 641, 642)."));
        }
    }

    private static @Nullable OverheadUse suggestedUse(SourceDraft.@Nullable Line line) {
        String account = line == null ? null : line.expenseAccount();
        UUID orgUnit = line == null ? null : line.expenseOrgUnitId();
        return account == null || orgUnit == null ? null : new OverheadUse(account, orgUnit, null, null, null);
    }

    /**
     * Dòng xuất lập từ nguồn được dùng đơn vị cơ sở thay cho đơn vị của nguồn (TK-70): một thùng 24 hộp thì lô còn 50 hộp không ghi trọn
     * được theo thùng. Dòng nhập thì không, vì đơn giá đi theo đơn vị của nguồn.
     */
    private boolean issuesInBaseUom(MoveDirection direction, UUID uomId, SourceDraft.Line sourceLine) {
        return direction == MoveDirection.ISSUE
                && masterData
                        .item(sourceLine.itemId())
                        .map(item -> item.baseUomId().equals(uomId))
                        .orElse(false);
    }

    private BigDecimal remainingBase(SourceDraft.Line line) {
        BigDecimal base = line.baseQuantity();
        return base != null
                ? base
                : masterData
                        .uomFactor(line.itemId(), line.uomId())
                        .map(factor -> Amounts.quantity(line.quantity().multiply(factor)))
                        .orElse(BigDecimal.ZERO);
    }

    private static boolean isExpenseAccount(String account) {
        return account.startsWith("627") || account.startsWith("641") || account.startsWith("642");
    }

    /** Phiếu đang lưu (trống khi lập mới) và các lô mà những dòng trước của nó đã dùng. */
    private record SavedLots(@Nullable UUID moveId, Set<UUID> used) {}

    private @Nullable UUID resolveLot(
            String path,
            MoveDirection direction,
            ItemInfo item,
            BigDecimal baseQuantity,
            LineInput input,
            @Nullable UUID requiredLot,
            SavedLots savedLots,
            List<FieldViolation> violations) {
        String lotNo = blankToNull(input.lotNo());
        if (item.tracking() == ItemTracking.NONE) {
            if (lotNo != null) {
                violations.add(new FieldViolation(path + "lotNo", "Mặt hàng " + item.code() + " không theo dõi lô."));
            }
            return null;
        }
        if (lotNo == null && requiredLot != null) {
            return requiredLot;
        }
        if (lotNo == null) {
            violations.add(new FieldViolation(
                    path + "lotNo", item.tracking() == ItemTracking.SERIAL ? "Nhập số serial." : "Nhập số lô."));
            return null;
        }
        if (lotNo.length() > 100) {
            violations.add(new FieldViolation(path + "lotNo", "Số lô tối đa 100 ký tự."));
            return null;
        }
        if (item.tracking() == ItemTracking.SERIAL && baseQuantity.compareTo(BigDecimal.ONE) != 0) {
            violations.add(new FieldViolation(path + "quantity", "Mỗi dòng một serial: số lượng cơ sở phải là 1."));
            return null;
        }
        Optional<Lot> existing = lots.find(item.id(), lotNo);
        if (direction != MoveDirection.RECEIPT) {
            if (existing.isEmpty()) {
                violations.add(
                        new FieldViolation(path + "lotNo", "Không có lô " + lotNo + " của " + item.code() + "."));
                return null;
            }
            return existing.get().requireId();
        }
        if (existing.isPresent()) {
            Lot lot = existing.get();
            LocalDate expiry = input.expiryDate();
            LocalDate manufactured = input.manufacturedOn();
            boolean firstUse = savedLots.used().add(lot.requireId());
            boolean differs = (expiry != null && !expiry.equals(lot.getExpiryDate()))
                    || (manufactured != null && !manufactured.equals(lot.getManufacturedOn()));
            if (differs
                    && !(firstUse
                            && lots.correctDates(
                                    lot,
                                    savedLots.moveId(),
                                    expiry == null ? lot.getExpiryDate() : expiry,
                                    manufactured == null ? lot.getManufacturedOn() : manufactured))) {
                violations.add(new FieldViolation(path + "expiryDate", "Lô " + lotNo + " đã có với ngày khác."));
                return null;
            }
            return lot.requireId();
        }
        if (item.hasExpiry() && input.expiryDate() == null) {
            violations.add(
                    new FieldViolation(path + "expiryDate", "Mặt hàng " + item.code() + " cần hạn dùng của lô."));
            return null;
        }
        UUID created = lots.findOrCreate(item.id(), item.tracking(), lotNo, input.expiryDate(), input.manufacturedOn())
                .requireId();
        savedLots.used().add(created);
        return created;
    }

    private void checkLocation(
            String field, UUID locationId, WarehouseInfo warehouse, List<FieldViolation> violations) {
        LocationInfo location = masterData.location(locationId).orElse(null);
        if (location == null || !location.warehouseId().equals(warehouse.id())) {
            violations.add(new FieldViolation(field, "Vị trí không thuộc kho " + warehouse.code() + "."));
        } else if (!location.active()) {
            violations.add(new FieldViolation(field, "Vị trí " + location.code() + " đã ngừng dùng."));
        }
    }

    /** Mặt hàng và kho của phiếu còn dùng (kiểm lại lúc trình và lúc ghi sổ). */
    private void requireUsable(StockMove move) {
        List<FieldViolation> violations = new ArrayList<>();
        warehouses(move.direction(), move.getWarehouseId(), move.getToWarehouseId(), violations);
        List<StockMoveLine> lines = move.sortedLines();
        for (int i = 0; i < lines.size(); i++) {
            ItemInfo item = masterData.item(lines.get(i).getItemId()).orElse(null);
            if (item == null || !item.active()) {
                violations.add(new FieldViolation("lines[" + i + "].itemId", "Mặt hàng đã ngừng dùng."));
            }
        }
        throwIfAny(violations);
    }

    /** Để xem: ngoài phạm vi thì như không có (ADR 0074). */
    private StockMove readable(UUID id) {
        StockMove move = find(id);
        DataScope scope = scopes.of(READ);
        UUID related = move.relatedOrgUnitId();
        if (!scope.contains(move.getOrgUnitId()) && (related == null || !scope.contains(related))) {
            throw notFound(id);
        }
        return move;
    }

    /** Xác nhận, trả về: chỉ người của đơn vị giữ kho. */
    private void requireKeeperScope(StockMove move) {
        scopes.requireWriteScope(APPROVE, move.getOrgUnitId(), warehouseName(move));
    }

    /** Lập, sửa, trình, xóa, đảo: người của đơn vị giữ kho, hoặc của đơn vị có chứng từ nguồn (TK-259). */
    private void requireAuthorScope(String permission, StockMove move) {
        UUID origin = move.getSourceDocId() == null ? null : move.relatedOrgUnitId();
        if (origin == null || !scopes.of(permission).contains(origin)) {
            scopes.requireWriteScope(permission, move.getOrgUnitId(), warehouseName(move));
        }
    }

    private void requireAuthorScope(
            String permission, UUID orgUnitId, @Nullable UUID originUnitId, WarehouseInfo warehouse) {
        if (originUnitId == null || !scopes.of(permission).contains(originUnitId)) {
            scopes.requireWriteScope(permission, orgUnitId, "kho " + warehouse.code());
        }
    }

    private String warehouseName(StockMove move) {
        return masterData
                .warehouse(move.getWarehouseId())
                .map(warehouse -> "kho " + warehouse.code())
                .orElse("kho của phiếu");
    }

    private static @Nullable UUID originUnit(SourceDraft draft) {
        SourceDraft.Origin origin = draft.origin();
        return origin == null ? null : origin.orgUnitId();
    }

    /** Ghi chú để trống thì nói phiếu này là gì, theo chứng từ nào: người xác nhận đọc nó ở danh sách chờ duyệt. */
    private static @Nullable String noteOf(@Nullable String note, MoveType moveType, SourceDraft draft) {
        String given = blankToNull(note);
        SourceDraft.Origin origin = draft.origin();
        return given != null || origin == null ? given : purpose(moveType) + origin.docNo();
    }

    private static String purpose(MoveType moveType) {
        return switch (moveType) {
            case PURCHASE -> "Nhập mua theo ";
            case SALES_RETURN -> "Nhập hàng khách trả theo ";
            case PRODUCTION_RECEIPT -> "Nhập sản phẩm của ";
            case MATERIAL_RETURN -> "Trả nguyên vật liệu thừa của ";
            case PRODUCTION_SCRAP -> "Nhập phế liệu của ";
            case SALES -> "Xuất bán theo ";
            case OVERHEAD -> "Xuất dùng cho ";
            case PRODUCTION_ISSUE -> "Xuất nguyên vật liệu cho ";
            case PURCHASE_RETURN -> "Trả nhà cung cấp theo ";
            case OPENING, TRANSFER -> "Theo ";
        };
    }

    private Optional<StockMoveSource> source(StockMove move) {
        String type = move.getSourceDocType();
        return type == null ? Optional.empty() : Optional.of(sources.require(type, move.getMoveType()));
    }

    /** Hàng mua và sản phẩm nhập kho phải qua kiểm tra chất lượng khi mặt hàng có tiêu chuẩn (ADR 0055). */
    private void inspect(StockMoveView move, CheckPhase phase) {
        if (move.moveType() == MoveType.PURCHASE || move.moveType() == MoveType.PRODUCTION_RECEIPT) {
            inspection.ifAvailable(gate -> gate.check(move, phase));
        }
    }

    /** Giá trị nhập mà chứng từ nguồn tính lại ngay trước khi ghi sổ tồn ({@link StockMoveSource#receiptAmounts}). */
    private void applyReceiptAmounts(StockMove move) {
        StockMoveSource source = source(move).orElse(null);
        if (source == null || move.direction() != MoveDirection.RECEIPT) {
            return;
        }
        Map<UUID, BigDecimal> amounts = source.receiptAmounts(view(move));
        for (StockMoveLine line : move.sortedLines()) {
            BigDecimal amount = amounts.get(line.requireId());
            if (amount != null) {
                line.valuate(amount);
            }
        }
    }

    /**
     * Phần còn lại của dòng nguồn có là giới hạn lúc lưu phiếu không. Xuất cho sản xuất được vượt định mức (đi luồng riêng), nhập sản
     * phẩm và phế liệu do lệnh sản xuất kiểm lúc trình và lúc duyệt.
     */
    private static boolean cappedBySource(MoveType moveType) {
        return switch (moveType) {
            case PRODUCTION_ISSUE, PRODUCTION_RECEIPT, PRODUCTION_SCRAP -> false;
            default -> true;
        };
    }

    private static StockMoveView view(StockMove move) {
        return new StockMoveView(
                move.requireId(),
                move.documentType(),
                move.getDocNo(),
                move.getDocDate(),
                move.getMoveType(),
                move.getWarehouseId(),
                Objects.requireNonNull(move.getSourceDocType(), "sourceDocType"),
                Objects.requireNonNull(move.getSourceDocId(), "sourceDocId"),
                move.getReversalOfId(),
                Objects.requireNonNull(move.getCreatedBy(), "createdBy"),
                move.isSourceException(),
                move.sortedLines().stream()
                        .map(line -> new StockMoveView.Line(
                                line.requireId(),
                                line.getLineNo(),
                                Objects.requireNonNull(line.getSourceLineId(), "sourceLineId"),
                                line.getItemId(),
                                line.getUomId(),
                                line.getQuantity(),
                                line.getBaseQuantity(),
                                line.getRejectedQuantity() == null ? BigDecimal.ZERO : line.getRejectedQuantity(),
                                line.getRejectedBaseQuantity() == null
                                        ? BigDecimal.ZERO
                                        : line.getRejectedBaseQuantity(),
                                line.getLotId()))
                        .toList());
    }

    private static void requireRange(LocalDate from, LocalDate to) {
        if (to.isBefore(from)) {
            throw new BusinessException(
                    CommonErrorCode.VALIDATION,
                    "Khoảng ngày không hợp lệ.",
                    List.of(new FieldViolation("to", "Ngày cuối phải không trước ngày đầu.")));
        }
    }

    private StockMove find(UUID id) {
        return moves.findById(id).orElseThrow(() -> notFound(id));
    }

    /** Nạp dòng trong transaction (controller dựng phản hồi ngoài transaction ở {@code GET}). */
    private static StockMove loaded(StockMove move) {
        var unused = move.sortedLines().size();
        return move;
    }

    private static BusinessException notFound(UUID id) {
        return new BusinessException(CommonErrorCode.NOT_FOUND, "Không tìm thấy phiếu kho " + id + ".");
    }

    private static BusinessException invalid(List<FieldViolation> violations) {
        return new BusinessException(
                InventoryErrorCode.STOCK_MOVE_INVALID, "Phiếu kho có " + violations.size() + " lỗi.", violations);
    }

    private static void throwIfAny(List<FieldViolation> violations) {
        if (!violations.isEmpty()) {
            throw invalid(violations);
        }
    }

    private static String manualTypeMessage(MoveType type) {
        return switch (type) {
            case PURCHASE,
                    SALES_RETURN,
                    SALES,
                    PURCHASE_RETURN,
                    PRODUCTION_ISSUE,
                    PRODUCTION_RECEIPT,
                    MATERIAL_RETURN,
                    PRODUCTION_SCRAP -> "Phiếu loại " + type + " chỉ lập từ chứng từ nguồn.";
            case OPENING, OVERHEAD, TRANSFER -> throw new IllegalArgumentException("Loại lập tay: " + type);
        };
    }

    private static @Nullable String blankToNull(@Nullable String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }
}
