package vn.mep.platform.internal.importing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.dhatim.fastexcel.Workbook;
import org.dhatim.fastexcel.Worksheet;
import org.junit.jupiter.api.Test;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.ImportColumn;
import vn.mep.platform.kernel.ImportRecord;

/** Đọc tệp nhập (ADR 0030): cấu trúc tệp, số dòng thật, ô trống, lỗi cấu trúc và tệp zip nén cực mạnh. */
class TabularFileTest {

    private static final List<ImportColumn> COLUMNS = List.of(
            new ImportColumn("code", true, "Mã", "A1"),
            new ImportColumn("name", true, "Tên", "Tên A"),
            new ImportColumn("note", false, "Ghi chú", ""));

    private static byte[] utf8(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    private static List<ImportRecord> csv(String text) {
        return TabularFile.read(utf8(text), ImportFormat.CSV, COLUMNS, 100);
    }

    @Test
    void csvKeepsRealLineNumbersSkipsBlankLinesAndDropsEmptyCells() {
        List<ImportRecord> rows =
                csv("﻿CODE, Name ,note\r\nA1,Tên một,\r\n\r\nA2,\"Tên, có phẩy\",\"dòng\nhai\"\r\nA3,Ba,x");

        assertThat(rows).extracting(ImportRecord::rowNo).containsExactly(2, 4, 6);
        assertThat(rows.get(0).cells())
                .containsOnly(java.util.Map.entry("code", "A1"), java.util.Map.entry("name", "Tên một"));
        assertThat(rows.get(1).get("name")).isEqualTo("Tên, có phẩy");
        assertThat(rows.get(1).get("note")).isEqualTo("dòng\nhai");
        assertThat(rows.get(2).get("note")).isEqualTo("x");
    }

    @Test
    void csvStructureErrorsAreRejectedWholeFile() {
        assertThatThrownBy(() -> csv("code,note\nA,b")).hasMessageContaining("Thiếu cột bắt buộc \"name\"");
        assertThatThrownBy(() -> csv("code,name,la\nA,b,c")).hasMessageContaining("Cột \"la\" không có trong mẫu");
        assertThatThrownBy(() -> csv("code,name,code\nA,b,c")).hasMessageContaining("xuất hiện hai lần");
        assertThatThrownBy(() -> csv("code,name\n")).hasMessageContaining("không có dòng dữ liệu");
        assertThatThrownBy(() -> csv("")).hasMessageContaining("Tệp trống");
        assertThatThrownBy(() -> csv("code,name\nA,\"chưa đóng")).hasMessageContaining("không được đóng");
        assertThatThrownBy(() -> csv("code,name\nA,b,thừa")).hasMessageContaining("không có tiêu đề");
        assertThatThrownBy(() -> TabularFile.read(new byte[] {(byte) 0xC3, 0x28}, ImportFormat.CSV, COLUMNS, 10))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.errorCode()).isEqualTo(ImportErrorCode.IMPORT_FILE_INVALID))
                .hasMessageContaining("UTF-8");
    }

    @Test
    void tooManyRowsIsRejected() {
        StringBuilder text = new StringBuilder("code,name\n");
        for (int i = 0; i < 6; i++) {
            text.append("A").append(i).append(",n\n");
        }
        assertThatThrownBy(() -> TabularFile.read(utf8(text.toString()), ImportFormat.CSV, COLUMNS, 5))
                .hasMessageContaining("Tối đa 5 dòng");
    }

    @Test
    void xlsxFirstSheetIsReadWithNumbersAsText() throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (Workbook workbook = new Workbook(out, "test", "1.0")) {
            Worksheet sheet = workbook.newWorksheet("Nhập");
            sheet.value(0, 0, "code");
            sheet.value(0, 1, "name");
            sheet.value(1, 0, "A1");
            sheet.value(1, 1, "Tên Một");
            sheet.value(3, 0, 42);
            sheet.value(3, 1, "Tên Hai");
            workbook.newWorksheet("Khác").value(0, 0, "bỏ qua");
        }

        List<ImportRecord> rows = TabularFile.read(out.toByteArray(), ImportFormat.XLSX, COLUMNS, 100);

        assertThat(rows).extracting(ImportRecord::rowNo).containsExactly(2, 4);
        assertThat(rows.get(0).get("name")).isEqualTo("Tên Một");
        assertThat(rows.get(1).get("code")).isEqualTo("42");
    }

    @Test
    void anXlsxThatIsNotAZipOrIsAZipBombIsRejectedWithoutLeakingInternals() throws IOException {
        assertThatThrownBy(() -> TabularFile.read(utf8("không phải zip"), ImportFormat.XLSX, COLUMNS, 10))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("không phải bảng tính Excel");

        ByteArrayOutputStream bomb = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bomb)) {
            zip.putNextEntry(new ZipEntry("xl/worksheets/sheet1.xml"));
            byte[] zeros = new byte[1024 * 1024];
            for (int i = 0; i < 70; i++) {
                zip.write(zeros);
            }
            zip.closeEntry();
        }
        assertThat(bomb.size()).isLessThan(1024 * 1024);
        assertThatThrownBy(() -> TabularFile.read(bomb.toByteArray(), ImportFormat.XLSX, COLUMNS, 10))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("giải nén ra quá lớn");

        ByteArrayOutputStream plainZip = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(plainZip)) {
            zip.putNextEntry(new ZipEntry("a.txt"));
            zip.write(1);
            zip.closeEntry();
        }
        assertThatThrownBy(() -> TabularFile.read(plainZip.toByteArray(), ImportFormat.XLSX, COLUMNS, 10))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("Không đọc được tệp .xlsx")
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain("Exception"));
    }
}
