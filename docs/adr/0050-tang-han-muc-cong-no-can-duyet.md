# ADR 0050: Tăng hạn mức công nợ của khách hàng phải có người khác duyệt

- **Trạng thái:** Đã chấp nhận
- **Ngày:** 2026-12-22
- **Liên quan:** mục 3, mục 10.1, 10.3, 10.4; ADR 0028 (dữ liệu chủ: hạn mức công nợ có quyền riêng, không duyệt lại), ADR 0047 (kiểm hạn mức); bản yêu cầu GĐ 2 Q-7

## Bối cảnh

ADR 0028 cho người giữ `masterdata.customer-credit-limit:update` đặt hạn mức công nợ ngay, không duyệt lại, và hẹn xem lại trước GĐ 2. Từ GĐ 2, hạn mức quyết định đơn bán có cần Giám đốc duyệt không (ADR 0047). Một người tự nâng hạn mức rồi lập đơn là đi vòng qua kiểm soát đó.

Tên và mã số thuế đã khóa sau khi duyệt (ADR 0028), không đổi. Phần thứ hai của câu hỏi ở checklist (thủ kho ghi vị trí kho khác) đã có câu trả lời ở ADR 0028 (mục "Cập nhật"): ghi vị trí lọc theo đơn vị của kho (`OrgScope`).

Người dùng chọn phương án đề xuất của Q-7 ngày 2026-12-22.

## Quyết định

1. **Giảm hạn mức** (kể cả về 0) có hiệu lực ngay, như hiện tại: `PUT /api/customers/{id}/credit-limit`, quyền `masterdata.customer-credit-limit:update`.
2. **Tăng hạn mức là một đề nghị chờ duyệt.**
   - Bảng `md.customer_credit_limit_change`: khách hàng, hạn mức cũ, hạn mức đề nghị, lý do, trạng thái (`PENDING`, `APPROVED`, `REJECTED`, `CANCELLED`), người đề nghị, người quyết định.
   - Mỗi khách hàng tối đa một đề nghị `PENDING`.
   - `PUT …/credit-limit` với số lớn hơn hạn mức hiện tại tạo đề nghị và trả `202`, hạn mức chưa đổi.
3. **Duyệt.**
   - Người giữ quyền mới `masterdata.customer-credit-limit:approve` và **khác người đề nghị** (`MEP-MD-SELF-APPROVAL`, không có ngoại lệ của Giám đốc).
   - Duyệt thì đặt hạn mức bằng số đề nghị, khóa dòng khách hàng `FOR UPDATE`. Hạn mức đã đổi kể từ lúc đề nghị thì đề nghị không còn hợp lệ, trả lỗi xung đột.
   - Từ chối cần lý do. Người đề nghị hủy được đề nghị của mình.
4. Không dùng khung chứng từ: đây là dữ liệu chủ, như duyệt khách hàng (ADR 0028), không có số chứng từ, không bút toán. Mọi thay đổi vào `@AuditTrail`.

Phương án đã loại:

- **Giữ như ADR 0028** (đặt ngay với quyền riêng): một người giữ cả quyền đặt hạn mức và quyền lập đơn bán thì tự mở được hạn mức cho mình.
- **Mọi thay đổi hạn mức đều duyệt:** giảm hạn mức là siết rủi ro, chờ duyệt chỉ làm chậm.

## Hệ quả

- Kiểm soát hạn mức công nợ có hai người cho chiều nới. Vai trò mẫu Giám đốc và Kế toán trưởng giữ `:approve`; Trưởng phòng kinh doanh giữ `:update`.
- Có API mới `/api/customer-credit-limit-changes` (danh sách, duyệt, từ chối, hủy) và mã lỗi mới; giao diện hiện hàng chờ.
- Tenant đã có phải giao tay quyền mới.
- ADR 0028 giữ nguyên nội dung; phần hạn mức công nợ của nó được thay bởi ADR này.
- Xem lại khi: cần hạn mức nhiều cấp theo số tiền (luồng duyệt như chứng từ).
