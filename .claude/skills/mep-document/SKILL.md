---
name: mep-document
description: Cài đặt một loại chứng từ trong MEP theo đúng vòng đời Nháp → Chờ duyệt → Đã duyệt → Đã ghi sổ — trạng thái, chuyển trạng thái, luồng phê duyệt theo hạn mức, chặn người lập tự duyệt, cấp số chứng từ khi duyệt (tenant + loại + năm, khóa dòng), nhật ký thay đổi, chứng từ đảo thay cho sửa/xóa, ghi outbox cùng transaction, nhãn lưu trữ và mã băm. Dùng khi làm đơn bán, hóa đơn, phiếu kho, đơn mua, phiếu thu/chi, phiếu kế toán, lệnh sản xuất, bảng lương hay bất kỳ "chứng từ", "phiếu", "duyệt", "phê duyệt", "số chứng từ", "chứng từ đảo", "hủy chứng từ" nào. Không dùng cho dữ liệu chủ không có vòng đời duyệt.
---

# Chứng từ và vòng đời

Nguồn: mục 1 (nguyên tắc 5), 9.4 (quy tắc kỹ thuật), 10 (phân quyền, tách nhiệm, hạn mức duyệt), 12 (lưu trữ); `docs/thuat-ngu.md` (tên trạng thái).

## Trạng thái và chuyển trạng thái

`DRAFT → PENDING_APPROVAL → APPROVED → POSTED` (tên enum dự kiến trong `docs/thuat-ngu.md`). Không có trạng thái "đã xóa".

| Chuyển | Ai | Việc hệ thống làm |
|---|---|---|
| tạo / sửa `DRAFT` | người lập (có quyền tạo/sửa) | kiểm tra dữ liệu; khóa lạc quan `@Version`; ghi nhật ký thay đổi |
| xóa `DRAFT` | người lập | được phép — chỉ nháp mới xóa được (trigger chặn ở DB cho mọi trạng thái khác) |
| `DRAFT → PENDING_APPROVAL` | người lập | xác định luồng duyệt từ `plt.approval_flow` theo loại chứng từ + điều kiện (giá trị, vượt hạn mức) |
| duyệt từng bước | người duyệt của bước | **chặn cứng nếu người duyệt = người lập**; ghi `plt.approval_step` (người, thời điểm, quyết định, ý kiến) |
| bước cuối → `APPROVED` | người duyệt cuối | **cấp số chứng từ** (tenant + loại + năm, `SELECT … FOR UPDATE` trên `plt.doc_sequence`); ghi sự kiện vào `plt.outbox_event` **cùng transaction** |
| `APPROVED → POSTED` | hệ thống | xem "Điểm chưa chốt" bên dưới |
| từ chối | người duyệt | về `DRAFT` kèm ý kiến; không cấp số |
| sửa/hủy chứng từ đã duyệt/ghi sổ | — | **không sửa, không xóa**: lập chứng từ đảo (`reversal_of_id` trỏ chứng từ gốc), chứng từ đảo cũng đi hết vòng duyệt |

## Cài đặt

- Mọi bước chuyển trạng thái là một phương thức service `@Transactional` có `@PreAuthorize` với quyền dạng `<chức-năng>:<hành-động>` (`sales.order:approve`…).
- Khóa dòng chứng từ khi duyệt (`@Lock(PESSIMISTIC_WRITE)`) để hai người không duyệt trùng; kiểm tra lại trạng thái sau khi khóa.
- Cấp số, khởi động luồng duyệt, ghi outbox, ghi nhật ký: gọi qua `PlatformApi` (platform làm chủ `doc_sequence`, `approval_*`, `audit_log`, `outbox_event`).
- Ngưỡng tiền của luồng duyệt là tham số của từng doanh nghiệp, không viết cứng (mục 10.4).
- Cặp tách nhiệm (mục 10.3) — ví dụ người lập đơn mua không xác nhận nhập kho của chính đơn đó; thanh toán trong 7 ngày sau khi đổi tài khoản ngân hàng nhà cung cấp phải duyệt thêm một cấp.
- Ghi sổ: tính `content_hash` (SHA-256) trên nội dung chứng từ, đặt `retention_until` = cuối năm tài chính chứa `doc_date` + số năm theo `retention_class` (`R5`/`R10`/`PERM`, mặc định `R10`).
- Cập nhật hiển thị (thông báo chờ duyệt) đi qua polling `/api/updates` (ADR 0007), không đẩy realtime.
- Bảng: tạo bằng `mep-migration … --document`.

## Điểm chưa chốt — hỏi hoặc đề xuất ADR khi gặp

- **Ai đặt `POSTED` cho chứng từ nghiệp vụ:** accounting không được gọi ngược sửa dữ liệu nghiệp vụ, còn module nghiệp vụ không được phụ thuộc accounting. Cần chọn cơ chế (ví dụ đảo phụ thuộc: module nghiệp vụ khai báo interface "đánh dấu đã ghi sổ" ở API của mình, accounting gọi qua đó; hoặc trạng thái ghi sổ chỉ nằm ở phía kế toán) và ghi ADR.
- Định dạng số chứng từ (tiền tố theo loại, có năm hay không) — quyết định khi làm `plt.doc_sequence` ở GĐ 0.

## Test bắt buộc

- Đi đúng vòng đời; chuyển trạng thái sai thứ tự bị từ chối.
- Người lập duyệt chứng từ của chính mình → bị chặn.
- Số chỉ cấp khi duyệt; nháp không có số; hai giao dịch duyệt đồng thời không ra trùng số (Testcontainers).
- Xóa chứng từ không phải nháp → trigger chặn; sửa chứng từ đã duyệt → bị từ chối; chứng từ đảo tham chiếu đúng gốc.
- Duyệt xong có đúng một dòng outbox trong cùng transaction (rollback thì không có).
- Nhật ký thay đổi ghi đủ ai, lúc nào, giá trị cũ/mới.
