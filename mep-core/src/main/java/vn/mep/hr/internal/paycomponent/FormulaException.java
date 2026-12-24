package vn.mep.hr.internal.paycomponent;

/** Công thức sai cú pháp hoặc không tính được; thông điệp tiếng Việt, đưa thẳng cho người dùng. */
public class FormulaException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private final String problem;

    public FormulaException(String problem) {
        super(problem);
        this.problem = problem;
    }

    public String problem() {
        return problem;
    }
}
