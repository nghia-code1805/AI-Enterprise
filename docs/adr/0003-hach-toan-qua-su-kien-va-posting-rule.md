# ADR 0003: Phân hệ không tự ghi sổ cái; Kế toán hạch toán theo quy tắc cấu hình

- **Trạng thái:** Đã chấp nhận
- **Ngày:** 2026-11-21
- **Liên quan:** [mục 1 (nguyên tắc 2)](../spec/01-tom-tat-gia-dinh.md), [mục 2](../spec/02-ban-do-phan-he.md), [mục 6](../spec/06-hach-toan.md), ADR 0002

## Bối cảnh

Chế độ kế toán thay đổi (TT200 → TT99 từ 01/01/2026) và mỗi doanh nghiệp có tài khoản chi tiết riêng. Nếu Bán hàng, Kho, Sản xuất tự ghi bút toán thì mỗi lần đổi chế độ phải sửa nhiều module.

## Quyết định

- Module nghiệp vụ chỉ phát sự kiện (SAL-INV, PUR-GR, MFG-ISS, HR-PAY…); chỉ module `accounting` ghi sổ cái.
- Ánh xạ sự kiện → bút toán lưu trong `acc.posting_rule` (biểu thức trỏ tới trường của chứng từ), mỗi tenant sửa được.
- Bộ hạch toán kiểm tra tổng Nợ = tổng Có và kỳ còn mở trước khi ghi.
- `accounting` chỉ phụ thuộc kiểu sự kiện (`<module> :: events`) của module khác — khai báo trong `allowedDependencies` của `vn.mep.accounting`.

## Hệ quả

- Đổi chế độ kế toán chỉ sửa quy tắc, không sửa module nghiệp vụ.
- **Ràng buộc chiều phụ thuộc:** vì accounting phụ thuộc `events` của sales, purchasing, inventory, manufacturing, hr, finance, các module này không được gọi `AccountingApi` (Spring Modulith coi đó là vòng phụ thuộc). Khi một module cần dữ liệu kế toán (ví dụ dư nợ để kiểm tra hạn mức công nợ ở bước 2 của Order-to-Cash), chọn ở giai đoạn tương ứng giữa: (a) đảo phụ thuộc — module nghiệp vụ khai báo interface trong API của mình, accounting cài đặt và thêm module đó vào `allowedDependencies`; hoặc (b) đưa dữ liệu cần dùng chung xuống tầng dưới. Ghi lại lựa chọn bằng ADR mới.
- Không dùng TK 611, 631 (TT99 đã bỏ); chỉ hỗ trợ kê khai thường xuyên.
