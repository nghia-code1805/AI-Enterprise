package vn.mep.accounting.internal.report;

import java.util.ArrayList;
import java.util.List;

/**
 * Công thức của một chỉ tiêu (ADR 0043, mục 3). Chỉ có các phép đọc có cấu trúc dưới đây, không có ngôn ngữ biểu thức; mẫu viết
 * công thức dạng chuỗi gọn ({@link #parse}) để bảng chỉ tiêu dễ đối chiếu với văn bản gốc.
 */
sealed interface StatementFormula {

    /** Phép đọc sổ cái. */
    enum Measure {
        /** Số dư Nợ trừ Có lũy kế đến ngày báo cáo. */
        NET,
        /** Số dư Có trừ Nợ. */
        CNET,
        /** Tổng phần dư Nợ theo từng số hiệu. */
        DR,
        /** Tổng phần dư Có theo từng số hiệu. */
        CR,
        /** Tổng phần dư Nợ theo từng cặp số hiệu, đối tượng. */
        PDR,
        /** Tổng phần dư Có theo từng cặp số hiệu, đối tượng. */
        PCR,
        /** Phát sinh Nợ trừ Có trong kỳ, loại bút toán kết chuyển và số dư đầu kỳ. */
        PL;

        boolean isBalance() {
            return this != PL;
        }

        /** Phép đọc này nhận số dư bên Nợ (dư dương) của số hiệu không. */
        boolean coversDebit() {
            return this == NET || this == CNET || this == DR || this == PDR;
        }

        /** Phép đọc này nhận số dư bên Có (dư âm) của số hiệu không. */
        boolean coversCredit() {
            return this == NET || this == CNET || this == CR || this == PCR;
        }
    }

    /** Một phép đọc trên một bộ chọn, nhân với {@code sign} (1 hoặc −1). */
    record Term(int sign, Measure measure, Selector selector) {}

    /** Tổng các phép đọc sổ cái. */
    record Ledger(List<Term> terms) implements StatementFormula {
        public Ledger {
            terms = List.copyOf(terms);
        }
    }

    /** Một mã chỉ tiêu khác, nhân với {@code sign}. */
    record Ref(int sign, String code) {}

    /** Cộng trừ các chỉ tiêu khác. */
    record Sum(List<Ref> refs) implements StatementFormula {
        public Sum {
            refs = List.copyOf(refs);
        }
    }

    /** Một chỉ tiêu lưu chuyển tiền tệ do {@link CashFlowClassifier} tính. */
    record Cash(String flowCode) implements StatementFormula {}

    /** Chỉ tiêu tính riêng. */
    enum SpecialKind {
        /** 421a: lợi nhuận sau thuế chưa phân phối lũy kế đến cuối năm trước (ADR 0043, mục 5). */
        RETAINED_PRIOR,
        /** 421b: lợi nhuận sau thuế chưa phân phối năm nay, gồm lãi lỗ chưa kết chuyển. */
        RETAINED_CURRENT,
        /** B03 chỉ tiêu 60: tiền đầu kỳ, gồm dòng tiền số dư đầu kỳ ghi trong kỳ. */
        CASH_OPENING
    }

    record Special(SpecialKind kind) implements StatementFormula {}

    /** Dòng tiêu đề, không có số. */
    record Heading() implements StatementFormula {}

    /**
     * Đọc công thức dạng gọn: rỗng là tiêu đề; {@code SUM:01,-02}; {@code CASH:21}; {@code SPECIAL:RETAINED_PRIOR}; còn lại là các
     * nhóm {@code [-]PHÉP:bộ-chọn,bộ-chọn} nối bằng {@code ;}, ví dụ {@code DR:1388@S,334;NET:141@S}.
     */
    static StatementFormula parse(String text) {
        String formula = text.strip();
        if (formula.isEmpty()) {
            return new Heading();
        }
        if (formula.startsWith("SUM:")) {
            List<Ref> refs = new ArrayList<>();
            for (String part : formula.substring(4).split(",")) {
                String code = part.strip();
                refs.add(code.startsWith("-") ? new Ref(-1, code.substring(1)) : new Ref(1, code));
            }
            return new Sum(refs);
        }
        if (formula.startsWith("CASH:")) {
            return new Cash(formula.substring(5).strip());
        }
        if (formula.startsWith("SPECIAL:")) {
            return new Special(SpecialKind.valueOf(formula.substring(8).strip()));
        }
        List<Term> terms = new ArrayList<>();
        for (String group : formula.split(";")) {
            String g = group.strip();
            int sign = 1;
            if (g.startsWith("-")) {
                sign = -1;
                g = g.substring(1);
            }
            int colon = g.indexOf(':');
            if (colon < 0) {
                throw new IllegalArgumentException("Công thức lạ: " + text);
            }
            Measure measure = Measure.valueOf(g.substring(0, colon));
            for (String selector : g.substring(colon + 1).split(",")) {
                terms.add(new Term(sign, measure, Selector.parse(selector)));
            }
        }
        return new Ledger(terms);
    }
}
