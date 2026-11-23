# ADR 0011: Role database, Row-Level Security bắt buộc và biến phiên theo transaction

- **Trạng thái:** Đã chấp nhận
- **Ngày:** 2026-11-22
- **Liên quan:** [kế hoạch base BE + FE](../superpowers/specs/2026-11-22-base-be-fe-design.md) (mốc M2; bảng quyết định ghi số 0010, nhưng ADR đánh số theo thứ tự viết nên là 0011), [ADR 0004](0004-multi-tenant-rls.md) (bổ sung, không thay thế), [ADR 0005](0005-schema-va-flyway-theo-module.md), [mục 9.4](../spec/09-kien-truc.md), [mục 12.2](../spec/12-luu-tru.md), [quy ước database](../db/quy-uoc.md)

## Bối cảnh

[ADR 0004](0004-multi-tenant-rls.md) chọn Row-Level Security nhưng để ngỏ ba điều: ứng dụng kết nối bằng role nào, tên và cách đặt biến phiên, và việc chủ bảng bỏ qua RLS. Trước bảng `plt` đầu tiên phải chốt, vì sai ở đây là lộ dữ liệu giữa tenant:

- PostgreSQL mặc định không áp RLS cho chủ bảng; Flyway tạo bảng nên role chạy Flyway là chủ bảng.
- Kết nối nằm trong pool và dùng lại giữa các request; biến phiên đặt sai chỗ sẽ rò sang request sau.
- Câu lệnh và khóa chạy lâu làm treo cả pool; cần giới hạn thời gian ngay ở database.

## Quyết định

**Ba role**, tạo bởi `infra/db/init/01-roles.sql` (docker-compose chạy khi volume còn trống; Testcontainers chạy cùng script), cả ba `NOSUPERUSER NOCREATEDB NOCREATEROLE NOBYPASSRLS`:

| Role | Dùng cho | Quyền |
|---|---|---|
| `mep_owner` | Flyway chạy migration (`MEP_DB_MIGRATION_USER`); chủ mọi schema và bảng | `connect` và `create` trên database; không dùng lúc ứng dụng chạy |
| `mep_app` | Ứng dụng kết nối (`MEP_DB_USER`) | Chỉ DML (`select`, `insert`, `update`, `delete`) và dùng sequence; không tạo, không sửa cấu trúc |
| `mep_readonly` | Báo cáo | Chỉ `select` |

Mật khẩu trùng tên role chỉ dành cho máy dev và test; môi trường thật tạo role với mật khẩu riêng.

**Quyền cấp bằng default privileges.** Mỗi schema có một migration `V…__<schema>_grants.sql` cấp `usage` trên schema cho `mep_app` và `mep_readonly`, rồi `alter default privileges for role mep_owner in schema <schema>` để bảng và sequence `mep_owner` tạo sau này tự có đúng quyền. Bảng mới không cần `grant` riêng; bảng chỉ thêm dòng thì thu bớt bằng `revoke update, delete` (xem [quy ước database](../db/quy-uoc.md)).

**RLS bắt buộc, kể cả với chủ bảng.** Mọi bảng có `tenant_id` bật `enable row level security` và `force row level security`. `force` làm chủ bảng (`mep_owner`) cũng chịu policy; vì không role nào của MEP có `BYPASSRLS`, không có đường nào đi vòng qua policy (superuser của PostgreSQL vẫn bỏ qua RLS, nhưng ứng dụng, Flyway và báo cáo không dùng nó).

**Policy chuẩn:** một policy `for all`, `to public`, permissive, với `using` và `with check` cùng một biểu thức:

```sql
tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid
```

- `current_setting(…, true)` trả `null` thay vì lỗi khi biến chưa đặt.
- `nullif(…, '')` đóng nốt trường hợp chuỗi rỗng: sau khi một transaction đã đặt `app.tenant_id`, kết nối trả về pool giữ biến ở giá trị rỗng chứ không về "chưa đặt", mà `''::uuid` là lỗi. Với `nullif`, biến rỗng hoặc chưa đặt cho kết quả `null`, so sánh `tenant_id = null` không bao giờ đúng nên truy vấn thấy 0 dòng và ghi bị từ chối.

**Biến phiên đặt trong transaction.** `TenantSessionJpaDialect.beginTransaction` (gắn vào `JpaTransactionManager` ở `PersistenceConfiguration`) chạy một câu `select set_config('app.tenant_id', ?, true), set_config('lock_timeout', ?, true), set_config('statement_timeout', ?, true)` với giá trị bind. Tham số thứ ba `true` giới hạn hiệu lực trong transaction nên kết nối trả về pool tự sạch sau commit hoặc rollback. `app.tenant_id` lấy từ `TenantContext`; không có tenant thì đặt chuỗi rỗng. Mọi transaction (kể cả `REQUIRES_NEW` và chỉ đọc) đi qua đây. Lỗi khi đặt biến làm transaction không bắt đầu, không chạy mà thiếu cách ly.

**Timeout theo profile** (khóa `mep.db.*`, bắt buộc lớn hơn 0 vì trong PostgreSQL giá trị 0 là tắt):

| Profile | `lock_timeout` | `statement_timeout` |
|---|---|---|
| `api` (mặc định) | 5 giây | 30 giây |
| `worker` | 10 giây | 5 phút |

Hai profile cùng dùng `mep_app`; worker chỉ nới timeout cho job dài (MRP, giá thành, tính lương).

## Hệ quả

- **Mọi truy cập database nằm trong transaction.** Ngoài transaction không có `app.tenant_id`: đọc, sửa, xóa thấy 0 dòng (không báo lỗi, dễ lầm với "dữ liệu mất"), còn `insert` bị từ chối với `42501` (`WITH CHECK` so `tenant_id` với tenant null). Phương thức CRUD kế thừa của repository Spring Data tự mở transaction, nên bẫy chủ yếu rơi vào `JdbcClient` hoặc `EntityManager` dùng trần ngoài `@Transactional` và vào phương thức truy vấn khai báo thêm (`findBy…`, `@Query`) mà chưa gắn `@Transactional`. Tenant đọc một lần lúc bắt đầu transaction; đổi `TenantContext` giữa chừng không đổi tenant của transaction đang chạy.
- **Migration dữ liệu trên bảng tenant phải tự đặt `app.tenant_id`.** `FORCE` áp cả `mep_owner`, nên trong migration, câu `insert` vào bảng có `tenant_id` bị từ chối còn `update` và `delete` không thấy dòng nào, trừ khi migration đặt `set_config('app.tenant_id', '<uuid>', true)` trước. Migration đổi cấu trúc (DDL) không bị ảnh hưởng.
- `mep_readonly` cũng chịu RLS: báo cáo phải đặt `app.tenant_id` như ứng dụng.
- **Worker xử lý nhiều tenant** (poller outbox, job cuối kỳ) không thể dùng một biến phiên cố định; sẽ lấy sự kiện qua một hàm `SECURITY DEFINER` (dự kiến `plt.claim_outbox_events`) rồi xử lý từng sự kiện trong transaction riêng có đặt tenant; làm ở M5 và ghi rõ cách đặt `app.tenant_id` ở đó.
- **Khóa ngoại giữa hai bảng tenant trong cùng schema dùng khóa ghép.** Kiểm tra toàn vẹn tham chiếu của PostgreSQL bỏ qua RLS, nên khóa ngoại một cột cho phép dòng của tenant A trỏ vào đầu chứng từ của tenant B. Vì vậy bảng đầu có `unique (tenant_id, id)` và bảng dòng khai báo `foreign key (tenant_id, <đầu>_id) references <schema>.<đầu> (tenant_id, id)`. Mẫu đầy đủ ở [quy ước database](../db/quy-uoc.md); luật kiểm tự động của `SchemaLintIT` làm ở mốc sau.
- Mỗi transaction thêm một câu `select set_config(…)`; chi phí nhỏ, và `SqlCounter` của test đếm cả câu này (reset sau khi mở transaction).
- Tách riêng owner và app nghĩa là lỗi quyền (`42501`) hiện ra ở môi trường chưa chạy migration `grants` cho schema mới; mỗi schema mới phải có migration cấp quyền.
- Xem lại khi có tenant chuyển sang database riêng ([ADR 0004](0004-multi-tenant-rls.md): routing `DataSource`): lúc đó cần xác định lại role và cách cấp quyền cho database đó.
