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

- Mọi con số do luật quy định là dữ liệu trong `plt.legal_param(key, region, value, effective_from, effective_to, source_doc)`: thuế suất GTGT (0/5/8/10%), tỷ lệ BHXH/BHYT/BHTN/TNLĐ-BNN, KPCĐ, trần lương đóng bảo hiểm, lương tối thiểu vùng, giảm trừ gia cảnh, biểu thuế TNCN, hệ số tăng ca (150/200/300%). Không có hằng số kiểu `0.105` hay `15_500_000` trong code nghiệp vụ.
- Tra tham số theo **ngày nghiệp vụ** của chứng từ/kỳ lương và vùng (nếu có), không theo ngày hệ thống.
- Đổi luật = thêm dòng mới có `effective_from`; không sửa dòng cũ. Sửa tham số pháp lý là quyền nhạy cảm.
- `hr.payslip` lưu bản chụp tham số đã dùng, để tính lại tháng cũ ra đúng số cũ.
- Khoản lương (`hr.pay_component`) có công thức, tính theo thứ tự phụ thuộc; cờ chịu thuế, đóng bảo hiểm, tài khoản hạch toán.
- Phần tăng ca trả cao hơn giờ thường được loại khỏi thu nhập chịu thuế (mục 8).
- Xem lương là quyền nhạy cảm; tính lương và duyệt chi lương phải là hai người (mục 10.3).
- Số liệu 2026 ở mục 8 phải đối chiếu văn bản gốc trước khi dùng thật; ghi `source_doc` cho từng dòng.

## Test bắt buộc

- Ví dụ mục 8 làm test chuẩn: lương 20 triệu, không người phụ thuộc → bảo hiểm 2,1 triệu, thu nhập tính thuế 2,4 triệu, thuế 120.000 đ, thực nhận 17,78 triệu; doanh nghiệp đóng thêm 4,3 triệu bảo hiểm và 0,4 triệu KPCĐ.
- Ca chuyển giao: kỳ lương nằm trước/sau ngày một tham số đổi mức ra đúng mức tương ứng.
- Tham số nạp trong test qua dữ liệu, không qua hằng số trong code.
