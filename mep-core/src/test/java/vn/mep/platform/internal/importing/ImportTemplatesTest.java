package vn.mep.platform.internal.importing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import vn.mep.platform.kernel.ImportColumn;
import vn.mep.platform.kernel.ImportIssue;
import vn.mep.platform.kernel.ImportRecord;

/** Mẫu và tệp lỗi (ADR 0030): mẫu do chính bộ đọc chấp nhận tiêu đề; tệp lỗi chặn công thức và thoát dấu phẩy. */
class ImportTemplatesTest {

    private static final List<ImportColumn> COLUMNS =
            List.of(new ImportColumn("code", true, "Mã", "A1"), new ImportColumn("name", true, "Tên", "Tên A"));

    @Test
    void bothTemplatesCarryTheHeaderTheReaderExpects() {
        for (ImportFormat format : ImportFormat.values()) {
            byte[] template = ImportTemplates.template(format, COLUMNS);
            // Mẫu chỉ có tiêu đề: bộ đọc chấp nhận tiêu đề rồi báo chưa có dòng dữ liệu (không báo thiếu cột).
            assertThatThrownBy(() -> TabularFile.read(template, format, COLUMNS, 10))
                    .hasMessageContaining("không có dòng dữ liệu");
        }
    }

    @Test
    void errorFileQuotesCommasAndNeutralisesFormulas() {
        List<ImportRecord> records = List.of(new ImportRecord(2, Map.of("code", "=HYPERLINK(\"x\")", "name", "A, B")));
        List<ImportIssue> issues = List.of(new ImportIssue(2, "code", "mã sai, thử lại"));

        String text = new String(ImportTemplates.errorFile(COLUMNS, records, issues), StandardCharsets.UTF_8);

        assertThat(text).startsWith("﻿row,column,message,code,name\r\n");
        assertThat(text).contains("2,code,\"mã sai, thử lại\",\"'=HYPERLINK(\"\"x\"\")\",\"A, B\"\r\n");
    }
}
