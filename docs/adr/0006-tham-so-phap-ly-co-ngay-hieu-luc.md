# ADR 0006: Tham số pháp lý có ngày hiệu lực, không viết cứng

- **Trạng thái:** Đã chấp nhận
- **Ngày:** 2026-11-21
- **Liên quan:** [mục 1 (nguyên tắc 4)](../spec/01-tom-tat-gia-dinh.md), [mục 8](../spec/08-nhan-su-luong.md), [mục 14](../spec/14-phap-ly.md)

## Bối cảnh

Thuế suất GTGT, tỷ lệ bảo hiểm, biểu thuế TNCN, giảm trừ gia cảnh, lương tối thiểu vùng thay đổi theo văn bản pháp luật (riêng năm 2026 đổi gần như tất cả). Tính lại tháng cũ phải ra đúng số cũ.

## Quyết định

- Lưu trong `plt.legal_param(key, region, value, effective_from, effective_to, source_doc)`; đổi luật thì **thêm dòng mới**, không sửa dòng cũ.
- Code tra tham số theo ngày nghiệp vụ của chứng từ, không bao giờ có hằng số kiểu `0.105` hay `15_500_000` trong code nghiệp vụ.
- `hr.payslip` lưu bản chụp tham số đã dùng.
- Dữ liệu nạp sẵn cho 2026 lấy theo bảng ở mục 8, ghi `source_doc`; đối chiếu văn bản gốc trước khi dùng thật.
- Sửa tham số pháp lý là quyền nhạy cảm ([mục 10.1](../spec/10-phan-quyen.md)).

## Hệ quả

- Đổi luật không cần phát hành phiên bản mới.
- Test tính lương/thuế phải nạp tham số theo ngày, kể cả ca chuyển giao giữa hai mức.

## Cập nhật 2026-12-10

Cài đặt và các điểm ADR này chưa nói (ai được ghi, sửa dòng nhập sai, quy tắc tra, đơn vị, dữ liệu nạp sẵn) ở [ADR 0027](0027-tham-so-phap-ly-chi-ben-van-hanh-ghi.md). Thay đổi so với đoạn trên: "Sửa tham số pháp lý là quyền nhạy cảm" nay là việc của bên vận hành SaaS (client dịch vụ, `operator.legal-param:create`), không còn quyền theo tenant.
