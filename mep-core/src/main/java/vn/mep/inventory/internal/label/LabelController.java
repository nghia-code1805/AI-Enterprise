package vn.mep.inventory.internal.label;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vn.mep.inventory.internal.label.ScanService.ScanMatch;
import vn.mep.inventory.internal.label.StockLabelPdfWriter.LabelSize;
import vn.mep.inventory.internal.label.StockLabelService.LabelSelection;

/** Tra mã vừa quét và in tem; chỉ đọc. Quyền kiểm ở service. */
@RestController
@Profile("api")
public class LabelController {

    /** Địa chỉ của một yêu cầu chỉ dài được chừng 8 KB. */
    private static final int MAX_IDS = 200;

    private final ScanService scans;
    private final StockLabelService labels;

    LabelController(ScanService scans, StockLabelService labels) {
        this.scans = scans;
        this.labels = labels;
    }

    /**
     * Mọi chỗ khớp với mã vừa quét: tem của MEP, mã vạch của nhà sản xuất, mã hàng hoặc số lô. Không khớp thì trả danh sách trống. Trùng số
     * lô ở quá 50 lô thì lô đã hết hàng bị bỏ bớt.
     */
    @GetMapping("/api/scan")
    public List<ScanMatch> scan(@RequestParam @NotBlank @Size(max = 300) String code) {
        return scans.find(code);
    }

    /**
     * Tem PDF. Chọn đúng một cách: {@code itemIds}, {@code lotIds}, {@code stockMoveId} (mọi lô của một phiếu nhập), {@code locationIds},
     * hoặc {@code warehouseId} (kèm {@code underLocationId} để chỉ in một khu, một kệ). Tối đa 500 tem một lần, gồm cả số bản.
     */
    @GetMapping("/api/stock-labels")
    public ResponseEntity<byte[]> labels(
            @RequestParam(required = false) @Nullable @Size(max = MAX_IDS) List<UUID> itemIds,
            @RequestParam(required = false) @Nullable @Size(max = MAX_IDS) List<UUID> lotIds,
            @RequestParam(required = false) @Nullable UUID stockMoveId,
            @RequestParam(required = false) @Nullable @Size(max = MAX_IDS) List<UUID> locationIds,
            @RequestParam(required = false) @Nullable UUID warehouseId,
            @RequestParam(required = false) @Nullable UUID underLocationId,
            @RequestParam LabelSize size,
            @RequestParam(defaultValue = "1") @Min(1) @Max(100) int copies) {
        List<StockLabel> chosen = labels.labels(
                new LabelSelection(
                        orEmpty(itemIds),
                        orEmpty(lotIds),
                        stockMoveId,
                        orEmpty(locationIds),
                        warehouseId,
                        underLocationId),
                copies);
        return ResponseEntity.ok()
                .header(
                        HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment()
                                .filename("tem-kho.pdf")
                                .build()
                                .toString())
                .contentType(MediaType.APPLICATION_PDF)
                .body(StockLabelPdfWriter.write(chosen, size, copies));
    }

    private static List<UUID> orEmpty(@Nullable List<UUID> ids) {
        return ids == null ? List.of() : ids;
    }
}
