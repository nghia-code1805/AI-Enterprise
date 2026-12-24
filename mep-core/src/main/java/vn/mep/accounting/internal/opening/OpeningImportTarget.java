package vn.mep.accounting.internal.opening;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;
import org.springframework.security.access.prepost.PreAuthorize;
import vn.mep.platform.kernel.DocumentStatus;
import vn.mep.platform.kernel.FieldViolation;
import vn.mep.platform.kernel.ImportIssue;
import vn.mep.platform.kernel.ImportRecord;
import vn.mep.platform.kernel.ImportTarget;

/**
 * Khung chung của năm mẫu nhập số dư đầu kỳ (ADR 0045): tệp của một loại thay cả phần tương ứng của chứng từ nháp. {@link #validate}
 * chỉ đọc (chứng từ nháp lấy từ repository, không qua service: lỗi ném qua proxy {@code @Transactional} đánh dấu transaction tải
 * tệp của {@code platform} phải rollback), {@link #commit} ghi qua {@link OpeningBalanceService}. Quyền là quyền lập chứng từ số dư
 * đầu kỳ ở cả ba cổng.
 *
 * @param <T> nội dung một dòng
 */
abstract class OpeningImportTarget<T> implements ImportTarget {

    /** Đọc dòng của một lần kiểm hoặc ghi; giữ trạng thái giữa các dòng (trùng trong tệp, bộ nhớ đệm tra mã). */
    interface Parser<T> {
        @Nullable
        T parse(OpeningRowReader row);
    }

    private final OpeningBalanceRepository documents;

    OpeningImportTarget(OpeningBalanceRepository documents) {
        this.documents = documents;
    }

    /** Bộ đọc dòng mới cho chứng từ có ngày chuyển đổi {@code conversionDate}. */
    abstract Parser<T> parser(LocalDate conversionDate);

    /** Thay phần của chứng từ nháp bằng các dòng đã đọc. */
    abstract void save(List<T> lines);

    @Override
    @PreAuthorize("hasAuthority('accounting.opening-balance:create')")
    public void authorize() {}

    @Override
    @PreAuthorize("hasAuthority('accounting.opening-balance:create')")
    public List<ImportIssue> validate(List<ImportRecord> rows) {
        Optional<OpeningBalance> draft = documents.findOfTenant().filter(d -> d.getStatus() == DocumentStatus.DRAFT);
        if (draft.isEmpty()) {
            return rows.isEmpty()
                    ? List.of()
                    : List.of(new ImportIssue(
                            rows.get(0).rowNo(),
                            columns().get(0).name(),
                            "chưa có chứng từ số dư đầu kỳ còn nháp: lập chứng từ trước, hoặc trả chứng từ về nháp"));
        }
        Parser<T> parser = parser(draft.get().getDocDate());
        List<ImportIssue> issues = new ArrayList<>();
        for (ImportRecord record : rows) {
            OpeningRowReader row = new OpeningRowReader(record);
            parser.parse(row);
            issues.addAll(row.issues());
        }
        return issues;
    }

    @Override
    @PreAuthorize("hasAuthority('accounting.opening-balance:create')")
    public void commit(List<ImportRecord> rows) {
        OpeningBalance draft = documents
                .findOfTenant()
                .filter(d -> d.getStatus() == DocumentStatus.DRAFT)
                .orElseThrow(
                        () -> new IllegalStateException("Lô số dư đầu kỳ đã qua kiểm tra mà không còn chứng từ nháp"));
        Parser<T> parser = parser(draft.getDocDate());
        List<T> lines = new ArrayList<>(rows.size());
        for (ImportRecord record : rows) {
            OpeningRowReader row = new OpeningRowReader(record);
            T line = parser.parse(row);
            if (line == null || !row.ok()) {
                throw new IllegalStateException("Dòng " + record.rowNo() + " chưa qua kiểm tra");
            }
            lines.add(line);
        }
        save(lines);
    }

    /** Lỗi của {@link OpeningRules} (trường là tên thành phần record, kiểu camelCase) đưa về cột của tệp (snake_case). */
    static void report(OpeningRowReader row, List<FieldViolation> problems) {
        for (FieldViolation problem : problems) {
            row.issue(column(problem.field()), problem.message());
        }
    }

    static String column(String field) {
        StringBuilder out = new StringBuilder();
        for (char c : field.toCharArray()) {
            if (Character.isUpperCase(c)) {
                out.append('_').append(Character.toLowerCase(c));
            } else {
                out.append(c);
            }
        }
        return out.toString();
    }

    /** Nhớ khóa đã gặp ở dòng trước của cùng tệp (không phân biệt hoa thường); trả số dòng trước đó hoặc {@code null}. */
    static final class SeenKeys {
        private final Map<String, Integer> firstRow = new HashMap<>();

        @Nullable
        Integer record(String key, int rowNo) {
            return firstRow.putIfAbsent(key.toLowerCase(Locale.ROOT), rowNo);
        }
    }

    /** Tra mã sang id có bộ nhớ đệm trong một lần kiểm; không có thì báo lỗi ở cột {@code column}. */
    static final class CodeLookup<V> {
        private final Map<String, Optional<V>> cache = new HashMap<>();
        private final Function<String, Optional<V>> lookup;

        CodeLookup(Function<String, Optional<V>> lookup) {
            this.lookup = lookup;
        }

        @Nullable
        V find(String code, OpeningRowReader row, String column, String what) {
            Optional<V> found = cache.computeIfAbsent(code.toLowerCase(Locale.ROOT), k -> lookup.apply(code));
            if (found.isEmpty()) {
                row.issue(column, "không có " + what + " mã \"" + code + "\"");
                return null;
            }
            return found.get();
        }
    }
}
