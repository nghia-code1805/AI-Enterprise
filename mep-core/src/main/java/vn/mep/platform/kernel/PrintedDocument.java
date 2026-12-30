package vn.mep.platform.kernel;

import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * Nội dung một bản in chứng từ (ADR 0075): module làm chủ chứng từ dựng, {@code DocumentPrinter} của {@code platform} vẽ thành PDF. Số, ngày,
 * dấu "bản nháp" và dấu vết lập, duyệt do bên vẽ thêm từ chính chứng từ, nên không có ở đây. Mọi ô là chữ đã định dạng
 * ({@link PrintText}); giá trị trống thì in dòng chấm để ghi tay.
 *
 * @param issuer     doanh nghiệp, in ở góc trái
 * @param formLines  ký hiệu mẫu biểu, in ở góc phải; trống là chứng từ không theo mẫu
 * @param title      tên chứng từ, chữ hoa
 * @param subtitles  các dòng dưới tên (phiếu đảo của phiếu nào)
 * @param cornerLines các dòng dưới số chứng từ (Nợ, Có)
 * @param fields     thông tin chung, mỗi mục một dòng
 * @param table      bảng dòng hàng; trống là chứng từ không có bảng (phiếu thu, phiếu chi)
 * @param totals     các dòng cộng dưới bảng, căn phải
 * @param remarks    các dòng sau bảng (số tiền bằng chữ, chứng từ kèm theo)
 * @param signatures các ô ký, từ trái sang phải
 */
public record PrintedDocument(
        Issuer issuer,
        List<String> formLines,
        String title,
        List<String> subtitles,
        List<String> cornerLines,
        List<Field> fields,
        @Nullable Table table,
        List<Field> totals,
        List<Field> remarks,
        List<Signature> signatures) {

    public PrintedDocument {
        formLines = List.copyOf(formLines);
        subtitles = List.copyOf(subtitles);
        cornerLines = List.copyOf(cornerLines);
        fields = List.copyOf(fields);
        totals = List.copyOf(totals);
        remarks = List.copyOf(remarks);
        signatures = List.copyOf(signatures);
    }

    /** @param department bộ phận lập chứng từ */
    public record Issuer(
            String name,
            @Nullable String taxCode,
            @Nullable String address,
            @Nullable String phone,
            @Nullable String department) {}

    public record Field(String label, @Nullable String value) {}

    /**
     * Một cột.
     *
     * @param title  tên cột
     * @param group  tên chung in phía trên các cột đứng liền nhau ("Số lượng"); trống là không gộp
     * @param mark   ký hiệu cột của mẫu biểu (A, B, 1, 2); trống thì không in hàng ký hiệu
     * @param width  bề rộng (điểm); 0 là phần còn lại, đúng một cột như vậy
     * @param number căn phải
     */
    public record Column(
            String title, @Nullable String group, @Nullable String mark, int width, boolean number) {

        public static Column text(String title, int width) {
            return new Column(title, null, null, width, false);
        }

        public static Column number(String title, int width) {
            return new Column(title, null, null, width, true);
        }

        /** Cùng cột, thêm ký hiệu của mẫu biểu. */
        public Column marked(String letter) {
            return new Column(title, group, letter, width, number);
        }

        /** Cùng cột, nằm dưới tên chung {@code name}. */
        public Column under(String name) {
            return new Column(title, name, mark, width, number);
        }
    }

    /** @param totalRow dòng cộng cuối bảng, cùng số ô với một dòng; trống là không có */
    public record Table(
            List<Column> columns,
            List<List<String>> rows,
            @Nullable List<String> totalRow) {

        public Table {
            columns = List.copyOf(columns);
            List<List<String>> all = new ArrayList<>(rows);
            if (totalRow != null) {
                totalRow = List.copyOf(totalRow);
                all.add(totalRow);
            }
            int cells = columns.size();
            if (all.stream().anyMatch(row -> row.size() != cells)) {
                throw new IllegalArgumentException("Mỗi dòng của bảng in phải có đủ " + cells + " ô.");
            }
            if (columns.stream().filter(column -> column.width() == 0).count() != 1) {
                throw new IllegalArgumentException("Bảng in phải có đúng một cột nhận phần bề rộng còn lại.");
            }
            rows = rows.stream().map(List::copyOf).toList();
        }
    }

    /** @param hints các dòng nhỏ dưới tên ô: "(Ký, họ tên)" */
    public record Signature(String title, List<String> hints) {

        public Signature {
            hints = List.copyOf(hints);
        }

        /** Ô ký chỉ có dòng "(Ký, họ tên)". */
        public static Signature of(String title) {
            return new Signature(title, List.of("(Ký, họ tên)"));
        }
    }
}
