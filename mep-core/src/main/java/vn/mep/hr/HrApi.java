package vn.mep.hr;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * API công khai của module <b>Nhân sự – Tiền lương</b>: module khác chỉ được dùng interface này
 * và các kiểu trong gói {@code events}, không chạm vào {@code internal}.
 * <p>
 * Tiền khoán đi theo chiều ngược lại qua {@link PieceworkSource}: {@code hr} không bao giờ phụ thuộc {@code manufacturing}.
 */
public interface HrApi {

    /**
     * Nhân viên của tenant hiện tại ở mọi trạng thái, đọc kèm khóa chia sẻ ({@code FOR SHARE}) tới hết transaction của người gọi. Gọi
     * trong transaction không chỉ đọc.
     */
    Optional<EmployeeInfo> employee(UUID employeeId);

    /** Id của nhân viên có mã {@code code} (không phân biệt hoa thường) ở mọi trạng thái, không khóa dòng: cho tệp nhập. */
    Optional<UUID> employeeIdByCode(String code);

    /** Các nhân viên có trong tenant, ở mọi trạng thái, không khóa dòng: để hiện mã và tên. Id không có thì không có khóa. */
    Map<UUID, EmployeeInfo> employees(Collection<UUID> employeeIds);

    /**
     * Nhận diện công nhân ở trạm xưởng bằng mã thẻ và PIN (ADR 0066); rỗng khi sai thẻ, sai PIN, chưa có PIN, đã nghỉ việc hoặc đang bị khóa,
     * không nói rõ vì sao. Sai năm lần liên tiếp thì khóa 15 phút. Đếm trong transaction riêng: gọi khi không giữ transaction nào.
     */
    Optional<WorkerIdentity> identifyWorker(String cardNo, String pin);

    /**
     * PIN {@code pin} có phải của nhân viên này không, để hỏi lại PIN giữa một phiên đang mở. Sai thì đếm và khóa như {@link #identifyWorker},
     * cũng gọi khi không giữ transaction nào.
     */
    boolean verifyWorkerPin(UUID employeeId, String pin);

    /**
     * Công nhân tự đổi PIN; người gọi vừa kiểm PIN đang dùng của họ.
     *
     * @throws vn.mep.platform.kernel.BusinessException {@code MEP-HR-PIN-INVALID} khi PIN dễ đoán hoặc trùng PIN đang dùng
     */
    void changeWorkerPin(UUID employeeId, String newPin);

    /** Khung giờ của các ca, kể cả ca đã ngừng dùng; id không có thì bỏ qua. Không khóa. */
    List<WorkShift> workShifts(Set<UUID> shiftIds);

    /** Ngày nghỉ hằng tuần và ngày lễ trong {@code [from, to]}. */
    Set<LocalDate> daysOff(LocalDate from, LocalDate to);

    /**
     * Gọi trong transaction ghi sổ hoặc đảo phiếu báo công đoạn, sau {@code StockDateGuard.requireOpen}: giữ khóa chia sẻ tháng của {@code date}
     * tới hết transaction để việc duyệt bảng lương không chen giữa.
     *
     * @throws vn.mep.platform.kernel.BusinessException {@code MEP-HR-PAYROLL-CLOSED} khi một trong {@code employeeIds} có bảng lương đã duyệt của tháng
     */
    void requirePieceworkOpen(LocalDate date, Collection<UUID> employeeIds);

    /** Số bảng lương và phiếu đảo bảng lương có ngày trong khoảng mà chưa duyệt đủ cấp, nên chưa có sự kiện hạch toán. */
    long unapprovedPayrolls(LocalDate from, LocalDate to);

    /** Pháp nhân có người có hợp đồng hiệu lực trong tháng mà chưa lập bảng lương. */
    List<UUID> unitsWithoutPayroll(YearMonth month);

    /** Đợt chi lương hoặc tạm ứng đã duyệt, ở mọi tình trạng trả; không khóa. */
    Optional<SalaryPayable> salaryPayable(PayableKind kind, UUID id);

    /** Đợt chi và tạm ứng chưa phiếu chi nào giữ, theo số tham chiếu. */
    List<SalaryPayable> openPayables();

    /**
     * Giữ khoản phải trả cho phiếu chi {@code paymentId} và kiểm tài khoản nhận còn đúng bản chụp. Gọi lại cho cùng phiếu chi chỉ kiểm lại, nên
     * dùng được lúc trình và ở mỗi cấp duyệt.
     *
     * @throws vn.mep.platform.kernel.BusinessException {@code MEP-HR-PAYABLE-NOT-OPEN} khi phiếu chi khác đang giữ hoặc đã trả,
     *     {@code MEP-HR-PAYEE-CHANGED} khi tài khoản nhận của ai đó đã đổi, thiếu hoặc ngừng dùng
     */
    SalaryPayable claimPayable(PayableKind kind, UUID id, UUID paymentId);

    /**
     * Người nhận chuyển khoản của một khoản đã trả, đủ số tài khoản và số tiền từng người, theo bản chụp lúc duyệt; người đã bị ngân hàng trả
     * lại tiền không còn trong danh sách. Đòi người dùng hiện tại có quyền {@code hr.payroll:export}, {@code hr.salary:read} và
     * {@code hr.employee-bank-account:read}. Bên gọi không được lưu hay ghi log danh sách.
     */
    List<SalaryPayee> salaryPayees(PayableKind kind, UUID id);

    /** Phiếu chi đang giữ khoản này đã duyệt đủ cấp: ghi là đã trả ngày {@code paidOn}. */
    void settlePayable(PayableKind kind, UUID id, UUID paymentId, LocalDate paidOn);

    /** Phiếu chi đang giữ khoản này trở về nháp: khoản mở lại cho phiếu chi khác. */
    void releasePayable(PayableKind kind, UUID id, UUID paymentId);

    /** Số còn phải nộp của các bảng lương đã ghi sổ của pháp nhân trong tháng. */
    ContributionAmounts contributionsDue(UUID legalEntityId, YearMonth month);

    /**
     * Ghi số đã nộp của phiếu chi {@code paymentId}, xét dưới khóa để hai phiếu không cùng nộp một khoản.
     *
     * @throws vn.mep.platform.kernel.BusinessException {@code MEP-HR-CONTRIBUTION-EXCEEDS} khi vượt số còn phải nộp
     */
    void settleContributions(
            UUID legalEntityId, YearMonth month, ContributionAmounts amounts, UUID paymentId, LocalDate paidOn);

    /**
     * Vì sao chưa đảo được phiếu chi lương, tạm ứng, bảo hiểm, thuế {@code paymentId} (ADR 0067); rỗng là đảo được. Giữ khóa tới hết
     * transaction.
     */
    Optional<String> paymentReversalProblem(UUID paymentId);

    /**
     * Phiếu chi {@code paymentId} bị phiếu {@code reversalId} đảo ở ngày {@code on}: đợt chi thành bị trả lại, tạm ứng thành đã hoàn, số còn
     * phải nộp tăng lại. Gọi khi duyệt đủ cấp, sau {@link #paymentReversalProblem}.
     */
    void reversePayment(UUID paymentId, UUID reversalId, LocalDate on, String reason);

    /** Tiền lương ngân hàng đã trả lại mà chưa phiếu thu nào giữ. */
    List<SalaryReturn> openSalaryReturns();

    /** Các khoản trả lại có id này, kể cả đang được phiếu thu giữ; không khóa. */
    List<SalaryReturn> salaryReturns(Collection<UUID> payoutLineIds);

    /**
     * Giữ các khoản trả lại cho phiếu thu {@code receiptId}; gọi lại cho cùng phiếu chỉ kiểm lại.
     *
     * @throws vn.mep.platform.kernel.BusinessException {@code MEP-HR-PAYABLE-NOT-OPEN} khi phiếu thu khác đang giữ
     */
    List<SalaryReturn> claimSalaryReturns(Collection<UUID> payoutLineIds, UUID receiptId);

    /** Phiếu thu về nháp hoặc bị đảo: các khoản nó giữ chờ phiếu thu khác. */
    void releaseSalaryReturns(UUID receiptId);

    /** Số còn phải trả của mọi pháp nhân ở cuối ngày {@code date}: bảng lương đã duyệt trừ các khoản đã chi. */
    PayrollBalances payrollBalances(LocalDate date);
}
