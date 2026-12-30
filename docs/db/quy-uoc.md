# Quy ước database

Áp cho mọi migration trong `mep-core/src/main/resources/db/migration/<schema>/`. Quyết định gốc: [ADR 0004](../adr/0004-multi-tenant-rls.md) (cách ly tenant), [ADR 0005](../adr/0005-schema-va-flyway-theo-module.md) (schema và Flyway), [ADR 0010](../adr/0010-khoa-chinh-uuidv7-va-tenant-id-uuid.md) (khóa chính), [ADR 0011](../adr/0011-rls-bien-phien-va-role-database.md) (role, RLS, biến phiên). Tên và cách đặt migration: [CLAUDE.md](../../CLAUDE.md), mục Flyway.

Phần lớn quy ước được `SchemaLintIT` kiểm trong build ([Máy kiểm](#máy-kiểm)); mục nào chưa có máy kiểm thì ghi rõ.

## Tên

- Bảng và cột: `snake_case` tiếng Anh, số ít, theo [thuật ngữ](../thuat-ngu.md) (`sal.sales_order`, `sal.sales_order_line`). Thuật ngữ mới thì thêm vào `thuat-ngu.md` trước.
- Luôn ghi rõ schema ở mọi đối tượng (`create table sal.sales_order`, `on sal.sales_order`, `references sal.sales_order`); không dựa vào `search_path`.
- Index: `<bảng>_<mục đích>_idx`, index duy nhất `…_uq` (ví dụ `sales_order_tenant_idx`, `sales_order_doc_no_uq`).
- Comment (`comment on table`, `comment on column`) bằng tiếng Việt. **Mọi bảng có comment**; cột quan trọng cũng nên có.

## Cột chung

Mọi bảng nghiệp vụ có các cột dưới đây, đều `not null`:

| Cột | Kiểu | Ghi chú |
|---|---|---|
| `id` | `uuid primary key` | UUID v7 do ứng dụng sinh, **không có `default`** |
| `tenant_id` | `uuid not null` | Cách ly bằng RLS (xem dưới) |
| `version` | `bigint not null` | Khóa lạc quan (`@Version`) |
| `created_at`, `updated_at` | `timestamptz not null` | Ứng dụng đặt theo bean `Clock` |
| `created_by`, `updated_by` | `uuid not null` | Người dùng từ `TenantContext` (`TenantContext.SYSTEM_USER_ID` cho job) |

- **Không dùng `default now()`** và không `default` cho `id`, `version`, `created_*`, `updated_*`: ứng dụng đặt, giờ lấy từ `Clock` để test cố định được thời điểm; để database tự đặt thì hai nguồn giờ có thể lệch nhau. Cột trạng thái và lớp lưu trữ của chứng từ có `default` do khung mẫu `--document` đặt sẵn (`DRAFT`, `R10`).
- Khóa chính đúng một cột tên `id`, kiểu `uuid`. Thực thể Java kế thừa `BaseEntity`/`TenantEntity` ([ADR 0012](../adr/0012-nhan-dung-chung-trong-platform.md)) thì ánh xạ khớp bộ cột này.
- Bảng chỉ thêm dòng (nhật ký, sổ chỉ ghi thêm) không sửa dòng nên không cần `version`, `updated_*`, với điều kiện có trigger `plt.append_only()` (cả `before update or delete` lẫn `before truncate`), `revoke` quyền sửa xóa và comment nói rõ là chỉ thêm ([ADR 0017](../adr/0017-co-che-nghiep-vu-dung-chung.md)). Bảng toàn cục của khung job (`plt.shedlock`, `plt.job_run`), `plt.change_feed` (dòng sửa đúng một lần bởi trigger gán phiên bản) và mốc dọn theo tenant `plt.change_feed_horizon` (chỉ hàm dọn ghi; `id` sinh bằng `gen_random_uuid()`, một dòng mỗi tenant) cũng ngoài bộ cột chung, xem ADR đó. `plt.outbox_handled` (ghi nhận cặp sự kiện–handler đã xong) cố ý thiếu `version`, `updated_*` và cả `created_by` (có `handled_at` thay `created_at`; người ghi luôn là worker và tên handler đã nằm ở cột `handler`); nó không gắn `plt.append_only()` vì dòng bị xóa theo khóa ngoại cascade khi dọn sự kiện đã xong.
- Cột phạm vi dữ liệu theo đơn vị (`org_unit_id uuid not null`) thêm khi bảng cần lọc theo pháp nhân, chi nhánh.

## Kiểu dữ liệu

| Nội dung | Kiểu | Không dùng |
|---|---|---|
| Thời điểm | `timestamptz` | `timestamp` (không múi giờ) |
| Ngày (ngày chứng từ, hiệu lực) | `date` | |
| Tiền VND | `numeric(19,0)` | `real`, `double precision`, `float`, `money` |
| Đơn giá, số lượng | `numeric(19,4)` | như trên |
| Tham số pháp lý (tỷ lệ, mức, số lần; `plt.legal_param`, ADR 0027) | `numeric(19,6)` kèm cột đơn vị; dòng đơn vị `VND` phải là số nguyên (check) | như trên |
| Hệ số quy đổi đơn vị tính (`md.uom_conversion.factor`, ADR 0028; không phải số lượng) | `numeric(19,6)`, dương (check) | như trên |
| Trạng thái, loại | `text` + `check (… in (…))` | `enum` của PostgreSQL |
| Chuỗi có giới hạn nghiệp vụ (mã, số chứng từ, mã số thuế) | `varchar(n)` | |
| Chuỗi tự do (ghi chú, mô tả) | `text` | |

- `numeric` luôn khai báo độ chính xác; `numeric` trần bị chặn.
- Trạng thái dùng `text` kèm `check` để thêm giá trị mới chỉ cần đổi ràng buộc, không phải đổi kiểu như `enum`.
- Tham chiếu sang **module khác** (schema khác) chỉ lưu id, **không khóa ngoại**, và ghi bảng đích trong comment: `customer_id uuid not null -- id của md.customer`. Dữ liệu của module khác đọc qua API của nó.

## Mẫu đầu – dòng chứng từ

Bảng dòng nằm cùng schema với bảng đầu, có cột `<đầu>_id`, khóa ngoại và index. Cả hai bảng đều có `tenant_id`.

**Khóa ngoại giữa hai bảng tenant trong cùng schema dùng khóa ghép `(tenant_id, <đầu>_id)`.** Kiểm tra toàn vẹn tham chiếu của PostgreSQL bỏ qua RLS, nên khóa ngoại một cột cho phép dòng của tenant A trỏ vào đầu chứng từ của tenant B mà không bị chặn. Khóa ghép buộc dòng và đầu cùng tenant ([ADR 0011](../adr/0011-rls-bien-phien-va-role-database.md)).

```sql
create table sal.sales_order (
    id uuid primary key,
    tenant_id uuid not null,
    -- … cột chứng từ và cột nghiệp vụ …
    constraint sales_order_tenant_id_uq unique (tenant_id, id)   -- đích của khóa ngoại ghép
);

create table sal.sales_order_line (
    id uuid primary key,
    tenant_id uuid not null,
    sales_order_id uuid not null,
    line_no integer not null,
    quantity numeric(19,4) not null,
    unit_price numeric(19,4) not null,
    -- … version, created_*, updated_* …
    constraint sales_order_line_order_fk
        foreign key (tenant_id, sales_order_id) references sal.sales_order (tenant_id, id)
);

-- Một index bắt đầu bằng đúng các cột của khóa ngoại vừa phục vụ khóa ngoại, vừa đảm bảo số dòng không trùng.
create unique index sales_order_line_order_no_uq on sal.sales_order_line (tenant_id, sales_order_id, line_no);
```

- Khóa ngoại phải có index bắt đầu bằng đúng các cột của nó (`FOREIGN_KEY_WITHOUT_INDEX`).
- Khóa ngoại giữa hai bảng cùng có `tenant_id` trong cùng schema mà không ghép cặp `tenant_id` nguồn với `tenant_id` đích bị `TENANT_FOREIGN_KEY_NOT_COMPOSITE` chặn (ghép chéo như `(tenant_id, x)` trỏ `(id, tenant_id)` cũng bị). Khóa ngoại sang bảng dùng chung (đích không có `tenant_id`) vẫn một cột; khóa ngoại chéo schema bị cấm hẳn (`CROSS_SCHEMA_FOREIGN_KEY`). Bảng mẫu `tst.sample_document_line` dùng khóa ghép `(tenant_id, document_id)`.
- Bảng dòng gắn thêm trigger chặn sửa dòng khi đầu đã ghi sổ (xem [Hàm trigger dùng chung](#hàm-trigger-dùng-chung)).

## Cách ly tenant (Row-Level Security)

Mọi bảng có `tenant_id` bật RLS đầy đủ trong cùng migration tạo bảng ([ADR 0011](../adr/0011-rls-bien-phien-va-role-database.md)):

```sql
create index sales_order_tenant_idx on sal.sales_order (tenant_id);

alter table sal.sales_order enable row level security;
alter table sal.sales_order force row level security;   -- chủ bảng (mep_owner) cũng chịu policy
create policy sales_order_tenant_isolation on sal.sales_order
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);
```

- Biểu thức luôn đúng dạng trên, cả `using` lẫn `with check`; không tự sáng tạo biểu thức khác.
- Index theo tenant: bảng có index nào bắt đầu bằng `tenant_id` (như `unique (tenant_id, id)` hay index của bảng dòng ở trên) thì không cần thêm `…_tenant_idx`.
- `nullif(…, '')` để biến phiên rỗng hoặc chưa đặt cho kết quả `null` (0 dòng) thay vì lỗi ép kiểu.
- Biến `app.tenant_id` do transaction đặt ([ADR 0011](../adr/0011-rls-bien-phien-va-role-database.md)); ngoài transaction đọc, sửa, xóa thấy 0 dòng, còn `insert` bị từ chối `42501` (`WITH CHECK` với tenant null). Repository Spring Data tự mở transaction cho phương thức CRUD kế thừa; bẫy chủ yếu rơi vào `JdbcClient`/`EntityManager` trần và phương thức truy vấn khai báo thêm chưa gắn `@Transactional`.
- Policy chuẩn là policy permissive, áp cho mọi lệnh và mọi role (không ghi `for` và `to`: mặc định là `for all to public`). Thêm policy permissive khác trên bảng tenant làm hở cách ly, nên bị chặn (xem `TENANT_POLICY_WEAKENED`).
- **Bảng phân vùng:** mỗi partition con phải tự bật RLS, `force` và có policy chuẩn, ngoài bảng cha. PostgreSQL không áp policy của bảng cha khi truy cập thẳng partition con (`select … from sal.sales_order_2026`), mà default privileges vẫn cấp DML cho `mep_app` trên partition mới, nên partition thiếu RLS làm lộ dữ liệu tenant khác. Migration tạo partition kèm ngay ba câu `enable`, `force`, `create policy` (như bảng thường). `SchemaLintIT` kiểm cả partition con với bốn luật RLS; các luật khác (comment, khóa chính…) chỉ xét bảng cha.

## Bảng dùng chung mọi tenant (global)

Bảng không có `tenant_id` (tham số pháp lý, danh mục quyền hệ thống…) đánh dấu ở hai nơi:

```sql
-- global: tham số pháp lý dùng chung cho mọi tenant
create table plt.legal_param ( … );
comment on table plt.legal_param is 'global: tham số pháp lý có ngày hiệu lực, dùng chung cho mọi tenant';
```

- Dòng `-- global: <lý do>` ngay trên `create table` để hook `check-conventions` không báo thiếu `tenant_id`.
- Comment của bảng bắt đầu bằng `global:` để `SchemaLintIT` nhận ra (`GLOBAL_TABLE_WITHOUT_MARKER`).
- Bảng global không có RLS; vẫn có khóa chính `id uuid` và comment như mọi bảng. Ngoại lệ duy nhất là bảng của thư viện đòi khóa chính khác (`plt.shedlock`), được miễn lint bằng `EXEMPT_TABLES` của `SchemaLintIT` kèm lý do.

## Hàm trigger dùng chung

Năm hàm ở schema `plt` (migration `V202611221320__plt_shared_trigger_functions.sql` và `V202611240900__plt_document_guard_triggers.sql`), mỗi hàm báo lỗi với SQLSTATE riêng để tầng ứng dụng nhận ra và trả thông điệp phù hợp:

| Hàm | Gắn vào | SQLSTATE | Chặn |
|---|---|---|---|
| `plt.forbid_delete_unless_draft()` | `before delete … for each row` | `MEP01` | Xóa dòng có `status` khác `'DRAFT'`, kể cả `status` NULL (chứng từ đã duyệt hoặc ghi sổ chỉ hủy bằng chứng từ đảo, mục 12.2) |
| `plt.forbid_change_when_posted()` | `before update … for each row` | `MEP02` | Sửa dòng có `status = 'POSTED'` theo giá trị cũ; chuyển `APPROVED` sang `POSTED` vẫn được |
| `plt.append_only()` | `before update or delete … for each row`; `before truncate … for each statement` | `MEP03` | Mọi sửa và xóa trên bảng chỉ thêm dòng, và `truncate` cả bảng |
| `plt.forbid_status_regression()` | `before update … for each row` | `MEP04` | Lùi trạng thái: dòng cũ ở `APPROVED` hoặc `POSTED` chỉ được giữ nguyên trạng thái hoặc đi `APPROVED` sang `POSTED`. Đặt `status` về `NULL` từ `APPROVED` hoặc `POSTED` cũng là lùi. Dòng cũ nháp, chờ duyệt hoặc `NULL` đi đâu cũng được (chờ duyệt bị từ chối thì về nháp) |
| `plt.guard_account_request_status()` | `before insert or update … for each row` của `plt.account_request` | `MEP05` | Dòng mới phải ở `PENDING` (`mep_app` có `insert` trên mọi cột nên không tự chèn dòng đã `CLAIMED`/`DONE`); sau đó trạng thái chỉ đi tiến `PENDING` → `CLAIMED` → `DONE` \| `REJECTED`, dòng đã `DONE` hoặc `REJECTED` không đổi trạng thái ([ADR 0024](../adr/0024-tai-khoan-nguoi-dung-hang-doi-yeu-cau.md)) |
| `acc.check_journal_entry_balanced()` | `constraint trigger … after insert … deferrable initially deferred for each row` của `acc.journal_entry` và `acc.journal_line` | `MEP06` | Lúc commit, bút toán phải có ít nhất hai dòng và tổng Nợ = tổng Có = `total_amount`; thêm dòng vào bút toán của transaction trước cũng bị chặn ([ADR 0032](../adr/0032-so-cai-phieu-ke-toan-va-ky-ke-toan.md)) |
| `acc.guard_posting_event_status()` | `before insert or update … for each row` của `acc.posting_event` | `MEP08` | Dòng mới không được là `IGNORED`; dòng `POSTED` hoặc `IGNORED` không đổi được nữa (hàng đợi của bộ hạch toán chỉ đi tiến; ADR 0033) |
| `acc.guard_clearing_status()` | `before insert or update … for each row` của `acc.clearing` | `MEP08` | Lần khớp mới phải `ACTIVE`; lần khớp `CANCELLED` không đổi được nữa; lần khớp `NETTING` chỉ sang `CANCELLED` khi bút toán của nó đã có bút toán đảo (ADR 0034) |
| `acc.check_journal_entry_period()` | `before insert … for each row` của `acc.journal_entry` | `MEP07` | Kỳ `fiscal_period_id` phải `OPEN` và chứa `entry_date` (khóa dòng kỳ `FOR SHARE`, xếp hàng với khóa kỳ; ADR 0032) |
| `plt.forbid_line_change_when_header_posted('<schema>.<đầu>', '<cột trỏ về đầu>')` | `before insert or update or delete … for each row` của **bảng dòng** | `MEP02` | Thêm, sửa, xóa dòng mà đầu chứng từ (của dòng cũ và/hoặc dòng mới) đang `POSTED`; đổi cột trỏ về đầu để chuyển dòng vào hoặc ra khỏi chứng từ đã ghi sổ cũng bị chặn. Gắn sai tham số (không đúng hai tham số, hoặc tên cột không có trong bảng dòng) thì lỗi `22023` ngay ở thay đổi dòng đầu tiên, không âm thầm bỏ bảo vệ; tên bảng đầu sai thì tự lỗi qua `regclass` |

- `forbid_delete_unless_draft`, `forbid_change_when_posted` và `forbid_status_regression` đọc cột `id` và `status` của dòng cũ (`status` là chữ `DRAFT`, `POSTED`…), nên bảng dùng chúng phải có đúng hai cột đó, và **`status` phải `not null`** (như mọi cột trạng thái, kèm `check`). `plt.append_only()` không đòi cột nào. `plt.forbid_line_change_when_header_posted()` đòi bảng đầu có `id` và `status`, còn bảng dòng có cột trỏ về đầu (tham số thứ hai).
- `plt.fold(text)` không phải trigger: bỏ dấu tiếng Việt và đổi về chữ thường để tìm theo chữ ([ADR 0072](../adr/0072-tim-theo-chu-va-tra-ten-dung-chung.md)). Cột `search_text` của các danh mục trong `md` sinh từ hàm này, nên đổi cách bỏ dấu thì phải sinh lại các cột đó trong cùng migration.
- `forbid_status_regression` và `forbid_change_when_posted` bổ sung nhau, không thay nhau: hàm sau chặn sửa **mọi cột** của dòng đã `POSTED` (`MEP02`), hàm trước chặn **đổi trạng thái lùi** từ `APPROVED` (`MEP04`) mà vẫn cho sửa nội dung khi giữ nguyên trạng thái. Trigger `before` chạy theo thứ tự tên trigger, nên đặt tên `…_forbid_change_when_posted` (xếp trước) và `…_forbid_status_regression`: dòng `POSTED` ra `MEP02` trước.
- Hàm chặn dòng đọc đầu bằng `select status from <đầu> where id = … for share` theo quyền và tenant của người gọi (người gọi cần quyền `update` trên bảng đầu, như `mep_app`). Khóa `share` trên dòng đầu giữ tới hết transaction, xung đột với `update` ghi sổ đầu nhưng không xung đột với khóa của khóa ngoại hay với một `for share` khác. Hệ quả cho việc chờ khóa:
  - sửa dòng trong lúc đầu đang được ghi sổ ở transaction khác thì **chờ** transaction đó xong, rồi đọc lại trạng thái đã commit (`POSTED` thì `MEP02`), nên không còn khe hở dòng lọt vào đầu vừa ghi sổ;
  - ghi sổ đầu thì chờ các thay đổi dòng đang dở của đầu đó;
  - hai thay đổi dòng của cùng một đầu không chặn nhau;
  - chờ quá `lock_timeout` thì lỗi `55P03` (ra 503 `MEP-API-BUSY`), không chờ mãi;
  - cẩn thận **deadlock**: hai transaction cùng sửa dòng của một đầu rồi cùng `update` đầu (ví dụ cập nhật tổng) thì mỗi bên giữ `share` và chờ bên kia; luồng ghi chứng từ nên khóa đầu trước (`select … for update`), rồi mới đụng dòng và sửa đầu.
- Các hàm so sánh bằng `is distinct from`, nên nếu bảng lỡ để `status` NULL thì hành vi vẫn xác định: dòng NULL không phải nháp (xóa bị `MEP01` chặn) và không phải `POSTED` (sửa được, để sửa lại dữ liệu hỏng). `SharedTriggersIT` kiểm cả hai trường hợp.
- Trigger gắn vào bảng nào thì viết trong migration của schema sở hữu bảng đó; không tạo hàm riêng mỗi schema:

```sql
create trigger sales_order_forbid_delete before delete on sal.sales_order
    for each row execute function plt.forbid_delete_unless_draft();
create trigger sales_order_forbid_change_when_posted before update on sal.sales_order
    for each row execute function plt.forbid_change_when_posted();
create trigger sales_order_forbid_status_regression before update on sal.sales_order
    for each row execute function plt.forbid_status_regression();

-- Bảng dòng: tham số là bảng đầu (có schema) và cột trỏ về đầu.
create trigger sales_order_line_forbid_change_when_header_posted
    before insert or update or delete on sal.sales_order_line
    for each row execute function plt.forbid_line_change_when_header_posted('sal.sales_order', 'sales_order_id');
```

- Trigger áp cho mọi role kể cả `mep_owner`, nên là lớp chặn cuối khi quyền bị cấp nhầm.

## Quyền

- Ba role: `mep_owner` (Flyway, chủ bảng), `mep_app` (ứng dụng, chỉ DML), `mep_readonly` (chỉ `select`); chi tiết ở [ADR 0011](../adr/0011-rls-bien-phien-va-role-database.md). Role tạo bởi `infra/db/init/01-roles.sql`. Role thứ tư `mep_cross_tenant` (`NOLOGIN BYPASSRLS`, `infra/db/init/03-cross-tenant.sql`) chỉ để làm chủ hàm `SECURITY DEFINER` đa tenant, xem [mục dưới](#hàm-security-definer-đa-tenant) và [ADR 0016](../adr/0016-ham-security-definer-da-tenant.md).
- PUBLIC bị thu `CONNECT` và `TEMPORARY` trên database nghiệp vụ (`03-cross-tenant.sql`): role mới cần vào database phải được `grant connect on database mep` riêng; chỉ `mep_owner` giữ `TEMPORARY`. `DatabaseRolesIT` kiểm.
- Quyền trên bảng và sequence mới **tự có** nhờ default privileges (trừ schema `bi`: chỉ `mep_readonly`, xem [mục dưới](#view-của-báo-cáo-schema-bi)): mỗi schema có migration `V…__<schema>_grants.sql` cấp `usage` trên schema và `alter default privileges for role mep_owner in schema <schema> …`. Migration tạo bảng không cần `grant`. Thêm schema mới thì thêm migration cấp quyền tương ứng.
- **Bảng chỉ thêm dòng** (nhật ký thay đổi, sổ chỉ ghi thêm) thu bớt quyền ngay trong migration tạo bảng, kèm trigger `plt.append_only()` (ví dụ với `plt.audit_log`):

```sql
revoke update, delete on plt.audit_log from mep_app;
create trigger audit_log_append_only before update or delete on plt.audit_log
    for each row execute function plt.append_only();
```

  `revoke` chặn sớm bằng lỗi quyền (`42501`); trigger là lớp thứ hai (`MEP03`), vẫn chặn khi ai đó cấp lại quyền.
- **Bảng chỉ thêm dòng còn cần trigger `before truncate`:** `truncate` không đi qua trigger từng dòng, và chủ bảng `mep_owner` có quyền `truncate`, nên không có trigger này thì xóa sạch được cả sổ. `plt.append_only()` báo `MEP03` vô điều kiện nên dùng được cho trigger từng câu lệnh:

```sql
create trigger audit_log_forbid_truncate before truncate on plt.audit_log
    for each statement execute function plt.append_only();
```
- **Bảng chứa bản sao nguyên văn của dữ liệu nghiệp vụ** (như `plt.idempotency_record`, chép thân phản hồi của mọi `POST`; `plt.document_index`, chép diễn giải và số tiền của mọi chứng từ, khóa chính `id` chính là id của chứng từ) thu `select` của role báo cáo ngay trong migration tạo bảng: `revoke select on plt.idempotency_record from mep_readonly;`. Báo cáo đọc dữ liệu nghiệp vụ từ bảng gốc, không cần bản sao bóng; `DatabaseRolesIT` kiểm. **Ngoại lệ có chủ ý:** `plt.audit_log` giữ `select` cho `mep_readonly` (báo cáo kiểm toán cần đọc lịch sử thay đổi, vẫn chịu RLS), xem [ADR 0017](../adr/0017-co-che-nghiep-vu-dung-chung.md), mục "Nhật ký thay đổi".
- `mep_app` và `mep_readonly` chỉ được dùng schema, không tạo được đối tượng trong đó; `DatabaseRolesIT` kiểm điều này.
- Migration dữ liệu trên bảng có `tenant_id` phải tự đặt `app.tenant_id`, vì RLS ép cả `mep_owner` ([ADR 0011](../adr/0011-rls-bien-phien-va-role-database.md)).

## View của báo cáo (schema `bi`)

Chỉ schema `bi` có view, và view của `bi` là nơi duy nhất được nối bảng của nhiều schema ([ADR 0060](../adr/0060-bao-cao-doc-cheo-schema-bang-view.md)). Chỉ `mep_readonly` đọc chúng, qua `ReportingQueries`; `mep_app` không có quyền nào ở `bi`, vì view đơn giản của PostgreSQL ghi xuyên được xuống bảng gốc.

- `create view bi.<tên> with (security_invoker = true) as select …`: RLS và quyền của bảng gốc áp theo người gọi. Thiếu nó thì view đọc bằng quyền của `mep_owner`, nên bảng đã thu quyền của `mep_readonly` (lương, dữ liệu cá nhân) lại đọc được.
- Liệt kê cột tường minh, có `tenant_id`; mọi phép nối so cả `tenant_id`. Có `comment on view`.
- Không dùng materialized view: PostgreSQL không bật được RLS trên nó.
- View chặn việc đổi kiểu và xóa cột nó dùng. Migration của module chủ cần đổi cột đó thì `drop view bi.…` rồi tạo lại view ngay trong cùng migration, để không có lúc nào thiếu view (ngoại lệ duy nhất của quy tắc "chỉ chạm schema của thư mục mình").
- Thêm view thì thêm dòng vào bảng dưới và dữ liệu mẫu vào `BiViewsIT` (test duyệt mọi view trong catalog, view rỗng là đỏ).
- Năm luật của `SchemaLintIT`: `VIEW_OUTSIDE_BI`, `VIEW_WITHOUT_SECURITY_INVOKER`, `VIEW_WITHOUT_TENANT_ID`, `VIEW_GRANTED_TO_APP`, `MATERIALIZED_VIEW`.

| View | Bảng gốc |
|---|---|
| `bi.item` | `md.item`, `md.uom` |
| `bi.customer` | `md.customer` |
| `bi.org_unit` | `md.org_unit` |
| `bi.warehouse` | `md.warehouse` |
| `bi.sales_line` | `sal.invoice`, `sal.invoice_line`, `sal.delivery_line`, `sal.sales_return`, `sal.sales_return_line`, `sal.return_receipt_line`, `inv.cost_adjustment`, `pur.supplier_invoice`, `pur.supplier_credit_note`, `pur.supplier_credit_note_line`, `pur.purchase_return_line`, `md.warehouse`, `acc.costing_run`, `acc.costing_run_variance`, `acc.costing_run_late_variance` |
| `bi.cost_movement` | `sal.delivery_line`, `sal.return_receipt_line`, `sal.sales_return_line`, `inv.stock_move` |
| `bi.delivery_invoicing` | `sal.delivery_line`, `sal.invoice`, `sal.invoice_line`, `inv.stock_move` |
| `bi.costing_excess` | `acc.costing_run` |
| `bi.ledger_movement` | `acc.journal_line`, `acc.journal_entry` |
| `bi.stock_on_hand` | `inv.stock_balance`, `md.warehouse` |
| `bi.stock_flow` | `inv.stock_move`, `inv.stock_move_line`, `inv.cost_adjustment`, `inv.stock_count`, `inv.stock_count_line`, `md.warehouse`, `acc.costing_run`, `acc.costing_run_variance`, `acc.costing_run_late_variance` |
| `bi.production_order` | `mfg.production_order` |
| `bi.operation_output` | `mfg.operation_report`, `mfg.operation_report_line`, `mfg.production_order`, `mfg.production_order_operation`, `mfg.work_center` |
| `bi.labor_cost` | `acc.costing_run`, `acc.cost_sheet` |
| `bi.cash_account` | `fin.cash_account` |
| `bi.cash_line` | `acc.journal_line`, `acc.journal_entry`, `fin.receipt`, `fin.payment`, `fin.cash_account` |
| `bi.open_item` | `acc.open_item` |
| `bi.equipment` | `mnt.equipment` |
| `bi.equipment_downtime` | `mnt.downtime`, `mfg.work_center` |
| `bi.capacity_day` | `mfg.capacity_day`, `mfg.work_center` |
| `bi.maintenance_order` | `mnt.maintenance_order` |
| `bi.maintenance_cost` | `mnt.order_part_issue`, `mnt.order_service`, `mnt.maintenance_order` |

## Hàm SECURITY DEFINER đa tenant

Mọi bảng có `tenant_id` bật `FORCE ROW LEVEL SECURITY`, nên ngay cả hàm do `mep_owner` làm chủ cũng chỉ thấy dòng của tenant đang đặt. Việc phải nhìn ngang các tenant (dọn bản ghi quá hạn, liệt kê sự kiện outbox của mọi tenant) viết thành hàm `SECURITY DEFINER` do role `mep_cross_tenant` (`NOLOGIN BYPASSRLS`) làm chủ ([ADR 0016](../adr/0016-ham-security-definer-da-tenant.md)). Hàm đa tenant đầu tiên: `plt.purge_idempotency_records(p_now timestamptz, p_batch integer)`, ở `V202611241000__plt_cross_tenant_and_idempotency_purge.sql`; mẫu để chép. Hàm liệt kê của outbox (`plt.claim_outbox_events`, `plt.outbox_stats`) ở `V202611241200__plt_outbox.sql` là mẫu cho hàm trả bảng.

Migration điền một cột mới cho dữ liệu cũ của mọi doanh nghiệp (ngoại lệ, chạy một lần): `alter table … no force row level security` ở mọi bảng đọc và ghi, `disable trigger user` khi bảng có trigger khóa chứng từ đã ghi sổ, cập nhật, rồi bật lại đủ ngay trong migration đó. Chỉ làm khi cột không nằm trong nội dung băm của chứng từ. Mẫu: `V202702011000__inv_stock_move_related_org_unit.sql`.

Mỗi hàm:

1. **Chủ là `mep_cross_tenant`.** `mep_owner` chỉ có `SET` (không thừa hưởng) với role này, nên tạo hàm trong khối `set role`:
2. **`set search_path = pg_catalog, pg_temp`** đúng nguyên văn, mọi đối tượng trong thân hàm ghi rõ schema.
3. **`revoke all on function … from public`** rồi `grant execute … to mep_app`; không cấp cho `mep_readonly`.
4. **Chỉ trả id, tenant, số đếm**, không trả dữ liệu nghiệp vụ; giới hạn lô `least(greatest(p_batch, 1), <trần>)`. Ngoại lệ có chủ ý duy nhất: `plt.list_open_account_requests` ([ADR 0024](../adr/0024-tai-khoan-nguoi-dung-hang-doi-yeu-cau.md)) trả thêm tên đăng nhập, email và tên hiển thị của yêu cầu còn mở, vì đội vận hành cần chúng để tạo tài khoản (lô tối đa 100, chỉ `PENDING`/`CLAIMED`); và `plt.list_failed_outbox_events` ([ADR 0033](../adr/0033-bo-hach-toan-theo-su-kien.md)) trả thêm loại sự kiện, số lần thử và hai thời điểm của sự kiện `FAILED` (không trả nội dung), vì đội vận hành cần chúng để tìm nguyên nhân trong log (lô tối đa 500).
5. **Thời điểm đi qua tham số** (`p_now`, `p_before`) do người gọi lấy từ bean `Clock`; không `now()` trong logic chọn dòng.
6. **Không giữ khóa trong hàm** (ngoại lệ có chủ ý: hàm ghi sổ tenant của [ADR 0021](../adr/0021-so-tenant-plt-tenant.md), `plt.register_tenant` và `plt.set_tenant_status`, và hàm thêm tham số pháp lý `plt.add_legal_param` của [ADR 0027](../adr/0027-tham-so-phap-ly-chi-ben-van-hanh-ghi.md) (ghi bảng global, từ chối khi `app.tenant_id` đã đặt), ghi dữ liệu và `select … for update` một dòng, vì tạo và tạm ngưng tenant không có tenant nào để chạy dưới RLS; chúng đòi `insert, update` cho `mep_cross_tenant`, từ chối chạy trong transaction của tenant và `mep_app` không có quyền ghi trực tiếp lên bảng đó; cùng kiểu: ba hàm đổi trạng thái hàng đợi yêu cầu tài khoản `plt.claim_account_request`, `plt.complete_account_request`, `plt.reject_account_request` của [ADR 0024](../adr/0024-tai-khoan-nguoi-dung-hang-doi-yeu-cau.md), khóa dòng yêu cầu rồi đổi trạng thái, mà `mep_app` chỉ được thêm dòng `PENDING` và ghi `provisioned_at`; và `plt.retry_failed_outbox_event` của [ADR 0033](../adr/0033-bo-hach-toan-theo-su-kien.md), đưa một sự kiện `FAILED` về `PENDING` (`update` một dòng có điều kiện trạng thái, cần `update` trên các cột trạng thái cho `mep_cross_tenant`), vì sự kiện thuộc tenant bất kỳ còn client vận hành không có tenant; và `hr.accept_time_punches` của [ADR 0062](../adr/0062-cham-cong-tu-luot-quet-the.md), khóa dòng máy chấm công rồi thêm lượt quẹt vào doanh nghiệp của máy đó, vì gateway không có tenant; không chép mẫu này cho việc khác khi chưa có ADR) (khóa nhả ngay khi câu lệnh xong): hàm chỉ liệt kê hoặc xóa theo hạn; việc cần khóa chạy từng việc một trong transaction theo tenant, dưới RLS thường.
7. Quyền trên bảng cấp cho `mep_cross_tenant` tối thiểu, trong migration của hàm cần nó (`grant select, delete on plt.idempotency_record to mep_cross_tenant`), và `usage, create` trên schema chứa hàm (một lần cho mỗi schema).

```sql
set role mep_cross_tenant;

create function plt.purge_idempotency_records(p_now timestamptz, p_batch integer)
    returns integer
    language sql
    security definer
    set search_path = pg_catalog, pg_temp
as $function$ … $function$;

revoke all on function plt.purge_idempotency_records(timestamptz, integer) from public;
grant execute on function plt.purge_idempotency_records(timestamptz, integer) to mep_app;

reset role;
```

**Thay hàm ở migration sau** cũng phải `set role mep_cross_tenant; create or replace function …; reset role;`: `create or replace` đòi người chạy là chủ hàm, mà `mep_owner` có `SET` chứ không `INHERIT`, nên ngoài khối này bị từ chối "must be owner of function". `create or replace` giữ nguyên chủ và quyền đã cấp; đổi chữ ký là hàm mới nên phải `revoke` và `grant` lại. Tạo hàm bằng `mep_owner` thì chủ sai (`SECURITY_DEFINER_WRONG_OWNER`).

Migration đầu tiên dùng role này mở bằng khối `do $$ … $$` kiểm role có tồn tại, ném lỗi tiếng Việt chỉ về `infra/db/init/03-cross-tenant.sql` (volume dev tạo trước M5 chưa có role). Ba luật lint dưới đây kiểm điểm 1–3; điểm 4–7 giữ bằng review.

## Máy kiểm

`SchemaLintIT` (`mep-core/src/test/java/vn/mep/SchemaLintIT.java`, cần Docker) chạy `SchemaLinter` trên database đã migrate xong, đọc catalog PostgreSQL (`pg_class`, `pg_attribute`, `pg_constraint`, `pg_index`, `pg_policy`, `pg_type`, `pg_proc`). Phạm vi: 12 schema của module và schema `tst` của test; bảng `plt.flyway_schema_history` do Flyway tạo và `plt.shedlock` của ShedLock (khóa chính phải là `name` và hai cột thời điểm phải là `timestamp` UTC chứ không phải `timestamptz` để không phụ thuộc múi giờ phiên, [ADR 0017](../adr/0017-co-che-nghiep-vu-dung-chung.md)) được miễn khỏi lint. Bảng nào trái quy ước thì build đỏ, thông báo ghi tên luật và tên đối tượng.

Hai fixture tự kiểm bộ kiểm (`mep-core/src/test/resources/db/lint/`): `bad-conventions.sql` phải bắt đủ từng luật, `good-conventions.sql` không được bị báo gì.

| Luật (`LintRule`) | Bắt khi |
|---|---|
| `PRIMARY_KEY_NOT_ID_UUID` | Bảng không có khóa chính đúng một cột tên `id` kiểu `uuid` |
| `TABLE_COMMENT_MISSING` | Bảng không có comment hoặc comment rỗng |
| `GLOBAL_TABLE_WITHOUT_MARKER` | Bảng không có `tenant_id` mà comment không bắt đầu bằng `global:` |
| `TENANT_ID_NOT_UUID_NOT_NULL` | Cột `tenant_id` không phải `uuid not null` |
| `RLS_NOT_ENABLED` | Bảng (kể cả partition con) có `tenant_id` chưa `enable row level security` |
| `RLS_NOT_FORCED` | Bảng (kể cả partition con) có `tenant_id` chưa `force row level security` |
| `TENANT_POLICY_MISSING` | Bảng (kể cả partition con) có `tenant_id` không có policy chuẩn (xem dưới) |
| `TENANT_POLICY_WEAKENED` | Bảng (kể cả partition con) có `tenant_id` có policy permissive không đạt chuẩn (lệnh hẹp hơn, role hẹp hơn, biểu thức khác, `with check` lỏng…) |
| `FLOATING_POINT_OR_MONEY_COLUMN` | Cột `real`, `double precision` hoặc `money` |
| `NUMERIC_WITHOUT_PRECISION` | Cột `numeric` không khai báo độ chính xác |
| `TIMESTAMP_WITHOUT_TIME_ZONE` | Cột `timestamp without time zone` |
| `CROSS_SCHEMA_FOREIGN_KEY` | Khóa ngoại trỏ sang bảng ở schema khác |
| `FOREIGN_KEY_WITHOUT_INDEX` | Khóa ngoại không có index nào bắt đầu bằng đúng các cột của nó (index một phần hoặc chưa hợp lệ không tính) |
| `TENANT_FOREIGN_KEY_NOT_COMPOSITE` | Khóa ngoại giữa hai bảng cùng có `tenant_id`, cùng schema, mà không ghép cặp `tenant_id` nguồn với `tenant_id` đích (khóa ngoại sang bảng dùng chung và khóa ngoại chéo schema không thuộc luật này) |
| `ENUM_TYPE` | Có kiểu `enum` của PostgreSQL trong schema được kiểm |
| `SECURITY_DEFINER_WITHOUT_SEARCH_PATH` | Hàm `SECURITY DEFINER` không có đúng `search_path=pg_catalog, pg_temp` (không đặt, hoặc đặt giá trị khác như `public`) |
| `SECURITY_DEFINER_EXECUTABLE_BY_PUBLIC` | Hàm `SECURITY DEFINER` mà PUBLIC còn `EXECUTE`: `proacl` null (quyền mặc định) hoặc có mục cấp cho PUBLIC |
| `SECURITY_DEFINER_WRONG_OWNER` | Hàm `SECURITY DEFINER` có chủ khác `mep_cross_tenant` |
| `DOCUMENT_TABLE_WITHOUT_GUARD_TRIGGER` | Bảng có đủ sáu cột của khung chứng từ (`status`, `doc_no`, `doc_date`, `retention_class`, `retention_until`, `content_hash`) thiếu một trong ba trigger `before … for each row` đang bật: `plt.forbid_delete_unless_draft()` ở `delete`, `plt.forbid_change_when_posted()` và `plt.forbid_status_regression()` ở `update` (mục 12.2, ADR 0044) |
| `DOCUMENT_LINE_WITHOUT_GUARD_TRIGGER` | Bảng dòng của chứng từ (khóa ngoại sang bảng chứng từ, cột khóa ngoại không có chỉ mục duy nhất) thiếu `plt.forbid_line_change_when_header_posted(…)` ở `insert`, `update` và `delete`; thẻ một – một như `acc.fixed_asset` không phải dòng (ADR 0044) |

**Policy chuẩn của bảng tenant** là một policy `for all`, `to public`, permissive, có `using` đúng biểu thức chuẩn và `with check` để trống hoặc đúng biểu thức chuẩn. Biểu thức so với dạng PostgreSQL 17 in lại (`pg_get_expr`) sau khi viết thường và gộp khoảng trắng: `(tenant_id = (nullif(current_setting('app.tenant_id'::text, true), ''::text))::uuid)`; so bằng chứ không so chuỗi con, nên `… or true`, so sánh cột khác hay `with check (true)` đều không lọt. Policy permissive được OR với nhau nên một policy lỏng làm hở cách ly dù đã có policy chuẩn; vì vậy mọi policy permissive khác chuẩn đều bị `TENANT_POLICY_WEAKENED` (và bảng chỉ có policy lỏng thì bị thêm `TENANT_POLICY_MISSING`). Policy restrictive không bị luật này báo. Đổi phiên bản PostgreSQL mà cách in biểu thức đổi thì sửa hằng `CANONICAL_TENANT_POLICY` trong `SchemaLinter` (fixture đúng sẽ đỏ ngay).

**Máy chưa kiểm** (giữ bằng review và hook `check-conventions`): bộ cột chung `version`, `created_*`, `updated_*`; ràng buộc `check` của trạng thái; trigger và `revoke` của bảng chỉ thêm; nội dung tiếng Việt của comment; `varchar(n)` so với `text`.

Chạy riêng:

```bash
./mvnw -B -pl mep-core -am verify -DskipUTs -Dit.test=SchemaLintIT -Dsurefire.failIfNoSpecifiedTests=false -Dfailsafe.failIfNoSpecifiedTests=false
```
