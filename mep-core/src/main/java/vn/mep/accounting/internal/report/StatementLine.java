package vn.mep.accounting.internal.report;

/**
 * Một chỉ tiêu của mẫu báo cáo: mã số (rỗng ở dòng tiêu đề), tên, cấp lùi đầu dòng (0 là phần, 1 là nhóm, 2 là chỉ tiêu, 3 là chỉ
 * tiêu con) và công thức đã đọc.
 */
record StatementLine(String code, String name, int level, StatementFormula formula) {

    static StatementLine of(String code, String name, int level, String formula) {
        return new StatementLine(code, name, level, StatementFormula.parse(formula));
    }

    boolean isHeading() {
        return formula instanceof StatementFormula.Heading;
    }
}
