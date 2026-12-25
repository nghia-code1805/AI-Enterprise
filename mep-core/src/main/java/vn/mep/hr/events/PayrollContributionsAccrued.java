package vn.mep.hr.events;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import vn.mep.platform.kernel.PostableEvent;

/**
 * Bảo hiểm, kinh phí công đoàn, thuế TNCN và khoản khấu trừ của một bảng lương đã duyệt đủ cấp (mục 6, ADR 0058). Một record cho hai mã:
 * <ul>
 *   <li><b>HR-INS</b> ({@link #EVENT_TYPE}): Nợ chi phí phần doanh nghiệp đóng, Nợ 334 phần trừ vào lương / Có 3382, 3383, 3384, 3386, 3335
 *       và tài khoản của khoản khác;</li>
 *   <li><b>HR-INS-REV</b> ({@link #EVENT_TYPE_REVERSAL}): phiếu đảo, đổi bên.</li>
 * </ul>
 *
 * @param documentType          luôn là {@link PayrollApproved#DOCUMENT_TYPE}
 * @param documentId            bảng lương, hoặc phiếu đảo của nó
 * @param docDate               ngày cuối tháng lương = ngày hạch toán
 * @param orgUnitId             pháp nhân
 * @param employerCostLines     phần doanh nghiệp đóng theo tài khoản chi phí và đơn vị
 * @param socialInsurance       BHXH phải nộp, hai phần, gồm bảo hiểm tai nạn lao động
 * @param healthInsurance       BHYT phải nộp, hai phần
 * @param unemploymentInsurance BHTN phải nộp, hai phần
 * @param unionFee              kinh phí công đoàn
 * @param incomeTax             thuế TNCN khấu trừ
 * @param otherPayableLines     khoản khấu trừ và chi phí doanh nghiệp tự khai, theo tài khoản Có của khoản lương
 * @param employeeTotal         phần trừ vào lương người lao động, không gồm tạm ứng
 */
public record PayrollContributionsAccrued(
        String documentType,
        UUID documentId,
        String docNo,
        LocalDate docDate,
        UUID orgUnitId,
        List<PayrollCostLine> employerCostLines,
        BigDecimal socialInsurance,
        BigDecimal healthInsurance,
        BigDecimal unemploymentInsurance,
        BigDecimal unionFee,
        BigDecimal incomeTax,
        List<PayrollCostLine> otherPayableLines,
        BigDecimal employeeTotal)
        implements PostableEvent {

    public static final String EVENT_TYPE = "hr.PayrollContributionsAccrued";

    public static final String EVENT_CODE = "HR-INS";

    public static final String EVENT_TYPE_REVERSAL = "hr.PayrollContributionsReversed";

    public static final String EVENT_CODE_REVERSAL = "HR-INS-REV";

    public PayrollContributionsAccrued {
        employerCostLines = List.copyOf(employerCostLines);
        otherPayableLines = List.copyOf(otherPayableLines);
    }
}
