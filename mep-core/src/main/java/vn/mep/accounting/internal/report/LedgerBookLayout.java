package vn.mep.accounting.internal.report;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import vn.mep.accounting.internal.report.LedgerBook.LedgerBookAmounts;
import vn.mep.accounting.internal.report.LedgerBook.LedgerBookLine;

/**
 * Nội dung in của một sổ theo mẫu Phụ lục III Thông tư 99/2025/TT-BTC: phần đầu, cột, dòng, phần cuối. Bản PDF và Excel dựng từ cùng
 * một nội dung này.
 *
 * @param header    các dòng dưới tên sổ
 * @param landscape khổ A4 ngang
 * @param numbered  sổ có số trang, ngày mở sổ ở phần cuối (mọi mẫu trừ bảng cân đối số phát sinh)
 */
record LedgerBookLayout(
        LedgerBook book,
        List<String> header,
        boolean landscape,
        boolean numbered,
        List<Column> columns,
        List<Row> rows) {

    static final String BASIS =
            "(Kèm theo Thông tư số 99/2025/TT-BTC ngày 27 tháng 10 năm 2025 của Bộ trưởng Bộ Tài chính)";

    static final String UNIT = "Đơn vị tính: VND";

    /** Cột không có số ở dòng cộng, số dư: mẫu in dấu này. */
    private static final String NOT_USED = "x";

    /**
     * @param group nhóm cột ở hàng tiêu đề trên; rỗng khi cột đứng riêng
     * @param key   ký hiệu cột của mẫu (A, B, 1…)
     * @param width bề rộng trên PDF, điểm
     */
    record Column(String group, String name, String key, int width) {}

    /**
     * @param page  trang của Nhật ký chung mà dòng này nằm trên; trống ở các sổ khác
     * @param total dòng số dư, dòng cộng
     * @param cells mỗi cột một ô, là chuỗi hoặc {@link BigDecimal}
     */
    record Row(@Nullable Long page, boolean total, List<Object> cells) {}

    static LedgerBookLayout of(LedgerBook book) {
        return switch (book.form()) {
            case S03A -> journal(book);
            case S03B -> generalLedger(book);
            case S06 -> trialBalance(book);
            case S07A -> cash(book);
            case S08 -> bank(book);
            case S31 -> partner(book);
            case S38 -> detail(book);
        };
    }

    String company() {
        return "Đơn vị: " + (book.companyName() == null ? "" : book.companyName());
    }

    /** Chưa có địa chỉ thì để chỗ trống như mẫu, người dùng điền tay. */
    String address() {
        String address = book.companyAddress();
        return "Địa chỉ: " + (address == null ? "........................" : address);
    }

    String formCode() {
        return "Mẫu số " + book.formCode();
    }

    String status() {
        return book.official() ? "" : "Số liệu tạm, kỳ chưa khóa";
    }

    String openedOn() {
        return "- Ngày mở sổ: " + StatementFiles.DAY.format(book.from().withDayOfYear(1));
    }

    private static LedgerBookLayout journal(LedgerBook book) {
        List<Column> columns = List.of(
                new Column("", "Ngày, tháng ghi sổ", "A", 50),
                new Column("Chứng từ", "Số hiệu", "B", 72),
                new Column("Chứng từ", "Ngày, tháng", "C", 50),
                new Column("", "Diễn giải", "D", 133),
                new Column("", "Đã ghi Sổ Cái", "E", 28),
                new Column("", "STT dòng", "G", 32),
                new Column("", "Số hiệu TK đối ứng", "H", 40),
                new Column("Số phát sinh", "Nợ", "1", 65),
                new Column("Số phát sinh", "Có", "2", 65));
        List<Row> rows = new ArrayList<>();
        LedgerBookAmounts running = Objects.requireNonNull(book.carriedForward());
        Long page = null;
        for (LedgerBookLine line : book.lines().items()) {
            Long linePage = Objects.requireNonNull(line.journalPage());
            if (!linePage.equals(page)) {
                if (page != null) {
                    rows.add(journalTotal(page, "Cộng chuyển sang trang sau", running));
                }
                boolean pageStart =
                        Objects.requireNonNull(line.journalNo()) % LedgerBookService.JOURNAL_PAGE_LINES == 1;
                rows.add(journalTotal(
                        linePage,
                        pageStart
                                ? "Số trang trước chuyển sang"
                                : "Cộng từ đầu năm đến trước ngày " + StatementFiles.DAY.format(book.from()),
                        running));
                page = linePage;
            }
            running = running.plus(new LedgerBookAmounts(line.debit(), line.credit()));
            rows.add(new Row(
                    page,
                    false,
                    List.of(
                            day(line.entryDate()),
                            docNo(line),
                            day(line.entryDate()),
                            line.description(),
                            NOT_USED,
                            String.valueOf(line.journalNo()),
                            line.accountCode(),
                            line.debit(),
                            line.credit())));
        }
        rows.add(journalTotal(page, "Cộng phát sinh trong kỳ", book.turnover()));
        rows.add(journalTotal(page, "Cộng lũy kế từ đầu năm", running));
        return new LedgerBookLayout(book, List.of(year(book), period(book)), false, true, columns, rows);
    }

    private static Row journalTotal(@Nullable Long page, String label, LedgerBookAmounts amounts) {
        return new Row(
                page,
                true,
                List.of("", "", "", label, NOT_USED, NOT_USED, NOT_USED, amounts.debit(), amounts.credit()));
    }

    private static LedgerBookLayout generalLedger(LedgerBook book) {
        List<Column> columns = List.of(
                new Column("", "Ngày, tháng ghi sổ", "A", 50),
                new Column("Chứng từ", "Số hiệu", "B", 72),
                new Column("Chứng từ", "Ngày, tháng", "C", 50),
                new Column("", "Diễn giải", "D", 126),
                new Column("Nhật ký chung", "Trang sổ", "E", 32),
                new Column("Nhật ký chung", "STT dòng", "G", 35),
                new Column("", "Số hiệu TK đối ứng", "H", 40),
                new Column("Số tiền", "Nợ", "1", 65),
                new Column("Số tiền", "Có", "2", 65));
        List<Row> rows = new ArrayList<>();
        rows.add(ledgerTotal("- Số dư đầu kỳ", Objects.requireNonNull(book.opening())));
        for (LedgerBookLine line : book.lines().items()) {
            rows.add(new Row(
                    null,
                    false,
                    List.of(
                            day(line.entryDate()),
                            docNo(line),
                            day(line.entryDate()),
                            line.description(),
                            String.valueOf(line.journalPage()),
                            String.valueOf(line.journalNo()),
                            counters(line),
                            line.debit(),
                            line.credit())));
        }
        rows.add(ledgerTotal("- Cộng số phát sinh", book.turnover()));
        rows.add(ledgerTotal("- Số dư cuối kỳ", Objects.requireNonNull(book.closing())));
        rows.add(ledgerTotal("- Cộng lũy kế từ đầu quý", Objects.requireNonNull(book.quarterToDate())));
        LedgerBook.LedgerBookAccount account = Objects.requireNonNull(book.account());
        return new LedgerBookLayout(
                book,
                List.of(
                        "(Dùng cho hình thức kế toán Nhật ký chung)",
                        year(book) + " - " + period(book),
                        "Tên tài khoản: " + account.name(),
                        "Số hiệu: " + account.code()),
                false,
                true,
                columns,
                rows);
    }

    private static Row ledgerTotal(String label, LedgerBookAmounts amounts) {
        return new Row(null, true, List.of("", "", "", label, "", "", "", amounts.debit(), amounts.credit()));
    }

    private static LedgerBookLayout trialBalance(LedgerBook book) {
        List<Column> columns = List.of(
                new Column("", "Số hiệu tài khoản", "A", 70),
                new Column("", "Tên tài khoản kế toán", "B", 232),
                new Column("Số dư đầu kỳ", "Nợ", "1", 80),
                new Column("Số dư đầu kỳ", "Có", "2", 80),
                new Column("Số phát sinh trong kỳ", "Nợ", "3", 80),
                new Column("Số phát sinh trong kỳ", "Có", "4", 80),
                new Column("Số dư cuối kỳ", "Nợ", "5", 80),
                new Column("Số dư cuối kỳ", "Có", "6", 80));
        List<Row> rows = new ArrayList<>();
        for (LedgerBook.TrialBalanceRow row : book.accounts()) {
            rows.add(trialBalanceRow(
                    false, row.accountCode(), row.accountName(), row.opening(), row.turnover(), row.closing()));
        }
        rows.add(trialBalanceRow(
                true,
                "",
                "Tổng cộng",
                Objects.requireNonNull(book.opening()),
                book.turnover(),
                Objects.requireNonNull(book.closing())));
        return new LedgerBookLayout(book, List.of(period(book)), true, false, columns, rows);
    }

    private static Row trialBalanceRow(
            boolean total,
            String code,
            String name,
            LedgerBookAmounts opening,
            LedgerBookAmounts turnover,
            LedgerBookAmounts closing) {
        return new Row(
                null,
                total,
                List.of(
                        code,
                        name,
                        opening.debit(),
                        opening.credit(),
                        turnover.debit(),
                        turnover.credit(),
                        closing.debit(),
                        closing.credit()));
    }

    private static LedgerBookLayout cash(LedgerBook book) {
        List<Column> columns = List.of(
                new Column("", "Ngày, tháng ghi sổ", "A", 52),
                new Column("", "Ngày, tháng chứng từ", "B", 52),
                new Column("Số hiệu chứng từ", "Thu", "C", 76),
                new Column("Số hiệu chứng từ", "Chi", "D", 76),
                new Column("", "Diễn giải", "E", 200),
                new Column("", "TK đối ứng", "F", 46),
                new Column("Số phát sinh", "Nợ", "1", 75),
                new Column("Số phát sinh", "Có", "2", 75),
                new Column("", "Số tồn", "3", 75),
                new Column("", "Ghi chú", "G", 55));
        List<Row> rows = new ArrayList<>();
        rows.add(new Row(
                null,
                true,
                List.of(
                        "",
                        "",
                        "",
                        "",
                        "- Số tồn đầu kỳ",
                        "",
                        "",
                        "",
                        Objects.requireNonNull(book.opening()).net(),
                        "")));
        for (LedgerBookLine line : book.lines().items()) {
            boolean received = line.debit().signum() > 0;
            rows.add(new Row(
                    null,
                    false,
                    List.of(
                            day(line.entryDate()),
                            day(line.entryDate()),
                            received ? docNo(line) : "",
                            received ? "" : docNo(line),
                            line.description(),
                            counters(line),
                            line.debit(),
                            line.credit(),
                            Objects.requireNonNull(line.balance()).net(),
                            "")));
        }
        rows.add(new Row(
                null,
                true,
                List.of(
                        "",
                        "",
                        "",
                        "",
                        "- Cộng số phát sinh trong kỳ",
                        NOT_USED,
                        book.turnover().debit(),
                        book.turnover().credit(),
                        NOT_USED,
                        NOT_USED)));
        rows.add(new Row(
                null,
                true,
                List.of(
                        "",
                        "",
                        "",
                        "",
                        "- Số tồn cuối kỳ",
                        NOT_USED,
                        NOT_USED,
                        NOT_USED,
                        Objects.requireNonNull(book.closing()).net(),
                        NOT_USED)));
        LedgerBook.LedgerBookAccount account = Objects.requireNonNull(book.account());
        return new LedgerBookLayout(
                book,
                List.of(
                        "Tài khoản: " + account.code(),
                        "Loại quỹ: " + account.name(),
                        year(book) + " - " + period(book)),
                true,
                true,
                columns,
                rows);
    }

    private static LedgerBookLayout bank(LedgerBook book) {
        List<Column> columns = List.of(
                new Column("", "Ngày, tháng ghi sổ", "A", 52),
                new Column("Chứng từ", "Số hiệu", "B", 76),
                new Column("Chứng từ", "Ngày, tháng", "C", 52),
                new Column("", "Diễn giải", "D", 276),
                new Column("", "Tài khoản đối ứng", "E", 46),
                new Column("Số tiền", "Thu (gửi vào)", "1", 75),
                new Column("Số tiền", "Chi (rút ra)", "2", 75),
                new Column("Số tiền", "Còn lại", "3", 75),
                new Column("", "Ghi chú", "F", 55));
        List<Row> rows = new ArrayList<>();
        rows.add(new Row(
                null,
                true,
                List.of(
                        "",
                        "",
                        "",
                        "- Số dư đầu kỳ",
                        "",
                        "",
                        "",
                        Objects.requireNonNull(book.opening()).net(),
                        "")));
        for (LedgerBookLine line : book.lines().items()) {
            rows.add(new Row(
                    null,
                    false,
                    List.of(
                            day(line.entryDate()),
                            docNo(line),
                            day(line.entryDate()),
                            line.description(),
                            counters(line),
                            line.debit(),
                            line.credit(),
                            Objects.requireNonNull(line.balance()).net(),
                            "")));
        }
        rows.add(new Row(
                null,
                true,
                List.of(
                        "",
                        "",
                        "",
                        "- Cộng số phát sinh trong kỳ",
                        NOT_USED,
                        book.turnover().debit(),
                        book.turnover().credit(),
                        NOT_USED,
                        NOT_USED)));
        rows.add(new Row(
                null,
                true,
                List.of(
                        "",
                        "",
                        "",
                        "- Số dư cuối kỳ",
                        NOT_USED,
                        NOT_USED,
                        NOT_USED,
                        Objects.requireNonNull(book.closing()).net(),
                        NOT_USED)));
        LedgerBook.LedgerBookAccount account = Objects.requireNonNull(book.account());
        return new LedgerBookLayout(
                book,
                List.of(
                        "Tài khoản: " + account.code() + " - " + account.name(),
                        "Nơi mở tài khoản giao dịch: ................",
                        "Số hiệu tài khoản tại nơi gửi: ................",
                        period(book)),
                true,
                true,
                columns,
                rows);
    }

    private static LedgerBookLayout partner(LedgerBook book) {
        List<Column> columns = List.of(
                new Column("", "Ngày, tháng ghi sổ", "A", 52),
                new Column("Chứng từ", "Số hiệu", "B", 76),
                new Column("Chứng từ", "Ngày, tháng", "C", 52),
                new Column("", "Diễn giải", "D", 206),
                new Column("", "TK đối ứng", "E", 46),
                new Column("", "Thời hạn được chiết khấu", "1", 50),
                new Column("Số phát sinh", "Nợ", "2", 75),
                new Column("Số phát sinh", "Có", "3", 75),
                new Column("Số dư", "Nợ", "4", 75),
                new Column("Số dư", "Có", "5", 75));
        return withBalances(book, columns, "(Dùng cho TK: 131, 331)", true);
    }

    private static LedgerBookLayout detail(LedgerBook book) {
        List<Column> columns = List.of(
                new Column("", "Ngày, tháng ghi sổ", "A", 52),
                new Column("Chứng từ", "Số hiệu", "B", 76),
                new Column("Chứng từ", "Ngày, tháng", "C", 52),
                new Column("", "Diễn giải", "D", 256),
                new Column("", "TK đối ứng", "E", 46),
                new Column("Số phát sinh", "Nợ", "1", 75),
                new Column("Số phát sinh", "Có", "2", 75),
                new Column("Số dư", "Nợ", "3", 75),
                new Column("Số dư", "Có", "4", 75));
        return withBalances(
                book,
                columns,
                "(Dùng cho các TK: 136, 138, 141, 157, 171, 221, 222, 242, 244, 333, 334, 335, 336, 337, 338, 344, 352,"
                        + " 353, 356, 411, 421,...)",
                false);
    }

    /** S31 và S38 chỉ khác cột thời hạn chiết khấu; hệ thống chưa quản lý chiết khấu thanh toán nên cột đó để trống. */
    private static LedgerBookLayout withBalances(
            LedgerBook book, List<Column> columns, String usage, boolean discountColumn) {
        LedgerBookAmounts opening = Objects.requireNonNull(book.opening());
        LedgerBookAmounts closing = Objects.requireNonNull(book.closing());
        List<Row> rows = new ArrayList<>();
        rows.add(balanceRow(
                true,
                List.of("", "", "", "- Số dư đầu kỳ", ""),
                discountColumn,
                "",
                List.of("", "", opening.debit(), opening.credit())));
        for (LedgerBookLine line : book.lines().items()) {
            LedgerBookAmounts balance = Objects.requireNonNull(line.balance());
            rows.add(balanceRow(
                    false,
                    List.of(
                            day(line.entryDate()),
                            docNo(line),
                            day(line.entryDate()),
                            line.description(),
                            counters(line)),
                    discountColumn,
                    "",
                    List.of(line.debit(), line.credit(), balance.debit(), balance.credit())));
        }
        rows.add(balanceRow(
                true,
                List.of("", "", "", "- Cộng số phát sinh", NOT_USED),
                discountColumn,
                NOT_USED,
                List.of(book.turnover().debit(), book.turnover().credit(), NOT_USED, NOT_USED)));
        rows.add(balanceRow(
                true,
                List.of("", "", "", "- Số dư cuối kỳ", NOT_USED),
                discountColumn,
                NOT_USED,
                List.of(NOT_USED, NOT_USED, closing.debit(), closing.credit())));
        LedgerBook.LedgerBookAccount account = Objects.requireNonNull(book.account());
        LedgerBook.LedgerBookPartner partner = book.partner();
        return new LedgerBookLayout(
                book,
                List.of(
                        usage,
                        "Tài khoản: " + account.code() + " - " + account.name(),
                        "Đối tượng: " + (partner == null ? "" : partner.code() + " - " + partner.name()),
                        "Loại tiền: VNĐ",
                        period(book)),
                true,
                true,
                columns,
                rows);
    }

    private static Row balanceRow(
            boolean total, List<String> texts, boolean discountColumn, String discount, List<Object> amounts) {
        List<Object> cells = new ArrayList<>(texts);
        if (discountColumn) {
            cells.add(discount);
        }
        cells.addAll(amounts);
        return new Row(null, total, cells);
    }

    private static String year(LedgerBook book) {
        return "Năm " + book.from().getYear();
    }

    private static String period(LedgerBook book) {
        return "Từ ngày " + day(book.from()) + " đến ngày " + day(book.to());
    }

    private static String day(LocalDate day) {
        return StatementFiles.DAY.format(day);
    }

    private static String docNo(LedgerBookLine line) {
        return Objects.requireNonNullElse(line.docNo(), "");
    }

    private static String counters(LedgerBookLine line) {
        return String.join(", ", line.counterAccounts());
    }
}
