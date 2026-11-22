---
paths:
  - "mep-core/src/main/resources/db/migration/**"
---

# Migration Flyway

Quy ước gốc: `CLAUDE.md` (mục Flyway) và ADR 0005. Hook `check-conventions` soát tự động các điểm dưới đây sau mỗi lần ghi file; quy trình đầy đủ ở skill `mep-migration`.

- **Tạo file bằng script**, không tự đặt tên: `node .claude/skills/mep-migration/scripts/new-migration.mjs <schema> <mo_ta> [--table <bang>] [--document]`. Script lo phiên bản theo thời điểm, không trùng thư mục khác, đúng tiền tố schema.
- **Ghi rõ schema** ở mọi đối tượng: `create table sal.sales_order`, `create index … on sal.sales_order`, `references sal.sales_order(id)`. Không `set search_path`.
- **Chỉ chạm schema của thư mục mình.** Không khóa ngoại sang schema khác; cột tham chiếu module khác chỉ lưu id, comment ghi bảng đích (ví dụ `customer_id uuid not null -- id của md.customer`).
- **Bảng nghiệp vụ** có `tenant_id`, bật RLS và policy cách ly tenant trong cùng migration. Bảng dùng chung mọi tenant (tham số pháp lý, danh mục quyền hệ thống…) ghi `-- global: <lý do>` ngay trên `create table`.
- **Kiểu số:** tiền VND `numeric(19,0)`; đơn giá, số lượng `numeric(19,4)`. Không `real`, `double precision`, `float`, `money`.
- **Chứng từ:** cột trạng thái (`DRAFT | PENDING_APPROVAL | APPROVED | POSTED`), `doc_no` cấp khi duyệt, `doc_date`, `retention_class`/`retention_until`, `content_hash`, trigger chặn xóa khi không còn là nháp (mục 12). Dùng `--document` để có khung.
- **Đổi cấu trúc hai bước:** thêm cột/bảng mới trước; xóa, đổi tên, đổi kiểu ở lần phát hành sau khi code không còn dùng (rolling deploy 2 bản core-api).
- **Không sửa migration đã lên `main`** (hook `guard-migrations` sẽ hỏi lại). Sửa sai bằng migration mới.
- **Dữ liệu nạp sẵn** (tham số pháp lý 2026, hệ thống tài khoản TT99): `insert` có `effective_from`, `source_doc`; đổi luật thì thêm dòng, không `update` dòng cũ. Không có TK 611, 631.
- Comment trong migration và `comment on table/column` bằng tiếng Việt.
- Sau khi thêm migration: chạy `SchemaMigrationTests` (cần Docker) hoặc `/verify`.
