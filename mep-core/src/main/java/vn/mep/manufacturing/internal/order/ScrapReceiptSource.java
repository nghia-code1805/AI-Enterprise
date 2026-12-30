package vn.mep.manufacturing.internal.order;

import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Component;
import vn.mep.inventory.CheckPhase;
import vn.mep.inventory.MoveType;
import vn.mep.inventory.SourceDraft;
import vn.mep.inventory.StockMoveView;
import vn.mep.manufacturing.events.ProductionStockMoved;
import vn.mep.manufacturing.internal.bom.BomLineKind;
import vn.mep.masterdata.MasterDataApi;
import vn.mep.platform.PlatformApi;

/**
 * Nhập phế liệu thu hồi của lệnh (MFG-SCR; đảo là MFG-SCR-REV) vào kho vật tư: dòng nguồn là dòng phế liệu của định mức, giá lấy từ BOM và
 * người lập phiếu sửa được (kho kiểm giá trị lớn hơn 0). Số thu hồi không bị chặn bởi số dự kiến vì phế liệu thật khác định mức là thường.
 */
@Component
class ScrapReceiptSource extends OrderStockSource {

    ScrapReceiptSource(OrderCounters counters, MasterDataApi masterData, PlatformApi platform) {
        super(
                counters,
                masterData,
                platform,
                MoveType.PRODUCTION_SCRAP,
                ProductionStockMoved.EVENT_TYPE_SCRAP,
                ProductionStockMoved.EVENT_TYPE_SCRAP_REVERSAL);
    }

    @Override
    public SourceDraft draft(UUID sourceDocId) {
        OrderCounters.OrderRow order = openOrder(sourceDocId);
        return draftOf(
                order,
                order.materialWarehouseId(),
                materials(sourceDocId, BomLineKind.SCRAP).stream()
                        .map(line -> draftLine(
                                line.id(),
                                line.itemId(),
                                line.requiredQuantity().subtract(line.returnedQuantity()),
                                line.estimatedUnitValue()))
                        .toList());
    }

    @Override
    UUID warehouseOf(OrderCounters.OrderRow order) {
        return order.materialWarehouseId();
    }

    @Override
    List<SourceLine> sourceLines(OrderCounters.OrderRow order) {
        return materials(order.id(), BomLineKind.SCRAP).stream()
                .map(line -> new SourceLine(line.id(), line.itemId()))
                .toList();
    }

    @Override
    void checkQuantities(OrderCounters.OrderRow order, StockMoveView move, CheckPhase phase) {}
}
