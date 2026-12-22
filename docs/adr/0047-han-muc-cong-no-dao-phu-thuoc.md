# ADR 0047: Hạn mức công nợ: sales khai cổng dư nợ, accounting cài đặt

- **Trạng thái:** Đã chấp nhận
- **Ngày:** 2026-12-22
- **Liên quan:** mục 4.1 bước 2, mục 9.7, mục 10.4; ADR 0003 (mục Hệ quả: chiều phụ thuộc), ADR 0034 (công nợ mở), ADR 0022 (luồng duyệt); bản yêu cầu GĐ 2 Q-2, Q-19; điểm chưa chốt "sales đọc dư nợ để kiểm tra hạn mức công nợ" của `.claude/CLAUDE.md`

## Bối cảnh

Đơn bán phải kiểm hạn mức công nợ lúc lưu, đúng tức thời, bằng khóa dòng (mục 4.1, 9.7). Đơn vượt hạn mức đi luồng duyệt Trưởng phòng kinh doanh rồi Giám đốc (mục 10.4).

Dư nợ phải thu nằm ở `acc.open_item` (ADR 0034). Nhưng `accounting` phụ thuộc `sales :: events`, nên `sales` không được gọi `AccountingApi` (ADR 0003). ADR 0003 để ngỏ hai hướng: đảo phụ thuộc, hoặc đưa dữ liệu xuống tầng dưới.

Người dùng chọn đảo phụ thuộc (Q-2) và "mọi đơn qua luồng duyệt" (Q-19) ngày 2026-12-22.

## Quyết định

1. **Đảo phụ thuộc.**
   - `sales` khai interface `ReceivableExposure` ở gói gốc (cạnh `SalesApi`) với hàm `openReceivable(customerId)`: tổng số còn mở của các khoản mở 131 của khách hàng (Nợ trừ Có, VND).
   - `accounting` cài nó bằng một bean đọc `acc.open_item` trong transaction của người gọi, và thêm `"sales"` vào `allowedDependencies` (bên cạnh `sales :: events`).
   - Đúng một bean cài; thiếu thì lõi không khởi động.
2. **Mức dùng hạn mức** của một khách hàng khi kiểm đơn X:

   > dư nợ phải thu (khoản mở 131) + giá trị các đơn bán đã duyệt còn phần chưa lập hóa đơn + giá trị phần chưa lập hóa đơn của chính đơn X

   - Giá trị đơn tính sau thuế.
   - Phần đã lập hóa đơn của một đơn không tính lại, vì nó đã nằm trong khoản mở.
   - `credit_limit = 0` nghĩa là không cho nợ: mọi đơn bán chịu đều vượt hạn mức.
3. **Kiểm dưới khóa.**
   - Trình và duyệt đơn bán lấy khóa advisory độc quyền theo khách hàng (`SalesLocks`, trong transaction), rồi mới tính mức dùng.
   - Hai đơn của cùng khách hàng xếp hàng, nên không lọt hạn mức cùng lúc.
   - Bộ hạch toán ghi SAL-INV không lấy khóa này: hóa đơn chuyển phần "đơn chưa hóa đơn" sang "khoản mở", tổng không đổi.
4. **Luồng duyệt.**
   - Mọi đơn bán đi qua luồng duyệt (Q-19). Tenant cấu hình luồng một cấp cho đơn trong hạn mức.
   - Đơn vượt hạn mức (quyết định lúc trình, cố định đến khi trả về nháp) đi luồng riêng: Trưởng phòng kinh doanh rồi Giám đốc.
   - Cách khai luồng riêng (mã luồng khác mã loại chứng từ, hay cấp duyệt thêm như `extraApprovalLevels` của ADR 0036) chốt ở bản thiết kế. Khung chứng từ được mở rộng nếu cần.
   - Lần duyệt cấp cuối kiểm lại mức dùng. Vẫn vượt hạn mức trong khi đơn đi luồng thường thì từ chối, người lập trả về nháp và trình lại.

Phương án đã loại:

- **`sales` tự giữ dư nợ** từ sự kiện hóa đơn và thu tiền: hai sổ công nợ, lệch khi kế toán khớp tay, bù trừ hay đảo.
- **Đưa dư nợ xuống `masterdata`:** `masterdata` sẽ phải nghe sự kiện kế toán, ngược chiều phụ thuộc.

## Hệ quả

- Một nguồn sự thật cho công nợ (`acc.open_item`), đúng tức thời trong transaction của đơn bán.
- `accounting` phụ thuộc thêm gói gốc của `sales`. `ModularityTests` phải cho phép, và `accounting` vẫn không gọi `sales` để sửa dữ liệu.
- Dư nợ tính theo mọi đơn vị của tenant (công nợ không theo phạm vi đơn vị).
- Bút toán 131 ghi tay (phiếu kế toán, số dư đầu kỳ) cũng vào dư nợ: đúng ý, vì đó là công nợ thật.
- Đóng điểm chưa chốt "sales đọc dư nợ để kiểm tra hạn mức công nợ".
- Xem lại khi: tách `sales` thành service riêng, hoặc cần hạn mức theo đơn vị hay theo ngoại tệ.
