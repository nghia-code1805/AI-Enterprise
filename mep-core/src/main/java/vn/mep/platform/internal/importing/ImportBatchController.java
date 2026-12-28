package vn.mep.platform.internal.importing;

import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vn.mep.platform.internal.importing.ImportService.KindInfo;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.ETags;
import vn.mep.platform.kernel.ImportColumn;
import vn.mep.platform.kernel.PageQuery;
import vn.mep.platform.kernel.PageResult;
import vn.mep.platform.kernel.SortableBy;

/**
 * API nhập danh mục hàng loạt (ADR 0030): {@code /api/import-kinds}, {@code /api/import-templates/{kind}},
 * {@code /api/import-batches}. Tệp tải lên là thân thô ({@code text/csv} hoặc {@code .xlsx}), không {@code multipart} (ADR 0014).
 * <p>
 * {@code POST /api/import-batches} là đường duy nhất được miễn {@code Idempotency-Key}: bộ lọc đó đọc cả thân vào bộ nhớ và giới hạn
 * 1 MiB, còn tệp nhập có thể tới 10 MiB; chống gửi trùng ở đây do mã băm nội dung của tệp ({@code MEP-PLT-IMPORT-DUPLICATE-FILE}).
 * Ghi chính thức và hủy vẫn đi qua {@code Idempotency-Key} và {@code If-Match} như mọi {@code POST} khác.
 */
@RestController
@Profile("api")
public class ImportBatchController {

    private final ImportService service;

    ImportBatchController(ImportService service) {
        this.service = service;
    }

    /** Các loại danh mục mà người đang đăng nhập nhập được, và cột của mẫu từng loại. */
    @GetMapping("/api/import-kinds")
    public List<ImportKindView> kinds() {
        return service.kinds().stream().map(ImportBatchController::view).toList();
    }

    /** Tải mẫu của một loại: {@code format=xlsx} (mặc định) hoặc {@code csv}. */
    @GetMapping("/api/import-templates/{kind}")
    public ResponseEntity<byte[]> template(
            @PathVariable String kind, @RequestParam(defaultValue = "xlsx") String format) {
        ImportFormat parsed = parseFormat(format);
        byte[] body = service.template(kind, parsed);
        String type = parsed == ImportFormat.CSV ? ImportTemplates.CSV_TYPE : ImportTemplates.XLSX_TYPE;
        return download(
                body,
                type,
                "mau-" + kind.toLowerCase(Locale.ROOT) + "." + parsed.name().toLowerCase(Locale.ROOT));
    }

    /** Các lần nhập thuộc loại mà người xem có quyền tạo. */
    @GetMapping("/api/import-batches")
    public PageResult<ImportBatchView> list(
            @RequestParam(required = false) @Nullable String kind,
            @RequestParam(required = false) @Nullable ImportBatchStatus status,
            @SortableBy(
                            value = {"createdAt", "status"},
                            defaultSort = "createdAt,desc")
                    PageQuery pageQuery) {
        return PageResult.of(service.page(kind, status, pageQuery.toPageable())).map(ImportBatchController::view);
    }

    @GetMapping("/api/import-batches/{id}")
    public ResponseEntity<ImportBatchView> get(@PathVariable UUID id) {
        ImportBatch batch = service.get(id);
        return ResponseEntity.ok().eTag(ETags.of(batch)).body(view(batch));
    }

    /** Tệp lỗi theo dòng (CSV) của lô còn ở vùng tạm. */
    @GetMapping("/api/import-batches/{id}/errors")
    public ResponseEntity<byte[]> errors(@PathVariable UUID id) {
        return download(service.errorFile(id), ImportTemplates.CSV_TYPE, "loi-" + id + ".csv");
    }

    /** Các lỗi từng dòng của lô còn ở vùng tạm, theo thứ tự trong tệp. */
    @GetMapping("/api/import-batches/{id}/issues")
    public PageResult<ImportIssueView> issues(@PathVariable UUID id, PageQuery pageQuery) {
        return PageResult.of(service.issues(id, pageQuery.toPageable()))
                .map(i -> new ImportIssueView(i.rowNo(), i.column(), i.value(), i.message()));
    }

    /**
     * Nạp tệp vào vùng tạm. {@code Content-Type} là {@code text/csv} (UTF-8) hoặc tệp {@code .xlsx}; {@code kind} là loại danh mục;
     * {@code fileName} chỉ để hiển thị. Trả {@code 201} kèm lô (số dòng lỗi nếu có).
     */
    @PostMapping(
            path = "/api/import-batches",
            consumes = {"text/csv", ImportTemplates.XLSX_TYPE})
    public ResponseEntity<ImportBatchView> upload(
            @RequestParam String kind,
            @RequestParam(required = false) @Nullable String fileName,
            HttpServletRequest request)
            throws IOException {
        service.authorizeStage(kind);
        ImportFormat format = formatOf(request.getContentType());
        long max = service.maxBytes();
        if (request.getContentLengthLong() > max) {
            throw tooLarge(max);
        }
        byte[] body = request.getInputStream().readNBytes((int) Math.min(max + 1, Integer.MAX_VALUE - 8L));
        if (body.length > max) {
            throw tooLarge(max);
        }
        ImportBatch batch = service.stage(kind, ImportService.cleanFileName(fileName, format), format, body);
        return ResponseEntity.created(URI.create("/api/import-batches/" + batch.requireId()))
                .eTag(ETags.of(batch))
                .body(view(batch));
    }

    /** Ghi chính thức lô (kiểm lại mọi dòng rồi ghi cả lô); {@code If-Match} là {@code ETag} của lần đọc lô. */
    @PostMapping("/api/import-batches/{id}/commit")
    public ResponseEntity<ImportBatchView> commit(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch) {
        ImportBatch batch = service.commit(id, ETags.parseIfMatch(ifMatch));
        return ResponseEntity.ok().eTag(ETags.of(batch)).body(view(batch));
    }

    /** Hủy lô còn ở vùng tạm. */
    @PostMapping("/api/import-batches/{id}/cancel")
    public ResponseEntity<ImportBatchView> cancel(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch) {
        ImportBatch batch = service.cancel(id, ETags.parseIfMatch(ifMatch));
        return ResponseEntity.ok().eTag(ETags.of(batch)).body(view(batch));
    }

    private static ResponseEntity<byte[]> download(byte[] body, String type, String fileName) {
        return ResponseEntity.ok()
                .header(
                        HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment()
                                .filename(fileName)
                                .build()
                                .toString())
                .contentType(MediaType.parseMediaType(type))
                .body(body);
    }

    private static ImportFormat formatOf(@Nullable String contentType) {
        MediaType type = contentType == null ? null : MediaType.parseMediaType(contentType);
        if (type != null && MediaType.parseMediaType(ImportTemplates.XLSX_TYPE).equalsTypeAndSubtype(type)) {
            return ImportFormat.XLSX;
        }
        return ImportFormat.CSV;
    }

    private static ImportFormat parseFormat(String format) {
        return switch (format.toLowerCase(Locale.ROOT)) {
            case "csv" -> ImportFormat.CSV;
            case "xlsx" -> ImportFormat.XLSX;
            default ->
                throw new BusinessException(
                        CommonErrorCode.VALIDATION,
                        "format phải là csv hoặc xlsx",
                        List.of(new vn.mep.platform.kernel.FieldViolation("format", "phải là csv hoặc xlsx")));
        };
    }

    private static BusinessException tooLarge(long max) {
        return new BusinessException(
                CommonErrorCode.PAYLOAD_TOO_LARGE, "Tệp nhập vượt quá " + (max / (1024 * 1024)) + " MiB.");
    }

    private static ImportBatchView view(ImportBatch b) {
        return new ImportBatchView(
                b.requireId(),
                b.getKind(),
                b.getFileName(),
                b.getFileFormat(),
                b.getStatus(),
                b.getTotalRows(),
                b.getErrorRows(),
                b.getCommittedAt(),
                b.getCreatedAt(),
                b.getCreatedBy());
    }

    private static ImportKindView view(KindInfo kind) {
        return new ImportKindView(
                kind.kind(),
                kind.displayName(),
                kind.maxRows(),
                kind.columns().stream().map(ImportBatchController::view).toList());
    }

    private static ImportColumnView view(ImportColumn column) {
        return new ImportColumnView(column.name(), column.required(), column.description(), column.example());
    }

    /** Lô nhập: {@code errorRows} &gt; 0 thì chưa ghi được, xem lỗi ở {@code /issues} hoặc tải tệp lỗi ở {@code /errors}. */
    public record ImportBatchView(
            UUID id,
            String kind,
            String fileName,
            ImportFormat fileFormat,
            ImportBatchStatus status,
            int totalRows,
            int errorRows,
            @Nullable Instant committedAt,
            @Nullable Instant createdAt,
            @Nullable UUID createdBy) {}

    /**
     * Một lỗi của tệp nhập.
     *
     * @param rowNo  số dòng trong tệp, dòng tiêu đề là 1
     * @param column tên cột của mẫu; rỗng khi lỗi của cả dòng
     * @param value  giá trị của ô trong tệp; trống khi ô bỏ trống hoặc lỗi của cả dòng
     */
    public record ImportIssueView(
            int rowNo, String column, @Nullable String value, String message) {}

    /** Một loại danh mục nhập được; {@code maxRows} là số dòng tối đa của một tệp. */
    public record ImportKindView(String kind, String displayName, int maxRows, List<ImportColumnView> columns) {}

    /** Một cột của mẫu. */
    public record ImportColumnView(String name, boolean required, String description, String example) {}
}
