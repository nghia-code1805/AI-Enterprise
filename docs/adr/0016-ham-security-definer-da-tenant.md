# ADR 0016: Role `mep_cross_tenant` và hàm `SECURITY DEFINER` đa tenant

- **Trạng thái:** Đã chấp nhận
- **Ngày:** 2026-11-24
- **Liên quan:** [kế hoạch M5](../superpowers/plans/2026-11-24-base-m5-co-che-dung-chung.md) (task 3), [ADR 0002](0002-outbox-trong-postgresql.md), [ADR 0004](0004-multi-tenant-rls.md), [ADR 0011](0011-rls-bien-phien-va-role-database.md) (đã hẹn hàm `SECURITY DEFINER` đa tenant ở M5), [ADR 0014](0014-quy-uoc-rest-api.md) (điểm lệch 1: job dọn `plt.idempotency_record` dời sang M5), [docs/db/quy-uoc.md](../db/quy-uoc.md)

## Bối cảnh

Mọi bảng có `tenant_id` bật `FORCE ROW LEVEL SECURITY` ([ADR 0011](0011-rls-bien-phien-va-role-database.md)): chủ bảng `mep_owner` cũng chỉ thấy dòng của tenant đang đặt trong biến phiên `app.tenant_id`, và không role nào của MEP có `BYPASSRLS`. Đó là điều ta muốn với mọi request. Nhưng có việc của worker phải nhìn ngang các tenant:

- **Dọn dữ liệu quá hạn:** `plt.idempotency_record` (M4 hoãn lại vì không có cách xóa chéo tenant), sự kiện outbox đã xử lý, change feed, lịch sử job.
- **Liệt kê việc cần làm:** poller outbox phải biết sự kiện nào của tenant nào đang chờ, trước khi chạy từng sự kiện dưới tenant của nó.

Chỉ role `BYPASSRLS` (hay superuser) đọc hoặc xóa chéo tenant được; hàm `SECURITY DEFINER` do `mep_owner` làm chủ vẫn thấy 0 dòng vì `FORCE`. Ba cách để có quyền đó, và vì sao chỉ chọn một:

- **Cho worker kết nối bằng một role `BYPASSRLS` riêng.** Worker là nơi chạy mọi job và handler của module nghiệp vụ: một lỗi hay một handler viết ẩu ở đó là đọc được dữ liệu mọi tenant. Quyền bỏ qua RLS gắn với cả tiến trình thay vì gắn với từng việc hẹp. Thêm một chuỗi kết nối, một bí mật phải giữ.
- **Thêm policy permissive thứ hai cho role worker.** Policy permissive được OR với nhau nên làm hở cách ly; `SchemaLintIT` cấm (`TENANT_POLICY_WEAKENED`, [quy ước](../db/quy-uoc.md)) và đúng là nên cấm.
- **Hàm `SECURITY DEFINER` hẹp, do một role `BYPASSRLS` không đăng nhập được làm chủ.** Quyền bỏ qua RLS chỉ tồn tại trong thân một hàm làm đúng một việc và chỉ trả số đếm hay id. Chọn cách này ([ADR 0011](0011-rls-bien-phien-va-role-database.md) đã hẹn ở M5).

## Quyết định

**Role `mep_cross_tenant`**, tạo bởi `infra/db/init/03-cross-tenant.sql` (chạy lúc khởi tạo volume, Testcontainers chạy cùng script; chạy lại không lỗi và ép lại thuộc tính):

- `NOLOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE BYPASSRLS NOINHERIT`: không ai đăng nhập bằng nó, nó chỉ làm chủ hàm (hàm `SECURITY DEFINER` chạy với quyền của chủ);
- `grant mep_cross_tenant to mep_owner with inherit false, set true`: **chỉ `mep_owner` có `SET`** (để migration tạo hoặc thay hàm), và không thừa hưởng quyền của nó nên Flyway chạy migration thường vẫn chịu RLS. `mep_app` và `mep_readonly` không có đường nào vào role này; `mep_app` chỉ được `EXECUTE` từng hàm mà migration cấp rõ;
- quyền trên bảng cấp tối thiểu, ngay trong migration của hàm cần nó (hàm đầu tiên: `select, delete` trên `plt.idempotency_record`, và `usage, create` trên schema `plt` để tạo hàm).

**Thu `CONNECT` và `TEMPORARY` của PUBLIC trên database hiện tại** (cùng script): role nào tạo thêm không tự kết nối được; không role ứng dụng nào tạo được schema tạm `pg_temp` để chiếm tên đối tượng của hàm. Ba role `mep_*` đã có `CONNECT` riêng từ `01-roles.sql`; `mep_owner` giữ thêm `TEMPORARY` (migration dữ liệu có thể cần bảng trung gian, và đó đã là role tin cậy nhất). Hệ quả: role `keycloak` không còn kết nối được database `mep` (nó chỉ cần database `keycloak`); role mới cần vào database `mep` phải được `grant connect on database mep` riêng.

**Quy tắc viết hàm `SECURITY DEFINER`** (mỗi hàm; ba luật đầu do `SchemaLintIT` kiểm, xem dưới):

1. chủ hàm là `mep_cross_tenant`;
2. `set search_path = pg_catalog, pg_temp`, mọi đối tượng ghi rõ schema (không để người gọi chiếm chỗ tên bằng schema hay bảng tạm);
3. `revoke all on function … from public` rồi `grant execute … to mep_app` (mặc định PostgreSQL cho PUBLIC chạy hàm mới, kể cả `mep_readonly`);
4. hàm **chỉ trả id, tenant, số đếm**, không trả dữ liệu nghiệp vụ; giới hạn lô bằng `least(greatest(p_batch, 1), <trần>)`;
5. thời điểm đi qua tham số (`p_now`, `p_before`) do người gọi lấy từ bean `Clock`, không dùng `now()` trong logic chọn dòng;
6. hàm **chỉ liệt kê hay xóa theo hạn**, không giữ khóa: khóa dòng trong hàm nhả ngay khi câu lệnh kết thúc, nên việc cần khóa (xử lý một sự kiện outbox, cấp số…) do worker làm **từng việc một trong transaction của tenant đó** (`TenantContext.runAs`, [ADR 0011](0011-rls-bien-phien-va-role-database.md)), có `FOR UPDATE SKIP LOCKED` ở đó, dưới RLS bình thường.

**Tạo và thay hàm trong migration.** Tạo hàm trong khối `set role mep_cross_tenant; …; reset role;` để chủ là `mep_cross_tenant` ngay từ đầu (tạo bằng `mep_owner` thì chủ là `mep_owner` và `SECURITY_DEFINER_WRONG_OWNER` bắt). **Thay** hàm (`create or replace function`) cũng phải nằm trong khối đó: `create or replace` đòi người chạy là chủ hàm, mà `mep_owner` chỉ có `SET` chứ không thừa hưởng nên ngoài khối sẽ bị từ chối "must be owner". `create or replace` giữ nguyên chủ và quyền `EXECUTE` đã cấp; hàm mới (đổi chữ ký là hàm mới) thì phải `revoke … from public` và `grant execute` lại. Migration đầu tiên của dòng này (`V202611241000`) mở bằng khối kiểm role: thiếu `mep_cross_tenant` (volume dev tạo trước M5) thì báo lỗi tiếng Việt chỉ về `03-cross-tenant.sql` thay vì "role does not exist".

**Ba luật của `SchemaLintIT`** (đọc `pg_proc` của hàm `prosecdef` trong các schema được kiểm; hàm `SECURITY INVOKER` không bị xét):

| Luật | Bắt khi |
|---|---|
| `SECURITY_DEFINER_WITHOUT_SEARCH_PATH` | `proconfig` không có đúng `search_path=pg_catalog, pg_temp` (không đặt, hay đặt khác như `public`) |
| `SECURITY_DEFINER_EXECUTABLE_BY_PUBLIC` | `proacl` null (quyền mặc định, PUBLIC được chạy) hoặc có mục cấp `EXECUTE` cho PUBLIC |
| `SECURITY_DEFINER_WRONG_OWNER` | chủ hàm khác `mep_cross_tenant` |

**`DatabaseRoleGuard` kiểm thêm:** ngoài việc role kết nối không phải superuser hay `BYPASSRLS`, nó còn **không được là thành viên, trực tiếp hay gián tiếp, của role nào là superuser hay `BYPASSRLS`** (`pg_has_role(current_user, <role>, 'MEMBER')`, không phân biệt `INHERIT`/`SET`). Thành viên thừa hưởng quyền hoặc `SET ROLE` sang `mep_cross_tenant` là vượt được cách ly tenant; `MEP_DB_USER` cấu hình nhầm thành `mep_owner` (thành viên có `SET`) cũng bị từ chối. Thông điệp nêu tên role kết nối và role được thừa hưởng. Kết nối Flyway (`mep_owner`) không đi qua guard.

**Hàm đầu tiên: `plt.purge_idempotency_records(p_now timestamptz, p_batch integer) returns integer`.** Xóa tối đa `least(greatest(p_batch, 1), 10000)` bản ghi `plt.idempotency_record` có `expires_at <= p_now` của mọi tenant (đúng điều kiện `IdempotencyFilter` coi bản ghi là chưa có: `!expiresAt.isAfter(now)`), trả số đã xóa; `IdempotencyStore.purgeExpired(Instant, int)` gọi nó trong transaction tự mở, không cần tenant. Thêm chỉ mục `idempotency_record_expires_idx (expires_at)` để tìm dòng quá hạn không quét cả bảng. Truy vấn con không dùng `for update skip locked` vì khóa dòng đòi quyền `update`, mà `mep_cross_tenant` chỉ có `select, delete`; `delete` tự khóa dòng nó xóa nên gặp dòng đang bị một request cùng khóa giữ thì chờ rồi bỏ qua dòng đã mất, lần dọn này có thể xóa ít hơn `p_batch`. Điều kiện `r.expires_at <= p_now` được nhắc lại ở `delete` ngoài: sau khi chờ khóa, PostgreSQL kiểm lại điều kiện của câu lệnh ngoài trên phiên bản dòng mới nhất, nên dòng vừa được gia hạn trong lúc dọn chờ không bị xóa nhầm. **Transaction dọn chịu `lock_timeout`** (5 giây ở api, 10 giây ở worker): một dòng bị giữ lâu hơn thì lô đó lỗi `55P03`, job `idempotency-purge` ghi `FAILED` vào `plt.job_run` ([ADR 0017](0017-co-che-nghiep-vu-dung-chung.md)) và lần chạy sau thử lại. **Phía `IdempotencyFilter`:** bản ghi quá hạn được xóa theo id, không kiểm `version` (`IdempotencyStore.delete`), vì job dọn có thể đã xóa nó giữa lúc bộ lọc nạp và lúc xóa; xóa có kiểm phiên bản khi đó là 0 dòng và ra 409 `MEP-API-CONFLICT` cho một `POST` hợp lệ. Job gọi hàm theo lịch là `idempotency-purge` (ADR 0017).

## Hệ quả

- **Volume dev tạo trước M5 phải chạy tay `03-cross-tenant.sql`** (không cần `down -v`): lệnh ở `CLAUDE.md`, mục Lệnh, kế bên lệnh của `02-keycloak.sql`; khác ở chỗ chạy với `-d mep`, vì script thu quyền trên database hiện tại. Không chạy thì migration `V202611241000` báo lỗi nêu đúng việc cần làm. **Môi trường thật:** DBA tạo role này với đúng thuộc tính ở trên (dịch vụ database managed có thể đòi quyền đặc biệt để cấp `BYPASSRLS`), cấp thành viên cho role chạy Flyway, thu `CONNECT`/`TEMPORARY` của PUBLIC. Danh sách việc của DBA, theo thứ tự:
  1. tạo role `mep_cross_tenant` với `NOLOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE BYPASSRLS NOINHERIT`;
  2. `grant mep_cross_tenant to <role chạy Flyway> with inherit false, set true`: cú pháp `WITH INHERIT FALSE, SET TRUE` của `GRANT role` cần **PostgreSQL 16 trở lên** (PostgreSQL 17 là phiên bản của MEP; ở bản cũ hơn `SET ROLE` luôn đi kèm thừa hưởng);
  3. `revoke connect, temporary on database <db> from public`;
  4. cấp lại cho role chạy Flyway: `grant temporary on database <db> to <role chạy Flyway>` (bước 3 thu cả `TEMPORARY` của nó, và migration dữ liệu có thể cần bảng tạm);
  5. cấp `connect` riêng cho mọi role khác cần vào database này (ba role `mep_*`, công cụ giám sát…).
- **Quyền bỏ qua RLS gom vào một chỗ nhỏ, kiểm được bằng máy:** muốn có thêm một hàm đa tenant là thêm một migration có `set role`, và ba luật lint cùng `DatabaseRolesIT` (role không đăng nhập được, `mep_app`/`mep_readonly` không `SET ROLE` được, `mep_readonly` không chạy được hàm nào) chặn các sai sót hay gặp. Bù lại, thêm một khái niệm cho người viết migration: hàm đa tenant không viết như hàm thường.
- **Ứng dụng bị chiếm vẫn gọi được các hàm này** với tham số tùy ý: ví dụ `p_now` xa trong tương lai làm `purge_idempotency_records` xóa mọi bản ghi chống gửi trùng (mất bảo vệ gửi lặp tạm thời, không mất dữ liệu nghiệp vụ). Chấp nhận được vì một ứng dụng bị chiếm đã đọc ghi được dữ liệu tenant hiện tại, và hàm đa tenant chỉ mở rộng đúng điều hàm làm (xóa theo hạn, liệt kê id/tenant/loại). Vì thế quy tắc "chỉ trả id, tenant, số đếm" là quy tắc an ninh, không phải sở thích.
- **`mep_owner` là thành viên của `mep_cross_tenant`:** lộ `mep_owner` là lộ khả năng `SET ROLE` sang role bỏ qua RLS. Không tệ thêm nhiều: `mep_owner` vốn là chủ mọi bảng và schema. Ứng dụng không bao giờ kết nối bằng `mep_owner` (guard chặn).
- **Hai lần dọn chạy đồng thời** (không nên xảy ra: job chạy một thể hiện nhờ ShedLock) có thể deadlock vì thứ tự khóa dòng của hai `delete` không bảo đảm; một bên bị hủy, lần cron sau chạy lại. Chấp nhận để giữ `mep_cross_tenant` ở quyền tối thiểu.
- Thu `CONNECT`/`TEMPORARY` của PUBLIC là thay đổi chung cho database, không riêng hàm này: công cụ nào kết nối bằng role chưa được cấp `CONNECT` sẽ bị từ chối cho tới khi cấp.
- Xem lại khi: dịch vụ database managed ở production không cho tạo role `BYPASSRLS` (khi đó cần phương án khác cho hàm đa tenant, ví dụ role superuser-lite do nhà cung cấp cho phép, hoặc đẩy việc liệt kê sang bảng không có RLS chỉ chứa id), hoặc khi số hàm đa tenant đủ nhiều để cần một danh mục có chủ sở hữu.
