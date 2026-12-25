# GĐ 4 · Nhân sự – tiền lương

- **Trạng thái:** Xong (cả bảy lát, cổng qua 2026-12-25); kế tiếp GĐ 5. [Bản yêu cầu](yeu-cau.md) đã chốt; [bản thiết kế](thiet-ke.md) đã duyệt; [bộ số liệu cổng](data/README.md) đã tính tay
- **Đặc tả:** [mục 13](../../spec/13-lo-trinh.md), [mục 4.4](../../spec/04-quy-trinh.md), [mục 8](../../spec/08-nhan-su-luong.md)
- **ADR:** [0056](../../adr/0056-hop-dong-lao-dong-va-du-lieu-ca-nhan.md), [0057](../../adr/0057-khoan-luong-co-cong-thuc.md), [0058](../../adr/0058-bang-luong-theo-thang.md), [0059](../../adr/0059-chi-luong-nop-bao-hiem-va-thue.md)
- **Module chạm tới:** hr (`hr`), manufacturing (tiền khoán, chốt tháng), finance (FIN-SAL), accounting (HR-PAY, HR-INS, đối chiếu), platform (nhật ký, tham số, vai trò). Kết nối BHXH, ngân hàng, máy chấm công không làm ở GĐ 4 (Q-2)

## Phạm vi (theo lộ trình)

Hồ sơ, hợp đồng, ca, chấm công, nghỉ phép, tăng ca, lương thời gian và lương khoán. Bảo hiểm, thuế TNCN theo tham số có ngày hiệu lực; hạch toán 334, 338.

## Việc chính

- [x] Hồ sơ, hợp đồng, người phụ thuộc, tài khoản nhận lương (lát 0; phụ cấp cố định của hợp đồng ở lát 2)
- [x] Lịch, ca, chấm công, nghỉ phép, ghi nhận giờ làm thêm và giờ đêm (lát 1)
- [x] Khoản lương có công thức (`hr.pay_component`), tính theo thứ tự phụ thuộc (lát 2)
- [x] Phép tính một phiếu lương (`PayrollCalculator`, lát 2): lương thời gian và lương khoán; làm thêm và làm đêm (150% / 200% / 300%, làm đêm cộng 30%; miễn thuế cả khoản khi đúng mức và giới hạn giờ của luật); bảo hiểm 10,5% / 21,5%, KPCĐ 2%, trần 20 lần mức tham chiếu; thuế TNCN 5 bậc, giảm trừ 15,5 / 6,2 tr — tất cả đọc từ `plt.legal_param`
- [x] Bảng lương tháng (`hr.payroll`): chạy ở worker trên hợp đồng, bảng công và tiền khoán từ phiếu báo công đoạn, có duyệt (lát 3)
- [x] `hr.payslip` lưu bản chụp hợp đồng, công và số nhập của từng người; tham số, lịch và công thức dùng chung nằm ở `hr.payroll.setup_snapshot` (lát 3)
- [x] Sự kiện HR-PAY, HR-INS và phiếu đảo bảng lương; 622 chi tiết theo lệnh cho giá thành (lát 4)
- [x] Tạm ứng, đợt chi lương, nộp bảo hiểm và thuế (FIN-SAL), đối chiếu 334, 338, 3335 (lát 5)
- [x] Nhập dữ liệu nhân sự đầu kỳ (`LEAVE_ENTITLEMENT`, `TAX_OPENING`), kể cả thu nhập và thuế TNCN lũy kế nếu chuyển giữa năm; tổng hợp thuế năm (lát 6)

## Cổng kiểm tra

- [x] Bảng lương mẫu khớp tính tay — ví dụ đặc tả: lương 20 tr, không NPT → bảo hiểm 2,1 tr, thuế 120.000 đ, thực nhận 17,78 tr; doanh nghiệp chi thêm 4,3 tr bảo hiểm + 0,4 tr KPCĐ
- [x] Lương khoán và giá thành dùng chung số liệu công đoạn
- [x] Sau khi chi và nộp, số dư 334, 3335, 338 bằng đúng phần còn phải trả trên các bảng lương

## Bộ số liệu mẫu để qua cổng

[data/README.md](data/README.md): một tháng lương của tám người, từ hợp đồng tới khi 334, 338, 3335 về 0, cùng các ca chuyển mức tham số. Số tính tay; phải tính lại nếu tham số pháp lý khác văn bản gốc.

## Nhật ký

| Ngày | Việc đã làm | Ghi chú |
|---|---|---|
| 2026-12-24 | Viết [bản yêu cầu](yeu-cau.md): 26 điểm cần chốt và căn cứ pháp lý 2026–2027 | Chưa có code. Người dùng quyết: việc còn lại của các giai đoạn (giao diện nghiệp vụ, hóa đơn điện tử thật, đối chiếu [CM]…) làm sau khi GĐ 5 xong. Phát hiện đặc tả mục 8 lệch NĐ 253/2026 về thuế của tiền tăng ca (Q-8), chưa sửa đặc tả |
| 2026-12-24 | Người dùng chốt 26 điểm. Viết ADR 0056–0059, [bản thiết kế](thiet-ke.md), [bộ số liệu cổng](data/README.md); sửa đặc tả mục 5, 6, 8, 10, 11, 14 (md và docx) | Chưa có code. 19 quyết định `TK-…` chờ duyệt, trong đó TK-19 nới điểm Q-14 |
| 2026-12-24 | Lát 0: `@AuditRedacted`, 17 dòng tham số pháp lý, vai trò Trưởng phòng nhân sự, cặp `SOD-EMPLOYEE-BANK-PAYMENT`; hồ sơ, tài khoản nhận lương, người phụ thuộc, hợp đồng (`hr.employee_private`, `employee_bank_account`, `dependent`, `contract`), ba mẫu nhập | Lượt `verify` đầy đủ xanh: `mep-core` 982 unit test, 1101 test tích hợp; gateway 60 test; `npm run verify` xanh. Quét HawkScan không chạy được: gói StackHawk hết hạn. Dời cảnh báo lương tối thiểu vùng sang lát 1, phụ cấp cố định sang lát 2. Nhiều tham số chưa đối chiếu được văn bản gốc ([yêu cầu mục 12](yeu-cau.md)) |
| 2026-12-24 | Lát 1: thiết lập, ngày lễ, vùng lương, ca; đơn nghỉ và số ngày phép năm; bảng công (điền sẵn, cảnh báo, đảo, mẫu nhập `TIMESHEET`); cảnh báo lương dưới mức tối thiểu vùng. Tám bảng mới của `hr` | Lượt `verify` đầy đủ xanh: `mep-core` 1030 unit test, 1109 test tích hợp; gateway 60 test; `npm run verify` xanh. Chưa quét HawkScan: tài khoản StackHawk trả 402. Dời sang lát sau: so giờ với phiếu báo công đoạn (CC-6) và chặn đảo bảng công khi đã có bảng lương, mẫu nhập số ngày phép (lát 6). Chỗ khác thiết kế ghi ở mục 4 của [bản thiết kế](thiet-ke.md) |
| 2026-12-24 | Lát 2: bộ đọc công thức, khoản lương có phiên bản (`hr.pay_component`, `pay_component_version`), phụ cấp cố định của hợp đồng (`hr.contract_component`, cột `allowances` của mẫu nhập `CONTRACT`), phép tính một phiếu lương `PayrollCalculator` | Lượt `verify` đầy đủ xanh: `mep-core` 1102 unit test, 1119 test tích hợp; gateway 60 test; `npm run verify` xanh. Phép tính khớp số tính tay ở mục 3 và 5 của [bộ số liệu](data/README.md), chưa có bảng lương nào chạy nó. Chưa quét HawkScan: tài khoản StackHawk trả 402. Chỗ khác thiết kế và các điểm **[CM]** mới ghi ở mục 5, 6 của [bản thiết kế](thiet-ke.md) |
| 2026-12-25 | Lát 3: bảng lương tháng `hr.payroll` (sáu bảng mới của `hr`), số nhập của tháng và mẫu nhập `PAY_INPUT`, core-worker tính theo yêu cầu, luồng duyệt `PAYROLL`, chặn ghi sổ và đảo bảng công sau khi duyệt, PDF phiếu lương và tệp Excel; cổng `PieceworkSource` do `manufacturing` cài | Lượt `verify` đầy đủ xanh: `mep-core` 1103 unit test, 1127 test tích hợp; gateway 60 test; `npm run verify` xanh. Bảng lương hai người khớp số tính tay (17.780.000 đ và 32.805.000 đ); tính 300 người mất 1,4 giây ở máy dev (giới hạn 30 giây). Bảng lương dừng ở đã duyệt, chưa có bút toán (lát 4). Chưa quét HawkScan: tài khoản StackHawk trả 402. Chỗ khác thiết kế ghi ở mục 7 của [bản thiết kế](thiet-ke.md) |
| 2026-12-25 | Lát 4: hạch toán lương HR-PAY, HR-INS từ `hr.payroll_cost_line`, phiếu đảo bảng lương (HR-PAY-REV, HR-INS-REV); chặn phiếu báo công đoạn, giá thành và khóa kỳ theo bảng lương | Lượt `verify` đầy đủ xanh: `mep-core` 1106 unit test, 1132 test tích hợp; gateway 60 test; `npm run verify` xanh. Phép gộp chi phí của tám người khớp hai bút toán tính tay ở mục 4 của [bộ số liệu](data/README.md); test tích hợp ghi sổ và đảo chạy với hai người. Bảng lương tính bằng bản lát 3 phải tính lại trước khi trình. Chưa quét HawkScan: tài khoản StackHawk trả 402. Kiểm "đã chi" khi đảo và nhả tạm ứng để lát 5. Chỗ khác thiết kế ghi ở mục 7 của [bản thiết kế](thiet-ke.md) |
| 2026-12-25 | Lát 5: tạm ứng lương (`hr.salary_advance`), đợt chi (`hr.salary_payout`), phiếu chi lương, bảo hiểm, thuế (FIN-SAL), đối chiếu 334, 3335, 338x; hoãn trừ tạm ứng, chặn đảo bảng lương đã chi | Lượt `verify` đầy đủ xanh: `mep-core` 1107 unit test, 1141 test tích hợp; gateway 60 test; `npm run verify` xanh. Test tích hợp đi từ tạm ứng, tính lương, đảo rồi lập lại bảng lương, chi hai đợt, nộp bảo hiểm và thuế tới khi sáu tài khoản về 0, với hai người; bộ số liệu tám người chạy ở lát 6 (`Gd4GateIT`). Chưa quét HawkScan (tài khoản StackHawk trả `402 Payment Required`). Điểm khác thiết kế ghi ở mục 8 của [bản thiết kế](thiet-ke.md) |
| 2026-12-25 | Lát 6, **xong GĐ 4**: mẫu nhập `LEAVE_ENTITLEMENT`, `TAX_OPENING` (bảng `hr.tax_opening`), tổng hợp thuế TNCN cả năm và tệp Excel, test cổng `Gd4GateIT` | `Gd4GateIT` chạy 14 nghiệp vụ của [bộ số liệu](data/README.md) qua API bằng quyền của vai trò mẫu; mọi số khớp tính tay, không sửa số nào. Lượt `verify` đầy đủ: `mep-core` 1109 unit test, 1145 test tích hợp; gateway 60 test; `npm run verify` xanh. Lượt đó đỏ một test ghim số loại mẫu nhập (`ImportApiIT`, 21 thành 23), sửa số rồi chạy lại riêng lớp này thì xanh. Chưa quét HawkScan (tài khoản StackHawk trả `402 Payment Required`). Tổng hợp thuế chưa tách theo pháp nhân; giới hạn ghi ở mục 10 của [bản thiết kế](thiet-ke.md). Tham số pháp lý chưa đối chiếu đủ văn bản gốc ([yêu cầu mục 12](yeu-cau.md)) |
