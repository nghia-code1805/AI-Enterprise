---
paths:
  - "mep-core/src/main/resources/db/migration/**"
---

# Migration Flyway

Quy ước gốc: `CLAUDE.md` (mục Flyway), ADR 0005 và [`docs/db/quy-uoc.md`](../../docs/db/quy-uoc.md) (chi tiết cột, kiểu, RLS, trigger, quyền). Hook `check-conventions` soát nhanh các điểm dưới đây sau mỗi lần ghi file; chốt chặn là `SchemaLintIT` trong build. Quy trình đầy đủ ở skill `mep-migration`.

- **Tạo file bằng script**, không tự đặt tên: `node .claude/skills/mep-migration/scripts/new-migration.mjs <schema> <mo_ta> [--table <bang>] [--document]`. Script lo phiên bản theo thời điểm, không trùng thư mục khác, đúng tiền tố schema.
- **Ghi rõ schema** ở mọi đối tượng: `create table sal.sales_order`, `create index … on sal.sales_order`, `foreign key (tenant_id, sales_order_id) references sal.sales_order (tenant_id, id)` (khóa ngoại ghép, xem mục đầu – dòng bên dưới). Không `set search_path`.
- **Chỉ chạm schema của thư mục mình.** Không khóa ngoại sang schema khác; cột tham chiếu module khác chỉ lưu id, comment ghi bảng đích (ví dụ `customer_id uuid not null -- id của md.customer`).
- **Bảng nghiệp vụ** có `id uuid primary key` (không `default`), `tenant_id uuid not null`, `version bigint not null`, `created_at/by` và `updated_at/by` đều `not null`, không `default now()` (ứng dụng đặt theo `Clock`, ADR 0010).
- **RLS đủ bộ trong cùng migration tạo bảng:** `enable row level security`, `force row level security` (chủ bảng `mep_owner` cũng chịu policy) và đúng một policy cách ly với `using` và `with check` là `tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid` (ADR 0011). Không thêm policy permissive khác.
- **Bảng dùng chung mọi tenant** (tham số pháp lý, danh mục quyền hệ thống…) ghi `-- global: <lý do>` ngay trên `create table` và comment bảng bắt đầu bằng `global:`.
- **Đầu – dòng chứng từ:** khóa ngoại ghép `foreign key (tenant_id, <đầu>_id) references <schema>.<đầu> (tenant_id, id)`; bảng đầu có `unique (tenant_id, id)`; khóa ngoại có index bắt đầu bằng đúng các cột của nó (PostgreSQL kiểm khóa ngoại bỏ qua RLS, nên khóa ngoại một cột để lọt dòng chéo tenant).
- **Kiểu:** thời điểm `timestamptz`; trạng thái `text` + `check` (không enum PostgreSQL); chuỗi có giới hạn nghiệp vụ `varchar(n)`.
- **Bảng chỉ thêm dòng:** `revoke update, delete … from mep_app` và trigger `plt.append_only()` (`MEP03`) cho `before update or delete … for each row`, cộng một trigger `before truncate … for each statement` cùng hàm đó (`truncate` không đi qua trigger từng dòng mà chủ bảng có quyền này). Mẫu: `V202611241500__plt_audit_log.sql`.
- **Trigger của chứng từ** (hàm dùng chung của `plt`, không tạo hàm riêng mỗi schema): `plt.forbid_delete_unless_draft()` (`MEP01`), `plt.forbid_change_when_posted()` (`MEP02`) và `plt.forbid_status_regression()` (`MEP04`, chặn lùi trạng thái từ `APPROVED`/`POSTED`). Trigger `before` chạy theo thứ tự tên: giữ `…_forbid_change_when_posted` đứng trước `…_forbid_status_regression` để dòng `POSTED` báo `MEP02` trước. Bảng dòng gắn `plt.forbid_line_change_when_header_posted('<schema>.<đầu>', '<cột trỏ đầu>')` cho `before insert or update or delete`: chặn sửa dòng khi đầu đã ghi sổ (`MEP02`) và lấy khóa chia sẻ trên đầu, nên sửa dòng con từ ứng dụng phải nạp gốc bằng `PESSIMISTIC_FORCE_INCREMENT` (`rules/java-backend.md`).
- **Hàm `SECURITY DEFINER` đa tenant** (đọc hoặc xóa chéo tenant cho worker, [ADR 0016](../../docs/adr/0016-ham-security-definer-da-tenant.md)): tạo **và thay** (`create or replace`) trong khối `set role mep_cross_tenant; …; reset role;`, `set search_path = pg_catalog, pg_temp`, `revoke all … from public` rồi `grant execute … to mep_app`, chỉ trả id/tenant/số đếm (ngoại lệ có ADR: hàm ghi sổ tenant `plt.register_tenant`/`plt.set_tenant_status`, ADR 0021; đừng chép cho việc khác). Mẫu: `V202611241000__plt_cross_tenant_and_idempotency_purge.sql`; `SchemaLintIT` có ba luật `SECURITY_DEFINER_*` (sau M5 còn thêm hàm liệt kê `plt.claim_outbox_events` và `plt.outbox_stats` ở `V202611241200__plt_outbox.sql`, mẫu cho hàm trả bảng). Dòng `set search_path` của hàm không phải vi phạm "không `set search_path`" của migration.
- **Kiểu số:** tiền VND `numeric(19,0)`; đơn giá, số lượng `numeric(19,4)`. Không `real`, `double precision`, `float`, `money`.
- **Chứng từ:** cột trạng thái `text` (`DRAFT | PENDING_APPROVAL | APPROVED | POSTED`), `doc_no` cấp khi duyệt, `doc_date`, `retention_class`/`retention_until`, `content_hash`, ba trigger của bảng đầu (chặn xóa khi không còn là nháp, chặn sửa khi đã ghi sổ, chặn lùi trạng thái; mục 12) và trigger bảo vệ dòng ở bảng dòng. Dùng `--document` để có khung (đủ ba trigger của bảng đầu; trigger của bảng dòng ở dạng mẫu trong comment, bỏ comment khi tạo bảng dòng).
- **Đổi cấu trúc hai bước:** thêm cột/bảng mới trước; xóa, đổi tên, đổi kiểu ở lần phát hành sau khi code không còn dùng (rolling deploy 2 bản core-api).
- **Không sửa migration đã lên `main`** (hook `guard-migrations` sẽ hỏi lại). Sửa sai bằng migration mới.
- **Dữ liệu nạp sẵn** (tham số pháp lý 2026, hệ thống tài khoản TT99): `insert` có `effective_from`, `source_doc`; đổi luật thì thêm dòng, không `update` dòng cũ. Không có TK 611, 631.
- Mọi bảng có `comment on table`; comment trong migration và `comment on table/column` bằng tiếng Việt.
- **Migration dữ liệu trên bảng có `tenant_id`** phải tự đặt `set_config('app.tenant_id', '<uuid>', true)` trước: `force row level security` áp cả `mep_owner`, không đặt thì `insert` bị từ chối còn `update`/`delete` không thấy dòng nào.
- Sau khi thêm migration: chạy `SchemaMigrationIT` và `SchemaLintIT` (cần Docker) hoặc `/verify`.
