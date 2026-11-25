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
| bước cuối → `APPROVED` | người duyệt cuối | **cấp số chứng từ** (tenant + loại + năm, `SELECT … FOR UPDATE` trên `plt.doc_sequence`); service nghiệp vụ gọi `PlatformApi.publish` với sự kiện của mình **cùng transaction** (khung chứng từ không tự ghi outbox) |
| `APPROVED → POSTED` | hệ thống | xem "Điểm chưa chốt" bên dưới |
| từ chối | người duyệt | về `DRAFT` kèm ý kiến; không cấp số |
| sửa/hủy chứng từ đã duyệt/ghi sổ | — | **không sửa, không xóa**: lập chứng từ đảo (`reversal_of_id` trỏ chứng từ gốc), chứng từ đảo cũng đi hết vòng duyệt |

## Cài đặt

- **Dùng khung chứng từ của `platform` (M5, [ADR 0017](../../../docs/adr/0017-co-che-nghiep-vu-dung-chung.md), mục "Khung chứng từ"), không tự cài lại vòng đời.** Thực thể kế thừa `DocumentEntity` (`vn.mep.platform.kernel`; thêm `@AuditTrail`, `@Table` có `schema`, bảng sinh bằng `--document`), chỉ làm ba việc: khai `documentType()` (mã loại, chữ hoa), khai `contentForHash()` (nội dung đã ghi sổ gồm cả dòng, giá trị đã chuẩn hóa scale bằng `Amounts` như cột) và viết các hàm sửa dữ liệu nghiệp vụ, mỗi hàm gọi `requireDraft()` trước khi đổi. Đổi trạng thái chỉ qua `DocumentLifecycle` (`submit`, `approve`, `returnToDraft`, `markPosted`; gọi trong transaction ghi đang chạy, ngoài transaction hay trong transaction chỉ đọc là lỗi). **Cấp số và luồng duyệt không phải việc của module nghiệp vụ:** `DocumentNumberAllocator` và `ApprovalFlowResolver` nằm ở `vn.mep.platform.internal.document` (module khác không dùng được, `ModularityTests` chặn) và `platform` cung cấp **đúng một** bean mỗi loại (GĐ 0: `plt.doc_sequence`, luồng duyệt theo hạn mức); module nghiệp vụ không cài, không đăng ký bean thứ hai (hai bean làm `DocumentLifecycle` ném `NoUniqueBeanDefinitionException`). Cấu hình đánh số cho loại chứng từ mới là dữ liệu hoặc cấu hình của `platform`; chưa có thì duyệt báo `MEP-PLT-NUMBERING-UNAVAILABLE` (503). Khung đã làm: kiểm trạng thái nguồn, **chặn người lập tự duyệt** (`MEP-PLT-SELF-APPROVAL`), cấp số **khi duyệt**, `retention_until` theo năm dương lịch, `content_hash` SHA-256 lúc ghi sổ. Việc còn lại của service nghiệp vụ: `@PreAuthorize`, ghi outbox (`PlatformApi.publish`) và `notifyChange` cùng transaction, `flush` trước `markPosted`. Sửa **dòng con** của chứng từ phải nạp chứng từ bằng `@Lock(PESSIMISTIC_FORCE_INCREMENT)` (mẫu: `SampleVoucherService.editLine`) để `version` của gốc, tức `ETag`, tăng theo; nạp bằng khóa này đã tăng `version` của gốc một lần, nên so `ETags.requireVersion(chứng từ, ifMatchVersion + 1)`. Không khai lại `markSubmitted/markApproved/markReturnedToDraft/markPosted/requireDraft` ở lớp con và không gọi bốn hàm `mark…` ngoài `vn.mep.platform.internal.document`: `DOCUMENT_ENTITY_SUBCLASSES_DO_NOT_SHADOW_LIFECYCLE` và `DOCUMENT_TRANSITIONS_ONLY_VIA_LIFECYCLE` chặn trong build.
- Mọi bước chuyển trạng thái là một phương thức service `@Transactional` có `@PreAuthorize` với quyền dạng `<chức-năng>:<hành-động>` (`sales.order:approve`…).
- Khóa dòng chứng từ khi duyệt (`@Lock(PESSIMISTIC_WRITE)`) để hai người không duyệt trùng; kiểm tra lại trạng thái sau khi khóa.
- Cấp số và luồng duyệt do `DocumentLifecycle` làm (platform làm chủ `doc_sequence`, `approval_*`); ghi outbox và `notifyChange` gọi qua `PlatformApi` (platform làm chủ `outbox_event`); nhật ký thay đổi tự ghi nhờ `@AuditTrail`.
- Ngưỡng tiền của luồng duyệt là tham số của từng doanh nghiệp, không viết cứng (mục 10.4).
- Cặp tách nhiệm (mục 10.3) — ví dụ người lập đơn mua không xác nhận nhập kho của chính đơn đó; thanh toán trong 7 ngày sau khi đổi tài khoản ngân hàng nhà cung cấp phải duyệt thêm một cấp.
- Ghi sổ (khung chứng từ làm sẵn): tính `content_hash` (SHA-256) trên nội dung chứng từ, đặt `retention_until` (lúc duyệt) = 31/12 của năm dương lịch chứa `doc_date` + số năm theo `retention_class` (`R5`/`R10`/`PERM`, mặc định `R10`).
- Cập nhật hiển thị (thông báo chờ duyệt) đi qua polling `/api/updates` (ADR 0007), không đẩy realtime.
- Bảng: tạo bằng `mep-migration … --document`.

## Điểm chưa chốt — hỏi hoặc đề xuất ADR khi gặp

- **Ai đặt `POSTED` cho chứng từ nghiệp vụ:** accounting không được gọi ngược sửa dữ liệu nghiệp vụ, còn module nghiệp vụ không được phụ thuộc accounting. Cần chọn cơ chế (ví dụ đảo phụ thuộc: module nghiệp vụ khai báo interface "đánh dấu đã ghi sổ" ở API của mình, accounting gọi qua đó; hoặc trạng thái ghi sổ chỉ nằm ở phía kế toán) và ghi ADR.
- Định dạng số chứng từ (tiền tố theo loại, có năm hay không) — quyết định khi làm `plt.doc_sequence` ở GĐ 0. Hiện chỉ test có bộ cấp số (`SampleVoucherNumberAllocator`, ở `vn.mep.testsupport.sample`): gỡ nó khi `platform` có bộ cấp số thật, vì hai bean làm `DocumentLifecycle` ném `NoUniqueBeanDefinitionException`.
- **Tách nhiệm khi người duyệt đã sửa hoặc trình chứng từ:** khung mới chặn người duyệt trùng `createdBy`; người duyệt trả chứng từ về nháp, sửa rồi tự trình và tự duyệt vẫn lọt. Làm cùng luồng duyệt thật ở GĐ 0 (điểm chưa chốt ở `.claude/CLAUDE.md`, chi tiết ở ADR 0017, mục "Khung chứng từ").
- **Duyệt nhiều cấp:** bước duyệt trung gian không đổi `version` của gốc nên `ETag` đứng yên; xử lý khi có bảng luồng duyệt (GĐ 0).

## Test bắt buộc

- Đi đúng vòng đời; chuyển trạng thái sai thứ tự bị từ chối.
- Người lập duyệt chứng từ của chính mình → bị chặn.
- Số chỉ cấp khi duyệt; nháp không có số; hai giao dịch duyệt đồng thời không ra trùng số (Testcontainers).
- Xóa chứng từ không phải nháp → trigger chặn; sửa chứng từ đã duyệt → bị từ chối; chứng từ đảo tham chiếu đúng gốc.
- Duyệt xong có đúng một dòng outbox trong cùng transaction (rollback thì không có).
- Nhật ký thay đổi ghi đủ ai, lúc nào, giá trị cũ/mới.
- Mẫu để chép: `DocumentLifecycleIT` (vòng đời, tenant, transaction chỉ đọc), `SharedTriggersIT` (`MEP01`, `MEP02`, `MEP04`, bảo vệ dòng) và cổng `DocumentFlowGateIT` (tạo → duyệt → outbox → worker ghi sổ → change feed → nhật ký, kể cả hai người duyệt đồng thời); cổng này gắn `@MepWorkerIntegrationTest` vì cần worker (`rules/testing.md`).
