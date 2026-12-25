package vn.mep.finance.internal.bank;

import java.math.BigDecimal;
import java.text.Normalizer;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import vn.mep.platform.kernel.SheetReader;

/**
 * Đọc tệp sao kê theo mẫu cột của ngân hàng. Không ném lỗi nghiệp vụ: mọi chỗ sai nằm ở {@link Result#problems()} để người dùng sửa một lần.
 * Mục tiêu là không bao giờ âm thầm bỏ sót giao dịch, nên chỗ nào không chắc thì báo lỗi.
 */
final class StatementFileReader {

    /** Dòng thừa cho phép ngoài số giao dịch tối đa: tên ngân hàng, tiêu đề, dòng cộng, chữ ký. */
    private static final int EXTRA_ROWS = 200;

    private static final int MAX_PROBLEMS = 50;
    private static final int MAX_DESCRIPTION = 1000;
    private static final int MAX_REF = 100;

    /** Ngày của Excel là số ngày kể từ mốc này; chỉ nhận trong khoảng 2000–2099 để không nhầm với số khác. */
    private static final LocalDate EXCEL_EPOCH = LocalDate.of(1899, 12, 30);

    private static final Pattern EXCEL_DATE = Pattern.compile("(\\d{5})(\\.\\d+)?");
    private static final int EXCEL_2000 = 36526;
    private static final int EXCEL_2100 = 73051;

    private StatementFileReader() {}

    /** Một giao dịch và dòng của nó trên tệp. */
    record Transaction(
            int row,
            BankStatementImport.Line line,
            @Nullable BigDecimal balance) {}

    /** Một chỗ sai; {@code row} là 0 khi lỗi thuộc cả tệp. */
    record Problem(int row, String message) {}

    /** Số dư đầu và cuối suy ra từ cột số dư. */
    record Balances(BigDecimal opening, BigDecimal closing) {}

    /**
     * @param skippedRows dòng dưới tiêu đề không phải giao dịch (số dư đầu kỳ, dòng cộng, chữ ký)
     * @param balances    các cặp số dư hợp với tệp; trống khi mẫu không khai cột số dư hoặc số dư không nối tiếp. Có hai cặp khi tệp đọc xuôi
     *                    hay ngược đều nối tiếp
     */
    record Result(List<Transaction> transactions, int skippedRows, List<Balances> balances, List<Problem> problems) {

        BigDecimal total(BankDirection direction) {
            return transactions.stream()
                    .map(Transaction::line)
                    .filter(line -> line.direction() == direction)
                    .map(BankStatementImport.Line::amount)
                    .reduce(BigDecimal.ZERO, BigDecimal::add);
        }
    }

    static Result read(byte[] body, SheetReader.Format format, StatementColumns columns) {
        List<SheetReader.Row> rows;
        try {
            rows = SheetReader.read(
                    body, format, columns.csvDelimiter().symbol(), BankStatementService.MAX_LINES + EXTRA_ROWS);
        } catch (SheetReader.UnreadableSheetException e) {
            return failed(e.detail());
        }
        for (int i = 0; i < rows.size(); i++) {
            Map<String, Integer> header = header(rows.get(i), columns);
            if (header != null) {
                return new Body(columns, format, header).read(rows.subList(i + 1, rows.size()));
            }
        }
        return failed("Không tìm thấy dòng tiêu đề có đủ các cột: " + String.join(", ", columns.headers())
                + ". Kiểm tra lại mẫu tệp sao kê và dấu tách cột của quỹ.");
    }

    private static Result failed(String message) {
        return new Result(List.of(), 0, List.of(), List.of(new Problem(0, message)));
    }

    /** So tiêu đề không phân biệt hoa thường, khoảng trắng thừa, xuống dòng và cách mã hóa dấu tiếng Việt. */
    static String normalize(String header) {
        return Normalizer.normalize(header, Normalizer.Form.NFC)
                .replaceAll("[\\s\\u00A0]+", " ")
                .strip()
                .toLowerCase(Locale.ROOT);
    }

    /** Vị trí của từng tiêu đề đã khai, hoặc {@code null} khi dòng này thiếu một tiêu đề. */
    private static @Nullable Map<String, Integer> header(SheetReader.Row row, StatementColumns columns) {
        Map<String, Integer> positions = new HashMap<>();
        for (int i = 0; i < row.cells().size(); i++) {
            positions.putIfAbsent(normalize(row.cells().get(i)), i);
        }
        return columns.headers().stream().map(StatementFileReader::normalize).allMatch(positions::containsKey)
                ? positions
                : null;
    }

    /** Phần dưới dòng tiêu đề. */
    private static final class Body {

        private final StatementColumns columns;
        private final SheetReader.Format format;
        private final Map<String, Integer> header;
        private final List<Transaction> transactions = new ArrayList<>();
        private final List<Problem> problems = new ArrayList<>();
        private boolean unreadable;

        Body(StatementColumns columns, SheetReader.Format format, Map<String, Integer> header) {
            this.columns = columns;
            this.format = format;
            this.header = header;
        }

        Result read(List<SheetReader.Row> rows) {
            int skipped = 0;
            int endedAt = 0;
            boolean started = false;
            for (SheetReader.Row row : rows) {
                String dateText = cell(row, columns.date());
                if (dateText.isEmpty() || !Character.isDigit(dateText.charAt(0))) {
                    skipped++;
                    if (started && endedAt == 0) {
                        endedAt = row.line();
                    }
                    continue;
                }
                if (endedAt != 0) {
                    skipped++;
                    if (hasMoney(row)) {
                        problem(
                                row,
                                "có ngày và số tiền nhưng nằm sau dòng " + endedAt
                                        + " không có ngày. Xóa các dòng chen giữa rồi nạp lại.");
                    }
                    continue;
                }
                started = true;
                transaction(row, dateText);
            }
            if (!started) {
                problems.add(new Problem(0, "Tệp không có giao dịch nào dưới dòng tiêu đề."));
            }
            if (transactions.size() > BankStatementService.MAX_LINES) {
                problems.add(new Problem(
                        0,
                        "Tệp có " + transactions.size() + " giao dịch, tối đa " + BankStatementService.MAX_LINES
                                + ". Xuất lại theo kỳ ngắn hơn."));
            }
            requireDistinctRefs();
            // Thiếu một dòng vì lỗi thì số dư chắc chắn không nối tiếp: chỉ kiểm khi mọi dòng đã đọc được.
            List<Balances> balances =
                    columns.balance() == null || unreadable || transactions.isEmpty() ? List.of() : balances();
            return new Result(
                    List.copyOf(transactions),
                    skipped,
                    balances,
                    problems.stream().limit(MAX_PROBLEMS).toList());
        }

        private void transaction(SheetReader.Row row, String dateText) {
            int before = problems.size();
            LocalDate date = date(row, dateText);
            BigDecimal signed = signedAmount(row);
            BigDecimal balance = columns.balance() == null ? null : balance(row);
            String description = description(row);
            String ref = columns.bankRef() == null ? "" : cell(row, columns.bankRef());
            if (description.length() > MAX_DESCRIPTION) {
                problem(row, "nội dung dài quá " + MAX_DESCRIPTION + " ký tự.");
            }
            if (ref.length() > MAX_REF) {
                problem(row, "số tham chiếu dài quá " + MAX_REF + " ký tự.");
            }
            if (problems.size() > before || date == null || signed == null) {
                unreadable = true;
                return;
            }
            transactions.add(new Transaction(
                    row.line(),
                    new BankStatementImport.Line(
                            date,
                            signed.signum() > 0 ? BankDirection.IN : BankDirection.OUT,
                            signed.abs(),
                            description.isEmpty() ? "(Ngân hàng không ghi nội dung)" : description,
                            ref.isEmpty() ? null : ref),
                    balance));
        }

        private @Nullable LocalDate date(SheetReader.Row row, String text) {
            var serial = EXCEL_DATE.matcher(text);
            if (format == SheetReader.Format.XLSX && serial.matches()) {
                int days = Integer.parseInt(serial.group(1));
                if (days >= EXCEL_2000 && days < EXCEL_2100) {
                    return EXCEL_EPOCH.plusDays(days);
                }
            }
            try {
                return LocalDate.parse(
                        text.split("[\\sT]", 2)[0], columns.dateFormat().formatter());
            } catch (DateTimeParseException e) {
                problem(
                        row,
                        "ngày \"" + shorten(text) + "\" không theo dạng "
                                + columns.dateFormat().label() + ".");
                return null;
            }
        }

        /** Số tiền có dấu: dương là tiền vào. */
        private @Nullable BigDecimal signedAmount(SheetReader.Row row) {
            BigDecimal signed;
            if (columns.amount() != null) {
                signed = number(row, columns.amount());
            } else {
                BigDecimal out = number(row, columns.debit());
                BigDecimal in = number(row, columns.credit());
                if (out == null || in == null) {
                    return null;
                }
                if (out.signum() < 0 || in.signum() < 0) {
                    problem(row, "cột ghi nợ, ghi có không được mang số âm.");
                    return null;
                }
                if (out.signum() > 0 && in.signum() > 0) {
                    problem(row, "có cả số ghi nợ lẫn số ghi có.");
                    return null;
                }
                signed = in.subtract(out);
            }
            if (signed != null && signed.signum() == 0) {
                problem(row, "không có số tiền.");
                return null;
            }
            return signed;
        }

        private @Nullable BigDecimal balance(SheetReader.Row row) {
            if (cell(row, columns.balance()).isEmpty()) {
                problem(row, "thiếu số dư.");
                return null;
            }
            return number(row, columns.balance());
        }

        /** Số VND nguyên ở cột {@code title}; ô trống hoặc dấu gạch là 0; không đọc được thì ghi lỗi và trả {@code null}. */
        private @Nullable BigDecimal number(SheetReader.Row row, @Nullable String title) {
            String text = cell(row, title);
            if (text.isEmpty() || "-".equals(text)) {
                return BigDecimal.ZERO;
            }
            BigDecimal value = parse(text);
            if (value == null) {
                problem(row, "\"" + shorten(text) + "\" ở cột \"" + title + "\" không phải số tiền đọc được.");
                return null;
            }
            if (value.stripTrailingZeros().scale() > 0) {
                problem(row, "số tiền \"" + shorten(text) + "\" có phần lẻ; sao kê VND chỉ có số nguyên.");
                return null;
            }
            return value.setScale(0);
        }

        private @Nullable BigDecimal parse(String text) {
            String thousands =
                    Pattern.quote(String.valueOf(columns.thousandsSeparator().symbol()));
            String decimal =
                    Pattern.quote(String.valueOf(columns.thousandsSeparator().decimal()));
            String digits = text.replaceAll("[\\s\\u00A0]", "");
            if (digits.matches("[+-]?\\d{1,3}(" + thousands + "\\d{3})+(" + decimal + "\\d+)?")
                    || digits.matches("[+-]?\\d+(" + decimal + "\\d+)?")) {
                return new BigDecimal(digits.replaceAll(thousands, "").replaceAll(decimal, "."));
            }
            // Ô số của Excel luôn ra dấu chấm thập phân, dù mẫu khai dấu chấm là dấu hàng nghìn.
            return format == SheetReader.Format.XLSX && digits.matches("[+-]?\\d+\\.\\d+")
                    ? new BigDecimal(digits)
                    : null;
        }

        private boolean hasMoney(SheetReader.Row row) {
            for (String title : new @Nullable String[] {columns.amount(), columns.debit(), columns.credit()}) {
                BigDecimal value = parse(cell(row, title));
                if (value != null && value.signum() != 0) {
                    return true;
                }
            }
            return false;
        }

        private String description(SheetReader.Row row) {
            List<String> parts = new ArrayList<>();
            for (String title : columns.descriptions()) {
                String part = cell(row, title).replaceAll("[\\s\\u00A0]+", " ").strip();
                if (!part.isEmpty()) {
                    parts.add(part);
                }
            }
            return String.join(" ", parts);
        }

        private void requireDistinctRefs() {
            Set<String> seen = new HashSet<>();
            for (Transaction transaction : transactions) {
                String ref = transaction.line().bankRef();
                if (ref != null && !seen.add(ref)) {
                    problems.add(
                            new Problem(transaction.row(), "số tham chiếu \"" + ref + "\" đã có ở dòng khác của tệp."));
                }
            }
        }

        /** Số dư từng dòng phải nối tiếp nhau, theo thứ tự cũ trước hoặc mới trước; chỗ đứt là có giao dịch bị thiếu. */
        private List<Balances> balances() {
            LocalDate first = transactions.get(0).line().txDate();
            LocalDate last = transactions.get(transactions.size() - 1).line().txDate();
            List<Balances> found = new ArrayList<>();
            Integer broken = null;
            if (!first.isAfter(last)) {
                broken = breakAt(true);
                if (broken == null) {
                    found.add(new Balances(
                            before(transactions.get(0)), after(transactions.get(transactions.size() - 1))));
                }
            }
            if (first.isAfter(last) || (first.equals(last) && transactions.size() > 1)) {
                Integer newestFirst = breakAt(false);
                if (newestFirst == null) {
                    found.add(new Balances(
                            before(transactions.get(transactions.size() - 1)), after(transactions.get(0))));
                } else if (broken == null) {
                    broken = newestFirst;
                }
            }
            if (found.isEmpty() && broken != null) {
                problems.add(new Problem(
                        transactions.get(broken).row(),
                        "số dư không nối tiếp dòng "
                                + transactions.get(broken - 1).row() + "; tệp có thể thiếu giao dịch ở giữa."));
            }
            return found;
        }

        /** Vị trí đầu tiên có số dư không nối tiếp dòng trước nó, hoặc {@code null}. */
        private @Nullable Integer breakAt(boolean oldestFirst) {
            for (int i = 1; i < transactions.size(); i++) {
                Transaction older = transactions.get(oldestFirst ? i - 1 : i);
                Transaction newer = transactions.get(oldestFirst ? i : i - 1);
                if (after(older).compareTo(before(newer)) != 0) {
                    return i;
                }
            }
            return null;
        }

        private static BigDecimal after(Transaction transaction) {
            return transaction.balance() == null ? BigDecimal.ZERO : transaction.balance();
        }

        private static BigDecimal before(Transaction transaction) {
            BankStatementImport.Line line = transaction.line();
            return line.direction() == BankDirection.IN
                    ? after(transaction).subtract(line.amount())
                    : after(transaction).add(line.amount());
        }

        private String cell(SheetReader.Row row, @Nullable String title) {
            Integer position = title == null ? null : header.get(normalize(title));
            return position == null || position >= row.cells().size()
                    ? ""
                    : row.cells().get(position).replace('\u00A0', ' ').strip();
        }

        private void problem(SheetReader.Row row, String message) {
            problems.add(new Problem(row.line(), message));
        }

        private static String shorten(String text) {
            return text.length() <= 40 ? text : text.substring(0, 40) + "…";
        }
    }
}
