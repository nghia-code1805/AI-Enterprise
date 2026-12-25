package vn.mep.accounting.internal.report;

import java.time.LocalDate;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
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
import vn.mep.accounting.internal.report.FinancialStatementController.StatementFileFormat;
import vn.mep.accounting.internal.report.LedgerBookService.LedgerBookQuery;
import vn.mep.platform.kernel.CursorQuery;

/**
 * Sổ kế toán theo mẫu Thông tư 99 ({@code /api/ledger-books}, thiết kế GĐ 5 mục 10). Quyền kiểm ở {@link LedgerBookService}; xuất
 * tệp chạy đồng bộ.
 */
@RestController
@Profile("api")
@RequestMapping("/api/ledger-books")
public class LedgerBookController {

    static final int MAX_PDF_LINES = 20_000;
    static final int MAX_XLSX_LINES = 100_000;

    private final LedgerBookService service;

    LedgerBookController(LedgerBookService service) {
        this.service = service;
    }

    /** Một trang của sổ, kèm số dư đầu, cộng phát sinh và số dư cuối của cả khoảng ngày. */
    @GetMapping("/{form}")
    public LedgerBook get(
            @PathVariable LedgerBookForm form,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) @Nullable String accountCode,
            @RequestParam(required = false) @Nullable UUID partnerId,
            CursorQuery page) {
        return service.read(new LedgerBookQuery(form, from, to, accountCode, partnerId), page);
    }

    /** Tải cả sổ: PDF tối đa 20.000 dòng, Excel tối đa 100.000 dòng. */
    @GetMapping("/{form}/export")
    public ResponseEntity<byte[]> export(
            @PathVariable LedgerBookForm form,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) @Nullable String accountCode,
            @RequestParam(required = false) @Nullable UUID partnerId,
            @RequestParam StatementFileFormat format) {
        boolean pdf = format == StatementFileFormat.PDF;
        LedgerBook book = service.readForExport(
                new LedgerBookQuery(form, from, to, accountCode, partnerId), pdf ? MAX_PDF_LINES : MAX_XLSX_LINES);
        LedgerBookLayout layout = LedgerBookLayout.of(book);
        String fileName = book.formCode()
                + (book.account() == null ? "" : "_" + book.account().code()) + "_" + from + "_" + to;
        return ResponseEntity.ok()
                .header(
                        HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment()
                                .filename(fileName + (pdf ? ".pdf" : ".xlsx"))
                                .build()
                                .toString())
                .contentType(MediaType.parseMediaType(
                        pdf ? StatementPdfWriter.CONTENT_TYPE : StatementXlsxWriter.CONTENT_TYPE))
                .body(pdf ? LedgerBookPdfWriter.write(layout) : LedgerBookXlsxWriter.write(layout));
    }
}
