package vn.mep.finance.internal.bank;

import java.time.format.DateTimeFormatter;
import java.time.format.ResolverStyle;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * Mẫu cột của tệp sao kê do một ngân hàng xuất ra. Tên cột là tiêu đề ghi trên tệp. Số tiền hoặc nằm ở hai cột {@code debit} (tiền ra) và
 * {@code credit} (tiền vào), hoặc ở một cột {@code amount} có dấu, âm là tiền ra.
 */
public record StatementColumns(
        String date,
        List<String> descriptions,
        @Nullable String bankRef,
        @Nullable String balance,
        @Nullable String debit,
        @Nullable String credit,
        @Nullable String amount,
        DateFormat dateFormat,
        ThousandsSeparator thousandsSeparator,
        CsvDelimiter csvDelimiter) {

    public StatementColumns {
        Objects.requireNonNull(date, "date");
        descriptions = List.copyOf(descriptions);
        Objects.requireNonNull(dateFormat, "dateFormat");
        Objects.requireNonNull(thousandsSeparator, "thousandsSeparator");
        Objects.requireNonNull(csvDelimiter, "csvDelimiter");
    }

    /** Mọi tiêu đề phải có trên tệp. */
    List<String> headers() {
        List<String> headers = new ArrayList<>();
        headers.add(date);
        headers.addAll(descriptions);
        for (String optional : new @Nullable String[] {bankRef, balance, debit, credit, amount}) {
            if (optional != null) {
                headers.add(optional);
            }
        }
        return headers;
    }

    /** Ngày ghi trên tệp: {@code dd/MM/yyyy}, {@code dd-MM-yyyy} hoặc {@code yyyy-MM-dd}. */
    public enum DateFormat {
        DMY_SLASH("d/M/uuuu", "dd/MM/yyyy"),
        DMY_DASH("d-M-uuuu", "dd-MM-yyyy"),
        YMD_DASH("uuuu-M-d", "yyyy-MM-dd");

        private final DateTimeFormatter formatter;
        private final String label;

        DateFormat(String pattern, String label) {
            this.formatter = DateTimeFormatter.ofPattern(pattern).withResolverStyle(ResolverStyle.STRICT);
            this.label = label;
        }

        DateTimeFormatter formatter() {
            return formatter;
        }

        String label() {
            return label;
        }
    }

    /** Dấu ngăn cách hàng nghìn; dấu kia là dấu thập phân. */
    public enum ThousandsSeparator {
        COMMA(',', '.'),
        DOT('.', ',');

        private final char symbol;
        private final char decimal;

        ThousandsSeparator(char symbol, char decimal) {
            this.symbol = symbol;
            this.decimal = decimal;
        }

        char symbol() {
            return symbol;
        }

        char decimal() {
            return decimal;
        }
    }

    /** Dấu tách cột của tệp CSV. */
    public enum CsvDelimiter {
        COMMA(','),
        SEMICOLON(';'),
        TAB('\t');

        private final char symbol;

        CsvDelimiter(char symbol) {
            this.symbol = symbol;
        }

        char symbol() {
            return symbol;
        }
    }
}
