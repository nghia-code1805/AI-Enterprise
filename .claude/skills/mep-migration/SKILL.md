---
name: mep-migration
description: Tạo hoặc sửa migration Flyway cho MEP đúng quy ước ADR 0005 — tên V<yyyyMMddHHmm>__<schema>_<mô_tả>.sql trong đúng thư mục schema, ghi rõ schema, tenant_id + Row-Level Security, kiểu numeric cho tiền/số lượng, khung bảng chứng từ (trạng thái, số chứng từ, lưu trữ, trigger chặn xóa), đổi cấu trúc hai bước, nạp tham số pháp lý. Dùng khi cần tạo bảng, thêm/đổi/xóa cột, index, policy RLS, trigger, nạp dữ liệu sẵn (hệ thống tài khoản TT99, tham số pháp lý 2026) hoặc khi người dùng nói "migration", "tạo bảng", "thêm cột", "đổi schema", "Flyway". Không dùng để sửa dữ liệu thật của khách (đó là việc vận hành, không phải migration).
argument-hint: "<schema> <mô tả snake_case> [--table <bảng>] [--document]"
---

# Migration Flyway cho MEP

Quy ước gốc: `CLAUDE.md` (mục Flyway), [`docs/db/quy-uoc.md`](../../../docs/db/quy-uoc.md) (cột chung, kiểu, RLS, trigger, quyền, máy kiểm), ADR 0004 và ADR 0011 (RLS, role, biến phiên), ADR 0005 (schema + Flyway theo module), ADR 0010 (khóa chính), mục 12 (lưu trữ). Hook `check-conventions` tự soát file sau khi ghi; hook `guard-migrations` hỏi lại trước khi sửa migration đã lên `main`.

## 1. Chọn schema

| Module | Schema | Module | Schema |
|---|---|---|---|
| platform | `plt` | manufacturing | `mfg` |
| masterdata | `md` | quality | `qms` |
| sales | `sal` | hr | `hr` |
| purchasing | `pur` | accounting | `acc` |
| inventory | `inv` | finance | `fin` |
| maintenance | `mnt` | reporting | `bi` |

Bảng thuộc module làm chủ dữ liệu (mục 5). Một migration chỉ chạm schema của thư mục chứa nó.

## 2. Tạo file bằng script

```bash
node .claude/skills/mep-migration/scripts/new-migration.mjs <schema> <mo_ta_snake_case> [--table <bang>] [--document] [--dry-run]
```

- Không cờ: file chỉ có phần đầu, dùng cho `alter table`, index, nạp dữ liệu.
- `--table <bang>`: khung bảng nghiệp vụ theo `docs/db/quy-uoc.md`: `id uuid` (không default), `tenant_id`, `version bigint not null`, cột audit `created_*`/`updated_*` đều `not null` và không `default now()`, index tenant, `enable` + `force row level security`, policy `nullif(…)` đúng chuẩn, `comment on table`; kèm dòng gợi ý `unique (tenant_id, id)` (đích khóa ngoại ghép) để bỏ comment khi bảng có bảng dòng.
- `--document`: thêm cột chứng từ (`org_unit_id`, `doc_date`, `doc_no`, `status text` + `check`, `reversal_of_id`, `retention_class`, `retention_until`, `content_hash`), index duy nhất số chứng từ và ba trigger dùng hàm chung của `plt`: `plt.forbid_delete_unless_draft()` (MEP01), `plt.forbid_change_when_posted()` (MEP02) và `plt.forbid_status_regression()` (MEP04), kèm dòng mẫu (comment) gắn `plt.forbid_line_change_when_header_posted('<schema>.<bảng>', '<bảng>_id')` (MEP02) cho bảng dòng; không tạo hàm riêng mỗi schema.
- `--dry-run`: chỉ in ra, không ghi.

Script đặt phiên bản theo giờ máy và luôn lớn hơn mọi phiên bản đã có, nên không trùng giữa các thư mục. Mô tả viết snake_case tiếng Anh theo `docs/thuat-ngu.md` (ví dụ `create_sales_order`).

Khung mẫu đã khớp quy ước chốt ở M2 (ADR 0010, 0011): không còn phần chờ chốt. Điền mô tả tiếng Việt vào `comment on table`, thêm cột nghiệp vụ, bỏ các dòng gợi ý không dùng. Script chỉ sinh khung; sửa quy ước thì sửa `docs/db/quy-uoc.md` và script cùng lúc.

## 3. Viết nội dung

- Ghi rõ schema ở mọi đối tượng (`create table sal.x`, `on sal.x`, `foreign key (tenant_id, x_id) references sal.x (tenant_id, id)` — khóa ngoại ghép, không `references sal.x(id)` một cột).
- Tham chiếu module khác: chỉ cột id + comment bảng đích, không khóa ngoại (`customer_id uuid not null -- id của md.customer`).
- Tiền VND `numeric(19,0)`; đơn giá, số lượng `numeric(19,4)`. Không dùng kiểu số thực.
- Bảng dùng chung mọi tenant: thêm `-- global: <lý do>` ngay trên `create table` **và** để comment bảng bắt đầu bằng `global:`; không có `tenant_id`/RLS.
- Policy RLS đúng nguyên văn khung mẫu (`using` và `with check` cùng biểu thức `nullif(current_setting('app.tenant_id', true), '')::uuid`) cùng `enable` và `force row level security`; không thêm policy permissive khác.
- Bảng dòng của chứng từ nằm cùng schema với bảng đầu: khóa ngoại ghép `foreign key (tenant_id, <đầu>_id) references <schema>.<đầu> (tenant_id, id)`, bảng đầu có `unique (tenant_id, id)`, và một index bắt đầu bằng đúng các cột của khóa ngoại.
- Trạng thái `text` + `check`, không enum PostgreSQL; chuỗi có giới hạn nghiệp vụ `varchar(n)`; thời điểm `timestamptz`.
- Bảng chỉ thêm dòng: `revoke update, delete on <bảng> from mep_app`, trigger `plt.append_only()` (MEP03) cho `before update or delete … for each row` và một trigger `plt.append_only()` nữa cho `before truncate … for each statement`.
- Trigger của chứng từ (`--document` đã sinh cho bảng đầu): trigger `before` cùng sự kiện chạy theo thứ tự tên, nên giữ `…_forbid_change_when_posted` đứng trước `…_forbid_status_regression` để dòng `POSTED` báo `MEP02` trước. Bảng dòng gắn `plt.forbid_line_change_when_header_posted('<schema>.<đầu>', '<cột trỏ đầu>')` cho `before insert or update or delete`: nó chặn sửa dòng khi đầu đã ghi sổ **và lấy khóa chia sẻ trên đầu**, nên ứng dụng sửa dòng con phải nạp gốc bằng `PESSIMISTIC_FORCE_INCREMENT` (`rules/java-backend.md`).
- Hàm `SECURITY DEFINER` đa tenant (worker liệt kê hoặc dọn chéo tenant): chủ là `mep_cross_tenant`, tạo và thay trong khối `set role mep_cross_tenant; …; reset role;`, `set search_path = pg_catalog, pg_temp`, `revoke all … from public` rồi `grant execute … to mep_app`, chỉ trả id, tenant, số đếm ([ADR 0016](../../../docs/adr/0016-ham-security-definer-da-tenant.md), `docs/db/quy-uoc.md`). Mẫu: `V202611241000__plt_cross_tenant_and_idempotency_purge.sql`, `V202611241200__plt_outbox.sql`.
- `comment on table` (bắt buộc) và `comment on column` (cột quan trọng) bằng tiếng Việt.
- Migration dữ liệu trên bảng có `tenant_id` phải tự đặt `app.tenant_id`: `force row level security` áp cả `mep_owner` (ADR 0011).
- Nạp dữ liệu sẵn:
  - Tham số pháp lý vào `plt.legal_param` (migration trong thư mục `plt`): mỗi dòng có `effective_from`, `source_doc`; số liệu 2026 theo mục 8 — đối chiếu văn bản gốc.
  - Hệ thống tài khoản TT99 vào `acc` (71 tài khoản cấp 1); không có TK 611, 631.

## 4. Đổi cấu trúc bảng đã có

Rolling deploy chạy song song 2 bản core-api (bản cũ và bản mới), nên làm hai bước:

1. Phát hành 1: thêm cột/bảng mới (nullable hoặc có default), code ghi cả hai nơi hoặc đọc cột mới có dự phòng.
2. Phát hành 2: khi không còn code dùng cái cũ, xóa/đổi tên/đổi kiểu bằng migration mới.

Không bao giờ sửa migration đã lên `main` — sửa sai bằng migration mới.

## 5. Kiểm chứng

- Đọc lại thông báo của hook sau khi ghi file; sửa hết mục bị chặn.
- Chạy `SchemaMigrationIT` và `SchemaLintIT` (cần Docker) hoặc `/verify`. `SchemaLintIT` kiểm quy ước bảng bằng catalog PostgreSQL (RLS đủ bộ, policy chuẩn, khóa chính `id uuid`, comment, kiểu số và thời điểm, khóa ngoại): đỏ thì sửa migration, không nới luật. Docker tắt thì test tự bỏ qua — báo rõ là chưa kiểm chứng được migration.
- Bảng mới có `tenant_id` → cần test cách ly tenant (rules/testing.md).
