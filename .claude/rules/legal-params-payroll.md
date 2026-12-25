---
paths:
  - "mep-core/src/main/java/vn/mep/hr/**"
  - "mep-core/src/main/java/vn/mep/platform/**"
  - "mep-core/src/main/resources/db/migration/hr/**"
  - "mep-core/src/main/resources/db/migration/plt/**"
  - "mep-core/src/test/java/vn/mep/hr/**"
---

# Tham số pháp lý, nhân sự – tiền lương

Nguồn: ADR 0006, mục 8 (công thức lương, bảng tham số 2026), mục 10.1 (quyền nhạy cảm), mục 14 (căn cứ pháp lý).

- Mọi con số do luật quy định là dữ liệu trong `plt.legal_param(param_key, region, value, unit, effective_from, effective_to, source_doc)`: thuế suất GTGT (0/5/8/10%), tỷ lệ BHXH/BHYT/BHTN/TNLĐ-BNN, KPCĐ, trần lương đóng bảo hiểm, lương tối thiểu vùng, giảm trừ gia cảnh, biểu thuế TNCN, hệ số tăng ca (150/200/300%). Không có hằng số kiểu `0.105` hay `15_500_000` trong code nghiệp vụ.
- Tra bằng `PlatformApi.legalParam(khóa, vùng, ngày)` ([ADR 0027](../../docs/adr/0027-tham-so-phap-ly-chi-ben-van-hanh-ghi.md)); khóa nạp sẵn: `si.*`, `hi.*`, `ui.*`, `union_fee.employer`, `si.wage_cap.multiple`, `min_wage.monthly` (vùng I–IV), `pit.deduction.*`, `pit.bracket.N.{floor,rate}`, `overtime.*`; giá trị `PERCENT` là phần trăm (8 = 8%) đưa thẳng vào `Amounts.vndPercentOf`. Từ GĐ 4 có thêm `si.reference_level`, `ui.wage_cap.multiple`, `si.no_contribution.unpaid_days`, `night.*`, `overtime.limit.*`, `pit.exempt.meal`, `pit.flat.{rate,threshold}`, `pit.non_resident.rate`; đơn vị thêm `HOURS`, `DAYS`.
- Tra tham số theo **ngày nghiệp vụ** của chứng từ/kỳ lương và vùng (nếu có), không theo ngày hệ thống.
- Đổi luật = thêm dòng mới có `effective_from`; không sửa dòng cũ (bảng chỉ thêm dòng). Bảng dùng chung mọi tenant nên **chỉ bên vận hành ghi** (`operator.legal-param:create` của client dịch vụ); tenant chỉ đọc (`platform.legal-param:read`), không có quyền sửa theo tenant.
- `hr.payslip` lưu bản chụp tham số đã dùng, để tính lại tháng cũ ra đúng số cũ.
- **Dữ liệu cá nhân, tài khoản, lương (ADR 0056):** trường mang giá trị nhạy cảm gắn `@AuditRedacted` (nhật ký ghi `***`, vẫn thấy trường nào đổi); bảng chứa chúng thu `select` của `mep_readonly` trong migration tạo bảng; thông điệp lỗi, log và lỗi theo dòng của mẫu nhập không nhắc lại giá trị; danh sách không cho sắp xếp theo lương. Trường bị ẩn khi thiếu quyền trả `null`, và lần sửa của người không thấy nó không được xóa mất giá trị (`DependentService.update`).
- **Điều khoản hợp đồng ở một ngày** chỉ lấy qua `ContractService.effective` (bản đã duyệt có `effective_from` lớn nhất không sau ngày đó, còn `end_date`, chưa quá `leave_date`); không tự truy vấn `hr.contract`. Thứ tự khóa: dòng `hr.employee` trước, hợp đồng sau.
- **Công và nghỉ phép (thiết kế GĐ 4 mục 4, `hr.internal.calendar|leave|timesheet`):** loại ngày, công chuẩn và ca chỉ lấy qua `WorkCalendars`/`WorkCalendar`; luật của dòng công nằm ở `TimesheetRules` (thuần Java), luật đơn nghỉ ở `LeaveRules`; công đã duyệt đọc qua `PostedTimesheets`. Duyệt đơn nghỉ và bảng công đều khóa dòng nhân viên (`StaffDirectory.lock`, theo thứ tự id) trước khi khóa chứng từ và kiểm chéo: số dư phép, "một người một ngày một bảng công" dựa vào khóa này.
- **Lượt quẹt thẻ ([ADR 0062](../../docs/adr/0062-cham-cong-tu-luot-quet-the.md), `hr.internal.timeclock`):** không nhận, không lưu dữ liệu sinh trắc (ảnh, vân tay, mẫu khuôn mặt) ở bất kỳ cột, tệp hay log nào; `hr.time_punch` chỉ thêm và chỉ `PunchLedger` ghi, sai thì loại kèm lý do; quá 24 tháng thì `TimePunchPurgeTask` xóa qua hàm `hr.purge_time_punches`, không đường nào khác được xóa. Lượt của máy chỉ mang mã thẻ: tra người qua `hr.time_card` lúc đọc, không chép mã nhân viên vào lượt. Lượt thuộc ngày công nào hỏi `ShiftPlan`, không lấy ngày theo lịch. Công thức suy ra công chỉ nằm ở `PunchCalculator`, đưa vào bảng công chỉ qua `PunchLines`; giờ làm thêm không bao giờ tự vào bảng công. Lượt máy tự gửi chỉ vào qua `hr.accept_time_punches`; khóa máy không ghi vào log, nhật ký hay phản hồi nào ngoài lúc cấp. Bổ sung và loại lượt khóa dòng nhân viên rồi kiểm `PostedTimesheets`, như duyệt bảng công.
- **Khoản lương và phép tính (ADR 0057, thiết kế GĐ 4 mục 5 và 6):** công thức của người dùng chỉ đọc bằng `Formula` (bộ đọc hẹp tự viết ở `hr.internal.paycomponent`); không đưa SpEL, script hay phản chiếu vào. Khoản hệ thống là enum `SystemPayComponent`, công thức không đọc được bảo hiểm và thuế. Khoản hiệu lực ở một ngày chỉ lấy qua `PayComponents`. Mọi phép tính lương nằm ở `PayrollCalculator` (thuần Java, không đọc database; dữ liệu sai của một người thành vấn đề của người đó, không ném lỗi, thông điệp không nêu số tiền), tham số đọc qua `PayrollParamsReader`. `PayrollCalculatorTest` so với số tính tay ở `docs/phases/gd4/data/README.md`: đỏ thì đối chiếu lại, không sửa số cho khớp chương trình.
- **Bảng lương (ADR 0058, thiết kế GĐ 4 mục 7):** nguồn số liệu mới của lương phải đi qua `PayrollSources` để vào bản chụp và mã băm; đọc ở chỗ khác thì đổi nguồn sau khi tính sẽ không bị phát hiện. Chỗ ghi mới làm đổi ngày công hay tiền khoán của một tháng phải gọi `PayrollMonths.requireOpen` (module khác qua `HrApi.requirePieceworkOpen`), sau `StockDateGuard` nếu có cả hai. Phân bổ tài khoản chi phí nằm ở `PayrollCosts` (thuần Java, đối chiếu mục 4 của bộ số liệu); sự kiện hạch toán chỉ dựng từ `hr.payroll_cost_line`, để phiếu đảo ra đúng số của bản gốc. `PayrollRunner` ghi kết quả bằng JDBC và phải xóa kết quả cũ trong cùng transaction (tính lại không nhân đôi). Số tiền từng người chỉ trả khi có `hr.salary:read`.
- **Chi lương (ADR 0059, thiết kế GĐ 4 mục 8):** số phải trả và số đã trả chỉ đổi qua `SalaryPayables` và `Contributions` (`hr.internal.payout`), do `finance` gọi qua `HrApi` trong transaction của phiếu chi. Thứ tự khóa: bảng lương, đợt chi hoặc tạm ứng, tài khoản nhận. Việc làm bảng lương hết hiệu lực phải gọi `PayrollPayments.requireUnpaid` trước. Danh sách đủ số tài khoản chỉ ra ở tệp Excel (`PayeeLists`) và ở tệp chuyển tiền của `finance` qua `HrApi.salaryPayees` (ADR 0061: `hr` tự kiểm quyền, `finance` không lưu, không log); chỗ khác che còn bốn số cuối.
- **Đầu kỳ và thuế năm (thiết kế GĐ 4 mục 10):** số lũy kế đầu kỳ ở `hr.tax_opening` chỉ ghi qua `TaxOpeningImportTarget`, dưới khóa `PayrollMonths.lockYear`; giờ làm thêm của năm luôn cộng `PostedTimesheets.openingOvertime`. Thuế cả năm tính ở `AnnualIncomeTax` (thuần Java), theo năm của **ngày trả**, chỉ từ bảng lương đã ghi sổ và chưa đảo.
- Tiền làm đêm và làm thêm giờ đúng mức và giới hạn giờ của luật được miễn thuế **cả khoản**; phần trả vượt mức hoặc vượt giới hạn giờ thì chịu thuế (mục 8, NĐ 253/2026/NĐ-CP Điều 26).
- Bảo hiểm tính theo tháng lương, thuế tính theo tháng của ngày trả (ADR 0058).
- Xem lương là quyền nhạy cảm; tính lương và duyệt chi lương phải là hai người (mục 10.3).
- Số liệu 2026 ở mục 8 phải đối chiếu văn bản gốc trước khi dùng thật; ghi `source_doc` cho từng dòng.

## Test bắt buộc

- Ví dụ mục 8 làm test chuẩn: lương 20 triệu, không người phụ thuộc → bảo hiểm 2,1 triệu, thu nhập tính thuế 2,4 triệu, thuế 120.000 đ, thực nhận 17,78 triệu; doanh nghiệp đóng thêm 4,3 triệu bảo hiểm và 0,4 triệu KPCĐ.
- Ca chuyển giao: kỳ lương nằm trước/sau ngày một tham số đổi mức ra đúng mức tương ứng.
- Tham số nạp trong test qua dữ liệu, không qua hằng số trong code.
