# GĐ 4 · Bản yêu cầu: Nhân sự – tiền lương

- **Trạng thái:** Đã duyệt (2026-12-24): người dùng chốt cả 26 điểm ở mục 9 theo cột "Đề xuất". Tài liệu 1/4 của GĐ 4. Thứ tự: yêu cầu (tài liệu này) → ADR cho các điểm cần chốt → thiết kế (`thiet-ke.md`) → bộ số liệu cổng (`data/`). Chưa có code.
- **Nguồn:** đặc tả [mục 4.4](../../spec/04-quy-trinh.md), [5](../../spec/05-phan-he.md), [6](../../spec/06-hach-toan.md), [7](../../spec/07-gia-thanh.md), [8](../../spec/08-nhan-su-luong.md), [9](../../spec/09-kien-truc.md), [10](../../spec/10-phan-quyen.md), [11.1](../../spec/11-so-du-dau-ky.md), [12](../../spec/12-luu-tru.md), [13](../../spec/13-lo-trinh.md); checklist [`README.md`](README.md); [`docs/thuat-ngu.md`](../../thuat-ngu.md); các ADR dẫn ở từng mục; văn bản pháp luật ở mục 12.
- **Cách đọc:** mỗi yêu cầu có mã (`NS-…` hồ sơ, `CC-…` chấm công, `TL-…` tính lương, `BT-…` bảo hiểm và thuế, `HT-…` hạch toán và chi, `C-…` chung) để thiết kế và test dẫn lại. Điểm đặc tả chưa nói hoặc nói chưa đủ để code nằm ở mục 9, mã `Q-…`. Dấu **[CM]** là điểm chuyên môn cần kế toán hoặc nhân sự đối chiếu văn bản gốc trước khi chạy với số liệu thật.

## 1. Mục tiêu và cổng

Sau GĐ 4, doanh nghiệp tính được bảng lương tháng từ hợp đồng, bảng công và sản lượng khoán của xưởng, duyệt, ghi sổ và chi lương. Chi phí nhân công trong giá thành khi đó lấy từ bảng lương, không còn từ phiếu kế toán nhập tay.

Cổng kiểm tra (checklist):

1. Bảng lương mẫu khớp tính tay. Ví dụ của đặc tả: lương 20 triệu, không người phụ thuộc → bảo hiểm 2.100.000; thu nhập tính thuế 2.400.000; thuế 120.000; thực nhận 17.780.000. Doanh nghiệp chi thêm 4.300.000 bảo hiểm và 400.000 KPCĐ.
2. Lương khoán và giá thành dùng chung số liệu công đoạn: tổng tiền khoán trên bảng lương bằng tổng tiền khoán của các phiếu báo công đoạn trong tháng, theo từng lệnh.
3. Đề xuất thêm: sau khi chi lương, nộp bảo hiểm và thuế, số dư 334, 3335, 3382, 3383, 3384, 3386 bằng đúng phần còn phải trả trên các bảng lương.

## 2. Phạm vi

**Trong phạm vi:**

- Nhân sự (`hr`): hồ sơ, hợp đồng, người phụ thuộc, tài khoản nhận lương; ca, bảng công, nghỉ phép, tăng ca; khoản lương, bảng lương, phiếu lương, tạm ứng lương.
- Sản xuất (`mfg`): cung cấp tiền khoán theo nhân viên và lệnh.
- Tài chính (`fin`): chi lương, nộp bảo hiểm, nộp thuế TNCN (FIN-SAL).
- Kế toán (`acc`): HR-PAY, HR-INS, 622 theo lệnh, điều kiện khóa kỳ.
- Dữ liệu đầu kỳ: hợp đồng, người phụ thuộc, số dư phép, thu nhập và thuế lũy kế.

**Ngoài phạm vi:**

- **Việc còn lại của các giai đoạn** (giao diện nghiệp vụ, nhà cung cấp hóa đơn điện tử thật, đối chiếu các điểm [CM]…): người dùng quyết ngày 2026-12-24 là làm sau khi GĐ 5 xong.
- Kết nối máy chấm công và ngân hàng: đã nằm ở checklist GĐ 5. Kết nối cổng BHXH: xem Q-2.
- Đặc tả không nhắc tới, đề xuất không làm (Q-3): tuyển dụng, đào tạo, đánh giá KPI, lương trả theo số thực nhận (lương net), cổ phiếu thưởng, làm hồ sơ hưởng ốm đau và thai sản với cơ quan BHXH, trợ cấp thôi việc.

## 3. Dữ liệu chủ và phần đã có

| Dữ liệu | Hiện có | Dùng ở GĐ 4 |
|---|---|---|
| Nhân viên | `hr.employee`: mã, tên, đơn vị, trạng thái ([ADR 0054](../../adr/0054-nguoi-lam-o-xuong-va-nhan-vien-toi-thieu.md)) | Thêm cột vào chính bảng này |
| Tiền khoán | Phiếu báo công đoạn có tiền khoán từng dòng (nhân viên, lệnh, công đoạn), đã làm tròn VND | Lương sản phẩm, 622 theo lệnh |
| Tham số pháp lý | Tỷ lệ bảo hiểm, KPCĐ, trần 20 lần, lương tối thiểu 4 vùng, giảm trừ, 5 bậc thuế, tăng ca 150/200/300 | Tính lương |
| Tài khoản | 334, 3335, 3382 (KPCĐ), 3383 (BHXH), 3384 (BHYT), 3386 (BHTN), 622, 6271, 6411, 6421, 141, 3531 | Quy tắc hạch toán |
| Giá thành | Chia 622 theo tiêu thức của từng đơn vị; dòng 622 ghi đích danh lệnh thì vào thẳng lệnh ([ADR 0052](../../adr/0052-gia-thanh-theo-lenh.md)) | Nhận 622 từ bảng lương |
| Quyền | `hr.salary:read` (nhạy cảm) và cặp tách nhiệm `hr.payroll:create`, `:update` đối với `hr.payroll:approve` đã khai | Dùng đúng các mã này |
| Phiếu chi | `fin.payment` bắt buộc có nhà cung cấp và phát FIN-PAY | Chưa chi lương được (Q-21) |

Còn thiếu, GĐ 4 phải thêm:

- **Tham số pháp lý:** mức tham chiếu; phụ cấp làm đêm 30% và phần cộng thêm 20% khi làm thêm ban đêm; giới hạn giờ làm thêm; mức tiền ăn miễn thuế; khấu trừ 10% và ngưỡng 5 triệu; thuế 20% của cá nhân không cư trú; lương tối thiểu vùng 2027 (mục 12).
- **Vùng lương tối thiểu của từng đơn vị:** `md.org_unit` không có.
- **Lịch nghỉ lễ và công chuẩn tháng** của doanh nghiệp.
- **Vai trò "Trưởng phòng nhân sự":** mục 10.4 dùng làm người duyệt bảng lương, nhưng bảng vai trò mục 10.2 không có.

## 4. Hồ sơ và hợp đồng (`hr`)

Mục 5: bảng `employee, contract, dependent, timesheet, leave_request, pay_period, pay_component, payslip, payslip_line`.

| Mã | Yêu cầu | Nguồn |
|---|---|---|
| NS-1 | Hồ sơ nhân viên: ngày sinh, giấy tờ tùy thân, mã số thuế, số BHXH, ngày vào, ngày nghỉ, đơn vị, nhóm chi phí | Mục 4.4 bước 1, 5 |
| NS-2 | Hợp đồng: loại, thời hạn, lương thỏa thuận, các phụ cấp cố định, lương đóng bảo hiểm; đổi lương bằng phụ lục có ngày hiệu lực; mỗi ngày một nhân viên có tối đa một mức lương hiệu lực | Mục 4.4 bước 1, 5. Q-4 |
| NS-3 | Người phụ thuộc: quan hệ, mã số thuế hoặc giấy tờ, tháng bắt đầu, tháng kết thúc; tính giảm trừ đủ theo tháng | Mục 4.4 bước 1, 8; NĐ 253/2026 Điều 47, 48 |
| NS-4 | Tài khoản nhận lương: đổi phải để lại dấu vết; tính từ lúc lập phiếu chi, phiếu dùng số tài khoản đã chụp và kiểm lại khi duyệt, như tài khoản nhà cung cấp ([ADR 0036](../../adr/0036-phieu-chi-va-tai-khoan-ngan-hang-doi-tac.md)) | Checklist |
| NS-5 | Lương, giấy tờ, tài khoản của nhân viên là dữ liệu nhạy cảm: thiếu quyền thì không thấy ở API, thông báo thay đổi, nhật ký hay sự kiện | Mục 10.1. Q-5 |

## 5. Chấm công (`hr`)

| Mã | Yêu cầu | Nguồn |
|---|---|---|
| CC-1 | Ca làm việc: giờ vào, giờ ra, nghỉ giữa ca, số giờ chuẩn; ca đêm nhận ra được giờ trong khoảng 22:00–06:00 | Mục 4.4 bước 2 |
| CC-2 | Bảng công theo đơn vị và tháng: công thực tế, giờ tăng ca theo loại ngày, giờ làm đêm, ngày nghỉ theo loại; người khác người lập duyệt | Mục 4.4 bước 2, 5. Q-6 |
| CC-3 | Tăng ca tính riêng ngày thường, ngày nghỉ hằng tuần, ngày lễ | Mục 8. Q-8 |
| CC-4 | Nghỉ phép: đơn nghỉ theo loại, số dư phép năm | Mục 4.4 bước 2. Q-7 |
| CC-5 | Lương khoán lấy từ phiếu báo công đoạn đã duyệt, không nhập lại | Mục 4.4 bước 3, 8, cổng 2 |
| CC-6 | Giờ công trên bảng công và giờ công trên phiếu báo công đoạn là hai nguồn; hệ thống báo người lệch để kiểm, không chặn | Suy từ mục 4.3, 4.4 |

## 6. Tính lương (`hr`)

| Mã | Yêu cầu | Nguồn |
|---|---|---|
| TL-1 | Kỳ lương theo tháng; Gross = lương thời gian + lương sản phẩm + phụ cấp + tăng ca | Mục 8 |
| TL-2 | Lương thời gian = lương hợp đồng × công thực tế / công chuẩn; đổi lương giữa tháng thì tính từng đoạn | Mục 8. Q-9 |
| TL-3 | Khoản lương (`hr.pay_component`) do doanh nghiệp tự khai: loại thu nhập, khấu trừ hoặc chi phí doanh nghiệp; có công thức; có đóng bảo hiểm, chịu thuế hay không; tính theo thứ tự phụ thuộc, có vòng thì từ chối | Mục 8. Q-10 |
| TL-4 | Bảng lương là chứng từ có duyệt, nhãn `R10`; tính lại bao nhiêu lần cũng được khi còn nháp | Mục 5, 12. Q-11 |
| TL-5 | Phiếu lương giữ bản chụp tham số, công thức, hợp đồng và công đã dùng; tính lại tháng cũ ra đúng số cũ | Mục 8 |
| TL-6 | Tính lương chạy ở core-worker theo lô, không làm chậm màn hình nhập liệu | Mục 9 |
| TL-7 | Dữ liệu nguồn đổi sau khi tính (công, hợp đồng, người phụ thuộc, tiền khoán, tham số) thì không trình, không duyệt được cho tới khi tính lại | Cùng cách của ADR 0052 |
| TL-8 | Net không âm; khấu trừ vượt quá thu nhập thì báo lỗi theo từng người | Suy từ mục 8 |

### 6.1 Bảo hiểm và thuế

| Mã | Yêu cầu | Nguồn |
|---|---|---|
| BT-1 | Người lao động đóng 10,5%, doanh nghiệp đóng 21,5% và KPCĐ 2%; mỗi quỹ một dòng riêng, làm tròn VND từng dòng | Mục 8 |
| BT-2 | Trần lương đóng 20 lần mức tham chiếu, sàn bằng mức tham chiếu | Mục 8. Q-13 |
| BT-3 | Biểu 5 bậc, giảm trừ bản thân và người phụ thuộc theo ngày hiệu lực | Mục 8 |
| BT-4 | Cách khấu trừ theo loại hợp đồng: lũy tiến, 10%, hoặc không cư trú 20% | NĐ 253/2026 Điều 50, 64. Q-3 |
| BT-5 | Không viết cứng con số nào; thiếu tham số là lỗi, không có mặc định | [ADR 0006](../../adr/0006-tham-so-phap-ly-co-ngay-hieu-luc.md), [0027](../../adr/0027-tham-so-phap-ly-chi-ben-van-hanh-ghi.md) |
| BT-6 | Bảng kê giờ và tiền làm đêm, làm thêm giờ của từng người, để giải trình phần miễn thuế | NĐ 253/2026 Điều 26 khoản 1 |

## 7. Hạch toán và chi (`hr` → `acc`, `fin`)

| Mã | Yêu cầu | Nguồn |
|---|---|---|
| HT-1 | Bảng lương duyệt đủ cấp thì phát HR-PAY và HR-INS; `hr` không ghi sổ cái và không gọi `AccountingApi` | Mục 6, ADR 0003 |
| HT-2 | Lương công nhân trực tiếp vào 622 theo lệnh, quản lý xưởng vào 6271, bán hàng 6411, quản lý 6421; bảo hiểm phần doanh nghiệp đi theo lương | Mục 6, 7. Q-16, Q-17 |
| HT-3 | Chi lương, nộp bảo hiểm và KPCĐ, nộp thuế TNCN bằng phiếu chi có duyệt (FIN-SAL) | Mục 4.4 bước 5, 6. Q-21 |
| HT-4 | Người tính lương không duyệt chi lương | Mục 10.3 |
| HT-5 | Không chi quá số phải trả; mỗi người trên một bảng lương chỉ được chi một lần | Suy từ mục 4.4 |
| HT-6 | Bảng lương phải ghi sổ trước khi chạy giá thành và khóa kỳ của tháng đó | Mục 7. Q-19 |

Sự kiện (mục 6):

| Mã | Nghiệp vụ | Nợ | Có |
|---|---|---|---|
| HR-PAY | Lương phải trả | 622, 627, 641, 642 (622 theo lệnh) | 334 |
| HR-INS | Phần doanh nghiệp (21,5% và KPCĐ 2%) | 622, 627, 641, 642 | 3382, 3383, 3384, 3386 |
| HR-INS | Khấu trừ người lao động (10,5% và thuế TNCN) | 334 | 3383, 3384, 3386, 3335 |
| FIN-SAL | Chi lương, nộp bảo hiểm, nộp thuế | 334, 338x, 3335 | 111, 112 |

## 8. Yêu cầu chung và việc phải sửa ở phần đã có

| Mã | Yêu cầu | Nguồn |
|---|---|---|
| C-1 | `hr` không phụ thuộc `manufacturing`: `hr` khai cổng lấy tiền khoán, `manufacturing` cài | ADR 0054 |
| C-2 | Bảng lương, bảng công, hợp đồng, tạm ứng: người khác người lập duyệt | Mục 10, ADR 0022 |
| C-3 | Tiền VND scale 0, giờ và công scale 4, làm tròn qua `Amounts`; phân bổ phải hết, phần lẻ dồn vào dòng cuối | ADR 0015 |
| C-4 | Đã ghi sổ thì chỉ đảo | Nguyên tắc 5. Q-12 |

Việc phải sửa ở phần đã có:

- **Đặc tả mục 8 đang lệch luật ở phần tăng ca:** đặc tả chỉ miễn thuế phần trả cao hơn giờ bình thường. Nghị định 253/2026 (Điều 26) miễn cả khoản lương làm đêm và làm thêm giờ đúng quy định. Phải sửa mục 8 (md và docx), checklist và `.claude/rules/legal-params-payroll.md` sau khi chốt Q-8.
- **Một chứng từ phát hai sự kiện hạch toán.** Bút toán đầu tiên đang đặt chứng từ sang `POSTED` ([ADR 0033](../../adr/0033-bo-hach-toan-theo-su-kien.md)); bảng lương chỉ được `POSTED` khi cả HR-PAY và HR-INS đã ghi.
- **`fin.payment`** bắt buộc có nhà cung cấp; `finance` chưa phụ thuộc `hr`.
- **Chốt ngày của xưởng (`StockDateGuard`)** hiện chỉ có một nơi cài là giá thành (Q-18).
- **Báo cáo lưu chuyển tiền tệ:** 334 đã vào chỉ tiêu 03; 338 và 3335 vào "chi khác" (07). Cần xem tiền nộp bảo hiểm và thuế TNCN có đúng chỗ không **[CM]**.

## 9. Điểm cần chốt

Người dùng chốt cả 26 điểm theo cột "Đề xuất" ngày 2026-12-24. Phần chi tiết nằm ở ADR 0056–0059 và [bản thiết kế](thiet-ke.md).

### 9.1 Phạm vi

| Mã | Điểm | Các hướng | Đề xuất |
|---|---|---|---|
| Q-1 | **Giao diện** | (a) GĐ 4 chỉ có API. (b) Làm màn hình cùng lúc | **(a)**, khớp với quyết định để giao diện sau GĐ 5 |
| Q-2 | **Kết nối bên ngoài** | README của GĐ 4 nhắc BHXH, ngân hàng, máy chấm công. (a) Chỉ nạp và xuất tệp. (b) Kết nối qua gateway ngay | **(a)**: nạp bảng công từ Excel, xuất danh sách chi lương, bảng bảo hiểm và bảng thuế ra Excel. Chưa theo mẫu nộp điện tử của cơ quan BHXH, thuế hay của từng ngân hàng. Kết nối để GĐ 5 |
| Q-3 | **Loại lao động được tính** **[CM]** | (a) Chỉ hợp đồng từ 3 tháng, cư trú. (b) Thêm hợp đồng dưới 3 tháng hoặc không hợp đồng, và cá nhân không cư trú | **(b)**: mỗi hợp đồng chọn cách khấu trừ thuế (lũy tiến, 10%, 20%) và các quỹ phải đóng. Người có cam kết thu nhập thấp thì không khấu trừ 10%. Các phần ở cuối mục 2 không làm |

### 9.2 Hồ sơ và chấm công

| Mã | Điểm | Các hướng | Đề xuất |
|---|---|---|---|
| Q-4 | **Hợp đồng có duyệt không** | Mục 5 xếp hợp đồng là chứng từ. (a) Chứng từ có số, người khác duyệt, dừng ở "đã duyệt"; tăng lương là một phụ lục cũng phải duyệt. (b) Sửa thẳng, chỉ ghi nhật ký | **ADR. (a)**: lương là tiền, nên người nhập không tự quyết. Nhãn `R10` |
| Q-5 | **Bảo vệ dữ liệu cá nhân** **[CM]** | Nhật ký thay đổi hiện chép nguyên giá trị cũ và mới, kể cả lương và số tài khoản | **ADR.** Giấy tờ, tài khoản, lương nằm ở bảng riêng với ba quyền đọc riêng, đều nhạy cảm và cần đăng nhập hai lớp khi ghi. Nhật ký chỉ ghi "đã đổi", không ghi giá trị; giá trị lương cũ vẫn còn ở hợp đồng cũ. Sự kiện hạch toán chỉ mang số tổng, không có tên hay lương từng người |
| Q-6 | **Mức chi tiết của bảng công** | (a) Giờ vào, ra từng lượt, hệ thống tự tính công. (b) Mỗi người mỗi ngày một dòng: ca, công, giờ tăng ca, giờ đêm, loại nghỉ; nhập tay hoặc nạp Excel. (c) Chỉ số tổng tháng | **(b)**. Đủ để tính đúng loại ngày và lập bảng kê BT-6. (a) làm cùng máy chấm công ở GĐ 5. Mỗi đơn vị mỗi tháng một bảng công, là chứng từ |
| Q-7 | **Nghỉ phép** **[CM]** | Hệ thống tự cấp phép năm theo thâm niên, hay nhân sự nhập số ngày; nhân viên không có tài khoản thì ai lập đơn | Nhân sự nhập số ngày được hưởng mỗi năm; hệ thống trừ dần và chặn nghỉ quá số dư. Quản lý hoặc nhân sự lập đơn thay, người khác duyệt. Năm loại: phép năm, việc riêng có lương, không lương, chế độ BHXH, ngày lễ. Tiền phép chưa nghỉ là một khoản lương nhập tay |
| Q-8 | **Tăng ca, làm đêm và thuế** **[CM]**, **lệch đặc tả** | (a) Theo đặc tả: chỉ miễn thuế phần trả cao hơn. (b) Theo NĐ 253/2026: miễn cả khoản lương làm đêm, làm thêm nếu đúng quy định; phần trả cao hơn mức luật định hoặc vượt giới hạn giờ thì chịu thuế | **(b), sửa đặc tả.** Làm đêm cộng 30%; làm thêm ban đêm cộng thêm 20% đơn giá ban ngày của ngày đó, ra 200% hoặc 210% ngày thường, 270% ngày nghỉ, 390% ngày lễ. Giờ vượt giới hạn tháng hoặc năm vẫn trả đủ, hệ thống cảnh báo và tính thuế phần đó. Không có đơn tăng ca riêng: giờ tăng ca duyệt cùng bảng công |
| Q-9 | **Công chuẩn của tháng** | (a) Số ngày làm việc thật của tháng theo lịch. (b) Số cố định, thường là 26 | Doanh nghiệp chọn một trong hai, mặc định **(a)**. Lịch nghỉ lễ do doanh nghiệp nhập mỗi năm. Ngày lễ, phép năm, việc riêng có lương tính là công được trả |

### 9.3 Tính lương

| Mã | Điểm | Các hướng | Đề xuất |
|---|---|---|---|
| Q-10 | **Công thức khoản lương viết thế nào** | Đặc tả nói "viết bằng biểu thức". (a) Dùng một ngôn ngữ biểu thức có sẵn (SpEL…). (b) Vài kiểu tính cố định, chọn từ danh sách. (c) Biểu thức hẹp do hệ thống tự đọc: `+ − × ÷`, ngoặc, `min`, `max`, `nếu`, tên khoản lương khác và danh sách biến cho sẵn | **ADR. (c)**: đủ cho phụ cấp, chuyên cần, thưởng doanh số mà không chạy được mã lạ. Công thức có phiên bản theo ngày hiệu lực và chạy thử được trước khi dùng. Bảo hiểm và thuế do hệ thống tính, không cho sửa công thức |
| Q-11 | **Một bảng lương gồm những ai, tính ở đâu** | (a) Mỗi pháp nhân mỗi tháng một bảng. (b) Mỗi đơn vị một bảng | **ADR. (a)**: thuế và bảo hiểm tính theo pháp nhân, và mục 10.4 duyệt theo kỳ lương. Tính ở worker qua hàng đợi outbox như MRP. Bắt buộc có luồng duyệt đã cấu hình; luồng mẫu: Trưởng phòng nhân sự rồi Giám đốc |
| Q-12 | **Sửa bảng lương đã ghi sổ** | (a) Phiếu đảo. (b) Truy lĩnh, truy thu ở tháng sau | Cả hai: chưa chi đồng nào thì đảo cả bảng rồi lập lại; đã chi thì đưa phần lệch vào tháng sau thành khoản truy lĩnh hoặc truy thu. Mỗi tháng một bảng còn hiệu lực; thưởng Tết nằm trong bảng của tháng trả thưởng |
| Q-13 | **Lương đóng bảo hiểm** **[CM]** | Đóng trên lương thực nhận, hay trên lương hợp đồng cộng phụ cấp cố định; BHTN dùng chung trần với BHXH hay trần riêng 20 lần lương tối thiểu vùng; nghỉ không lương từ 14 ngày | Đóng trên lương hợp đồng cộng các phụ cấp đánh dấu "có đóng", không đổi theo công. **Trần BHTN tách riêng**, sửa đặc tả mục 8. Nghỉ không lương từ 14 ngày làm việc trở lên thì mặc định không đóng tháng đó, nhân sự đổi được cho từng người. Vùng lương tối thiểu khai theo đơn vị, có ngày hiệu lực |
| Q-14 | **Thuế tính theo tháng nào** **[CM]** | Luật tính thuế theo lúc **trả** lương. Lương tháng 12 trả vào tháng 1 thuộc năm thuế sau | Bảng lương có ngày trả dự kiến. Bảo hiểm theo tháng lương; giảm trừ và biểu thuế theo tháng trả. Phiếu chi có ngày ở tháng khác thì bị từ chối, phải tính lại bảng lương |
| Q-15 | **Khoản miễn thuế có mức trần** **[CM]** | Tiền ăn giữa ca trả bằng tiền chỉ miễn tới 1,2 triệu mỗi tháng (từ 01/7/2026); khoán điện thoại, trang phục, công tác phí có mức riêng | Mỗi khoản lương chọn một trong ba: chịu thuế, miễn thuế, miễn tới một mức. Mức lấy từ tham số pháp lý hoặc do doanh nghiệp nhập theo quy chế của mình |
| Q-26 | **Lương khoán làm thêm giờ và lương tối thiểu** **[CM]** | Phiếu báo công đoạn không phân biệt hàng làm trong giờ và ngoài giờ. (a) Thêm cột vào phiếu báo. (b) Tính phần cộng thêm theo tiền khoán bình quân một giờ của người đó | **(b)**: tiền khoán bình quân giờ × giờ làm thêm × (tỷ lệ − 100%), không phải sửa GĐ 3. Lương của người làm đủ công thấp hơn lương tối thiểu vùng thì cảnh báo, phần bù là một khoản lương do nhân sự nhập |

### 9.4 Hạch toán, chi lương, cuối kỳ

| Mã | Điểm | Các hướng | Đề xuất |
|---|---|---|---|
| Q-16 | **622 ghi theo lệnh tới đâu** **[CM]** | (a) Lương khoán ghi đích danh lệnh; phần còn lại (lương thời gian, phụ cấp, tăng ca, bảo hiểm của công nhân trực tiếp) ghi theo phân xưởng, giá thành chia theo tiêu thức. (b) Bảng lương tự chia hết 622 cho các lệnh. (c) Tất cả ghi theo phân xưởng như GĐ 3 | **ADR. (a)**: đúng mục 7, và chỉ một nơi biết chia chi phí là giá thành |
| Q-17 | **Tài khoản chi phí của từng người** | (a) Theo đơn vị. (b) Theo nhân viên. (c) Khai ở khoản lương như mục 8 (`gl_account`) | Nhân viên có nhóm chi phí: trực tiếp sản xuất (622), quản lý xưởng (6271), bán hàng (6411), quản lý (6421). Khoản lương nào khai tài khoản riêng thì dùng tài khoản đó, ví dụ thưởng chi từ quỹ 3531. Lương khoán luôn vào 622 |
| Q-18 | **Phiếu báo công đoạn về sau khi bảng lương đã duyệt** | (a) Chặn: tháng đã duyệt bảng lương thì không ghi thêm hay đảo phiếu báo của tháng đó. (b) Đẩy vào tháng sau | **(a)**, dùng lại cơ chế chốt ngày của giá thành. Muốn sửa thì đảo bảng lương trước |
| Q-19 | **Thứ tự cuối tháng** | Lương vào sổ sau khi đã chốt giá thành thì 622 của tháng còn số dư | Bút toán lương ghi ngày cuối tháng lương. Thứ tự: bảng công → bảng lương → giá thành → kết chuyển → khóa kỳ. Tháng còn bảng lương chưa ghi sổ thì không chạy giá thành và không khóa kỳ được. Tháng chưa lập bảng lương thì chỉ cảnh báo, để doanh nghiệp không dùng phân hệ lương vẫn làm như GĐ 3 |
| Q-20 | **Sổ cái theo dõi 334 theo từng nhân viên không** | (a) Chỉ số tổng, chi tiết ở `hr`. (b) Thêm đối tượng "nhân viên" vào sổ cái | **ADR. (a)**: người đọc được sổ cái sẽ không đọc được lương từng người. Có báo cáo đối chiếu 334, 338x, 3335 với các bảng lương |
| Q-21 | **Chi lương bằng chứng từ nào** | (a) Mở rộng phiếu chi `fin.payment` thêm loại: nhà cung cấp, lương, bảo hiểm, thuế. (b) Chứng từ mới ở `finance` | **ADR. (a)**: dùng lại quỹ, duyệt, đăng nhập hai lớp và đối chiếu sao kê. `finance` đọc `HrApi` để lấy số phải chi; mã sự kiện vẫn là FIN-SAL. Một bảng lương chi được nhiều lần theo quỹ (chuyển khoản, tiền mặt), mỗi người một lần. Phiếu chi chỉ hiện tổng và số người; danh sách chi tiết xuất Excel cần quyền xem lương |
| Q-22 | **Tạm ứng lương** | (a) Lập đợt tạm ứng ở `hr`, chi qua `finance` ghi Nợ 334, bảng lương tự trừ. (b) Kế toán nhập số trừ tay | **(a)**. Tạm ứng công tác (141) không làm ở GĐ 4: trừ vào lương thì nhập thành khoản khấu trừ |
| Q-23 | **Quyết toán thuế năm** **[CM]** | (a) Làm đủ, kể cả tờ khai. (b) Bảng tổng hợp năm theo từng người: thu nhập, bảo hiểm, giảm trừ, thuế đã khấu trừ, thuế phải nộp cả năm. (c) Không làm | **(b)**, xuất Excel; phần thu thêm hoặc trả lại đưa vào bảng lương tháng sau |
| Q-24 | **Phiếu lương cho người lao động** | Nhân viên không có tài khoản đăng nhập (ADR 0054) | Xuất PDF từng người, nhân sự gửi. Tự xem trên mạng để sau GĐ 5 |

### 9.5 Vai trò và đầu kỳ

| Mã | Điểm | Các hướng | Đề xuất |
|---|---|---|---|
| Q-25 | **Vai trò, tách nhiệm, dữ liệu đầu kỳ** | Thiếu vai trò Trưởng phòng nhân sự; chưa có cặp tách nhiệm cho tài khoản nhận lương; mục 11.1 không nói cách duyệt hợp đồng đầu kỳ | Thêm vai trò "Trưởng phòng nhân sự" (sửa mục 10.2). Thêm cặp "sửa tài khoản nhận lương" đối với "duyệt chi" (sửa mục 10.3). Mẫu nhập: hồ sơ mở rộng, hợp đồng, người phụ thuộc, số dư phép, thu nhập và thuế lũy kế; hợp đồng nhập vào ở dạng nháp và duyệt được nhiều bản một lần |

## 10. Quyền dự kiến

Danh sách chốt trong thiết kế; mã theo `<module>.<chức năng>:<hành động>` (ADR 0020). Dấu * là quyền nhạy cảm.

- `hr.employee:read|create|update` (đã có), `hr.employee-private:read|update`*, `hr.employee-bank-account:read|update`*, `hr.contract:read|create|approve`*, `hr.dependent:read|update`.
- `hr.timesheet:read|create|approve`, `hr.leave:read|create|approve`, `hr.setting:read|update` (ca, lịch nghỉ, công chuẩn, vùng).
- `hr.pay-component:read|create|update`, `hr.payroll:read|create|update|approve|export`*, `hr.salary-advance:read|create|approve`*, `hr.salary:read`* (đã có).
- Chi lương dùng `finance.payment:*` đã có; duyệt vẫn cần đăng nhập hai lớp.

## 11. Dự kiến ADR và thứ tự làm

| ADR | Điểm |
|---|---|
| 0056 Hợp đồng lao động và dữ liệu cá nhân của nhân viên | Q-4, Q-5, Q-20 |
| 0057 Khoản lương có công thức | Q-10, Q-15 |
| 0058 Bảng lương theo tháng: cách chạy, hạch toán, chốt tháng | Q-11, Q-12, Q-14, Q-16 đến Q-19 |
| 0059 Chi lương, nộp bảo hiểm và thuế | Q-21, Q-22 |
| Không cần ADR, ghi ở thiết kế và đặc tả | Q-1 đến Q-3, Q-6 đến Q-9, Q-13, Q-23 đến Q-26 |

Thứ tự gợi ý để thiết kế chia lát:

1. Nền: tham số pháp lý còn thiếu, hồ sơ mở rộng, dữ liệu cá nhân, hợp đồng, người phụ thuộc, tài khoản nhận lương, vai trò mới.
2. Ca, lịch nghỉ, bảng công, nghỉ phép.
3. Khoản lương và bộ tính công thức; bộ tính bảo hiểm và thuế.
4. Bảng lương: tiền khoán từ xưởng, chạy ở worker, duyệt, phiếu lương, bản chụp.
5. HR-PAY, HR-INS, 622 theo lệnh, chốt tháng, điều kiện khóa kỳ, đảo.
6. Tạm ứng, chi lương, nộp bảo hiểm và thuế, đối chiếu.
7. Dữ liệu đầu kỳ, bảng tổng hợp thuế năm, test cổng.

## 12. Căn cứ pháp lý đã tra

Tra ngày 2026-12-24, tra lại cùng ngày trước khi nạp vào `plt.legal_param` ở lát 0. **Chỉ Nghị định 253/2026 được đọc từ Công báo.** Luật Việc làm 2025 đọc toàn văn trên cổng chính phủ. Các dòng còn lại chưa thấy văn bản gốc: số đã nạp để làm tiếp, kế toán phải đối chiếu trước khi chạy lương thật. Số nào sai thì bên vận hành thêm dòng mới, không sửa migration.

| Nội dung | Giá trị | Căn cứ | Mức chắc chắn |
|---|---|---|---|
| Làm đêm, làm thêm giờ, phép chưa nghỉ | Miễn thuế nếu đúng quy định về lao động; phần vượt mức chịu thuế; phải có bảng kê | NĐ 253/2026/NĐ-CP, Điều 26 | [Văn bản gốc](https://congbaocdn.chinhphu.vn/180507251028987904/2026/7/16/469959-1784171413_v1_1784174315_signed.pdf) |
| Tiền ăn giữa ca trả bằng tiền | Miễn tới 1.200.000 mỗi người mỗi tháng, từ 01/7/2026 | NĐ 253/2026, Điều 8 khoản 2 điểm g, Điều 69 | Văn bản gốc |
| Không hợp đồng hoặc hợp đồng dưới 3 tháng | Khấu trừ 10% khi trả từ 5.000.000 mỗi lần; có cam kết thì không khấu trừ | NĐ 253/2026, Điều 50 khoản 2 | Văn bản gốc |
| Cá nhân không cư trú | 20% thu nhập chịu thuế, không giảm trừ | NĐ 253/2026, Điều 64 | Văn bản gốc |
| Lúc tính thu nhập | Lúc trả lương | NĐ 253/2026, Điều 46 khoản 3 | Văn bản gốc |
| Người phụ thuộc | Tính đủ theo tháng, kể từ khi đăng ký; đăng ký trước 31/12 | NĐ 253/2026, Điều 48 | Văn bản gốc |
| Bảo hiểm hưu trí bổ sung, tự nguyện, nhân thọ | Giảm trừ tổng cộng tối đa 3.000.000 mỗi tháng | NĐ 253/2026, Điều 46 khoản 2 | Văn bản gốc |
| Y tế 23 triệu, giáo dục 24 triệu mỗi năm | Chỉ khi cá nhân tự quyết toán, nên không vào bảng lương | NĐ 253/2026, Điều 49, 51 | Văn bản gốc |
| Mức tham chiếu | 2.340.000; từ 01/7/2026 là 2.530.000. Trần 46.800.000 rồi 50.600.000 | NĐ 161/2026/NĐ-CP; Luật BHXH 2024, Điều 141 khoản 13 | [Bài của cổng chính phủ](https://xaydungchinhsach.chinhphu.vn/tu-01-7-chinh-phu-tang-luong-co-so-119260517100243881.htm) cho hai mức lương cơ sở; việc mức tham chiếu bằng lương cơ sở chỉ có [bài báo](https://luatvietnam.vn/bao-hiem/muc-tham-chieu-dong-bhxh-la-gi-563-98687-article.html) |
| Trần BHTN | 20 lần lương tối thiểu tháng theo vùng; vùng I là 106.200.000 | Luật Việc làm 74/2025/QH15, Điều 34 khoản 2 | [Toàn văn trên cổng chính phủ](https://xaydungchinhsach.chinhphu.vn/toan-van-luat-viec-lam-119250711173403835.htm) |
| Lương tối thiểu vùng từ 01/01/2027 | 5.700.000 / 5.080.000 / 4.450.000 / 4.040.000; một số địa bàn đổi vùng | NĐ 399/2026/NĐ-CP, Điều 3 | Chỉ có báo chí: [LuatVietnam](https://luatvietnam.vn/tin-van-ban-moi/da-co-nghi-dinh-399-2026-nd-cp-quy-dinh-muc-luong-toi-thieu-ap-dung-tu-nam-2027-186-115035-article.html), [VTV](https://vtv.vn/chot-tang-luong-toi-thieu-vung-tu-1-1-2027-cao-nhat-57-trieu-dong-thang-100261103140409761.htm) |
| Nghỉ không lương từ 14 ngày làm việc | Không đóng BHXH, BHTN tháng đó, trừ khi có thỏa thuận | Luật BHXH 2024, Điều 33; Luật Việc làm 2025, Điều 33 khoản 4 | Phần BHTN: toàn văn trên cổng chính phủ (dòng trên). Phần BHXH: [trang luật](https://luatvietnam.vn/lao-dong-tien-luong/nguoi-lao-dong-nghi-tu-14-ngay-tro-len-trong-thang-562-25394-article.html), chưa đọc văn bản gốc |
| Làm đêm và làm thêm ban đêm | Cộng 30%, cộng thêm 20% | Bộ luật Lao động 2019, Điều 98 | [Toàn văn điều luật ở trang bên thứ ba](https://hethongphapluat.com/bo-luat-lao-dong-2019/dieu-98). Các mức 200%, 210%, 270%, 390% khớp cách tính của NĐ 145/2020 trên trang luật, chưa đọc văn bản gốc và nghị định này đã được sửa đổi |
| Giới hạn làm thêm | 40 giờ mỗi tháng; 200 hoặc 300 giờ mỗi năm | Bộ luật Lao động 2019, Điều 107 | [Toàn văn điều luật ở trang bên thứ ba](https://hethongphapluat.com/bo-luat-lao-dong-2019/dieu-107). Mức 60 giờ mỗi tháng của Nghị quyết 17/2022/UBTVQH15 được các nguồn nói là đã hết hiệu lực; cần kế toán xác nhận |
| Bảo vệ dữ liệu cá nhân | Yêu cầu đối với dữ liệu người lao động | Luật Bảo vệ dữ liệu cá nhân 2025 | Chưa đọc |

Cách suy ra bốn mức ban đêm: tỷ lệ làm thêm + 30% + 20% × đơn giá ban ngày của ngày đó. Ngày thường chưa làm thêm ban ngày: 150 + 30 + 20 × 100% = 200%; đã làm thêm ban ngày: 150 + 30 + 20 × 150% = 210%; ngày nghỉ: 200 + 30 + 20 × 200% = 270%; ngày lễ: 300 + 30 + 20 × 300% = 390%.
