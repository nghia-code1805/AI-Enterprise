# ADR 0026: Ý kiến của người trình, trả về và duyệt chứng từ

- **Trạng thái:** Đã chấp nhận
- **Ngày:** 2026-12-10
- **Liên quan:** [mục 10.4](../spec/10-phan-quyen.md), [ADR 0017](0017-co-che-nghiep-vu-dung-chung.md) (khung chứng từ), [ADR 0022](0022-tach-nhiem-nguoi-duyet-da-sua-hoac-trinh.md) (lịch sử `plt.document_event`, ngoại lệ tách nhiệm), [ADR 0014](0014-quy-uoc-rest-api.md) (lỗi 400)

## Bối cảnh

Đặc tả mục 10.4 nói mỗi lần duyệt ghi "người, thời điểm, quyết định và ý kiến". ADR 0022 thay `plt.approval_step` bằng `plt.document_event` nhưng chưa có chỗ nhận ý kiến: cột `comment` tồn tại, song chỉ mang chuỗi `SEPARATION_EXCEPTION` đánh dấu lần duyệt dùng ngoại lệ tách nhiệm. Giữ hai nghĩa trong một cột nghĩa là người dùng nhập đúng chuỗi đó sẽ giả được dấu ngoại lệ, còn dấu thật thì chiếm chỗ của ý kiến. Người dùng yêu cầu giữ "ý kiến người duyệt" như một tính năng nghiệp vụ (2026-12-09).

## Quyết định

**1. Ý kiến là cột `comment` của dòng lịch sử, ghi cùng dòng hành động.** `DocumentLifecycle` nhận ý kiến ở ba hành động: `submit(doc, comment)`, `approve(doc, comment, exceptionReason)` và `returnToDraft(doc, comment)`. `submit(doc)` và `approve(doc)` không ý kiến giữ nguyên. Hàm `approve(doc, reason)` (tham số `String` thứ hai là lý do ngoại lệ chứ không phải ý kiến, dễ bị truyền nhầm ý kiến vào) bị gỡ: xin ngoại lệ đi qua `approve(doc, comment, exceptionReason)`. Ý kiến được bỏ khoảng trắng hai đầu, chuỗi trống là không có, tối đa 500 ký tự (khớp cột `varchar(500)`). Vượt hạn thì `MEP-API-VALIDATION` (400, `errors[]` có field `comment`), kiểm **trước** khi khóa chứng từ để lỗi nhập liệu đến trước lỗi trạng thái; không thêm mã lỗi mới.

**2. Bắt buộc khi trả về nháp, tùy chọn khi trình và duyệt.** Người trả chứng từ về phải nói sửa gì thì người lập mới làm tiếp được. Hàm `returnToDraft(doc)` không ý kiến bị gỡ; thiếu hoặc trống là 400, chứng từ không đổi và không ghi gì. Trình và duyệt cho phép bỏ trống: bắt buộc ở đó cần một quy tắc ngưỡng (ví dụ chỉ ở cấp duyệt cuối) mà chưa có yêu cầu nghiệp vụ.

**3. Dấu ngoại lệ tách nhiệm là cột riêng** `plt.document_event.separation_exception boolean` (migration `V202612101000`; ràng buộc chỉ cho phép trên dòng `APPROVE`). Ý kiến và lý do ngoại lệ là hai thứ khác nhau: ý kiến hiện ở lịch sử cho người cùng làm việc, lý do (10–500 ký tự, bắt buộc) ghi ở `plt.separation_exception` cho báo cáo hậu kiểm. Bảng chỉ thêm dòng nên không sửa được dòng cũ: dòng `APPROVE` ghi trước migration (chỉ có ở database dev và test, chưa tenant thật nào dùng khung này) vẫn mang `comment = 'SEPARATION_EXCEPTION'` với cờ `false`, và lớp đọc **không** ánh xạ lại chúng. Ánh xạ theo chuỗi sẽ cho người dùng gõ đúng chuỗi đó vào ý kiến để giả dấu ngoại lệ (`DocumentCommentIT.typingTheOldMarkerAsACommentDoesNotForgeAnException`); dòng cũ hiện ra như một ý kiến bình thường, chấp nhận được vì không có dữ liệu thật.

**4. Lịch sử đọc bằng `DocumentLifecycle.history(document)`** trả `List<DocumentHistoryEntry>` (hành động, cấp duyệt, người, thời điểm, ý kiến, có dùng ngoại lệ không) theo thứ tự ghi, gồm cả dòng sửa (`EDIT`) mà giao diện duyệt thường ẩn. Hàm không kiểm quyền: service của module nghiệp vụ kiểm quyền đọc chứng từ rồi mới trả cho client, và module đó tự mở endpoint `GET …/history` của mình (chứng từ mẫu của test có sẵn mẫu: `SampleVoucherController`). Tên người hiển thị tra ở API người dùng, lịch sử chỉ mang `actorId`.

Phương án đã loại:

- **Endpoint chung `GET /api/documents/{loại}/{id}/history` ở `platform`:** `platform` không biết quyền đọc của từng loại chứng từ, nên phải thêm bảng ánh xạ loại chứng từ sang quyền; việc đó cần ADR riêng và chưa có chứng từ nghiệp vụ nào đòi.
- **Giữ ý kiến chung cột với dấu ngoại lệ:** giả được dấu, và ý kiến của lần duyệt bằng ngoại lệ bị mất.
- **Bắt buộc ý kiến ở cả ba hành động:** làm chậm việc duyệt thường ngày mà không đem thêm thông tin; có thể siết sau theo cấu hình của tenant.

## Hệ quả

- Giao diện: nhập ý kiến ở hộp thoại trình, trả về và duyệt, hiển thị ở `mep-approval-history`. Bản chép tay `ApprovalHistoryEntry` của `mep-web` (ADR 0018, quyết định 8) thay bằng kiểu sinh ra khi có endpoint lịch sử thật đầu tiên của một module nghiệp vụ; hình dạng đó khác `DocumentHistoryEntry` (nó có `id`, `step`, `decision`), nên khi thay phải sửa component, không chỉ đổi kiểu.
- Module nghiệp vụ thêm endpoint trình, trả về, duyệt phải cho client gửi `comment` (thân `{"comment": "…"}`, tùy chọn trừ trả về) và chuyển thẳng cho `DocumentLifecycle`, không tự kiểm độ dài; `@Size(max = 500)` ở DTO là tùy chọn vì khung đã kiểm.
- Ý kiến là dữ liệu tự do của người dùng, hiện cho người có quyền đọc chứng từ: không đưa nó vào log, sự kiện outbox hay thông điệp lỗi.
- Lịch sử gồm cả dòng `EDIT` (mỗi người, mỗi chứng từ, mỗi transaction một dòng): chứng từ có nhiều lần sửa lẻ sẽ có lịch sử dài, nên endpoint của module nghiệp vụ lọc bỏ `EDIT` khi giao diện không cần hoặc giới hạn số dòng.
- Ý kiến cho `EDIT` không có (dòng sửa do listener Hibernate ghi, không qua `DocumentLifecycle`).
