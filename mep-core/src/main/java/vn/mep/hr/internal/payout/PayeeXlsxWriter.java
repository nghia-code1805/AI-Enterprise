package vn.mep.hr.internal.payout;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.dhatim.fastexcel.Workbook;
import org.dhatim.fastexcel.Worksheet;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import vn.mep.hr.internal.payout.PayeeLists.Payee;

/** Bảng kê Excel người nhận tiền: mỗi người một dòng, dòng tổng ở cuối. */
final class PayeeXlsxWriter {

    private static final String CONTENT_TYPE = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
    private static final String[] TITLES = {
        "STT", "Mã nhân viên", "Họ tên", "Ngân hàng", "Số tài khoản", "Chủ tài khoản", "Số tiền"
    };
    private static final int[] WIDTHS = {6, 14, 28, 28, 20, 28, 16};
    private static final int AMOUNT = 6;

    private PayeeXlsxWriter() {}

    static ResponseEntity<byte[]> response(List<Payee> payees, String fileName) {
        return ResponseEntity.ok()
                .header(
                        HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment()
                                .filename(fileName, StandardCharsets.UTF_8)
                                .build()
                                .toString())
                .contentType(MediaType.parseMediaType(CONTENT_TYPE))
                .body(write(payees));
    }

    private static byte[] write(List<Payee> payees) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (Workbook workbook = new Workbook(out, "MEP", "1.0")) {
            Worksheet sheet = workbook.newWorksheet("Danh sách");
            for (int c = 0; c < TITLES.length; c++) {
                sheet.width(c, WIDTHS[c]);
                sheet.value(0, c, TITLES[c]);
                sheet.style(0, c).bold().borderStyle("thin").set();
            }
            int row = 1;
            BigDecimal total = BigDecimal.ZERO;
            for (Payee payee : payees) {
                sheet.value(row, 0, row);
                sheet.value(row, 1, payee.employeeCode());
                sheet.value(row, 2, payee.employeeName());
                sheet.value(row, 3, payee.bankName());
                sheet.value(row, 4, payee.accountNo());
                sheet.value(row, 5, payee.accountHolder());
                amount(sheet, row, payee.amount());
                total = total.add(payee.amount());
                row++;
            }
            sheet.value(row, 2, "Tổng cộng");
            sheet.style(row, 2).bold().set();
            amount(sheet, row, total);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return out.toByteArray();
    }

    private static void amount(Worksheet sheet, int row, BigDecimal value) {
        sheet.value(row, AMOUNT, value);
        sheet.style(row, AMOUNT).format("#,##0").set();
    }
}
