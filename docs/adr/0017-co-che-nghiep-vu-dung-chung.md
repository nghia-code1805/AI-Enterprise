# ADR 0017: Cơ chế nghiệp vụ dùng chung của `platform` (M5)

- **Trạng thái:** Đã chấp nhận
- **Ngày:** 2026-11-24
- **Liên quan:** [kế hoạch M5](../superpowers/plans/2026-11-24-base-m5-co-che-dung-chung.md), [ADR 0002](0002-outbox-trong-postgresql.md), [ADR 0004](0004-multi-tenant-rls.md), [ADR 0011](0011-rls-bien-phien-va-role-database.md), [ADR 0013](0013-keycloak-xac-thuc-quyen-o-loi.md), [ADR 0014](0014-quy-uoc-rest-api.md), [ADR 0016](0016-ham-security-definer-da-tenant.md), [docs/db/quy-uoc.md](../db/quy-uoc.md)

## Bối cảnh

Mốc M5 dựng các cơ chế mà mọi module nghiệp vụ của GĐ 0–5 dùng lại: outbox, change feed, nhật ký thay đổi, job của worker, khung chứng từ. ADR này gom các quyết định của chúng để không phải viết một ADR cho từng mảnh nhỏ; mỗi cơ chế là một mục dưới "Quyết định", thêm vào lúc cơ chế đó được làm. Hiện có ba mục, thuộc khung job của worker:

- **Job của worker.** Từ M1 lõi đã có profile `worker`, nhưng chưa có gì chạy trong đó: chưa có lịch, chưa có cách để hai bản worker không chạy cùng một job, chưa có dấu vết một job đã chạy hay đã hỏng. Job dọn `plt.idempotency_record` (M4 hoãn sang M5, [ADR 0016](0016-ham-security-definer-da-tenant.md)) là job thật đầu tiên và cần khung đó.
- **Danh tính khi chạy ở worker.** Method security ở lõi ([ADR 0013](0013-keycloak-xac-thuc-quyen-o-loi.md)) đòi `Authentication`; request có JWT nên có, job worker chỉ có `TenantContext`. Gọi từ job một service dùng chung có `@PreAuthorize` thì ném `AuthenticationCredentialsNotFoundException`. Đây là điểm chưa chốt "Method security cho job worker" của `.claude/CLAUDE.md` từ M3.
- **Bảng chỉ thêm không có `version`/`updated_*`.** [`docs/db/quy-uoc.md`](../db/quy-uoc.md) đã miễn các cột này cho bảng chỉ thêm dòng nhưng chưa có ADR đứng sau; bảng đầu tiên cần đến nó (`plt.outbox_handled`, nhật ký) sắp có.

## Quyết định

### Job của worker

**Một job là một lớp `@Component @Profile("worker")` có phương thức `public void run()` gắn `@Scheduled` và `@SchedulerLock`, thân phương thức gọi `JobRunner.run(tên, quyền, việc)`.** Ba lớp cùng làm một việc, không lớp nào làm thay lớp khác:

- **`@Scheduled`** (Spring) quyết định *bao giờ*: cron đọc từ cấu hình (`mep.jobs.<tên>.cron` trong `application-worker.yml`), không viết cứng. `@EnableScheduling` chỉ bật khi `mep.worker.scheduling.enabled=true` (mặc định bật ở profile `worker`; test tắt để gọi thẳng `run()`); pool 4 luồng (`spring.task.scheduling.pool.size`), vì mặc định 1 luồng làm một job chạy lâu chặn mọi job khác kể cả poller outbox; tắt worker thì chờ job đang chạy tối đa 30 giây.
- **`@SchedulerLock`** (ShedLock 7.11) quyết định *bản nào*: nhiều bản core-worker cùng chạy thì mỗi lần chỉ một bản làm, bản khác bỏ qua lần đó. Khóa nằm ở `plt.shedlock` (một dòng mỗi job); `lockAtLeastFor` 30 giây chống một bản chạy xong nhanh rồi bản khác chạy lại ngay trong cùng lần lịch, `lockAtMostFor` mặc định 10 phút (`defaultLockAtMostFor`) để bản chết giữa chừng không giữ khóa mãi (job chạy lâu hơn khai `lockAtMostFor` riêng). Chế độ proxy mặc định của ShedLock: gọi thẳng `run()` cũng qua khóa, nên test của job nhìn thấy đúng hành vi thật. Hạn khóa tính theo **giờ database** (`usingDbTime()`), không theo đồng hồ từng máy: máy lệch giờ không làm hai bản cùng giữ khóa. Đây là ngoại lệ có chủ ý của quy tắc "giờ lấy từ bean `Clock`", vì khóa phải thống nhất giữa các máy.
- **`JobRunner`** ghi *đã chạy gì, kết quả ra sao*: một dòng `plt.job_run` là `RUNNING` khi bắt đầu, rồi `SUCCEEDED` kèm số đã xử lý hoặc `FAILED` kèm lỗi. Mỗi lần ghi là một transaction riêng (`REQUIRES_NEW`) nên dòng `RUNNING` nhìn thấy được lúc job đang chạy, job hỏng vẫn để lại dấu vết, và rollback của chính việc job làm không kéo theo dòng nhật ký. **Lỗi của job không ném ra scheduler**: ghi `FAILED` (tên lớp và thông điệp, cắt 2000 ký tự, bỏ ký tự NUL), log `ERROR`, lần lịch sau vẫn chạy; riêng `VirtualMachineError` (hết bộ nhớ, tràn stack) thì ném tiếp sau khi cố ghi. Không ghi nổi dòng `RUNNING` (database lỗi) thì bỏ qua lần chạy đó và log `ERROR`: không chạy việc mà không để lại dấu vết.

**Một tenant, một transaction.** Job quét nhiều tenant không mở một transaction lớn bao hết: nó lặp qua từng tenant và mở `WorkerScope.callInTenant` cho mỗi tenant, mỗi lần là một transaction chịu RLS như request của tenant đó. Một tenant hỏng không kéo theo tenant khác, giữ khóa ngắn, và `TenantContext` luôn khớp với tenant mà transaction đã đặt `app.tenant_id` (đóng bẫy "đổi `TenantContext` giữa chừng không đổi tenant của transaction đang chạy"). Việc cần nhìn ngang tenant (dọn dữ liệu quá hạn, liệt kê việc chờ) đi qua hàm `SECURITY DEFINER` của [ADR 0016](0016-ham-security-definer-da-tenant.md), không qua đường vòng RLS.

**`plt.shedlock` và `plt.job_run` là bảng toàn cục**: không có `tenant_id`, không RLS, vì job không thuộc tenant nào (nó quét mọi tenant) và nhật ký chỉ ghi tên job, số đếm, lỗi, `traceId`: không có dữ liệu nghiệp vụ. Comment bảng mở đầu bằng `global:` (`SchemaLintIT` nhận biết bảng không `tenant_id` là cố ý nhờ đó, [quy ước](../db/quy-uoc.md)). `mep_app` có DML qua quyền mặc định của schema `plt`. `plt.shedlock` được `SchemaLintIT` miễn khỏi lint (danh sách `EXEMPT_TABLES`, như `plt.flyway_schema_history`): ShedLock đọc ghi bảng theo tên cột cố định (`name`, `lock_until`, `locked_at`, `locked_by`) nên khóa chính phải là `name`.

**Job đầu tiên:** `idempotency-purge` (mỗi 15 phút, lô 1000, tối đa 100 lô mỗi lần chạy) gọi hàm `SECURITY DEFINER` của ADR 0016; `job-run-purge` (03:00 hằng ngày) dọn `plt.job_run` quá `mep.jobs.job-run-purge.retention` (90 ngày) so với bean `Clock`. Mỗi job đặt tên trong hằng `NAME` của lớp và dùng đúng tên đó cho `@SchedulerLock`, `job_run.job_name` và khóa cấu hình.

### Danh tính khi chạy ở worker

**Phần việc của worker chạy với một `SystemActor` trong `SecurityContext`**, do `WorkerScope` dựng, không do code job. `SystemActor(name, permissions)` là principal (cạnh `CurrentUser` của người dùng và `ServiceClient` của token dịch vụ), bọc trong `MepAuthenticationToken` có tên `system:<tên>` (như `system:job:idempotency-purge`):

- **Quyền do job hay handler tự khai báo** (tham số `permissions` của `JobRunner.run`/`WorkerScope`), không xin từ đâu cả và không có quyền "mặc định cho worker". `@PreAuthorize("hasAuthority('…')")` ở service dùng chung vẫn chạy khi gọi từ worker và đòi đúng quyền đó: job khai thiếu thì `AccessDeniedException`, như người dùng thiếu quyền. Không có đường tắt cho worker, nên service không cần hai phiên bản (một cho request, một cho job) và đổi quyền cần có của một chức năng là đổi ở một chỗ.
- **Không có `SecurityContext` thì vẫn bị từ chối**: gọi service có `@PreAuthorize` từ luồng không qua `WorkerScope` ném `AuthenticationCredentialsNotFoundException` như trước, không ngầm cấp danh tính hệ thống.
- **Người dùng của transaction** là `TenantContext.SYSTEM_USER_ID` ([`docs/db/quy-uoc.md`](../db/quy-uoc.md): `created_by` cho job); `CurrentUser.current()` vẫn rỗng với principal này, nên code muốn "người đang đăng nhập" phải xử lý trường hợp không có người.
- **`WorkerScope` đặt và trả lại ba thứ**: `SecurityContext`, `TenantContext` và MDC `traceId` (sinh mới nếu chưa có). Xong việc, kể cả khi lỗi và khi các phạm vi lồng nhau, cả ba về đúng như trước (`SecurityContext` cũ được đặt lại nguyên đối tượng): luồng của scheduler được dùng lại cho việc khác, rò danh tính hay tenant sang việc sau là lỗi cách ly dữ liệu.
- **`WorkerScope` là lớp duy nhất ngoài filter bảo mật được mở phạm vi tenant** (`TenantContext.callAs/runAs`), vì là lớp `@Profile("worker")`. Quy tắc `TENANT_SCOPE_ONLY_IN_ENTRY_POINTS` của `ArchitectureRulesTest` được siết cùng lúc: chỉ lớp có profile gộp **đúng** `{"worker"}` được miễn (trước đây "chứa `worker`" nên `@Profile({"api","worker"})` cũng lọt, mà lớp đó chạy cả ở tiến trình api), và lớp lồng hay lớp ẩn danh (như `Runnable` dựng trong job) được miễn khi một lớp bao ngoài của chúng được miễn. Job và handler không tự gọi `TenantContext.callAs`: luôn đi qua `WorkerScope`.

**Đã cân nhắc:** (1) tắt method security ở worker hoặc cho service hai đường: bỏ kiểm quyền đúng nơi dữ liệu bị ghi nhiều nhất, và để quyền của chức năng rẽ đôi; (2) cấp mọi quyền cho worker: job chạy được việc nó không khai báo, mất giá trị của việc khai báo quyền trong code review; (3) đặt `SystemActor` thành người dùng thật trong `plt.app_user`: tạo bản ghi người dùng không đăng nhập được, lẫn vào báo cáo người dùng, và vẫn phải khai quyền ở đâu đó.

### Bảng chỉ thêm không có `version`/`updated_*`

**Bảng chỉ thêm dòng được bỏ `version`, `updated_at`, `updated_by`** khỏi bộ cột chung của [quy ước](../db/quy-uoc.md); vẫn giữ `id`, `tenant_id`, `created_at`, `created_by` (nhật ký và dòng ghi thêm luôn cần biết ai ghi, lúc nào). Lý do: `version` là khóa lạc quan cho dòng *được sửa* và `updated_*` ghi lần sửa cuối; dòng không bao giờ được sửa thì hai thứ đó luôn bằng giá trị lúc tạo, chiếm chỗ và gợi ý sai rằng dòng sửa được. Điều kiện để một bảng được coi là "chỉ thêm", cả ba cùng có:

1. **Trigger `plt.append_only()`** `before update or delete … for each row` **và** `before truncate … for each statement` (`MEP03`), như `plt.audit_log`: sự "chỉ thêm" do database giữ, không do quy ước;
2. **`revoke update, delete, truncate`** của `mep_app` (lớp chặn đầu, lỗi `42501`; trigger là lớp thứ hai khi ai đó cấp lại quyền);
3. **Comment bảng nói rõ là chỉ thêm** và thực thể Java (nếu có) không kế thừa `BaseEntity`/`TenantEntity` mà tự khai các cột còn lại, để không ai thêm `@Version` vào một bảng không sửa được.

Bảng không đủ ba điều trên thì **phải** có bộ cột chung đầy đủ. `SchemaLintIT` chưa kiểm bộ cột chung (xem mục "Máy chưa kiểm" của quy ước), nên điều kiện này giữ bằng review. Bảng toàn cục của mục "Job của worker" không thuộc nhóm này: `plt.job_run` được sửa (`RUNNING` thành `SUCCEEDED`) nhưng chỉ do `JobRunStore` ghi một lần theo luồng cố định, không có người dùng cùng sửa nên không cần khóa lạc quan; nó và `plt.shedlock` là bảng toàn cục không thuộc bộ cột chung của bảng tenant.

## Hệ quả

- **Thêm job mới** là: một lớp theo mẫu trên, một khóa `mep.jobs.<tên>.cron` ở `application-worker.yml`, test gọi thẳng `run()` (lịch tự chạy tắt trong test). `ArchitectureRulesTest` chặn `@Scheduled` (và `@Schedules` khi khai nhiều lịch) ngoài lớp `@Profile("worker")`.
- **Job phải là lớp không `final` có phương thức `run()` công khai**: `@SchedulerLock` làm việc qua proxy CGLIB.
- **Múi giờ JVM của mọi bản worker phải giống nhau.** `usingDbTime()` của ShedLock với PostgreSQL ghi `timezone('utc', CURRENT_TIMESTAMP)` (kiểu `timestamp` không múi giờ) vào cột `timestamptz`, nên giá trị lưu phụ thuộc múi giờ của *phiên* (driver JDBC đặt bằng múi giờ mặc định của JVM). Hai bản worker khác múi giờ sẽ thấy hạn khóa của nhau lệch theo độ chênh múi giờ: có thể hai bản cùng chạy một job, hoặc job không chạy tới hạn. Cùng image và đặt `-Duser.timezone=UTC` ở môi trường thật; hạng mục vận hành của M6.
- **`job_run` có thể còn dòng `RUNNING` mồ côi** khi worker chết giữa chừng (không ai ghi `finished_at`). Chấp nhận ở M5: dòng đó cũ dần và bị `job-run-purge` dọn; cảnh báo "job không xong" là việc của quan sát ở M6.
- **Đường `Idempotency-Key` và job dọn không tranh nhau:** filter xóa bản ghi quá hạn theo `id` không kiểm `version` (xem ADR 0016), nên dòng đã bị job dọn trước đó không làm filter lỗi.
- **Điều kiện xem lại:** nếu có job cần chạy trên nhiều bản cùng lúc (xử lý song song một hàng đợi lớn) thì ShedLock không phù hợp cho job đó; dùng `FOR UPDATE SKIP LOCKED` như poller outbox, không thêm khóa.
