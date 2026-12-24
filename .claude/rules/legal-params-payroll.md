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
- Tra bằng `PlatformApi.legalParam(khóa, vùng, ngày)` ([ADR 0027](../../docs/adr/0027-tham-so-phap-ly-chi-ben-van-hanh-ghi.md)); khóa nạp sẵn: `si.*`, `hi.*`, `ui.*`, `union_fee.employer`, `si.wage_cap.multiple`, `min_wage.monthly` (vùng I–IV), `pit.deduction.*`, `pit.bracket.N.{floor,rate}`, `overtime.*`; giá trị `PERCENT` là phần trăm (8 = 8%) đưa thẳng vào `Amounts.vndPercentOf`. Chưa nạp, thêm ở lát 0 của GĐ 4 (thiết kế mục 9): mức tham chiếu, trần BHTN riêng, làm đêm, giới hạn giờ làm thêm, tiền ăn miễn thuế, khấu trừ 10% và 20%, lương tối thiểu vùng 2027.
- Tra tham số theo **ngày nghiệp vụ** của chứng từ/kỳ lương và vùng (nếu có), không theo ngày hệ thống.
- Đổi luật = thêm dòng mới có `effective_from`; không sửa dòng cũ (bảng chỉ thêm dòng). Bảng dùng chung mọi tenant nên **chỉ bên vận hành ghi** (`operator.legal-param:create` của client dịch vụ); tenant chỉ đọc (`platform.legal-param:read`), không có quyền sửa theo tenant.
- `hr.payslip` lưu bản chụp tham số đã dùng, để tính lại tháng cũ ra đúng số cũ.
- Khoản lương (`hr.pay_component`) có công thức, tính theo thứ tự phụ thuộc; cờ chịu thuế, đóng bảo hiểm, tài khoản hạch toán.
- Tiền làm đêm và làm thêm giờ đúng mức và giới hạn giờ của luật được miễn thuế **cả khoản**; phần trả vượt mức hoặc vượt giới hạn giờ thì chịu thuế (mục 8, NĐ 253/2026/NĐ-CP Điều 26).
- Bảo hiểm tính theo tháng lương, thuế tính theo tháng của ngày trả (ADR 0058).
- Xem lương là quyền nhạy cảm; tính lương và duyệt chi lương phải là hai người (mục 10.3).
- Số liệu 2026 ở mục 8 phải đối chiếu văn bản gốc trước khi dùng thật; ghi `source_doc` cho từng dòng.

## Test bắt buộc

- Ví dụ mục 8 làm test chuẩn: lương 20 triệu, không người phụ thuộc → bảo hiểm 2,1 triệu, thu nhập tính thuế 2,4 triệu, thuế 120.000 đ, thực nhận 17,78 triệu; doanh nghiệp đóng thêm 4,3 triệu bảo hiểm và 0,4 triệu KPCĐ.
- Ca chuyển giao: kỳ lương nằm trước/sau ngày một tham số đổi mức ra đúng mức tương ứng.
- Tham số nạp trong test qua dữ liệu, không qua hằng số trong code.
