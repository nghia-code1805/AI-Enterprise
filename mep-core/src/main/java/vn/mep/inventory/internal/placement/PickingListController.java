package vn.mep.inventory.internal.placement;

import java.util.List;
import java.util.UUID;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Danh sách đi lấy hàng ({@code /api/picking-list}). Quyền kiểm ở {@link PickingListService}. */
@RestController
@Profile("api")
@RequestMapping("/api/picking-list")
public class PickingListController {

    private static final String XLSX_TYPE = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";

    private final PickingListService service;

    PickingListController(PickingListService service) {
        this.service = service;
    }

    /** Dạng tệp của bản in. */
    public enum PickingListFormat {
        PDF,
        XLSX
    }

    /** Tối đa 50 phiếu xuất hoặc phiếu chuyển đang chờ duyệt của cùng một kho; mọi số lượng theo đơn vị cơ sở. */
    @GetMapping
    public PickingList get(@RequestParam List<UUID> moveIds) {
        return service.of(moveIds);
    }

    @GetMapping("/export")
    public ResponseEntity<byte[]> export(@RequestParam List<UUID> moveIds, @RequestParam PickingListFormat format) {
        PickingList list = service.of(moveIds);
        boolean pdf = format == PickingListFormat.PDF;
        return ResponseEntity.ok()
                .header(
                        HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment()
                                .filename("lay-hang_" + list.warehouseCode() + (pdf ? ".pdf" : ".xlsx"))
                                .build()
                                .toString())
                .contentType(pdf ? MediaType.APPLICATION_PDF : MediaType.parseMediaType(XLSX_TYPE))
                .body(pdf ? PickingListFiles.pdf(list) : PickingListFiles.xlsx(list));
    }
}
