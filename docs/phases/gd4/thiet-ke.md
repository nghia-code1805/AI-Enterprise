# GĐ 4 · Bản thiết kế: Nhân sự – tiền lương

- **Trạng thái:** Đã duyệt (2026-12-24): người dùng duyệt cả 19 quyết định `TK-1`…`TK-19` ở mục 12. Tài liệu 3/4 của GĐ 4; [bộ số liệu cổng](data/README.md) đã có. Tiến độ ở [README](README.md).
- **Đầu vào:** [bản yêu cầu](yeu-cau.md) (mã `NS-`, `CC-`, `TL-`, `BT-`, `HT-`, `C-`, `Q-`), [ADR 0056](../../adr/0056-hop-dong-lao-dong-va-du-lieu-ca-nhan.md) (hợp đồng, dữ liệu cá nhân), [ADR 0057](../../adr/0057-khoan-luong-co-cong-thuc.md) (khoản lương), [ADR 0058](../../adr/0058-bang-luong-theo-thang.md) (bảng lương), [ADR 0059](../../adr/0059-chi-luong-nop-bao-hiem-va-thue.md) (chi lương).
- **Cách đọc:** mục 1–2 là khung chung; mục 3–8 từng phần, mục 6 (cách tính) là phần khó nhất; mục 11 chia lát; mục 12 là các quyết định cần duyệt. Tên bảng và lớp mới thêm vào [`docs/thuat-ngu.md`](../../thuat-ngu.md) ở lát tương ứng.

## 1. Module và phụ thuộc

| Module | Làm chủ ở GĐ 4 | `allowedDependencies` |
|---|---|---|
| `hr` | Hồ sơ, hợp đồng, công, nghỉ phép, khoản lương, bảng lương, tạm ứng, đợt chi, số phải nộp | không đổi: `platform`, `platform :: kernel`, `masterdata` |
| `manufacturing` | Cài cổng `PieceworkSource`; hỏi `HrApi` trước khi ghi sổ phiếu báo | không đổi (đã có `hr`) |
| `finance` | Bốn loại phiếu chi mới, FIN-SAL | thêm `hr` |
| `accounting` | Bốn loại sự kiện lương, đối chiếu lương – sổ cái, điều kiện giá thành và khóa kỳ | thêm `hr` (gói gốc, chỉ đọc số tổng) |
| `platform` | `@AuditRedacted`, đơn vị tham số `HOURS`, `DAYS`, vai trò, luồng, cặp tách nhiệm | không đổi |

```text
accounting ─► manufacturing ─► hr ─► masterdata ─► platform
accounting, finance ─────────► hr
```

`hr` không khai `manufacturing`, `finance` hay `accounting`.

**`HrApi` thêm:**

| Hàm | Ai gọi | Việc |
|---|---|---|
| `requirePieceworkOpen(ngày, nhân viên)` | `manufacturing` | Từ chối khi tháng đã chốt lương (mục 7.4) |
| `salaryPayable(loại, id)` | `finance` | Đợt chi hoặc tạm ứng: tổng, số người, cách trả, pháp nhân, tháng trả, số tài khoản mới đổi |
| `claimPayable`, `settlePayable`, `releasePayable` | `finance` | Giữ chỗ lúc trình phiếu chi, đánh dấu đã chi lúc duyệt đủ cấp, nhả khi trả về nháp |
| `contributionsDue(pháp nhân, tháng)`, `settleContributions(…)` | `finance` | Số còn phải nộp từng loại; ghi nhận đã nộp |
| `payrollMonth(tháng)` | `accounting` | Các bảng lương chưa ghi sổ; pháp nhân có người hưởng lương mà chưa có bảng |
| `payrollBalances(ngày)` | `accounting` | Số còn phải trả theo từng loại, để đối chiếu |

Mọi hàm chỉ trả số tổng, không trả tên hay lương từng người.

## 2. Quy ước dùng chung

1. **Trạng thái cuối của chứng từ:** hợp đồng, đơn nghỉ, tạm ứng dừng ở `APPROVED`. Bảng công `POSTED` ngay trong lần duyệt cấp cuối, không bút toán. Bảng lương `POSTED` khi đủ hai bút toán.
2. **Số lẻ:** công, giờ scale 4; tiền VND. Mỗi dòng phiếu lương làm tròn VND một lần ở cuối phép tính của nó. Đơn giá giờ giữ đủ số lẻ trong phép tính, không làm tròn riêng.
3. **Tham số pháp lý** tra qua `PlatformApi.legalParam`; thiếu là lỗi của bảng lương. Bảo hiểm, lương tối thiểu, làm thêm, làm đêm tra theo ngày cuối tháng lương; thuế, giảm trừ, mức miễn thuế tra theo ngày trả dự kiến.
4. **Khóa**, theo thứ tự cố định:
   - khóa advisory "chốt giá thành" (chia sẻ, qua `StockDateGuard`);
   - khóa advisory "tháng lương" theo tenant và tháng: chia sẻ khi ghi sổ phiếu báo và bảng công, độc quyền khi duyệt cấp cuối hoặc đảo bảng lương;
   - dòng đầu bảng lương, đợt chi, tạm ứng `FOR UPDATE`, theo id tăng dần.
5. **Ghi hàng loạt** (phiếu lương, dòng phiếu lương, dòng chi phí) bằng JDBC ở worker; thực thể chỉ đọc. Đầu bảng lương là thực thể, khóa rồi tăng `version` để `ETag` đổi.
6. **Mã lỗi:** `HrErrorCode` (`MEP-HR-*`), `FinanceErrorCode`, `AccountingErrorCode`.
7. **Phạm vi đơn vị:** bảng công và đơn nghỉ kiểm `MasterDataApi.requireWriteScope` theo đơn vị. Hợp đồng, bảng lương, tạm ứng, đợt chi kiểm theo pháp nhân.

## 3. Hồ sơ và hợp đồng

| Bảng | Cột chính | Ghi chú |
|---|---|---|
| `hr.employee` | thêm `hire_date`, `leave_date`, `cost_group` | `cost_group`: `DIRECT_LABOR` (622), `WORKSHOP` (6271), `SALES` (6411), `ADMIN` (6421) |
| `hr.employee_private` | ngày sinh, số giấy tờ, ngày và nơi cấp, mã số thuế, số BHXH, địa chỉ, điện thoại | Một – một; `@AuditTrail` với `@AuditRedacted` |
| `hr.employee_bank_account` | ngân hàng, số tài khoản, chủ tài khoản, `details_changed_at` | Mỗi người tối đa một tài khoản đang dùng |
| `hr.dependent` | họ tên, quan hệ, mã số thuế hoặc giấy tờ, `from_month`, `to_month` | Một người (trùng mã số thuế hoặc giấy tờ) chỉ được giảm trừ một lần mỗi tháng, kể cả ở cùng một nhân viên |
| `hr.contract` | nhân viên, pháp nhân, `kind` (`NEW`, `AMENDMENT`), `base_contract_id`, loại hợp đồng, `effective_from`, `end_date`, `wage_type`, `wage`, `tax_method`, ba cờ quỹ bảo hiểm | Chứng từ (ADR 0056) |
| `hr.contract_component` | khoản lương, số tiền | Phụ cấp cố định của hợp đồng (lát 2) |

- `wage_type`: `TIME` (lương thời gian), `PIECEWORK` (chỉ tiền khoán; ngày lễ, phép trả theo lương hợp đồng), `MIXED` (cả hai).
- `tax_method`: `PROGRESSIVE` (lũy tiến), `FLAT` (10%), `FLAT_COMMITTED` (có cam kết, không khấu trừ), `NON_RESIDENT` (20%). `FLAT*` chỉ cho hợp đồng dưới 3 tháng hoặc không hợp đồng lao động.
- Một nhân viên trong một tháng chỉ thuộc một pháp nhân (TK-3).
- Lương hợp đồng thấp hơn lương tối thiểu vùng thì cảnh báo lúc trình, không chặn. Làm ở lát 1, vì cần `hr.wage_region`.
- `POST /api/contracts/submit-batch` và `…/approve-batch`: tối đa 200 hợp đồng trong một transaction, một bản hỏng là hỏng cả lần; người duyệt vẫn phải khác người lập.
- Thời hạn nghỉ việc: `leave_date` đặt khi chấm dứt; hợp đồng không tính sau ngày đó. Người đã có hợp đồng được duyệt thì phải có `leave_date` mới chuyển sang đã nghỉ.
- Phụ lục trỏ hợp đồng gốc (không trỏ phụ lục khác), hiệu lực sau ngày của gốc, và nối vào đúng hợp đồng đang hiệu lực; gia hạn bắt đầu ngay sau ngày kết thúc cũng là phụ lục.

API: `/api/employees` (có sẵn), `/api/employees/{id}/private`, `…/bank-accounts`, `…/dependents`, `/api/contracts` (`GET …/effective?employeeId=&date=` trả bản hiệu lực ở một ngày).

## 4. Lịch, công, nghỉ phép

| Bảng | Nội dung |
|---|---|
| `hr.payroll_setting` | Một dòng mỗi tenant: ngày nghỉ hằng tuần, giờ chuẩn mỗi ngày (8), cách lấy công chuẩn (`CALENDAR` hoặc số cố định), dùng tỷ lệ TNLĐ giảm hay không, đã đăng ký giới hạn 300 giờ hay chưa |
| `hr.holiday` | Ngày lễ hưởng lương, doanh nghiệp nhập mỗi năm |
| `hr.wage_region` | Vùng lương tối thiểu của đơn vị theo ngày hiệu lực; đơn vị không khai thì lấy của cấp trên |
| `hr.shift` | Giờ vào, giờ ra, nghỉ giữa ca, giờ chuẩn; có thể qua nửa đêm |
| `hr.timesheet`, `hr.timesheet_line` | Bảng công (`TIMESHEET`, `BCC-…`, `R10`, `FULL`): đơn vị và tháng |
| `hr.leave_entitlement` | Số ngày phép năm của từng người, gồm phần đã nghỉ trước khi dùng MEP |
| `hr.leave_request` | Đơn nghỉ (`LEAVE_REQUEST`, `DNP-…`, `R5`, `CREATOR`): loại, từ ngày, đến ngày, số ngày |

**Dòng bảng công** (mỗi người mỗi ngày một dòng): ca, `work_hours` (giờ thường), `night_hours` (phần giờ thường làm ban đêm), `overtime_day_hours`, `overtime_night_hours`, `leave_type`, `leave_days`.

- Loại ngày (thường, nghỉ hằng tuần, lễ) do hệ thống suy từ lịch. Ngày nghỉ hằng tuần và ngày lễ: mọi giờ làm nằm ở cột làm thêm.
- `leave_type`: `ANNUAL` (phép năm), `PERSONAL` (việc riêng có lương), `UNPAID`, `SOCIAL_INSURANCE` (chế độ BHXH trả), `HOLIDAY`. Bốn loại đầu phải có đơn nghỉ đã duyệt phủ ngày đó.
- `POST …/prefill` điền sẵn cả tháng từ lịch, ca mặc định, ngày lễ và đơn nghỉ; người lập sửa phần khác. Mẫu nhập `TIMESHEET` cho tệp Excel.
- Mỗi người mỗi ngày chỉ nằm trên một bảng công còn hiệu lực; kiểm lúc duyệt dưới khóa tháng lương.
- Sai thì đảo rồi lập lại, như phiếu báo công đoạn. Không đảo được khi bảng lương của tháng đã duyệt.
- `GET …/{id}/checks`: người thiếu ngày công, người vượt giới hạn làm thêm của tháng và của năm. Người lệch giờ so với phiếu báo công đoạn (CC-6) làm ở lát 3.

**Khi cài đặt (lát 1):**

- Khóa dòng nhân viên theo thứ tự id rồi mới khóa chứng từ, thay cho "khóa tháng lương" (khóa đó có cùng bảng lương). Việc chặn đảo khi bảng lương đã duyệt cũng đi cùng bảng lương.
- Mỗi đơn vị mỗi tháng một bảng công còn hiệu lực. Nhân viên phải thuộc đơn vị của bảng công hoặc đơn vị bên dưới.
- Dòng phải khớp đúng loại và số ngày của đơn nghỉ đã duyệt; đơn cho nghỉ mà bảng công ghi đi làm cũng bị từ chối.
- Loại ngày lưu trên dòng. Lịch đổi sau khi lưu thì trình và duyệt bị từ chối; trả về nháp, lưu lại.
- Hủy đơn nghỉ là lập đơn hủy, có duyệt. Đơn (hay đơn hủy) có ngày đã nằm trên bảng công đã duyệt thì phải đảo bảng công trước.
- Đơn phép năm không vắt qua hai năm. Duyệt phiếu đảo bảng công đòi đăng nhập hai lớp; duyệt đơn hủy nghỉ thì không.
- Mẫu nhập `TIMESHEET` ghi vào bảng công nháp của đơn vị và tháng, nhiều tệp cộng dồn, dòng trùng người và ngày thì tệp sau thay tệp trước.
- `GET /api/contracts/{id}/warnings` báo lương dưới mức tối thiểu của vùng gần nhất trên cây đơn vị, hoặc chưa khai vùng. Chỉ cảnh báo; cần cả `hr.contract:read` và `hr.salary:read`; không áp cho hợp đồng dịch vụ.
- Mẫu nhập số ngày phép năm: `LEAVE_ENTITLEMENT`, làm ở lát 6 (mục 10).

## 5. Khoản lương

| Bảng | Cột chính |
|---|---|
| `hr.pay_component` | `code` (`[A-Z][A-Z0-9_]*`), tên, `kind` (`EARNING`, `DEDUCTION`, `EMPLOYER_COST`), `applies_to` (`ALL`, `CONTRACT`, `INPUT`), thứ tự in |
| `hr.pay_component_version` | `effective_from`, `status`, `formula`, `tax_treatment` (`TAXABLE`, `EXEMPT`, `EXEMPT_UP_TO`), `exempt_param` hoặc `exempt_amount`, `insurable`, `overtime_base`, `account_code` |

- `applies_to`: `ALL` là mọi người; `CONTRACT` là người có khoản đó trên hợp đồng; `INPUT` là người được nhập số trong tháng. Biến `AMOUNT` là số trên hợp đồng hoặc số nhập.
- `account_code` với `EARNING` là tài khoản Nợ thay cho nhóm chi phí (ví dụ 3531); với `DEDUCTION`, `EMPLOYER_COST` là tài khoản Có, bắt buộc.
- Biến: `AMOUNT`, `CONTRACT_WAGE`, `STANDARD_DAYS`, `WORKED_DAYS`, `PAID_DAYS`, `UNPAID_DAYS`, `OVERTIME_HOURS`, `NIGHT_HOURS`, `SENIORITY_MONTHS`, `DEPENDENTS`. Khoản hệ thống đọc được bằng mã.
- `POST /api/pay-components/formula-check`: kiểm cú pháp và tính thử.

**Khoản hệ thống** (enum `SystemPayComponent` trong code, không có dòng ở database):

| Mã | Nội dung | Thuế | Bảo hiểm |
|---|---|---|---|
| `TIME_WAGE` | Lương thời gian; với người lương khoán là ngày lễ, phép | Chịu | Đóng theo hợp đồng |
| `PIECEWORK` | Tiền khoán theo lệnh | Chịu | Không |
| `OVERTIME`, `NIGHT_ALLOWANCE` | Làm thêm, làm đêm | Miễn trong giới hạn | Không |
| `ADJUSTMENT` | Truy lĩnh (dương), truy thu (âm) | Chịu | Không |
| `SI_*`, `HI_*`, `UI_*`, `UNION_FEE` | Bảo hiểm hai phía, KPCĐ | | |
| `INCOME_TAX`, `ADVANCE` | Thuế, trừ tạm ứng | | |

**Khi cài đặt (lát 2):**

- Khoản hệ thống nằm trong code, không nạp vào bảng của từng tenant, nên bỏ cột `system` và tenant đã có không phải nạp tay. `GET /api/pay-components/built-in-names` liệt kê biến và khoản hệ thống.
- Công thức chỉ gọi được khoản đã có phiên bản đang dùng. Vòng phụ thuộc và khoản bị thiếu được xét ở mọi ngày có phiên bản đổi, dưới một khóa theo tenant. Ngừng dùng phiên bản mà khoản khác còn cần, hoặc khoản còn trên hợp đồng mà không còn phiên bản nào, thì bị từ chối.
- `insurable` và `overtime_base` chỉ đặt được cho khoản thu nhập loại `CONTRACT`, và dùng **số ghi trên hợp đồng**, không dùng kết quả công thức **[CM]**.
- Công thức ra số âm là lỗi của người đó; truy thu nhập vào `ADJUSTMENT`.
- Hai khoản dùng chung một khóa tham số miễn thuế thì chung một mức trong tháng.
- `exempt_param` chỉ nhận khóa bắt đầu bằng `pit.exempt.`, và khóa phải có giá trị ở ngày hiệu lực.
- Phụ cấp trên hợp đồng: sửa hợp đồng mà không gửi `allowances` thì giữ nguyên. Phụ lục của hợp đồng đang có phụ cấp phải nêu `allowances`; muốn bỏ hết thì gửi danh sách rỗng. Mẫu nhập `CONTRACT` có cột `allowances` dạng `MEAL=1500000;DUTY=1040000`.

## 6. Cách tính một phiếu lương

`PayrollCalculator` là lớp thuần Java, không đọc database: nhận `PayrollInputs`, trả phiếu lương và vấn đề. Mọi con số ví dụ nằm ở [bộ số liệu cổng](data/README.md).

**Bước 1 – Công.** Công chuẩn = số ngày của tháng trừ ngày nghỉ hằng tuần (ngày lễ rơi vào ngày làm việc vẫn tính), hoặc số cố định. Ngày được trả = giờ thường / giờ chuẩn + phép năm + việc riêng có lương + ngày lễ.

**Bước 2 – Lương thời gian** = lương hợp đồng × ngày được trả / công chuẩn. Có phụ lục giữa tháng thì tính từng đoạn, mỗi đoạn một dòng. Người lương khoán chỉ tính ngày lễ và ngày nghỉ có lương.

**Bước 3 – Tiền khoán** lấy từ `PieceworkSource`, gộp theo (lệnh, phân xưởng). Người `TIME` có tiền khoán thì không trả, và được liệt kê để kiểm (TK-5). Người có tiền khoán mà không có hợp đồng thì là lỗi.

**Bước 4 – Làm thêm, làm đêm.**

- Đơn giá giờ = (lương hợp đồng + các khoản có `overtime_base`) / (công chuẩn × giờ chuẩn).
- Làm đêm giờ thường: đơn giá × giờ × 30%.
- Làm thêm ban ngày: × 150%, 200%, 300% theo loại ngày.
- Làm thêm ban đêm: × (tỷ lệ ban ngày + 30% + 20% × tỷ lệ đơn giá ban ngày của ngày đó). Tỷ lệ cuối là 100% với ngày thường chưa làm thêm ban ngày, 150% nếu đã làm thêm, 200% ngày nghỉ, 300% ngày lễ.
- Người lương khoán: đơn giá giờ = tiền khoán của tháng / (giờ thường + giờ làm thêm); chỉ trả phần **vượt 100%**, vì tiền khoán đã trả phần gốc.
- Giờ vượt giới hạn tháng hoặc năm: vẫn trả, phần tiền chịu thuế = tổng tiền làm thêm × giờ vượt / tổng giờ làm thêm.

**Bước 5 – Khoản khác** tính theo thứ tự phụ thuộc. `GROSS` là tổng khoản thu nhập.

**Bước 6 – Bảo hiểm.** Lương đóng = lương hợp đồng + khoản hợp đồng có `insurable`, không nhân với công.

- BHXH, BHYT, TNLĐ, KPCĐ: không dưới mức tham chiếu, không quá 20 lần mức tham chiếu. BHTN: không quá 20 lần lương tối thiểu vùng.
- Tháng có từ 14 ngày làm việc không hưởng lương trở lên thì không đóng quỹ nào. Ngày trước khi vào làm và sau khi nghỉ việc cũng tính là không hưởng lương (TK-6). Nhân sự đổi được cho từng người trên bảng lương, kèm lý do.
- Hợp đồng đổi giữa tháng: dùng bản hiệu lực đầu tháng, hoặc bản đầu tiên nếu vào làm trong tháng (TK-7).

**Bước 7 – Thuế.**

- Thu nhập chịu thuế = thu nhập trừ phần miễn.
- Lũy tiến: trừ bảo hiểm người lao động, giảm trừ bản thân, giảm trừ người phụ thuộc của tháng trả; tính năm bậc rồi làm tròn một lần.
- 10%: trên toàn bộ thu nhập chịu thuế khi từ ngưỡng 5 triệu; dưới ngưỡng thì không khấu trừ. 20%: trên toàn bộ.

**Bước 8 – Thực nhận** = thu nhập − bảo hiểm − thuế − tạm ứng đã chi − khấu trừ khác. Âm là lỗi; nhân sự được hoãn khoản tạm ứng sang tháng sau.

Vấn đề ghi ở `hr.payroll_issue`: mức `ERROR` chặn trình (thiếu bảng công, thiếu tham số, công thức lỗi, thực nhận âm), mức `WARNING` thì không (dưới lương tối thiểu, vượt giờ làm thêm, lệch giờ với xưởng).

**Khi cài đặt (lát 2):**

- Phụ cấp và cách tính thuế đổi giữa tháng: áp theo hợp đồng cuối tháng cho cả tháng, kèm cảnh báo **[CM]**.
- Người `MIXED` tính làm thêm, làm đêm trên lương hợp đồng, không trên tiền khoán **[CM]**.
- KPCĐ tính cho người có cờ BHXH.
- Ngày không hưởng lương = ngày làm việc theo lịch trừ ngày được trả.
- Thông điệp của vấn đề không nêu số tiền, vì người xem bảng lương có thể không có quyền xem lương từng người.
- `PayrollParamsReader` đọc tham số bảo hiểm, làm thêm theo ngày cuối tháng lương; tham số thuế theo ngày trả.

## 7. Bảng lương

### 7.1 Bảng

| Bảng | Nội dung |
|---|---|
| `hr.payroll` | Chứng từ: pháp nhân, tháng, `pay_date`, các số tổng, `calc_status`, `source_hash`, số bút toán chờ và đã ghi |
| `hr.payroll_input` | Số nhập tay của tháng: nhân viên, khoản, số tiền, ghi chú. Mẫu nhập `PAY_INPUT` |
| `hr.payroll_override` | Đổi việc đóng bảo hiểm hoặc hoãn trừ tạm ứng của một người, kèm lý do |
| `hr.payslip` | Một người một dòng: các số tổng và `snapshot` (jsonb) |
| `hr.payslip_line` | Khoản, số tiền, phần chịu thuế, tài khoản, đơn vị, lệnh |
| `hr.payroll_cost_line` | Số tổng theo (loại, tài khoản, đơn vị, lệnh): nguồn của sự kiện và của phiếu đảo |

### 7.2 Vòng đời

1. Lập nháp cho pháp nhân và tháng. Ngày trả mặc định mùng 5 tháng sau, sửa được.
2. `POST …/calculate` trả `202`, phát `hr.PayrollCalculationRequested`. Worker khóa đầu bảng lương; không còn là nháp hoặc yêu cầu đã cũ thì bỏ qua. Yêu cầu quá 15 phút chưa xong thì yêu cầu sau thay nó.
3. Trình: phải đã tính, không còn `ERROR`, và mã băm đọc lại phải trùng (`409 MEP-HR-PAYROLL-STALE`).
4. Duyệt từng cấp, mỗi cấp so mã băm lại. Cấp cuối: `StockDateGuard.requireOpen(cuối tháng)`, khóa tháng lương độc quyền, đánh dấu tạm ứng đã trừ, phát sự kiện.
5. Bộ hạch toán ghi xong cả HR-PAY và HR-INS thì `POSTED`. Không có gì để ghi ở HR-INS thì chỉ chờ một.

**Đảo:** `POST …/reverse` lập phiếu đảo nháp cùng tháng, chép dòng chi phí; đi cùng luồng duyệt. Từ chối khi đã có đợt chi hoặc khoản nộp đang giữ chỗ hay đã chi (`409 MEP-HR-PAYROLL-PAID`), hoặc tháng đã chốt giá thành. Đảo xong thì nhả tạm ứng, mở lại tháng cho phiếu báo và bảng công.

### 7.3 Sự kiện hạch toán

| Mã | Sự kiện | Dòng quy tắc mặc định |
|---|---|---|
| HR-PAY | `hr.PayrollApproved` | Nợ `line.accountCode` theo `costLines` và `orderCostLines` / Có 334 `total`; `costReductions` ở bên Có |
| HR-INS | `hr.PayrollContributionsAccrued` | Nợ `line.accountCode` theo `employerCostLines`, Nợ 334 `employeeTotal` / Có 3383, 3384, 3386, 3382, 3335, và `otherDeductionLines` |
| HR-PAY-REV, HR-INS-REV | `hr.PayrollReversed`, `hr.PayrollContributionsReversed` | Đổi bên |

- Bộ đánh giá quy tắc báo lỗi khi trường lệnh để trống, nên dòng có lệnh và dòng không có lệnh phải ở **hai danh sách**.
- `costReductions` dành cho phiếu báo công đoạn bị đảo ở tháng sau: tiền khoán của lệnh đó trong tháng là số âm.
- Tài khoản chi phí: tiền khoán vào 622 ở phân xưởng của phiếu báo; khoản khác vào tài khoản của nhóm chi phí ở đơn vị của nhân viên, trừ khi khoản lương khai tài khoản riêng. Bảo hiểm phần doanh nghiệp theo nhóm chi phí.

### 7.4 Phối hợp với xưởng, giá thành, khóa kỳ

- `OperationReportService` gọi `HrApi.requirePieceworkOpen` khi ghi sổ và khi đảo phiếu: `409 MEP-HR-PAYROLL-CLOSED`.
- Chứng từ giá thành: `payrollMonth` còn bảng lương chưa ghi sổ thì `COSTING_INVALID`; pháp nhân có người hưởng lương mà chưa có bảng thì cảnh báo ở phản hồi.
- `PayrollCloseCheck` chặn khóa kỳ khi còn bảng lương hoặc phiếu đảo chưa ghi sổ.

### 7.5 Kết quả ra ngoài

| Đường | Nội dung | Quyền |
|---|---|---|
| `GET …/payslips/{id}/pdf` | Phiếu lương từng người | `hr.payroll:export` |
| `GET …/exports/{loại}` | Excel: bảng lương, bảo hiểm, thuế, giờ làm đêm và làm thêm (BT-6) | `hr.payroll:export` |
| `GET /api/income-tax-summaries?year=` | Tổng hợp thuế năm từng người (Q-23) | `hr.salary:read` |
| `GET /api/income-tax-summaries/export?year=` | Như trên, Excel | `hr.payroll:export` và `hr.salary:read` |

Bảng tổng hợp năm gộp theo **năm của ngày trả**, cộng số lũy kế đầu kỳ, giảm trừ bản thân đủ 12 tháng, biểu thuế nhân 12.

**Khi cài đặt (lát 3):**

- `calc_status` không phải một cột: suy từ số thứ tự của lần yêu cầu gần nhất và của lần tính gần nhất. Nhờ vậy yêu cầu cũ tới muộn bị bỏ qua.
- Bảng lương dừng ở `APPROVED`. Sự kiện hạch toán, `hr.payroll_cost_line`, phiếu đảo, `StockDateGuard`, `requirePieceworkOpen` và khóa kỳ ở lát 4. Cho tới lúc đó, bảng lương đã duyệt sai thì chỉ điều chỉnh được ở tháng sau.
- Hoãn trừ tạm ứng (cột của `hr.payroll_override`) đi cùng tạm ứng ở lát 5; hiện tạm ứng là 0. Bảng tổng hợp thuế năm làm ở lát 6 (mục 10).
- Bảng lương của tháng đã duyệt thì cả ghi sổ lẫn đảo bảng công có người trên đó đều bị từ chối (`409 MEP-HR-PAYROLL-CLOSED`), không chỉ đảo.
- Mã băm tính trên mọi số liệu nguồn của mọi người, gồm công thức và tham số. Đổi ngày trả cũng phải tính lại.
- Vấn đề mức lỗi chặn trình: chưa có bảng công, chưa chọn nhóm chi phí, và các lỗi của phép tính. Mức cảnh báo không chặn: thiếu ngày công, giờ ở phiếu báo công đoạn lớn hơn giờ trên bảng công (CC-6).
- Số nhập của tháng gửi cả bộ (`PUT …/inputs`, `…/overrides`). Mẫu nhập `PAY_INPUT` thêm hoặc đè dòng cùng người, cùng khoản, và lập bảng lương nháp khi chưa có.
- Số tiền của từng người (phiếu lương, số nhập, tệp xuất) cần thêm `hr.salary:read`; người chỉ có `hr.payroll:read` thấy số tổng.

**Khi cài đặt (lát 4):**

- `hr.payroll_cost_line` do core-worker ghi cùng kết quả tính, theo loại, tài khoản, đơn vị, lệnh. Phép gộp là `PayrollCosts` (thuần Java), khớp số tính tay ở mục 4 của [bộ số liệu](data/README.md).
- Bảng lương đếm số bút toán phải chờ (`expected_entries`) và đã ghi (`posted_entries`): bộ hạch toán ghi hai bút toán ở hai transaction, đủ thì mới `POSTED`. Kế toán bỏ qua một sự kiện (`IGNORED`) thì bảng lương ở lại `APPROVED`, như mọi chứng từ khác.
- Hai record cho bốn mã sự kiện, phân biệt bằng loại sự kiện của outbox. Chi phí âm theo lệnh có danh sách riêng `orderCostReductions`. Khoản khấu trừ và chi phí doanh nghiệp tự khai nằm ở `otherPayableLines` (thay tên `otherDeductionLines`).
- Khoản chi phí doanh nghiệp tự khai (`EMPLOYER_COST`): Nợ tài khoản của nhóm chi phí / Có tài khoản của khoản lương.
- Bảng lương tính bằng bản lát 3 chưa có dòng chi phí: trình và duyệt bị `MEP-HR-PAYROLL-STALE` để tính lại, không để "Đã ghi sổ" mà thiếu bút toán.
- Mỗi cấp duyệt đều kiểm ngày chốt giá thành, không chỉ cấp cuối. Thứ tự khóa: ngày chốt, tháng lương, bảng lương.
- Phiếu đảo chép số tổng và dòng chi phí, không chép phiếu lương từng người; không sửa, không tính lại. Tháng chỉ mở lại khi phiếu đảo đã ghi sổ.
- `requirePieceworkOpen` xét theo tháng của ngày phiếu: đảo phiếu báo của tháng đã chốt lương thì lập phiếu đảo ngày của tháng sau, tiền khoán âm vào bảng lương tháng sau. Người không có trên bảng lương đã duyệt thì phiếu báo không bị chặn.
- Giá thành và khóa kỳ chặn khi còn bảng lương **chưa duyệt đủ cấp**; phần đã duyệt mà chưa vào sổ đã có phép kiểm sự kiện chặn. Giá thành xét mọi bảng lương tới cuối tháng, không riêng tháng đó. Pháp nhân có hợp đồng mà chưa có bảng lương hiện ở `unitsWithoutPayroll` của `GET /api/costing-runs/{id}`, không chặn.
- Kiểm "đã chi" khi đảo (`MEP-HR-PAYROLL-PAID`) và nhả tạm ứng đi cùng lát 5.

## 8. Chi lương và nộp

| Bảng | Nội dung |
|---|---|
| `hr.salary_advance`, `_line` | Tạm ứng (`SALARY_ADVANCE`, `TUL-…`, `R10`, `FULL`): từng người, số tiền; `paid_on`, bảng lương đã trừ |
| `hr.salary_payout`, `_line` | Đợt chi, không phải chứng từ: bảng lương, cách trả (`BANK`, `CASH`), từng người, số tiền, bản chụp tài khoản; `OPEN` → `CLAIMED` → `PAID`, hoặc `CANCELLED`; dòng `RETURNED` khi ngân hàng trả lại |
| `hr.contribution_payment` | Chỉ thêm: pháp nhân, tháng, số nộp BHXH, BHYT, BHTN, KPCĐ, thuế, phiếu chi |
| `fin.payment` | thêm `kind`, `payable_id`, `period_month`; `supplier_id` thành tùy chọn, bắt buộc với `SUPPLIER` |
| (cột của `fin.payment`) | Năm số của phiếu nộp bảo hiểm và thuế |

- Đợt `BANK` chi từ quỹ ngân hàng, đợt `CASH` từ quỹ tiền mặt. Số tiền phiếu chi luôn bằng tổng đợt.
- Trình phiếu chi: `claimPayable` (đợt sang `CLAIMED`), so bản chụp tài khoản. Duyệt mỗi cấp so lại; cấp cuối `settlePayable`. Trả về nháp hoặc xóa nháp: `releasePayable`.
- Ngày phiếu chi khác tháng của `pay_date`: `422 MEP-FIN-PAYROLL-DATE`, trừ khi bảng lương đã chi một phần và phiếu có lý do (ADR 0059).
- Nộp bảo hiểm: `kind = INSURANCE`, bốn số 3383, 3384, 3386, 3382; nộp thuế: `INCOME_TAX`, một số 3335. Không vượt số còn phải nộp.
- **FIN-SAL** (`fin.SalaryPaid`): Nợ 334 `salaryAmount`, 3383, 3384, 3386, 3382, 3335 theo năm trường / Có `cashAccountCode`. Dòng 0 đồng bị bỏ.
- **Đối chiếu** `GET /api/payroll-reconciliation?date=` (`accounting`): số dư 334, 3335, 3382, 3383, 3384, 3386 so với `HrApi.payrollBalances`, kèm số dư đầu kỳ và số sự kiện lương chưa hạch toán.
- Báo cáo B03 giữ nguyên cách phân loại: 334 vào chỉ tiêu 03; 338 và 3335 vào 07 **[CM]**.

**Khi cài đặt (lát 5):**

- Năm số nộp là năm cột của chính `fin.payment`, không có bảng `fin.payment_contribution`: một phiếu nộp luôn có đúng một bộ số.
- `fin.payment` có thêm `late_reason`: lý do chi phần còn lại sau tháng trả dự kiến, 10–500 ký tự.
- Đợt chi dùng quyền của bảng lương: xem số tổng `hr.payroll:read`; lập, hủy, ghi trả lại `hr.payroll:update`; mọi thao tác thấy số của từng người cần thêm `hr.salary:read`. Danh sách Excel đủ số tài khoản cần `hr.payroll:export`, `hr.salary:read` và `hr.employee-bank-account:read`; màn hình chỉ hiện bốn số cuối.
- Tạm ứng trừ vào bảng lương của tháng có ngày chi: `paid_on` không sau ngày cuối tháng lương, chưa bảng lương nào trừ, cùng pháp nhân. Dòng tạm ứng vào mã băm nguồn, nên chi thêm tạm ứng sau khi tính là phải tính lại. Người có tạm ứng mà tháng đó không có hợp đồng hay tiền khoán thì không tự vào bảng lương.
- Hoãn trừ là cột `defer_advance` của `hr.payroll_override`; `contribute` thành tùy chọn, mỗi dòng cần ít nhất một trong hai.
- Đợt chi còn `OPEN` cũng chặn đảo bảng lương, không chỉ đợt đã trả: hủy đợt trước.
- Tài khoản nhận của đợt chi chụp lúc lập đợt; của tạm ứng chụp lúc trình phiếu chi, trả về nháp thì bỏ bản chụp.
- Tài khoản đổi trong bảy ngày không thêm cấp duyệt như phiếu chi nhà cung cấp; người duyệt thấy số người ở `GET /api/payments/{id}/payable`.
- Tiền ngân hàng trả lại: nhân sự ghi `RETURNED`, kế toán lập phiếu thu hoàn lương (đợt bổ sung, ADR 0067; trước đó là phiếu kế toán Nợ 112 / Có 334). Chưa lập phiếu này thì đối chiếu lệch đúng số đó.
- Đối chiếu tính ở sổ cái theo tài khoản của danh mục, bỏ phần bút toán `OPENING`. Phiếu kế toán ghi tay vào 334, 3335, 338x hiện ở cột chênh lệch.
- Hủy tạm ứng, đảo phiếu chi lương và phiếu thu hoàn lương làm ở [đợt bổ sung](../bo-sung/thiet-ke-lat-1.md) (ADR 0067).

## 9. Quyền, vai trò, tham số

**Quyền** (dấu * nhạy cảm; † đòi đăng nhập hai lớp):

| Chức năng | Hành động |
|---|---|
| `hr.employee-private`, `hr.employee-bank-account` | `read`*, `update`*† |
| `hr.dependent` | `read`, `update` |
| `hr.contract` | `read`, `create`*†, `approve`*† |
| `hr.timesheet`, `hr.leave` | `read`, `create`, `approve` |
| `hr.setting`, `hr.pay-component` | `read`, `update`; `pay-component` thêm `create` |
| `hr.payroll` | `read`, `create`, `update`, `approve`*†, `export`* |
| `hr.salary-advance` | `read`, `create`, `approve` |
| `hr.salary` (đã có) | `read`*: số tiền từng người ở mọi API |
| `accounting.payroll-reconciliation` | `read` |

**Vai trò mẫu:**

- Nhân sự: mọi quyền lập và đọc của `hr`, không có `approve`.
- **Trưởng phòng nhân sự (mới):** đọc của Nhân sự, cộng `approve` của hợp đồng, bảng công, nghỉ phép, tạm ứng, bảng lương.
- Quản đốc: `hr.timesheet:read|create`, `hr.leave:read|create`.
- Giám đốc: duyệt bảng lương cấp hai. Kế toán trưởng: `hr.payroll:read`, đối chiếu. Kế toán viên: đối chiếu.

**Luồng mẫu:** `PAYROLL`: Trưởng phòng nhân sự rồi Giám đốc.

**Tách nhiệm:** `SOD-PAYROLL` thêm vế phải `finance.payment:approve`. Cặp mới `SOD-EMPLOYEE-BANK-PAYMENT`: `hr.employee-bank-account:update` đối với `finance.payment:approve`.

**Tham số pháp lý nạp thêm** (số liệu và căn cứ ở mục 12 của [bản yêu cầu](yeu-cau.md); phải đối chiếu văn bản gốc trước khi viết migration):

| Khóa | Đơn vị |
|---|---|
| `si.reference_level` (hai mức: từ 01/01/2026 và 01/07/2026) | `VND` |
| `ui.wage_cap.multiple` | `MULTIPLE` |
| `si.no_contribution.unpaid_days` | `DAYS` |
| `min_wage.monthly` cho bốn vùng, từ 01/01/2027 | `VND` |
| `night.allowance`, `night.overtime_extra` | `PERCENT` |
| `overtime.limit.month`, `.year`, `.year_extended` | `HOURS` |
| `pit.exempt.meal` (từ 01/07/2026) | `VND` |
| `pit.flat.rate`, `pit.non_resident.rate` | `PERCENT` |
| `pit.flat.threshold` | `VND` |

## 10. Dữ liệu đầu kỳ

| Mẫu nhập | Ghi thành |
|---|---|
| `EMPLOYEE_PROFILE` | Dữ liệu cá nhân, tài khoản, ngày vào, nhóm chi phí của nhân viên đã có |
| `CONTRACT` | Hợp đồng nháp, duyệt nhiều bản một lần |
| `DEPENDENT` | Người phụ thuộc |
| `LEAVE_ENTITLEMENT` | Phép năm và phần đã nghỉ |
| `TAX_OPENING` | `hr.tax_opening`: thu nhập chịu thuế, bảo hiểm, thuế đã khấu trừ, số tháng người phụ thuộc, giờ làm thêm lũy kế của năm |

`EMPLOYEE` giữ nguyên. `TAX_OPENING` thay cả năm của một người mỗi lần nhập, và bị từ chối khi người đó đã có phiếu lương ghi sổ trong năm.

**Khi cài đặt (lát 6):**

- `TAX_OPENING` bị từ chối từ khi bảng lương **được duyệt** (không đợi ghi sổ), tính cả bảng lương của một tháng trong năm lẫn bảng lương trả trong năm. Bảng lương đã đảo thì không tính. Lúc ghi chính thức kiểm lại dưới khóa của các tháng lương, nên không chen được vào giữa một lần duyệt.
- Giờ làm thêm lũy kế cộng vào giới hạn năm ở hai chỗ: cảnh báo của bảng công và phần chịu thuế của tiền làm thêm. Bảng lương đã tính mà nhập lại số này thì phải tính lại (`MEP-HR-PAYROLL-STALE`).
- `LEAVE_ENTITLEMENT` thay số của năm đã khai; số được hưởng ít hơn số đã nghỉ thì dòng đó lỗi.
- Quyền: `LEAVE_ENTITLEMENT` cần `hr.leave:create`; `TAX_OPENING` cần cùng ba quyền với `PAY_INPUT`. Không có quyền mới. Người nhập tệp vẫn cần `platform.import-batch:*`, mà vai trò mẫu Nhân sự chưa có: quản trị doanh nghiệp giao thêm.
- Tổng hợp thuế năm chỉ lấy bảng lương **đã ghi sổ**, chưa đảo. Tham số thuế tra ở ngày 31/12 của năm.
- Số tháng người phụ thuộc lấy theo các tháng có trả lương, hai lần trả trong một tháng tính một lần, cộng số đầu kỳ **[CM]**. Tháng không có lương thì không được cộng.
- Tính lại thuế cả năm cho mọi người cư trú, kể cả người khấu trừ tỷ lệ cố định; `taxMethods` cho biết cách khấu trừ đã dùng để nhân sự xét ai được ủy quyền quyết toán **[CM]**. Người có tháng tính theo diện không cư trú thì chỉ có số đã khấu trừ.
- Bảng gộp cả doanh nghiệp, chưa tách theo pháp nhân.
- Phần nộp thừa hay còn thiếu do nhân sự nhập vào bảng lương sau bằng một khoản tự khai. Khoản đó không tự trừ vào số thuế còn phải nộp ở phiếu chi thuế, nên màn đối chiếu 3335 sẽ lệch đúng số này.

## 11. Chia lát và test

| Lát | Nội dung | Test chính |
|---|---|---|
| 0 | `@AuditRedacted`, tham số pháp lý, vai trò, cặp tách nhiệm; hồ sơ, tài khoản, người phụ thuộc, hợp đồng và ba mẫu nhập | Không lộ giá trị ở nhật ký; thiếu quyền thì trường trống; hợp đồng hiệu lực theo ngày; duyệt nhiều bản |
| 1 | Thiết lập, lịch, ca, bảng công, nghỉ phép | Một người một ngày một dòng khi duyệt đồng thời; số dư phép; đảo |
| 2 | Bộ đọc công thức, khoản lương, `PayrollCalculator` (thuần Java) | Mọi số ở mục 3 và 5 của bộ số liệu; công thức hỏng, vòng, lồng sâu; tham số đổi mức |
| 3 | Bảng lương: `PieceworkSource`, chạy ở worker, mã băm, duyệt, phiếu lương, xuất tệp | Tính lại không nhân đôi; số liệu nguồn đổi thì `409`; hai bảng một tháng bị chặn |
| 4 | HR-PAY, HR-INS, chốt tháng, giá thành, khóa kỳ, đảo | Nợ = Có; `POSTED` chỉ khi đủ hai; phiếu báo ghi đồng thời với duyệt lương; đảo về 0 |
| 5 | Tạm ứng, đợt chi, bốn loại phiếu chi, FIN-SAL, đối chiếu | Hai phiếu chi cùng một đợt; tài khoản đổi giữa chừng; không vượt số phải nộp |
| 6 | Đầu kỳ, tổng hợp thuế năm, test cổng `Gd4GateIT` | Toàn bộ [bộ số liệu cổng](data/README.md) |

- Mỗi lát: test cách ly tenant cho bảng mới, thiếu quyền, vòng đời chứng từ, `ModularityTests`, cập nhật `openapi.json`, `ma-loi.md`, `thuat-ngu.md`, đặc tả.
- **Phát hành:** lát 3, 4, 5 thêm loại sự kiện outbox nên dừng core-worker cũ trước (`STOP_WORKERS_FIRST=1`). Tenant đã có phải làm tay: quyền, vai trò Trưởng phòng nhân sự, luồng `PAYROLL`, năm quy tắc hạch toán. Ghi vào `docs/ops/trien-khai.md` ở lát tương ứng.
- **Đo:** thời gian tính bảng lương 300 người ở lát 3. Quá 30 giây thì phải tách việc.

## 12. Quyết định thêm trong thiết kế

| Mã | Quyết định | Lý do | Phương án khác |
|---|---|---|---|
| TK-1 | `accounting` khai gói gốc `hr` để đọc số tổng | Khóa kỳ và giá thành cần biết còn bảng lương dở | Cổng ở `platform.kernel`, thêm một interface cho đúng một bên dùng |
| TK-2 | `manufacturing` hỏi thẳng `HrApi`, không dùng lại `StockDateGuard` | Đã phụ thuộc `hr`; cổng kia chỉ nhận một bean và áp cho cả phiếu kho | Cho `StockDateGuard` nhiều bean |
| TK-3 | Một người trong một tháng chỉ thuộc một pháp nhân | Trần bảo hiểm và giảm trừ tính một nơi **[CM]** | Hai bảng lương, giảm trừ chọn một bên |
| TK-4 | Doanh nghiệp trả làm thêm cao hơn luật thì khai khoản riêng | Phần vượt chịu thuế, tách ra thì không phải tính ngược | Cho sửa tỷ lệ 150/200/300 |
| TK-5 | Người lương thời gian có tiền khoán thì không trả khoán, chỉ liệt kê | Tránh trả hai lần | Trả cả hai |
| TK-6 | Ngày trước khi vào làm, sau khi nghỉ việc tính vào 14 ngày | Người vào cuối tháng thường chưa đóng tháng đó **[CM]** | Luôn đóng từ tháng vào làm |
| TK-7 | Lương đóng bảo hiểm lấy theo hợp đồng đầu tháng | Mỗi tháng một mức **[CM]** | Theo hợp đồng cuối tháng |
| TK-8 | Giờ làm thêm vượt giới hạn: phần chịu thuế chia theo tỷ lệ giờ | Không phải xác định giờ nào là giờ vượt **[CM]** | Tính theo ngày cuối cùng làm thêm |
| TK-9 | Đơn giá giờ chia cho công chuẩn, không chia cho giờ thực tế | Hai cách ra cùng số khi lương chia theo công; cách này không lỗi khi nghỉ cả tháng **[CM]** | Chia cho giờ thực làm |
| TK-10 | Người lương khoán hưởng làm đêm và làm thêm trên đơn giá khoán bình quân giờ | Q-26 | Thêm cột vào phiếu báo |
| TK-11 | Thưởng, truy lĩnh không đóng bảo hiểm; chênh lệch bảo hiểm nhập tay | Đúng cho đa số trường hợp **[CM]** | Tính lại bảo hiểm tháng cũ |
| TK-12 | Bảng công phải có đơn nghỉ đã duyệt mới nhận ngày nghỉ | Số dư phép và lương dùng chung một căn cứ | Chỉ cảnh báo |
| TK-13 | Đợt chi không phải chứng từ | Phiếu chi đã có duyệt; hai lần duyệt cho một việc là thừa | Đợt chi có duyệt riêng |
| TK-14 | Duyệt tạm ứng một cấp: Trưởng phòng nhân sự; Kế toán trưởng, Giám đốc duyệt ở phiếu chi | Tiền chỉ ra ở phiếu chi | Luồng hai cấp |
| TK-15 | Kế toán trưởng thấy số tổng bảng lương, không thấy từng người | Đủ để đối chiếu 334 | Cho xem hết |
| TK-16 | Phiếu lương lưu bản chụp dạng `jsonb` | Mỗi lần đổi cách tính không phải đổi bảng | Bảng riêng cho từng loại đầu vào |
| TK-17 | Danh sách ca và biến công thức dùng tên tiếng Anh, giao diện dịch | Cùng quy ước với phần còn lại | Tên tiếng Việt trong công thức |
| TK-18 | Thuế 10% dưới ngưỡng 5 triệu thì không khấu trừ | Luật cho khấu trừ khi cá nhân yêu cầu; nhân sự nhập khoản khấu trừ | Thêm cờ trên hợp đồng |
| TK-19 | Chỉ lần chi lương đầu tiên bị buộc đúng tháng trả; các đợt sau được trễ kèm lý do. **Nới so với Q-14** (đã chốt: khác tháng thì từ chối) | Khi đã chi một phần thì không đảo hay tính lại bảng lương được nữa; giữ nguyên Q-14 thì phần chưa chi bị kẹt **[CM]** | Giữ đúng Q-14; phần còn lại chi bằng phiếu kế toán |

## 13. Giới hạn đã biết

- Một bảng lương mỗi tháng: không trả lương hai kỳ hay thưởng thành bảng riêng.
- Không có lương net, cổ phiếu thưởng, trợ cấp thôi việc, hồ sơ hưởng chế độ BHXH, hưu trí bổ sung.
- Lao động nước ngoài: chỉ có cách tính thuế 20%; các quỹ phải đóng do nhân sự chọn trên hợp đồng.
- Giờ công trên bảng công và ở xưởng nhập hai lần; hệ thống chỉ báo lệch.
- Tổng hợp thuế năm chưa tách theo pháp nhân; hoàn hay thu thêm thuế qua lương chưa nối với số còn phải nộp (mục 10).
- Tệp xuất chưa theo mẫu nộp điện tử của cơ quan BHXH, thuế và ngân hàng.
- Không chặn lập hay duyệt bảng công của tháng chưa tới.
- Tiền ngân hàng trả lại phải ghi phiếu kế toán tay.
- Chưa có giao diện (làm sau GĐ 5).
