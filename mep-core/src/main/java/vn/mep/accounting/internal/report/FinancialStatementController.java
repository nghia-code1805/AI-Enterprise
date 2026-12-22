package vn.mep.accounting.internal.report;

import java.time.LocalDate;
import org.springframework.context.annotation.Profile;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Báo cáo tài chính B01, B02, B03 ({@code /api/financial-statements}, ADR 0043). Quyền kiểm ở {@link FinancialStatementService};
 * xuất file chạy đồng bộ.
 */
@RestController
@Profile("api")
@RequestMapping("/api/financial-statements")
public class FinancialStatementController {

    /** Định dạng tệp xuất. */
    public enum StatementFileFormat {
        PDF,
        XLSX
    }

    private final FinancialStatementService service;

    FinancialStatementController(FinancialStatementService service) {
        this.service = service;
    }

    /** Báo cáo cho các tháng từ {@code from} (ngày đầu tháng) đến {@code to} (ngày cuối tháng) của một năm. */
    @GetMapping("/{form}")
    public FinancialStatement get(
            @PathVariable FinancialStatementForm form,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return service.read(form, from, to);
    }

    /** Tải bản PDF hoặc Excel của báo cáo. */
    @GetMapping("/{form}/export")
    public ResponseEntity<byte[]> export(
            @PathVariable FinancialStatementForm form,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam StatementFileFormat format) {
        FinancialStatement statement = service.readForExport(form, from, to);
        byte[] body;
        String type;
        String fileName;
        if (format == StatementFileFormat.PDF) {
            body = StatementPdfWriter.write(statement);
            type = StatementPdfWriter.CONTENT_TYPE;
            fileName = StatementFiles.fileName(statement, "pdf");
        } else {
            body = StatementXlsxWriter.write(statement);
            type = StatementXlsxWriter.CONTENT_TYPE;
            fileName = StatementFiles.fileName(statement, "xlsx");
        }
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
}
