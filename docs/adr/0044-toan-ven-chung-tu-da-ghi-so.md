# ADR 0044: Toàn vẹn chứng từ đã ghi sổ: luật kiểm trigger và job băm lại

- **Trạng thái:** Đã chấp nhận
- **Ngày:** 2026-12-23
- **Liên quan:** mục 12 (lưu trữ, không xóa cứng), ADR 0017 (khung chứng từ, mục "Khung chứng từ"), ADR 0016 (hàm đa tenant), ADR 0019 (cảnh báo job), ADR 0032 (sổ cái chỉ thêm), việc 9 GĐ 1

## Bối cảnh

Mục 12.2 đòi chứng từ đã ghi sổ không sửa, không xóa; có `retention_class`, `retention_until` và mã băm SHA-256 để phát hiện sửa. M5 đã có phần lớn:

- khung `DocumentEntity` tính `retention_until` theo nhãn lưu trữ và tính `content_hash` lúc `markPosted`;
- ba trigger dùng chung của `plt` chặn xóa chứng từ không còn nháp (`MEP01`), sửa chứng từ đã ghi sổ (`MEP02`) và lùi trạng thái (`MEP04`);
- trigger của bảng dòng chặn sửa dòng khi đầu đã ghi sổ.

Còn hai lỗ:

1. Trigger chỉ có tác dụng khi migration **nhớ gắn**. Đến nay có hơn mười bảng chứng từ, mỗi bảng tự gắn bằng tay; quên một trigger thì `mep_app` xóa hoặc sửa được chứng từ đã ghi sổ mà không ai biết.
2. Mã băm được tính nhưng không ai tính lại. Người có quyền chủ bảng (tắt trigger, khôi phục sai bản sao lưu, sửa tay khi sự cố) đổi được dữ liệu mà mã băm cũ vẫn nằm yên.

## Quyết định

1. **Luật kiểm của `SchemaLintIT`** (`docs/db/quy-uoc.md`):
   - `DOCUMENT_TABLE_WITHOUT_GUARD_TRIGGER`: bảng có đủ sáu cột của khung chứng từ (`status`, `doc_no`, `doc_date`, `retention_class`, `retention_until`, `content_hash`) phải có ba trigger `before … for each row` đang bật: `forbid_delete_unless_draft` ở `delete`, `forbid_change_when_posted` và `forbid_status_regression` ở `update`.
   - `DOCUMENT_LINE_WITHOUT_GUARD_TRIGGER`: bảng có khóa ngoại sang một bảng chứng từ, theo quan hệ một – nhiều (cột khóa ngoại không có chỉ mục duy nhất), phải có `plt.forbid_line_change_when_header_posted` ở `insert`, `update`, `delete`. Thẻ một – một như `acc.fixed_asset` không phải dòng.

   Build đỏ khi migration mới quên.
2. **Job `document-integrity` của worker** (`platform.internal.document`, cron `mep.jobs.document-integrity.cron`, mặc định 04:00 ngày 1 hằng tháng):
   - Duyệt mọi tenant đang hoạt động (`TenantDirectory`) và mọi loại chứng từ. Loại chứng từ lấy từ metamodel JPA (mọi lớp con của `DocumentEntity`), nên module thêm chứng từ mới không phải đăng ký gì.
   - Mỗi lô 200 chứng từ `POSTED` là một transaction dưới `WorkerScope.callInTenant`. Job tính lại SHA-256 của `contentForHash()` và so với `content_hash`.
   - Mỗi chỗ lệch thành một dòng của `plt.document_integrity_issue`:
     - bảng chỉ thêm, có RLS;
     - mỗi bộ (chứng từ, mã băm lệch) chỉ ghi một dòng (`on conflict do nothing`), nên chạy lại không nhân đôi;
     - dòng giữ số chứng từ, mã băm lưu, mã băm tính lại và thời điểm.
   - Job của `platform` đọc thẳng bảng chứng từ của module khác (`acc.*`, `fin.*`) qua metamodel JPA. Đây là **ngoại lệ có chủ ý** của quy tắc module 4 ("dữ liệu của module khác đọc qua API của nó"): chỉ đọc, không ghi, không join chéo schema, và chỉ dùng phần chung của khung chứng từ (`DocumentEntity.contentForHash()`, `content_hash`) mà `platform` làm chủ. Bắt mỗi module tự cài một cổng băm lại thì module mới quên cài là lọt kiểm tra, ngược mục đích của job.
   - Có sự cố **mới** thì lần chạy kết thúc `FAILED`. Luật cảnh báo "job thất bại" đã có (ADR 0019) báo cho người trực, không cần metric riêng.
3. **Xem sự cố:** `GET /api/document-integrity-issues?documentType=` với quyền `platform.document-integrity:read` (không nhạy cảm). Vai trò mẫu Kế toán trưởng có quyền này; tenant đã có phải giao tay.
4. **Sổ cái** (`acc.journal_entry`, `journal_line`) không phải chứng từ nên không có mã băm. Nó dựa vào cơ chế chỉ thêm: trigger `plt.append_only()` và thu `update`/`delete` của `mep_app` (ADR 0032). Chứng từ nguồn của mọi bút toán đã có mã băm.

## Hệ quả

- Quy tắc "không xóa cứng chứng từ đã ghi sổ" giờ được build chặn, không chỉ dựa vào người viết migration.
- Sửa ngầm ở tầng database chỉ bị **phát hiện**, không bị **ngăn**: người có quyền chủ bảng vẫn sửa được, và việc sửa lộ ra chậm nhất ở lần chạy tháng sau. Không có công cụ "chấp nhận" sự cố: dòng cứ nằm đó để kiểm toán, người xử lý ghi biên bản ngoài hệ thống.
- **Bẫy:** `contentForHash()` phải cho cùng chuỗi trước và sau khi nạp lại từ database. Một thực thể đưa `BigDecimal` chưa chuẩn hóa scale vào nội dung (ví dụ `100` lúc ghi sổ, `100.0000` khi đọc lại) sẽ bị báo **nhầm**. Quy tắc cũ "chuẩn hóa scale bằng `Amounts` như cột" vì vậy thành bắt buộc; test của chứng từ mới nên chạy job một lần.
- Job đọc mọi chứng từ đã ghi sổ mỗi tháng. Khi số chứng từ lớn, có thể chỉ xét chứng từ ghi sổ sau mốc lần trước cộng một mẫu ngẫu nhiên; khi đó xem lại ADR này.
- Chưa làm: file gốc trên object storage có Object Lock (mục 12.2, làm khi có hóa đơn điện tử ở GĐ 2) và danh sách hết hạn lưu trữ hằng năm (mục 12.3).
