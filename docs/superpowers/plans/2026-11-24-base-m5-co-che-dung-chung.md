# Base M5 · Cơ chế nghiệp vụ dùng chung — Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Lõi có đủ cơ chế mà mọi phân hệ nghiệp vụ của GĐ 0 trở đi dùng lại: tiền làm tròn một chỗ (`Amounts`), outbox ghi cùng transaction và worker xử lý đúng một lần cho mỗi handler, change feed cho `GET /api/updates`, nhật ký thay đổi cũ/mới, khung chứng từ (vòng đời, chặn tự duyệt, cấp số khi duyệt, lưu trữ, mã băm), khung job có khóa và nhật ký chạy. Mọi job đa tenant đi qua hàm `SECURITY DEFINER` hẹp, không role ứng dụng nào bỏ qua RLS.

**Architecture:**
- **Kiểu dùng chung** (`Amounts`, khung chứng từ, `@AuditTrail`, mã lỗi chứng từ) ở `vn.mep.platform.kernel` (ADR 0012).
- **Dịch vụ cho module khác:**
  - `PlatformApi.publish(...)`, `PlatformApi.notifyChange(...)`;
  - `DocumentLifecycle`;
  - `OutboxHandler` / `OutboxMessage`.

  Tất cả ở gói gốc `vn.mep.platform`; cài đặt ở `internal.{outbox,changefeed,audit,document,job,json}`.
- **Worker xử lý đa tenant theo hai bước:**
  1. Gọi một hàm `SECURITY DEFINER` (chủ hàm là role `mep_cross_tenant`, `NOLOGIN BYPASSRLS`). Hàm chỉ trả id và tenant của việc cần làm, hoặc xóa dòng quá hạn.
  2. Xử lý từng việc trong một transaction riêng đặt đúng tenant (`TenantContext`) và một danh tính hệ thống có danh sách quyền khai báo (`SystemActor`), nên `@PreAuthorize` ở service vẫn chạy.
- **Change feed:** số thứ tự cấp **lúc commit**, bằng một constraint trigger hoãn (`deferrable initially deferred`) giữ advisory lock theo tenant. Nhờ vậy thứ tự số trùng thứ tự commit, người đọc `since` không bỏ sót.
- **Nhật ký thay đổi:** Hibernate event listener ghi `plt.audit_log` trong cùng transaction, trước commit.

**Tech Stack:** Java 21, Spring Boot 4.1.3 (Spring Framework 7, Spring Security 7, Jackson 3 `tools.jackson`), Hibernate 7, ShedLock **7.11.0** (`net.javacrumbs.shedlock:shedlock-spring`, `shedlock-provider-jdbc-template`; bản dựng trên Spring 7.0.x, phát hành 2026-11-07), Micrometer, PostgreSQL 17, Testcontainers, MockMvc, ArchUnit, JUnit 5 + AssertJ.

**Spec:** `docs/superpowers/specs/2026-11-22-base-be-fe-design.md`, mục "M5 · Cơ chế nghiệp vụ dùng chung" và dòng quyết định làm tròn.
- Bảng của spec ghi số 0014 cho ADR làm tròn; số thực tế là **0015**. M5 viết thêm ADR **0016** (hàm đa tenant) và **0017** (outbox, change feed, nhật ký, job, khung chứng từ). ADR frontend của M7 lùi thành 0018.
- Đặc tả liên quan: `docs/spec/09-kien-truc.md` (9.4, 9.7), `docs/spec/10-phan-quyen.md`, `docs/spec/12-luu-tru.md`; ADR 0002, 0003, 0004, 0006, 0007, 0011, 0012, 0013, 0014.

**Việc hoãn có hạn cứng M5 đưa vào mốc này** (memory `project-base-m1-viec-de-sau`):
- Luật lint khóa ngoại ghép `(tenant_id, <đầu>_id)` (Task 2).
- Chặn đổi tenant giữa transaction (Task 8, listener so tenant).
- Trigger chặn lùi trạng thái, bảo vệ dòng của chứng từ đã ghi sổ, `before truncate` cho bảng chỉ thêm (Task 2).
- Quyền PUBLIC và `search_path` trước hàm `SECURITY DEFINER` đầu tiên; thu `CONNECT/TEMP` của PUBLIC (Task 3).
- ADR cho việc miễn `version/updated_*` ở bảng chỉ thêm (Task 4, ADR 0017).
- `Clock.tick*`, `@Schedules`, `double[]`/`List<Double>` trong ArchUnit (Task 1, Task 4).
- Method security cho job worker (Task 4).
- Rule `TENANT_SCOPE_ONLY_IN_ENTRY_POINTS` siết đúng `{"worker"}` (Task 4).
- Test `@PreAuthorize` chạy trước `@Transactional`; token dịch vụ qua chain thật; `KeycloakIT` khẳng định `$.permissions` (Task 10).
- Từ M4:
  - job dọn `plt.idempotency_record` (Task 3, Task 4);
  - mapper JSON riêng đọc khoan dung cho payload (Task 5);
  - `WorkerProfileIT` (Task 4);
  - `TransactionSynchronizationManager` sạch sau `IdempotencyFilter` (Task 10);
  - `idle_in_transaction_session_timeout` (Task 2);
  - ADR 0015 (Task 1).

**Lệch spec và quyết định có chủ ý (ruling của controller, ghi vào ADR 0016/0017):**
1. **Role mới `mep_cross_tenant` (`NOLOGIN BYPASSRLS NOINHERIT`)** làm chủ các hàm `SECURITY DEFINER` đa tenant.
   - `FORCE ROW LEVEL SECURITY` áp cả chủ bảng, nên hàm do `mep_owner` sở hữu vẫn thấy 0 dòng. Chỉ role `BYPASSRLS` mới đọc chéo tenant được.
   - Role này không đăng nhập được. Chỉ `mep_owner` được `SET ROLE` sang nó (để đổi chủ hàm). `mep_app` chỉ có quyền `EXECUTE` từng hàm.
   - Cần thêm script `infra/db/init/03-cross-tenant.sql`. Volume dev cũ phải chạy tay script này (cách như `02-keycloak.sql`).
2. **`plt.claim_outbox_events` chỉ liệt kê ứng viên** (id, tenant, loại), không khóa và không đổi trạng thái. Khóa dòng (`FOR UPDATE SKIP LOCKED`) làm trong transaction theo tenant của từng sự kiện. Lý do: khóa trong hàm sẽ nhả ngay khi câu lệnh xong.
3. **Outbox xử lý theo cặp (sự kiện, handler), mỗi cặp một transaction**, ghi nhận vào `plt.outbox_handled`. Handler này lỗi không làm handler khác của cùng sự kiện chạy lại. Thứ tự sự kiện của cùng một aggregate **không được bảo đảm**.
4. **Worker chạy với `SystemActor`** (tên + danh sách quyền khai báo ở job/handler). Đây là cách chốt điểm chưa chốt "Method security cho job worker".
5. **`plt.shedlock` được miễn luật khóa chính `id uuid`** (ShedLock cần khóa chính `name`), như `plt.flyway_schema_history`.
6. **`DocumentLifecycle` không tự ghi outbox.** Module gọi `PlatformApi.publish` với sự kiện của mình. `markPosted` có sẵn, nhưng ai gọi nó vẫn là điểm chưa chốt của GĐ 1.
7. **Hạn lưu trữ tính theo năm dương lịch** (năm tài chính mặc định của TT99). Năm tài chính riêng của tenant làm ở GĐ 0/1.
8. **Mã lỗi của khung chứng từ (`DocumentErrorCode`) đặt ở `kernel`**, không ở `internal` như quy ước mã lỗi module của M4. Đây là mã của khung dùng chung mà mọi module ném qua `DocumentEntity`.
9. **"Từ đâu" trong nhật ký thay đổi** gồm hai cột:
   - `source`: `HTTP <METHOD> <path>`, `job:<tên>` hoặc `outbox:<handler>`;
   - `client_ip`: `request.getRemoteAddr()`. Header proxy làm ở M6.

## Global Constraints

- **Build:** dùng JDK 21. Bash: `export JAVA_HOME='/c/Program Files/Java/jdk-21.0.12.1'; export PATH="$JAVA_HOME/bin:$PATH"`. PowerShell: `$env:JAVA_HOME = 'C:\Program Files\Java\jdk-21.0.12.1'; $env:Path = "$env:JAVA_HOME\bin;$env:Path"`.
  - Lệnh: `./mvnw -B verify` (cần Docker), `./mvnw -B verify -DskipITs`; chạy một module thì thêm `-pl <module> -am`.
  - Chạy `./mvnw spotless:apply` trước mỗi commit. Đổi `pom.xml` thì chạy `clean`.
  - Lệnh Maven chạy foreground có timeout; output dài thì lọc (`| tail -60` hoặc `grep -E "Tests run|FAIL|ERROR|BUILD"`).
- **Ngôn ngữ:** tên lớp, bảng, cột, phương thức test, mã lỗi bằng tiếng Anh. Javadoc, comment, `title`/`detail` của lỗi, thông điệp lỗi SQL bằng tiếng Việt có dấu.
- **Null:** mọi package mới (main và test) có `package-info.java` gắn `@NullMarked`.
- **Tenant:** tenant và người dùng chỉ lấy từ `CurrentUser`/`TenantContext`. Chỉ ba nơi được gọi `TenantContext.runAs/callAs`: gói `internal.security`, lớp gắn đúng `@Profile("worker")`, và chính `TenantContext`.
- **Thời gian:** mọi thời điểm lấy từ bean `Clock`; hàm SQL nhận thời điểm qua tham số (`p_now`, `p_before`), **không dùng `now()`** trong logic chọn dòng. Riêng ShedLock dùng giờ database (`usingDbTime()`).
- **Migration:**
  - Tên `V<yyyyMMddHHmm>__plt_<mô_tả>.sql`. Số thứ tự của mốc này:
    - `V202611240900` (trigger dùng chung)
    - `V202611241000` (role/hàm đa tenant, dọn idempotency)
    - `V202611241100` (job)
    - `V202611241200` (outbox)
    - `V202611241300` (dọn outbox)
    - `V202611241400` (change feed)
    - `V202611241500` (audit log)
  - Migration test (`mep-core/src/test/resources/db/testmigration/`): `V202611240950` (khóa ghép mẫu), `V202611241510` (bảng audit mẫu), `V202611241600` (chứng từ mẫu).
  - Không sửa migration đã có trên `main`.
- **SQLSTATE riêng:** `MEP01` (xóa chứng từ không phải nháp), `MEP02` (sửa chứng từ hoặc dòng của chứng từ đã ghi sổ), `MEP03` (bảng chỉ thêm), **`MEP04`** (lùi trạng thái từ `APPROVED`/`POSTED`).
- **Hàm `SECURITY DEFINER`:**
  - chủ hàm là `mep_cross_tenant`;
  - `set search_path = pg_catalog, pg_temp`, mọi đối tượng ghi rõ schema;
  - `revoke execute … from public` rồi `grant execute … to mep_app`;
  - chỉ trả id/tenant/số đếm, không trả dữ liệu nghiệp vụ;
  - giới hạn lô bằng `least(greatest(p_batch, 1), <trần>)`.
- **Outbox:**
  - `event_type` khớp `^[a-z]{2,4}\.[A-Z][A-Za-z0-9]{2,80}$` (ví dụ `tst.SampleVoucherApproved`);
  - `aggregate_type` và `topic` của change feed khớp `^[a-z]{2,4}\.[a-z][a-z0-9_]{1,60}$` (ví dụ `tst.sample_voucher`);
  - tên handler khớp `^[a-z][a-z0-9-]{2,99}$`;
  - payload JSON sau tuần tự hóa ≤ 65536 byte.
  - Cấu hình `mep.outbox`:
    - `poll-interval: 3s`, `batch-size: 100`;
    - `max-attempts: 10`;
    - `backoff-initial: 10s`, `backoff-max: 1h` (lần thử thứ n chờ `min(10s × 2^(n−1), 1h)`);
    - `retention: 7d` (sự kiện `DONE`), `purge-batch-size: 10000`.
- **Change feed:** `mep.change-feed.retention: 24h`, `mep.change-feed.max-changes: 1000`; `version` trả về là chuỗi số thập phân.
- **Job:**
  - tên `idempotency-purge`, `outbox-purge`, `change-feed-purge`, `job-run-purge`;
  - cron ở `application-worker.yml` dưới `mep.jobs.<tên>.cron`: `0 */15 * * * *`, `0 30 2 * * *`, `0 */10 * * * *`, `0 0 3 * * *`;
  - `@SchedulerLock(lockAtLeastFor = "PT30S")`, mặc định `lockAtMostFor = PT10M`;
  - `mep.jobs.job-run-purge.retention: 90d`, `mep.jobs.idempotency-purge.batch-size: 1000`;
  - `mep.worker.scheduling.enabled` (mặc định `true`, test đặt `false`).
- **Phiên database:** thêm `mep.db.idle-in-transaction-timeout`: api `60s`, worker `10m`, đặt bằng `set_config('idle_in_transaction_session_timeout', …, true)` cùng câu với ba biến hiện có.
- **Làm tròn:** `RoundingMode.HALF_UP`. VND scale 0, đơn giá và số lượng scale 4. Mọi phép làm tròn (`setScale` có `RoundingMode`, `divide` có `RoundingMode`/`MathContext`, `round`) chỉ ở `Amounts`.
- **Mã lỗi mới** (thêm cùng dòng vào `docs/api/ma-loi.md`):

  | Mã | HTTP | Ý nghĩa |
  |---|---|---|
  | `MEP-PLT-DOCUMENT-INVALID-STATE` | 409 | Trạng thái chứng từ không cho phép thao tác này |
  | `MEP-PLT-SELF-APPROVAL` | 403 | Người lập không được tự duyệt chứng từ |
  | `MEP-PLT-NUMBERING-UNAVAILABLE` | 503 | Chưa cấp được số chứng từ |
- **Code:**
  - Controller REST gắn `@Profile("api")`; job, poller, `WorkerScope`, `JobRunner`, `OutboxProcessor` gắn `@Profile("worker")`.
  - Lớp mẫu chỉ ở test, gắn `@TestComponent`, nạp bằng `@Import`.
  - Không `double`/`float`; không `@Lob` cho `bytea`.
- **Test:**
  - Test cần Docker đặt tên `*IT`, gắn `@MepIntegrationTest`. Unit test đặt tên `*Test`.
  - Mọi `*IT` dùng chung một database: dữ liệu và tenant của từng test phải duy nhất, không khẳng định số dòng toàn bảng.
  - Test cần bean worker chạy với `@ActiveProfiles({"api", "worker"})` (hoặc chỉ `"worker"`) và các property `mep.worker.scheduling.enabled=false`, `spring.flyway.enabled=true`.
  - `POST` trong test dùng `ApiRequests.postJson`.

## Review Focus

1. **Change feed bỏ sót** khi hai transaction của cùng tenant commit ngược thứ tự gọi `notifyChange`. Người dùng mong không bao giờ lỡ một thay đổi. Test `ChangeFeedIT.commitOrderDecidesSequence` (Task 7).
2. **Handler outbox chạy hai lần** khi hai worker cùng lấy một lô, hoặc khi handler khác của cùng sự kiện lỗi rồi thử lại. Kế toán mong mỗi sự kiện chỉ sinh bút toán một lần. Test `OutboxProcessorIT.concurrentProcessorsHandleEachEventOnce` và `succeededHandlerIsNotRunAgainWhenAnotherHandlerFails` (Task 6).
3. **Nhật ký thiếu giá trị cũ** khi thực thể tách rời được lưu lại bằng `repository.save` (merge). Kiểm toán mong thấy đúng cũ → mới. Test `AuditLogIT.updatingADetachedEntityRecordsOldAndNewValues` (Task 8).
4. **Client của tenant ít thay đổi bị "reset" mãi** sau mỗi lần dọn change feed, hoặc giữ `since` từ tương lai (sau khi khôi phục database). Người dùng mong tải lại tối đa một lần rồi chạy bình thường. Test `ChangeFeedIT.quietTenantIsResetOnlyOnce` và `futureSinceResets` (Task 7).
5. **`mep_app` mượn quyền của `mep_cross_tenant`:** `SET ROLE`, gọi hàm khi là `mep_readonly`, hoặc chiếm `search_path` bằng schema tạm. Vận hành mong không role ứng dụng nào đọc được tenant khác. Test `DatabaseRolesIT.appCannotAssumeCrossTenantRole`, `readonlyCannotExecuteCrossTenantFunctions`, `publicHasNoConnectOrTemp` và luật `SchemaLintIT` cho hàm (Task 3).

---

### Task 1: `Amounts` và ADR 0015 làm tròn

**Files:**
- Create: `mep-core/src/main/java/vn/mep/platform/kernel/Amounts.java`, `docs/adr/0015-lam-tron-half-up.md`
- Modify:
  - `mep-core/src/main/java/vn/mep/platform/kernel/package-info.java` (nhắc `Amounts`);
  - `mep-core/src/test/java/vn/mep/MepArchitectureRules.java`, `ArchitectureRulesTest.java`, `mep-core/src/test/java/archfixtures/ArchFixtures.java`;
  - `docs/README.md` (dòng ADR 0015);
  - `.claude/CLAUDE.md` (xóa điểm chưa chốt "Chế độ làm tròn `BigDecimal`").
- Test: `mep-core/src/test/java/vn/mep/platform/kernel/AmountsTest.java`

**Interfaces:**
- Produces `public final class Amounts` (không tạo được instance):
  - hằng `RoundingMode ROUNDING = RoundingMode.HALF_UP`, `int VND_SCALE = 0`, `int QUANTITY_SCALE = 4`, `int UNIT_PRICE_SCALE = 4`;
  - `static BigDecimal vnd(BigDecimal value)`, `quantity(BigDecimal)`, `unitPrice(BigDecimal)`: làm tròn về scale tương ứng;
  - `static BigDecimal lineAmount(BigDecimal quantity, BigDecimal unitPrice)`: tích, làm tròn VND;
  - `static BigDecimal vndPercentOf(BigDecimal base, BigDecimal ratePercent)`: `base × rate / 100`, làm tròn VND một lần ở cuối;
  - `static BigDecimal divide(BigDecimal dividend, BigDecimal divisor, int scale)`: số chia bằng 0 thì `ArithmeticException`.
  - Tham số `null` thì `NullPointerException` kèm tên tham số.
- Produces rule `ROUNDING_ONLY_IN_AMOUNTS` (thêm vào `ALL`).

- [ ] **Step 1: Viết test hỏng `AmountsTest`.** So bằng `isEqualByComparingTo` và kiểm cả `scale()`:
  - `vnd("1234.5")` = `1235` (scale 0); `vnd("1234.4999")` = `1234`; `vnd("-1234.5")` = `-1235`;
  - `quantity("1.23455")` = `1.2346`; `unitPrice("10000.12345")` = `10000.1235`;
  - `lineAmount("2.5000", "10000.5000")` = `25001`;
  - `vndPercentOf("1000001", "10")` = `100000`; `vndPercentOf("15", "10")` = `2`;
  - `divide("10", "3", 4)` = `3.3333`; `divide("1", "0", 2)` ném `ArithmeticException`.
- [ ] **Step 2:** Chạy `./mvnw -B -pl mep-core -am test -Dtest=AmountsTest -Dsurefire.failIfNoSpecifiedTests=false`. Kỳ vọng: FAIL (biên dịch).
- [ ] **Step 3: Cài `Amounts`.** Javadoc tiếng Việt nêu ADR 0015 và lý do làm tròn một lần ở cuối phép tính.
- [ ] **Step 4: Rule ArchUnit `ROUNDING_ONLY_IN_AMOUNTS`.**
  - Không lớp nào ngoài `Amounts` được gọi `BigDecimal.setScale(int, RoundingMode)`, `divide(BigDecimal, int, RoundingMode)`, `divide(BigDecimal, RoundingMode)`, `divide(BigDecimal, MathContext)`, `round(MathContext)`.
  - `setScale(int)` không kèm `RoundingMode` vẫn được dùng.
  - `because` dẫn ADR 0015.
  - Fixture vi phạm: một lớp gọi `setScale(0, RoundingMode.HALF_UP)`. Fixture hợp lệ: một lớp gọi `Amounts.vnd(...)`.
- [ ] **Step 5: Mở rộng `NO_FLOATING_POINT`** để bắt kiểu "dính" số thực ở field, tham số, kiểu trả về: mảng `double[]`/`float[]` và tham số kiểu như `List<Double>`, `Map<String, Float>`. Dùng `JavaType.getAllInvolvedRawTypes()` hoặc tương đương. Fixture vi phạm cho `double[]` và `List<Double>`.
- [ ] **Step 6: Viết ADR 0015** theo `docs/adr/0000-template.md`, trạng thái "Đã chấp nhận", ngày 2026-11-24.
  - Nội dung chính:
    - `HALF_UP` cho mọi làm tròn;
    - VND scale 0; đơn giá, số lượng scale 4;
    - làm tròn một lần ở cuối mỗi phép tính dẫn xuất;
    - chỉ `Amounts` làm tròn (ArchUnit chặn).
  - Ngoài phạm vi: ngoại tệ và tỷ giá (điểm chưa chốt riêng); thuế suất đọc từ `plt.legal_param` (ADR 0006).
  - Thêm dòng vào bảng ADR của `docs/README.md`. Xóa dòng "Chế độ làm tròn `BigDecimal`" khỏi bảng điểm chưa chốt của `.claude/CLAUDE.md`.
- [ ] **Step 7:** Chạy `./mvnw -B -pl mep-core -am test "-Dtest=AmountsTest,ArchitectureRulesTest" -Dsurefire.failIfNoSpecifiedTests=false`. Kỳ vọng: PASS.
- [ ] **Step 8:** Commit `feat(m5): Amounts làm tròn HALF_UP một chỗ, ADR 0015, ArchUnit chặn làm tròn ngoài Amounts và mảng số thực`.

### Task 2: Nền database — trigger chứng từ, khóa ngoại ghép, timeout phiên

**Files:**
- Create: `mep-core/src/main/resources/db/migration/plt/V202611240900__plt_document_guard_triggers.sql`, `mep-core/src/test/resources/db/testmigration/V202611240950__tst_sample_document_guards.sql`
- Modify:
  - `mep-core/src/test/java/vn/mep/testsupport/schemalint/LintRule.java`, `SchemaLinter.java`;
  - `mep-core/src/test/resources/db/lint/bad-conventions.sql`, `good-conventions.sql`;
  - `mep-core/src/main/java/vn/mep/platform/internal/persistence/DbSessionProperties.java`, `TenantSessionJpaDialect.java`;
  - `application.yml`, `application-worker.yml`;
  - `.claude/skills/mep-migration/scripts/new-migration.mjs`, `docs/db/quy-uoc.md`.
- Test: `mep-core/src/test/java/vn/mep/SharedTriggersIT.java` (thêm), `SchemaLintIT.java` (thêm), `TransactionSessionSettingsIT.java` (thêm), `DbSessionPropertiesTest.java` (thêm)

**Interfaces:**
- Produces hàm `plt.forbid_status_regression()`, dùng cho trigger `before update … for each row`: dòng cũ ở `APPROVED` hoặc `POSTED` chỉ được giữ nguyên trạng thái hoặc đi `APPROVED → POSTED`; còn lại báo `MEP04`.
- Produces hàm `plt.forbid_line_change_when_header_posted()`, dùng cho trigger `before insert or update or delete … for each row` của bảng dòng.
  - Tham số trigger: `tg_argv[0]` = tên bảng đầu (`'sal.sales_order'`), `tg_argv[1]` = cột trỏ về đầu (`'sales_order_id'`).
  - Đầu chứng từ của dòng (cũ và/hoặc mới) đang `POSTED` thì báo `MEP02`.
  - Đọc đầu bằng `execute format('select status from %s where id = $1', tg_argv[0]::regclass)`, nên chạy theo quyền và tenant của người gọi.
- Produces luật lint `TENANT_FOREIGN_KEY_NOT_COMPOSITE`: khóa ngoại giữa hai bảng cùng có `tenant_id`, cùng schema, mà không ghép cặp `tenant_id` nguồn với `tenant_id` đích.
- Produces `DbSessionProperties(Duration lockTimeout, Duration statementTimeout, Duration idleInTransactionTimeout)`; khóa `mep.db.idle-in-transaction-timeout`.

- [ ] **Step 1: Viết test hỏng.**
  - `SharedTriggersIT` thêm các test sau, trên bảng mẫu `tst.sample_document` và dòng của nó:
    - `approvedCannotGoBackToDraftOrPending` (`MEP04`);
    - `approvedCanBecomePosted`;
    - `pendingCanGoBackToDraft`;
    - `linesOfAPostedDocumentCannotBeInsertedUpdatedOrDeleted` (`MEP02`, cả ba lệnh);
    - `linesOfAnApprovedDocumentCanStillChange`;
    - `appendOnlyTableCannotBeTruncatedEvenByOwner` (`MEP03`, chạy bằng `mep_owner`).
  - `SchemaLintIT`: fixture sai có khóa ngoại một cột giữa hai bảng tenant cùng schema; kỳ vọng `TENANT_FOREIGN_KEY_NOT_COMPOSITE`. Fixture đúng dùng khóa ghép.
  - `TransactionSessionSettingsIT`: trong transaction của profile mặc định, `current_setting('idle_in_transaction_session_timeout')` = `1min`.
  - `DbSessionPropertiesTest`: thiếu hoặc không dương thì báo đúng tên khóa.
- [ ] **Step 2:** Chạy `./mvnw -B -pl mep-core -am verify -DskipUTs "-Dit.test=SharedTriggersIT,SchemaLintIT,TransactionSessionSettingsIT" -Dfailsafe.failIfNoSpecifiedTests=false -Dsurefire.failIfNoSpecifiedTests=false`. Kỳ vọng: FAIL.
- [ ] **Step 3: Migration `V202611240900__plt_document_guard_triggers.sql`:** hai hàm trên, comment tiếng Việt, thông điệp lỗi tiếng Việt có tên bảng và id như hai hàm cũ.
- [ ] **Step 4: Migration test `V202611240950__tst_sample_document_guards.sql`:**
  - thêm `unique (tenant_id, id)` cho `tst.sample_document`;
  - đổi khóa ngoại của `tst.sample_document_line` sang khóa ghép `(tenant_id, sample_document_id)` (bỏ ràng buộc cũ, thêm ràng buộc mới, index bắt đầu bằng đúng hai cột);
  - gắn trigger chặn lùi trạng thái cho bảng đầu và trigger bảo vệ dòng cho bảng dòng;
  - gắn trigger `before truncate … for each statement execute function plt.append_only()` cho bảng chỉ thêm mẫu đã có ở `V202611221410__tst_sample_triggers.sql`.
- [ ] **Step 5: Luật lint `TENANT_FOREIGN_KEY_NOT_COMPOSITE`** trong `SchemaLinter` (đọc `pg_constraint.conkey/confkey`). Thêm fixture tương ứng ở `bad-conventions.sql`/`good-conventions.sql`.
- [ ] **Step 6: `idle_in_transaction_session_timeout`.** `TenantSessionJpaDialect` đặt biến này cùng câu `set_config` hiện có (thêm một cột, vẫn một câu lệnh, giá trị là mili giây dạng chuỗi). Thêm `idle-in-transaction-timeout: 60s` vào `application.yml`, `10m` vào `application-worker.yml`, kèm comment tiếng Việt.
- [ ] **Step 7: Tài liệu và khung.**
  - `docs/db/quy-uoc.md`:
    - bảng hàm trigger thêm hai hàm và `MEP04`;
    - mục bảng chỉ thêm thêm câu `before truncate`;
    - xóa đoạn "Chưa có luật tự động kiểm khóa ghép" và thêm luật vào bảng Máy kiểm;
    - bỏ "khóa ghép đầu – dòng" khỏi danh sách "Máy chưa kiểm".
  - `new-migration.mjs --document`: thêm trigger `…_forbid_status_regression`, và một dòng comment mẫu cách gắn `plt.forbid_line_change_when_header_posted('<schema>.<bảng>', '<bảng>_id')` cho bảng dòng.
- [ ] **Step 8:** Chạy lại lệnh Step 2 cùng `-Dtest=DbSessionPropertiesTest`. Kỳ vọng: PASS. Chạy cả `SchemaMigrationIT`, `TenantIsolationIT`, `BaseEntityIT` (bảng mẫu đổi khóa ngoại). Kỳ vọng: PASS.
- [ ] **Step 9:** Commit `feat(m5): trigger chặn lùi trạng thái và bảo vệ dòng chứng từ đã ghi sổ, lint khóa ngoại ghép theo tenant, timeout idle trong transaction`.

### Task 3: Role `mep_cross_tenant`, hàm `SECURITY DEFINER` đầu tiên và dọn `plt.idempotency_record`

**Files:**
- Create:
  - `infra/db/init/03-cross-tenant.sql`;
  - `mep-core/src/main/resources/db/migration/plt/V202611241000__plt_cross_tenant_and_idempotency_purge.sql`;
  - `docs/adr/0016-ham-security-definer-da-tenant.md`.
- Modify:
  - `mep-core/src/main/java/vn/mep/platform/internal/web/idempotency/IdempotencyStore.java`;
  - `mep-core/src/main/java/vn/mep/platform/internal/persistence/DatabaseRoleGuard.java`;
  - `LintRule.java`, `SchemaLinter.java`, `bad-conventions.sql`, `good-conventions.sql`;
  - `docs/db/quy-uoc.md`, `docs/README.md`, `CLAUDE.md` (mục Lệnh/Bẫy: volume dev cần chạy `03-cross-tenant.sql`).
- Test: `DatabaseRolesIT.java`, `DatabaseRoleGuardIT.java`, `SchemaLintIT.java`, `IdempotencyStoreIT.java` (thêm)

**Interfaces:**
- Produces role `mep_cross_tenant`: `nologin nosuperuser nocreatedb nocreaterole bypassrls noinherit`. Có `grant mep_cross_tenant to mep_owner with inherit false, set true`.
- Script thu `connect, temporary` của `public` trên database hiện tại. Script chạy lại không lỗi.
- Migration:
  - `grant usage, create on schema plt to mep_cross_tenant`;
  - `create index idempotency_record_expires_idx on plt.idempotency_record (expires_at)`;
  - `grant select, delete on plt.idempotency_record to mep_cross_tenant`;
  - hàm `plt.purge_idempotency_records(p_now timestamptz, p_batch integer) returns integer`: xóa tối đa `least(greatest(p_batch,1),10000)` bản ghi quá hạn của mọi tenant, theo đúng điều kiện "quá hạn" mà `IdempotencyStore` đang dùng khi tra. Đổi chủ, thu `public`, cấp `mep_app` theo Global Constraints.
- Produces `int IdempotencyStore.purgeExpired(Instant now, int batchSize)`: tự mở transaction, không cần tenant.
- Produces luật lint:
  - `SECURITY_DEFINER_WITHOUT_SEARCH_PATH`;
  - `SECURITY_DEFINER_EXECUTABLE_BY_PUBLIC` (`proacl` null hoặc có mục cho PUBLIC);
  - `SECURITY_DEFINER_WRONG_OWNER` (chủ khác `mep_cross_tenant`).
- `DatabaseRoleGuard` thêm kiểm: role kết nối không phải thành viên (trực tiếp hoặc gián tiếp, `pg_has_role(…, 'MEMBER')`) của role nào `rolsuper` hoặc `rolbypassrls`.

- [ ] **Step 1: Viết test hỏng.**
  - `DatabaseRolesIT`:
    - `crossTenantRoleCannotLogIn` (`rolcanlogin` false, `rolbypassrls` true);
    - `appCannotAssumeCrossTenantRole` (`set role mep_cross_tenant` bằng `mep_app` → `42501`);
    - `publicHasNoConnectOrTemp` (`aclexplode(datacl)` không có grantee 0 với `CONNECT`/`TEMPORARY`);
    - `appCanExecutePurgeFunction`;
    - `readonlyCannotExecuteCrossTenantFunctions` (`42501`).
  - `DatabaseRoleGuardIT`: role thử nghiệm được `grant mep_cross_tenant` → guard ném lỗi có tên role. Dọn role sau test.
  - `SchemaLintIT`: ba luật mới với fixture sai/đúng.
  - `IdempotencyStoreIT.purgeDeletesExpiredRecordsOfEveryTenantOnly`:
    - hai tenant, mỗi tenant một bản quá hạn và một bản còn hạn;
    - gọi không có tenant → xóa đúng 2 bản quá hạn, trả 2, hai bản còn hạn vẫn còn;
    - `batchSizeLimitsOnePurge`: 3 bản quá hạn, lô 2 → trả 2, gọi lại → 1.
- [ ] **Step 2:** Chạy `./mvnw -B -pl mep-core -am verify -DskipUTs "-Dit.test=DatabaseRolesIT,DatabaseRoleGuardIT,SchemaLintIT,IdempotencyStoreIT" -Dfailsafe.failIfNoSpecifiedTests=false -Dsurefire.failIfNoSpecifiedTests=false`. Kỳ vọng: FAIL.
- [ ] **Step 3:** Viết `infra/db/init/03-cross-tenant.sql` (khối `do $$` như `01-roles.sql`, comment tiếng Việt, chạy lại không lỗi). Testcontainers tự chạy mọi file trong `infra/db/init`.
- [ ] **Step 4:** Viết migration, `IdempotencyStore.purgeExpired`, luật lint, kiểm mới của `DatabaseRoleGuard` (thông điệp tiếng Việt nêu tên role được thừa hưởng).
- [ ] **Step 5: Viết ADR 0016.**
  - Bối cảnh: FORCE RLS áp cả chủ bảng; job đa tenant (outbox, dọn dẹp) cần đọc hoặc xóa chéo tenant.
  - Quyết định:
    - role `mep_cross_tenant`;
    - quy tắc viết hàm theo Global Constraints;
    - hàm chỉ trả id, tenant, số đếm;
    - xử lý từng việc trong transaction theo tenant.
  - Ba luật lint và kiểm của `DatabaseRoleGuard`.
  - Hệ quả: volume dev cũ phải chạy tay `03-cross-tenant.sql` (lệnh như `02-keycloak.sql` ở CLAUDE.md); môi trường thật tạo role bằng DBA.
  - Thêm dòng vào `docs/README.md`.
  - `docs/db/quy-uoc.md` thêm mục "Hàm SECURITY DEFINER đa tenant" và ba luật vào bảng Máy kiểm.
  - `CLAUDE.md` thêm lệnh chạy script cho volume cũ và một bẫy ngắn.
- [ ] **Step 6:** Chạy lại lệnh Step 2. Kỳ vọng: PASS.
- [ ] **Step 7:** Commit `feat(m5): role mep_cross_tenant và hàm SECURITY DEFINER dọn idempotency_record, lint hàm definer, thu CONNECT/TEMP của PUBLIC, ADR 0016`.

### Task 4: Khung job và danh tính hệ thống của worker

**Files:**
- Modify: `pom.xml` (property `shedlock.version` 7.11.0 + `dependencyManagement`), `mep-core/pom.xml`
- Create (`mep-core/src/main/java/vn/mep/platform/internal/`):
  - `job/{package-info,WorkerScope,JobRunner,JobRunStore,SchedulingConfiguration,SchedulerLockConfiguration,JobRunPurgeJob}.java`;
  - `security/SystemActor.java`;
  - `web/idempotency/IdempotencyPurgeJob.java`.
- Create: `mep-core/src/main/resources/db/migration/plt/V202611241100__plt_job.sql`, `docs/adr/0017-co-che-nghiep-vu-dung-chung.md`
- Modify:
  - `MepAuthenticationToken.java` (constructor cho `SystemActor`);
  - `application.yml`, `application-worker.yml`;
  - `SchemaLintIT.java` (miễn `plt.shedlock`);
  - `MepArchitectureRules.java`, `ArchFixtures.java`, `ArchitectureRulesTest.java`;
  - `docs/thuat-ngu.md`, `docs/README.md`, `.claude/CLAUDE.md` (xóa điểm chưa chốt "Method security cho job worker").
- Test: `vn/mep/platform/internal/job/WorkerScopeTest.java`, `vn/mep/platform/JobRunnerIT.java`, `vn/mep/platform/WorkerProfileIT.java`, `vn/mep/platform/WorkerMethodSecurityIT.java`

**Interfaces:**
- `public record SystemActor(String name, Set<String> permissions)`. `MepAuthenticationToken(SystemActor)`, `getName()` = `"system:" + name`. `CurrentUser.current()` vẫn rỗng với principal này.
- `WorkerScope` (`@Component @Profile("worker")`):
  - `public <T> T callInTenant(UUID tenantId, String actorName, Set<String> permissions, Supplier<T> action)`;
  - `public <T> T callGlobal(String actorName, Set<String> permissions, Supplier<T> action)`.

  Hành vi:
  - `callInTenant` mở `TenantContext.callAs(tenantId, TenantContext.SYSTEM_USER_ID, …)`; `callGlobal` không mở tenant.
  - Đặt `SecurityContext` mới chứa token của `SystemActor(actorName, permissions)`.
  - Đặt MDC `traceId` mới (`TraceIds.newTraceId()`) nếu chưa có.
  - Khôi phục cả ba khi xong, kể cả khi ném lỗi.
  - `actorName` có dạng `job:<tên job>` hoặc `outbox:<tên handler>`.
- `JobRunner` (`@Component @Profile("worker")`): `public void run(String jobName, Set<String> permissions, Supplier<Long> work)`.
  - Ghi `plt.job_run` trạng thái `RUNNING`, chạy `work` trong `WorkerScope.callGlobal("job:" + jobName, …)`, rồi cập nhật `SUCCEEDED` kèm số đã xử lý, hoặc `FAILED` kèm `error_message` (tên lớp + thông điệp, cắt 2000 ký tự) và log `ERROR`.
  - Không ném lỗi ra scheduler.
  - Mỗi lần ghi `job_run` là một transaction riêng.
- Migration `V202611241100__plt_job.sql`:
  - `plt.shedlock(name varchar(64) primary key, lock_until timestamptz not null, locked_at timestamptz not null, locked_by varchar(255) not null)`, global;
  - `plt.job_run(id uuid primary key, job_name varchar(100) not null, instance_id varchar(100) not null, started_at timestamptz not null, finished_at timestamptz, status text not null check (status in ('RUNNING','SUCCEEDED','FAILED')), processed_count bigint, error_message text, trace_id varchar(32))`, global, index `(job_name, started_at desc)`;
  - comment `global: …` cho cả hai.
- `SchedulingConfiguration`: `@Configuration @Profile("worker") @EnableScheduling @ConditionalOnProperty(name = "mep.worker.scheduling.enabled", havingValue = "true", matchIfMissing = true)`.
- `SchedulerLockConfiguration`: `@Profile("worker") @EnableSchedulerLock(defaultLockAtMostFor = "PT10M")`, bean `LockProvider` dùng `JdbcTemplateLockProvider` với bảng `plt.shedlock` và `usingDbTime()`.
- `IdempotencyPurgeJob.run()`: `@Scheduled(cron = "${mep.jobs.idempotency-purge.cron}") @SchedulerLock(name = "idempotency-purge", lockAtLeastFor = "PT30S")`. Gọi `JobRunner.run("idempotency-purge", Set.of(), …)`, lặp `purgeExpired(clock.instant(), batch)` tới khi trả ít hơn lô, tối đa 100 lô, trả tổng.
- `JobRunPurgeJob`: xóa `plt.job_run` có `started_at` cũ hơn `mep.jobs.job-run-purge.retention`.

- [ ] **Step 1: Viết test hỏng.**
  - `WorkerScopeTest` (unit):
    - trong `callInTenant`: tenant đúng, người dùng `SYSTEM_USER_ID`, authorities đúng danh sách quyền, `getName()` = `"system:job:x"`, MDC có `traceId` 32 hex;
    - sau khi xong (kể cả khi ném lỗi): tenant, security context, MDC trở về như trước.
  - `JobRunnerIT` (worker profile):
    - `successfulRunIsRecorded` (`SUCCEEDED`, `processed_count`, `finished_at` theo `MutableClock`);
    - `failedRunIsRecordedAndNotRethrown` (`FAILED`, `error_message` chứa thông điệp).
  - `WorkerMethodSecurityIT`: một service mẫu `@TestComponent` có `@PreAuthorize("hasAuthority('tst.job:run')")`, gọi qua `WorkerScope` với quyền đó thì chạy; thiếu quyền thì `AccessDeniedException`.
  - `WorkerProfileIT` (`@ActiveProfiles("worker")`, `@AutoConfigureMockMvc`, property ở Global Constraints):
    - không bean nào gắn `@RestController`;
    - có `JobRunner`, `WorkerScope`, `IdempotencyPurgeJob`;
    - `GET /actuator/health` → 200;
    - `GET /actuator/prometheus` không token → 401;
    - gọi `IdempotencyPurgeJob.run()` → có dòng `job_run` `SUCCEEDED`.
  - `ArchitectureRulesTest` cho ba thay đổi ở Step 5.
- [ ] **Step 2:** Chạy unit và IT vừa viết. Kỳ vọng: FAIL.
- [ ] **Step 3: Cài.**
  - Thêm phụ thuộc ShedLock vào pom.
  - Viết migration và các lớp ở Interfaces.
  - `SchemaLintIT` thêm `plt.shedlock` vào danh sách miễn, kèm lý do "ShedLock cần khóa chính `name`".
  - Cấu hình yml theo Global Constraints.
- [ ] **Step 4: Viết ADR 0017** (khung; các task sau thêm mục).
  - Mục "Job của worker": ShedLock, `plt.job_run`, một tenant một transaction.
  - Mục "Danh tính khi chạy ở worker": `SystemActor`, quyền khai báo, `@PreAuthorize` vẫn chạy.
  - Mục "Bảng chỉ thêm không có `version`/`updated_*`": đóng việc hoãn của `quy-uoc.md`.
  - Thêm dòng vào `docs/README.md`. Xóa dòng "Method security cho job worker" khỏi `.claude/CLAUDE.md`. Thêm thuật ngữ "Lần chạy job" (`JobRun`, `plt.job_run`).
- [ ] **Step 5: Siết ArchUnit.**
  - `SCHEDULED_ONLY_IN_WORKER_PROFILE` nhận cả `@Schedules`.
  - `SYSTEM_CLOCK_FACTORIES` thêm `tickMillis`, `tickSeconds`, `tickMinutes`.
  - `TENANT_SCOPE_ONLY_IN_ENTRY_POINTS`:
    - chỉ miễn lớp có profile gộp đúng `{"worker"}` (không còn `contains`);
    - lớp lồng hoặc ẩn danh được miễn khi lớp bao ngoài được miễn;
    - Javadoc nêu hai điều này.
  - Thêm fixture cho mỗi thay đổi.
- [ ] **Step 6:** Chạy lại test Step 1 cùng `ArchitectureRulesTest`, `SchemaLintIT`. Kỳ vọng: PASS.
- [ ] **Step 7:** Commit `feat(m5): khung job ShedLock + plt.job_run, SystemActor cho worker, job dọn idempotency, WorkerProfileIT, ADR 0017`.

### Task 5: Outbox — lưu và phát sự kiện

**Files:**
- Create:
  - `mep-core/src/main/java/vn/mep/platform/OutboxHandler.java`, `OutboxMessage.java`;
  - `mep-core/src/main/java/vn/mep/platform/internal/DefaultPlatformApi.java`;
  - `internal/json/{package-info,PlatformJson}.java`;
  - `internal/outbox/{package-info,OutboxStore,OutboxCandidate,OutboxStats}.java`;
  - `mep-core/src/main/resources/db/migration/plt/V202611241200__plt_outbox.sql`.
- Modify:
  - `PlatformApi.java`;
  - `JacksonConfiguration.java` (tách hàm cấu hình dùng chung);
  - `docs/adr/0017-…md` (mục Outbox);
  - `docs/thuat-ngu.md` (`OutboxHandled`, `plt.outbox_handled`).
- Test: `vn/mep/platform/internal/json/PlatformJsonTest.java`, `vn/mep/platform/OutboxStoreIT.java`

**Interfaces:**
- `PlatformApi`: `UUID publish(String eventType, String aggregateType, UUID aggregateId, Object payload)`.
  - Bắt buộc có transaction đang mở (`Propagation.MANDATORY`); trả id sự kiện.
  - Tenant lấy từ `TenantContext`; `created_by` lấy từ `TenantContext.currentUserId()`; `trace_id` lấy từ MDC.
  - Kiểm dạng `event_type`/`aggregate_type` và cỡ payload theo Global Constraints, sai thì `IllegalArgumentException`.
- `public record OutboxMessage(UUID eventId, UUID tenantId, String eventType, String aggregateType, UUID aggregateId, Instant occurredAt, @Nullable String traceId)`.
- `public interface OutboxHandler<P>`:
  - `String name()`;
  - `String eventType()`;
  - `Class<P> payloadType()`;
  - `default Set<String> permissions() { return Set.of(); }`;
  - `void handle(OutboxMessage message, P payload)`.
- `PlatformJson` (`@Component`): `String write(Object value)`, `<T> T read(String json, Class<T> type)`.
  - Dùng chung quy ước số và ngày với `JacksonConfiguration`, qua một hàm cấu hình chung: `BigDecimal` là chuỗi dạng thường, ngày ISO.
  - Khác web: sắp khóa và thuộc tính theo chữ cái, không thụt dòng, **đọc khoan dung** (field lạ bị bỏ qua) để payload cũ vẫn đọc được khi sự kiện thêm field.
- Migration:
  - `plt.outbox_event`, cột:
    - `id`, `tenant_id`;
    - `event_type varchar(100)`, `aggregate_type varchar(100)`, `aggregate_id uuid`, `payload jsonb`;
    - `status text check (status in ('PENDING','DONE','FAILED'))`, `attempts integer`, `available_at timestamptz`, `last_error text`, `trace_id varchar(32)`, `processed_at timestamptz`;
    - `version`, `created_*`, `updated_*`.
  - Ràng buộc và index của `plt.outbox_event`:
    - `unique (tenant_id, id)`;
    - `outbox_event_pending_idx on (available_at, id) where status = 'PENDING'`;
    - `outbox_event_done_idx on (processed_at) where status = 'DONE'`;
    - RLS chuẩn.
  - `plt.outbox_handled(id, tenant_id, event_id, handler varchar(100), handled_at timestamptz)`:
    - khóa ngoại ghép `(tenant_id, event_id)` → `plt.outbox_event (tenant_id, id) on delete cascade`;
    - `unique (tenant_id, event_id, handler)`;
    - RLS chuẩn; không có `version/updated_*` (ADR 0017).
  - Hàm `SECURITY DEFINER`, cấp `select` trên `plt.outbox_event` cho `mep_cross_tenant`:
    - `plt.claim_outbox_events(p_now timestamptz, p_batch integer) returns table (event_id uuid, tenant_id uuid, event_type varchar)`: `PENDING`, `available_at <= p_now`, sắp `available_at, id`, trần 1000;
    - `plt.outbox_stats(p_now timestamptz) returns table (pending bigint, failed bigint, oldest_pending_at timestamptz)`.
- `OutboxStore` (`@Component`):
  - `UUID append(...)` (MANDATORY);
  - `List<OutboxCandidate> claim(Instant now, int batchSize)`;
  - `OutboxStats stats(Instant now)`.

  `record OutboxCandidate(UUID eventId, UUID tenantId, String eventType)`; `record OutboxStats(long pending, long failed, @Nullable Instant oldestPendingAt)`.
- `DefaultPlatformApi` (`@Component`, `vn.mep.platform.internal`) cài `PlatformApi`, ủy quyền cho `OutboxStore`.

- [ ] **Step 1: Viết test hỏng.**
  - `PlatformJsonTest`:
    - `{"b":1,"a":"x"}` của một `Map` ghi thành khóa đã sắp;
    - record có `BigDecimal("1500000.00")` ghi `"1500000.00"`;
    - `Instant` ghi ISO;
    - đọc JSON có field lạ vào record vẫn thành công.
  - `OutboxStoreIT`:
    - `publishInsideTransactionStoresPendingEvent` (tenant, `created_by`, `trace_id`, `attempts` 0, `available_at` = `MutableClock`, payload `BigDecimal` dạng chuỗi);
    - `publishOutsideTransactionIsRejected` (`IllegalTransactionStateException`);
    - `rolledBackTransactionLeavesNoEvent`;
    - `invalidEventTypeOrAggregateTypeIsRejected`;
    - `oversizedPayloadIsRejected`;
    - `claimListsPendingEventsOfEveryTenantInOrder` (gọi không có tenant: thấy sự kiện của hai tenant, bỏ `available_at` tương lai và `DONE`, tôn trọng lô);
    - `otherTenantCannotSeeEvents`;
    - `handledRowCannotPointToAnotherTenantsEvent` (vi phạm khóa ngoại ghép);
    - `readonlyCannotClaim` (`42501`);
    - `statsCountsPendingAndFailed`.
- [ ] **Step 2:** Chạy test vừa viết. Kỳ vọng: FAIL.
- [ ] **Step 3: Cài** migration, kiểu ở gói gốc, `PlatformJson`, `OutboxStore`, `DefaultPlatformApi`. Javadoc của `PlatformApi.publish` nêu: cùng transaction với chứng từ, rollback thì mất sự kiện, handler phải chịu được việc không có thứ tự theo aggregate.
- [ ] **Step 4:** ADR 0017 thêm mục "Outbox" gồm quyết định 2 và 3 ở đầu plan, mapper khoan dung, giới hạn payload, thứ tự không bảo đảm.
- [ ] **Step 5:** Chạy lại. Kỳ vọng: PASS. Chạy thêm `SchemaLintIT`, `ModularityTests`.
- [ ] **Step 6:** Commit `feat(m5): outbox — PlatformApi.publish cùng transaction, plt.outbox_event/outbox_handled, hàm liệt kê ứng viên đa tenant, mapper JSON khoan dung`.

### Task 6: Outbox — worker xử lý, thử lại, metric, dọn

**Files:**
- Create:
  - `internal/outbox/{OutboxProperties,OutboxHandlerRegistry,OutboxProcessor,OutboxPoller,OutboxMetrics,OutboxBackoff,OutboxPurgeJob}.java`;
  - `mep-core/src/main/resources/db/migration/plt/V202611241300__plt_outbox_purge.sql`.
- Modify: `application.yml`, `application-worker.yml`, `docs/adr/0017-…md`
- Test: `vn/mep/platform/internal/outbox/{OutboxBackoffTest,OutboxHandlerRegistryTest}.java`, `vn/mep/platform/OutboxProcessorIT.java`

**Interfaces:**
- `OutboxProperties` (`mep.outbox`, record kiểm giá trị dương): `pollInterval`, `batchSize`, `maxAttempts`, `backoffInitial`, `backoffMax`, `retention`, `purgeBatchSize`.
- `OutboxBackoff.delayForAttempt(int attempt)`: attempt ≥ 1 → `min(initial × 2^(attempt−1), max)`, không tràn số.
- `OutboxHandlerRegistry` (`@Profile("worker")`): dựng từ `List<OutboxHandler<?>>`.
  - Tên trùng, tên sai dạng hoặc `eventType` sai dạng → lỗi khi khởi động.
  - `List<OutboxHandler<?>> handlersFor(String eventType)`: sắp theo tên.
- `OutboxProcessor` (`@Profile("worker")`): `int processBatch()`, trả số sự kiện đã thử. Thuật toán:
  1. `claim(clock.instant(), batchSize)`.
  2. Với mỗi ứng viên, lần lượt từng handler:
     - **Transaction mới** trong `WorkerScope.callInTenant(tenant, "outbox:" + handler.name(), handler.permissions(), …)`, MDC `traceId` = `trace_id` của sự kiện (nếu có).
     - Khóa sự kiện: `select … from plt.outbox_event where id = ? and status = 'PENDING' and available_at <= ? for update skip locked`. Không có dòng thì bỏ qua sự kiện này ở lượt này.
     - Đã có dòng `outbox_handled` cho cặp (sự kiện, handler) thì bỏ qua.
     - Đọc payload bằng `PlatformJson.read(…, payloadType)`, gọi `handle`, thêm `outbox_handled`.
  3. Handler (hoặc việc đọc payload) ném lỗi:
     - **transaction mới** theo tenant: `attempts + 1`, `available_at = now + delay(attempts+1)`, `last_error` (tên lớp + thông điệp, cắt 2000 ký tự), `status = FAILED` khi `attempts + 1 >= maxAttempts`;
     - log `WARN` (lần cuối `ERROR`), dừng các handler còn lại của sự kiện này ở lượt này.
  4. Mọi handler đã xong, hoặc không có handler nào: transaction theo tenant đặt `status = 'DONE'`, `processed_at = now` (chỉ khi còn `PENDING`).
- `OutboxPoller`: `@Scheduled(fixedDelayString = "${mep.outbox.poll-interval}")` gọi `processBatch`; không dùng ShedLock (nhiều worker cùng quét được nhờ `SKIP LOCKED`).
- `OutboxMetrics`:
  - gauge `mep.outbox.events` tag `status=pending|failed`: lấy từ `OutboxStore.stats` ở mỗi lần quét, giữ trong `AtomicLong`, không truy vấn lúc scrape;
  - timer `mep.outbox.lag` (từ `created_at` tới lúc `DONE`);
  - counter `mep.outbox.handler.runs` tag `handler`, `result=success|failure`.
- Migration: hàm `plt.purge_outbox_events(p_before timestamptz, p_batch integer) returns integer`. Xóa sự kiện `DONE` có `processed_at < p_before` (dòng `handled` xóa theo cascade), trần 10000; không bao giờ xóa `FAILED`/`PENDING`. Cấp `delete` cho `mep_cross_tenant`.
- `OutboxPurgeJob`: `@Scheduled(cron = "${mep.jobs.outbox-purge.cron}") @SchedulerLock(name = "outbox-purge", lockAtLeastFor = "PT30S")`, lặp lô như job dọn idempotency.

- [ ] **Step 1: Viết test hỏng.**
  - `OutboxBackoffTest`: 10s, 20s, 40s; lần 9 = 2560s → trần 3600s; lần 100 không tràn.
  - `OutboxHandlerRegistryTest`: tên trùng bị từ chối; tên hoặc loại sai dạng bị từ chối; thứ tự theo tên.
  - `OutboxProcessorIT` (profile `api,worker`, handler mẫu `@TestComponent` ghi lại mỗi lần gọi):
    - `handlerRunsUnderEventTenantWithDeclaredPermissions` (tenant, `SYSTEM_USER_ID`, authorities, MDC `traceId` = `trace_id` của sự kiện, sự kiện `DONE`, có `processed_at`, có dòng `handled`);
    - `failingHandlerIsRetriedWithBackoff` (`MutableClock`: lỗi → `attempts` 1, `available_at` = now+10s, `last_error` có thông điệp; lúc now+5s không thử; lúc now+10s thử lại);
    - `eventFailsAfterMaxAttempts` (`FAILED`, không còn được liệt kê);
    - `succeededHandlerIsNotRunAgainWhenAnotherHandlerFails` (hai handler, B lỗi một lần: A chạy đúng một lần);
    - `concurrentProcessorsHandleEachEventOnce` (30 sự kiện, hai luồng gọi `processBatch` cùng lúc bằng `Concurrency`: mỗi handler nhận mỗi sự kiện đúng một lần);
    - `eventWithoutHandlersIsMarkedDone`;
    - `unreadablePayloadCountsAsFailure`;
    - `purgeDeletesOnlyOldDoneEventsOfEveryTenant`;
    - `metricsReflectPendingAndFailed`.
- [ ] **Step 2:** Chạy test vừa viết. Kỳ vọng: FAIL.
- [ ] **Step 3: Cài** các lớp, migration, yml.
- [ ] **Step 4:** ADR 0017 thêm vào mục Outbox: thuật toán, thử lại có giãn cách, `FAILED` chờ người xử lý (công cụ đặt lại là việc của GĐ 1), metric, dọn sau 7 ngày.
- [ ] **Step 5:** Chạy lại cùng `WorkerProfileIT`, `ArchitectureRulesTest`. Kỳ vọng: PASS.
- [ ] **Step 6:** Commit `feat(m5): worker outbox — mỗi cặp sự kiện/handler một transaction theo tenant, thử lại có giãn cách, FAILED, metric, job dọn`.

### Task 7: Change feed và `GET /api/updates`

**Files:**
- Create:
  - `internal/changefeed/{package-info,ChangeFeedStore,ChangeFeedProperties,UpdatesService,UpdatesResult,ChangeFeedPurgeJob}.java`;
  - `internal/changefeed/web/{package-info,UpdatesController,UpdatesResponse,TopicChanges}.java`;
  - `mep-core/src/main/resources/db/migration/plt/V202611241400__plt_change_feed.sql`.
- Modify: `PlatformApi.java`, `DefaultPlatformApi.java`, `application.yml`, `application-worker.yml`, `docs/api/openapi.json`, `docs/adr/0017-…md`, `docs/thuat-ngu.md`
- Test: `vn/mep/platform/ChangeFeedIT.java`, `vn/mep/platform/UpdatesApiIT.java`

**Interfaces:**
- `PlatformApi`: `void notifyChange(String topic, UUID entityId)`.
  - Bắt buộc có transaction (MANDATORY); kiểm dạng topic.
  - Cùng `(topic, id)` nhiều lần trong một transaction chỉ ghi một dòng: tập đã ghi gắn với transaction qua `TransactionSynchronizationManager`.
- Migration:
  - `plt.change_feed(id, tenant_id, seq bigint, topic varchar(100), entity_id uuid, changed_at timestamptz, changed_by uuid)`, index `(tenant_id, seq)`, RLS chuẩn.
  - Sequence `plt.change_feed_seq`.
  - Hàm trigger `plt.change_feed_assign_seq()`:
    - `pg_advisory_xact_lock(hashtextextended('mep:change_feed:' || new.tenant_id::text, 0))`;
    - `update plt.change_feed set seq = nextval('plt.change_feed_seq') where id = new.id`;
    - gắn bằng `create constraint trigger change_feed_assign_seq after insert on plt.change_feed deferrable initially deferred for each row`.
  - Bảng global `plt.change_feed_purge(id uuid primary key, purged_through bigint not null, purged_at timestamptz not null)`: một dòng do migration chèn, id `00000000-0000-0000-0000-000000000001`, `purged_through` 0.
  - Hàm `SECURITY DEFINER` `plt.purge_change_feed(p_before timestamptz) returns bigint`:
    - `cutoff = max(seq)` trong các dòng có `seq` và `changed_at < p_before`;
    - xóa mọi dòng `seq <= cutoff`;
    - `purged_through = greatest(purged_through, cutoff)`, `purged_at = p_before`;
    - trả số dòng xóa.
- `UpdatesService.changesSince(@Nullable Long since)` (`@Transactional(readOnly = true)`). Chỉ người dùng (`CurrentUser`); principal khác thì `AccessDeniedException`. Quy tắc:
  - `current = greatest(max(seq) của tenant, purged_through)`.
  - `since` null → `UpdatesResult(current, false, false, [])`.
  - `since > current` hoặc `since < purged_through` → `reset = true`, `version = current`, không có thay đổi.
  - Còn lại:
    - lấy tối đa `max-changes + 1` dòng `seq > since`, sắp theo `seq`;
    - `hasMore` khi vượt `max-changes`;
    - `version` = `seq` cuối cùng đã trả (hoặc `since` khi không có dòng);
    - nhóm theo topic (giữ thứ tự xuất hiện), id không trùng.
- `GET /api/updates?since=`: `since` rỗng coi như vắng; khác dạng `^[0-9]{1,18}$` → 400 `MEP-API-INVALID-PARAMETER`, `errors[0].field = "since"`.
  - Trả `UpdatesResponse(String version, boolean reset, boolean hasMore, List<TopicChanges> changes)`, với `TopicChanges(String topic, List<UUID> ids)`.
- `ChangeFeedPurgeJob`: `change-feed-purge`, xóa trước `clock.instant() - retention`.

- [ ] **Step 1: Viết test hỏng.**
  - `ChangeFeedIT`:
    - `notifyOutsideTransactionIsRejected`;
    - `rolledBackChangesAreInvisible`;
    - `sameEntityTwiceInOneTransactionIsRecordedOnce`;
    - `commitOrderDecidesSequence` (luồng 1 gọi `notifyChange` trước nhưng commit sau luồng 2, điều phối bằng latch: `seq` của luồng 1 lớn hơn của luồng 2; người đọc với `since` = `seq` của luồng 2 vẫn thấy thay đổi của luồng 1);
    - `otherTenantsChangesAreInvisible`;
    - `firstPollReturnsVersionWithoutChanges`;
    - `pollReturnsChangesGroupedByTopic`;
    - `hasMoreWhenOverLimit` (đặt `mep.change-feed.max-changes=3` cho lớp test);
    - `futureSinceResets`;
    - `quietTenantIsResetOnlyOnce` (dọn đẩy `purged_through` vượt `since`: lần đầu `reset`, lần hai với `version` vừa nhận thì không `reset`);
    - `purgeDeletesOldRowsOfEveryTenantAndAdvancesHorizon`.
  - `UpdatesApiIT` (HTTP, token của `LocalJwtIssuer`):
    - không token → 401;
    - token dịch vụ → 403;
    - `since=abc` và `since=-1` → 400 field `since`;
    - `since=` → như vắng;
    - thân trả về có `version` là chuỗi.
- [ ] **Step 2:** Chạy. Kỳ vọng: FAIL.
- [ ] **Step 3: Cài** migration, `ChangeFeedStore`, `UpdatesService`, controller (`@Profile("api")`), job, yml.
- [ ] **Step 4:** Cập nhật `docs/api/openapi.json` bằng lệnh ở `CLAUDE.md`. ADR 0017 thêm mục "Change feed": cấp số lúc commit, lý do không dùng `xid8`/watermark, `reset`, chỉ trả id (không lộ dữ liệu), dọn sau 24 giờ.
- [ ] **Step 5:** Chạy lại cùng `OpenApiDocumentIT`, `OpenApiConventionsIT`. Kỳ vọng: PASS.
- [ ] **Step 6:** Commit `feat(m5): change feed cấp số lúc commit theo tenant, GET /api/updates có reset/hasMore, job dọn 24 giờ`.

### Task 8: Nhật ký thay đổi và chặn đổi tenant giữa transaction

**Files:**
- Create:
  - `mep-core/src/main/java/vn/mep/platform/kernel/AuditTrail.java`;
  - `internal/audit/{package-info,AuditOrigin,AuditEntry,AuditEventListener,AuditWriter,TenantConsistencyListener,AuditHibernateConfiguration}.java`;
  - `internal/web/AuditOriginFilter.java`;
  - `mep-core/src/main/resources/db/migration/plt/V202611241500__plt_audit_log.sql`;
  - `mep-core/src/test/resources/db/testmigration/V202611241510__tst_sample_audited.sql`;
  - `mep-core/src/test/java/vn/mep/testsupport/sample/{SampleAudited,SampleAuditedRepository}.java`.
- Modify: `WebConfiguration.java` hoặc `SecurityConfiguration.java` (đăng ký filter ngay sau `TraceIdFilter`), `WorkerScope.java` (đặt `AuditOrigin`), `docs/adr/0017-…md`, `kernel/package-info.java`
- Test: `vn/mep/platform/AuditLogIT.java`, `vn/mep/platform/TenantConsistencyIT.java`, `vn/mep/platform/internal/web/AuditOriginFilterTest.java`

**Interfaces:**
- `@AuditTrail` (`TYPE`, `RUNTIME`) đặt trên lớp thực thể cần ghi nhật ký.
- Migration `plt.audit_log`:
  - Cột:
    - `id`, `tenant_id`, `occurred_at timestamptz`;
    - `actor_id uuid`, `actor_kind text check (actor_kind in ('USER','SERVICE','SYSTEM'))`;
    - `source varchar(200)`, `client_ip inet`, `trace_id varchar(32)`;
    - `entity_type varchar(100)` (`schema.bảng`), `entity_id uuid`;
    - `action text check (action in ('INSERT','UPDATE','DELETE'))`, `changes jsonb not null`.
  - Index `(tenant_id, entity_type, entity_id, occurred_at)`, RLS chuẩn.
  - `revoke update, delete, truncate on plt.audit_log from mep_app`; trigger `plt.append_only()` cho `update or delete` (mỗi dòng) và `truncate` (mỗi câu lệnh).
- `public record AuditOrigin(String source, @Nullable String clientIp)`:
  - `static Optional<AuditOrigin> current()`;
  - `static <T> T callWith(AuditOrigin origin, Supplier<T> action)`: phạm vi lồng nhau, khôi phục khi xong.
- `AuditOriginFilter` (`OncePerRequestFilter`): `source = "HTTP " + method + " " + requestURI` (cắt 200 ký tự), `clientIp = request.getRemoteAddr()`.
- `WorkerScope` đặt `AuditOrigin(actorName, null)`.
- `AuditEventListener` (post-insert, post-update, post-delete) cho thực thể có `@AuditTrail`:
  - `changes` là object JSON, khóa là tên thuộc tính Java: INSERT → `{"p":{"new":v}}`; UPDATE → chỉ thuộc tính đổi, `{"p":{"old":a,"new":b}}`; DELETE → `{"p":{"old":v}}`.
  - Bỏ `version`, `createdAt`, `createdBy`, `updatedAt`, `updatedBy` và collection. Quan hệ `@ManyToOne` ghi id.
  - Giá trị ghi bằng `PlatformJson` (`BigDecimal` là chuỗi).
  - `actor_id` lấy từ `TenantContext.currentUserId()`. `actor_kind` theo principal: `CurrentUser` → `USER`, `SystemActor` → `SYSTEM`, `ServiceClient` → `SERVICE`.
  - `trace_id` lấy từ MDC; `occurred_at` lấy từ `Clock`.
- `AuditWriter`:
  - Gom các mục của session; ghi **trong cùng transaction, trước commit**, qua `BeforeTransactionCompletionProcess` đăng ký trên action queue của session.
  - Ghi lỗi thì commit thất bại.
  - Insert bằng JDBC trên connection của session.
- `TenantConsistencyListener` (pre-insert, pre-update, pre-delete, post-load) cho `TenantEntity`:
  - `tenantId` của thực thể khác `TenantContext.currentTenantId()` (kể cả khi phiên không có tenant) thì `IllegalStateException`, thông điệp tiếng Việt "TenantContext đổi giữa transaction…".
- `AuditHibernateConfiguration`: đăng ký hai listener qua `HibernatePropertiesCustomizer` + `IntegratorProvider`. Listener nhận bean `Clock`, `PlatformJson` qua constructor.
- Bảng mẫu `tst.sample_audited(id, tenant_id, name varchar(50), amount numeric(19,0), active boolean, valid_from date, version, created_*, updated_*)` + RLS chuẩn; thực thể `SampleAudited` có `@AuditTrail`.

- [ ] **Step 1: Viết test hỏng.**
  - `AuditLogIT`:
    - `insertRecordsNewValues` (không có `version`/`createdAt`; `amount` là `"100"`);
    - `updatingADetachedEntityRecordsOldAndNewValues` (nạp, đóng transaction, sửa `amount` 100→250, `repository.save` ở transaction mới: chỉ có `amount` với `old` `"100"`, `new` `"250"`);
    - `deleteRecordsOldValues`;
    - `actorSourceAndTraceAreRecorded` (`AuditOrigin.callWith(new AuditOrigin("HTTP PUT /api/x", "10.0.0.1"), …)`, MDC `traceId`: các cột khớp, `actor_kind` `USER` khi có `@WithMepUser`);
    - `rollbackLeavesNoAuditRow`;
    - `nonAuditedEntityIsNotLogged` (`SampleDocument`);
    - `appCannotUpdateOrDeleteAuditRows` (`42501`);
    - `ownerCannotTruncateAuditLog` (`MEP03`).
  - `TenantConsistencyIT`:
    - `switchingTenantInsideATransactionFailsOnLoad`: transaction mở dưới tenant A, bên trong `TenantContext.runAs(B)` rồi nạp thực thể của A → `IllegalStateException`;
    - `…FailsOnFlush`.
  - `AuditOriginFilterTest`: trong filter có `AuditOrigin` đúng; sau filter thì rỗng.
- [ ] **Step 2:** Chạy. Kỳ vọng: FAIL.
- [ ] **Step 3: Cài** theo Interfaces. Javadoc nêu giới hạn:
  - JPQL bulk update/delete, `JdbcClient` và câu SQL thuần **không** được ghi nhật ký: thực thể có `@AuditTrail` chỉ sửa qua JPA.
  - Ghi đúng một lần trước commit.
- [ ] **Step 4:** ADR 0017 thêm mục "Nhật ký thay đổi" và "Chặn đổi tenant giữa transaction" (đóng việc hoãn "bindResource").
- [ ] **Step 5:** Chạy lại cùng `IdempotencyIT`, `ConditionalUpdateIT`, `SqlCounterIT`, `BaseEntityIT`. Kỳ vọng: PASS.
- [ ] **Step 6:** Commit `feat(m5): nhật ký thay đổi cũ/mới bằng Hibernate listener ghi plt.audit_log trong cùng transaction, chặn đổi tenant giữa transaction`.

### Task 9: Khung chứng từ

**Files:**
- Create (kernel): `mep-core/src/main/java/vn/mep/platform/kernel/{DocumentStatus,RetentionClass,DocumentEntity,DocumentErrorCode}.java`
- Create (API): `mep-core/src/main/java/vn/mep/platform/DocumentLifecycle.java`
- Create (internal): `internal/document/{package-info,DefaultDocumentLifecycle,DocumentNumberAllocator,ApprovalFlowResolver,ApprovalOutcome,DocumentRef,ContentHasher,UnconfiguredDocumentNumberAllocator,SingleStepApprovalFlowResolver}.java`
- Create (test): `mep-core/src/test/resources/db/testmigration/V202611241600__tst_sample_voucher.sql`, `mep-core/src/test/java/vn/mep/testsupport/sample/{SampleVoucher,SampleVoucherLine,SampleVoucherRepository}.java`
- Modify:
  - `ApiProblems.java` (SQLSTATE `MEP01`/`MEP02`/`MEP04` → `DOCUMENT_INVALID_STATE`);
  - `docs/api/ma-loi.md` (mục mã `MEP-PLT-*`);
  - `CommonErrorCodeTest.java` → đổi thành `ErrorCodeCatalogTest.java`;
  - `MepArchitectureRules.java`, `ArchFixtures.java`, `ArchitectureRulesTest.java`;
  - `kernel/package-info.java`, `docs/adr/0017-…md`.
- Test: `vn/mep/platform/kernel/{DocumentStatusTest,RetentionClassTest}.java`, `vn/mep/platform/internal/document/{ContentHasherTest,DefaultDocumentLifecycleTest}.java`, `vn/mep/platform/DocumentLifecycleIT.java`, `vn/mep/platform/internal/web/ApiProblemsTest.java` (thêm)

**Interfaces:**
- `enum DocumentStatus { DRAFT, PENDING_APPROVAL, APPROVED, POSTED }`, `boolean canTransitionTo(DocumentStatus target)`. Chuyển hợp lệ:
  - `DRAFT→PENDING_APPROVAL`;
  - `DRAFT→APPROVED` (không cần duyệt);
  - `PENDING_APPROVAL→DRAFT`;
  - `PENDING_APPROVAL→APPROVED`;
  - `APPROVED→POSTED`.
- `enum RetentionClass { R5, R10, PERM }`, `Optional<LocalDate> retentionUntil(LocalDate docDate)` = ngày 31/12 của (năm của `docDate` + số năm); `PERM` → rỗng.
- `enum DocumentErrorCode implements ErrorCode`: `DOCUMENT_INVALID_STATE`, `SELF_APPROVAL`, `NUMBERING_UNAVAILABLE` (mã ở Global Constraints).
- `@MappedSuperclass public abstract class DocumentEntity extends TenantEntity`.
  - Ánh xạ các cột của khung `--document`: `org_unit_id`, `doc_date`, `doc_no`, `status` (`EnumType.STRING`), `reversal_of_id`, `retention_class`, `retention_until`, `content_hash`. Constructor `protected DocumentEntity(UUID orgUnitId, LocalDate docDate, RetentionClass retentionClass)`.
  - Getter cho mọi cột.
  - `public abstract String documentType()`, khớp `^[A-Z][A-Z0-9_]{1,29}$`.
  - `public abstract Object contentForHash()`: record hoặc `Map` gồm cột nghiệp vụ và các dòng.
  - `protected void requireDraft()`: không phải `DRAFT` thì `BusinessException(DOCUMENT_INVALID_STATE, …)`. Setter nghiệp vụ của lớp con gọi hàm này.
  - Các hàm chuyển trạng thái `public`, chỉ `internal.document` được gọi (ArchUnit):
    - `markSubmitted()`;
    - `markApproved(String docNo, @Nullable LocalDate retentionUntil)`;
    - `markReturnedToDraft()`;
    - `markPosted(String contentHash)`.

    Chuyển sai thì `IllegalStateException`.
- `public interface DocumentLifecycle` (gói gốc), mọi hàm `Propagation.MANDATORY`:
  - `DocumentStatus submit(DocumentEntity document)`;
  - `DocumentStatus approve(DocumentEntity document)`;
  - `DocumentStatus returnToDraft(DocumentEntity document)`;
  - `DocumentStatus markPosted(DocumentEntity document)`.
- `DefaultDocumentLifecycle` (`@Component`):
  - Trạng thái nguồn sai → `BusinessException(DOCUMENT_INVALID_STATE)`.
  - `approve` cần `CurrentUser.require()`. Người duyệt trùng `createdBy` → `BusinessException(SELF_APPROVAL)`.
  - `ApprovalFlowResolver` quyết `PENDING` (còn cấp) hay `APPROVED` (đủ cấp, hoặc không cần duyệt lúc `submit`). Đủ cấp thì:
    - `DocumentNumberAllocator.allocate(tenantId, documentType, docDate)` trong cùng transaction;
    - `retentionUntil` theo `RetentionClass`.
  - `markPosted` tính `ContentHasher.sha256Hex(document.contentForHash())`; không cần người dùng (worker gọi được).
  - SPI lấy qua `ObjectProvider.getIfAvailable(...)`, mặc định là:
    - `UnconfiguredDocumentNumberAllocator`: ném `BusinessException(NUMBERING_UNAVAILABLE)`;
    - `SingleStepApprovalFlowResolver`: `submit` → `PENDING`, `approve` → `APPROVED`.

    GĐ 0 thay bằng bản thật.
- SPI (gói `internal.document`, public):
  - `String DocumentNumberAllocator.allocate(UUID tenantId, String documentType, LocalDate docDate)`;
  - `ApprovalOutcome ApprovalFlowResolver.onSubmit(DocumentRef ref)`;
  - `ApprovalOutcome ApprovalFlowResolver.onApprove(DocumentRef ref, UUID approverId)`.

  Kiểu đi kèm: `enum ApprovalOutcome { PENDING, APPROVED }`; `record DocumentRef(UUID tenantId, String documentType, UUID documentId, UUID createdBy, UUID orgUnitId, LocalDate docDate)`.
- `ContentHasher.sha256Hex(Object content)`: JSON chuẩn tắc của `PlatformJson` (khóa sắp xếp, không khoảng trắng, `BigDecimal` là chuỗi), SHA-256, 64 ký tự hex thường.
- Rule `DOCUMENT_TRANSITIONS_ONLY_VIA_LIFECYCLE`: chỉ lớp trong `vn.mep.platform.internal.document..` được gọi `DocumentEntity.mark*`.
- Bảng mẫu theo đúng khung `--document`:
  - `tst.sample_voucher`: cột khung + `code varchar(30)`, `amount numeric(19,0)`; `unique (tenant_id, id)`; trigger xóa/sửa/lùi trạng thái; RLS.
  - `tst.sample_voucher_line(id, tenant_id, sample_voucher_id, line_no integer, quantity numeric(19,4), unit_price numeric(19,4), amount numeric(19,0), version, created_*, updated_*)`: khóa ngoại ghép, `unique (tenant_id, sample_voucher_id, line_no)`, trigger bảo vệ dòng, RLS.
  - Thực thể `SampleVoucher extends DocumentEntity` (`documentType()` = `"SAMPLE_VOUCHER"`, `@AuditTrail`) và `SampleVoucherLine extends TenantEntity` (`@AuditTrail`).

- [ ] **Step 1: Viết test hỏng.**
  - `DocumentStatusTest`: ma trận đủ 16 cặp.
  - `RetentionClassTest`: `2026-03-15` R10 → `2036-12-31`; R5 → `2031-12-31`; `2026-12-31` R10 → `2036-12-31`; PERM → rỗng.
  - `ContentHasherTest`:
    - `Map{code:"SD-1", amount:BigDecimal("1500000"), lines:[{lineNo:1, quantity:BigDecimal("2.5000")}]}` → `9021c4b58a30bcb3d264aa02f704b8dfacaa6434f80d549bb6d836ff461744cf`;
    - cùng nội dung nhưng `LinkedHashMap` đảo thứ tự khóa → cùng mã;
    - `amount` `1500001` → `83595bab71fd2ade1b3c20621f9d138b124f7260b479a804796c3ba713f6ee6f`.
  - `DefaultDocumentLifecycleTest` (unit, SPI giả, `@WithMepUser` hoặc đặt security context tay):
    - `submitWithApprovalRequiredGoesPending`;
    - `submitWithoutApprovalIsApprovedWithNumberAndRetention`;
    - `creatorCannotApprove` (`SELF_APPROVAL`);
    - `multiStepApprovalStaysPendingUntilLastStep`;
    - `approvingADraftIsInvalidState`;
    - `returnToDraftFromPending`;
    - `markPostedSetsHashAndRequiresApproved`;
    - `unconfiguredNumberingIsUnavailable` (503);
    - `approveWithoutUserFails`.
  - `DocumentLifecycleIT` (bảng mẫu):
    - `lifecycleOutsideTransactionIsRejected`;
    - `approvedVoucherHasNumberAndRetentionInDatabase`;
    - `editingAnApprovedVoucherIsInvalidState`;
    - `deletingAnApprovedVoucherSurfacesAsDocumentInvalidState` (`MEP01` → `ApiProblems` → 409 `MEP-PLT-DOCUMENT-INVALID-STATE`, `detail` cố định, không chứa tên bảng).
  - `ApiProblemsTest`: SQLSTATE `MEP01`, `MEP02`, `MEP04` trong chuỗi cause → 409 `MEP-PLT-DOCUMENT-INVALID-STATE`.
  - `ErrorCodeCatalogTest`: kiểm `CommonErrorCode` và `DocumentErrorCode`; mã duy nhất giữa hai enum; mỗi mã có dòng bảng trong `ma-loi.md`; chiều ngược cho dòng `MEP-API-*` và `MEP-PLT-*`.
  - `ArchitectureRulesTest`: rule mới với fixture.
- [ ] **Step 2:** Chạy. Kỳ vọng: FAIL.
- [ ] **Step 3: Cài** theo Interfaces.
- [ ] **Step 4:** `docs/api/ma-loi.md` thêm mục mã `MEP-PLT-*` (cột "Giao diện nên": 409 → tải lại chứng từ; 403 tự duyệt → báo cần người khác duyệt; 503 → thử lại sau). ADR 0017 thêm mục "Khung chứng từ" gồm quyết định 6, 7, 8 ở đầu plan.
- [ ] **Step 5:** Chạy lại cùng `SchemaLintIT`, `ModularityTests`. Kỳ vọng: PASS.
- [ ] **Step 6:** Commit `feat(m5): khung chứng từ — DocumentEntity, DocumentLifecycle chặn tự duyệt và cấp số khi duyệt, hạn lưu trữ, mã băm SHA-256, mã lỗi MEP-PLT-*`.

### Task 10: Cổng M5 — chứng từ mẫu đi hết luồng, và các test hoãn

**Files:**
- Create (test):
  - `mep-core/src/test/java/vn/mep/testsupport/sample/{SampleVoucherService,SampleVoucherController,SampleVoucherApprovedHandler,SampleVoucherApproved,SequentialTestNumberAllocator}.java`;
  - `vn/mep/platform/DocumentFlowGateIT.java`, `vn/mep/platform/MethodSecurityOrderIT.java`.
- Modify (test): `SecurityWebIT.java` (token dịch vụ qua chain thật), `KeycloakIT.java` (`$.permissions`), `IdempotencyIT.java` (`TransactionSynchronizationManager` sạch)

**Interfaces:**
- `SampleVoucherService` (`@TestComponent`):
  - `create(code, amount)`: `@PreAuthorize("hasAuthority('tst.voucher:create')")`, DRAFT, `notifyChange("tst.sample_voucher", id)`;
  - `changeAmount(id, version, amount)`: `@PreAuthorize("hasAuthority('tst.voucher:edit')")`, gọi `requireDraft()`;
  - `submit(id)`: `@PreAuthorize("hasAuthority('tst.voucher:create')")`;
  - `approve(id, version)`: `@PreAuthorize("hasAuthority('tst.voucher:approve')")`.
    - `ETags.requireVersion`, `lifecycle.approve`.
    - Khi `APPROVED`: `publish("tst.SampleVoucherApproved", "tst.sample_voucher", id, new SampleVoucherApproved(id, docNo, amount))` và `notifyChange`.
  - `post(id)`: `@PreAuthorize("hasAuthority('tst.voucher:post')")`, `lifecycle.markPosted` + `notifyChange`.
  - Test bật được cờ "ném lỗi sau khi publish" để thử rollback.
- `SampleVoucherController` (`@TestComponent @Profile("api")`) dưới `/api/test/vouchers`:
  - `POST /api/test/vouchers`;
  - `PUT /api/test/vouchers/{id}/amount` (`If-Match`);
  - `POST /api/test/vouchers/{id}/submit`;
  - `POST /api/test/vouchers/{id}/approve` (`If-Match`);
  - `GET /api/test/vouchers/{id}`.
- `SampleVoucherApprovedHandler` (`@TestComponent`, `OutboxHandler<SampleVoucherApproved>`): tên `tst-sample-voucher-posting`, quyền `Set.of("tst.voucher:post")`, gọi `SampleVoucherService.post(...)`. Cách này kiểm `SystemActor` + `@PreAuthorize` ở worker và `markPosted` có mã băm.
- `SequentialTestNumberAllocator` (`@TestComponent`): an toàn đa luồng, số `SV-<năm>-<6 chữ số>` theo (tenant, loại, năm).

- [ ] **Step 1: Viết `DocumentFlowGateIT`** (profile `api,worker`, MockMvc, token `LocalJwtIssuer` cho người lập A và người duyệt B cùng tenant):
  - `fullFlowPublishesOneEventThatTheWorkerPosts`:
    - A tạo, A gửi duyệt, B duyệt (`Idempotency-Key`, `If-Match`) → `APPROVED`, `doc_no` = `SV-2026-000001` (theo tenant riêng của test), `retention_until` đúng;
    - đúng một dòng `outbox_event` `PENDING` cho aggregate;
    - `OutboxProcessor.processBatch()` → sự kiện `DONE`; chứng từ `POSTED`, `content_hash` 64 hex; nhật ký có dòng UPDATE `status` `APPROVED`→`POSTED` với `actor_kind` `SYSTEM`, `source` `outbox:tst-sample-voucher-posting`;
    - `GET /api/updates?since=<version trước khi tạo>` chứa id chứng từ ở topic `tst.sample_voucher`.
  - `rollbackLeavesNoOutboxEventAndNoChange`: cờ ném lỗi → 500, không có dòng outbox, không có change feed, trạng thái còn `PENDING_APPROVAL`.
  - `concurrentApprovalsOfOneVoucherSucceedOnce`: hai người duyệt cùng `If-Match`, gửi đồng thời bằng `Concurrency` → một 200, một 409 `MEP-API-CONFLICT`; chỉ một sự kiện outbox.
  - `concurrentApprovalsOfTwoVouchersGetDistinctNumbers`.
  - `creatorCannotApprove` → 403 `MEP-PLT-SELF-APPROVAL`.
  - `editingAfterApprovalIsRejected` → 409 `MEP-PLT-DOCUMENT-INVALID-STATE`.
  - `auditLogHasOldAndNewAmount`: sửa `amount` khi còn nháp qua `PUT` → dòng UPDATE `amount` cũ/mới, `source` `HTTP PUT /api/test/vouchers/{id}/amount`, `actor_kind` `USER`.
- [ ] **Step 2: Test hoãn.**
  - `MethodSecurityOrderIT.preAuthorizeRunsBeforeTransactionStarts`: người thiếu quyền gọi `SampleVoucherService.create` → `AccessDeniedException`, và `SqlCounter` ghi 0 câu lệnh (không có cả câu `set_config` của transaction).
  - `SecurityWebIT.serviceTokenPassesTheRealChainWithoutTenant`: token dịch vụ ký bằng `LocalJwtIssuer` qua chain thật tới probe → `tenantId` null.
  - `KeycloakIT`: test token dịch vụ khẳng định `$.permissions` chứa `integration.callback:write`.
  - `IdempotencyIT.requestLeavesNoTransactionStateOnTheThread`: sau `POST` thành công và sau `POST` lỗi, `TransactionSynchronizationManager.getResourceMap()` rỗng và `isSynchronizationActive()` là false.
- [ ] **Step 3:** Chạy các test của Step 1–2. Kỳ vọng: PASS. Chỗ nào đỏ là lỗi của task trước: sửa ở đây và ghi vào báo cáo.
- [ ] **Step 4:** Commit `test(m5): cổng M5 — chứng từ mẫu đi hết luồng tạo/duyệt/outbox/worker ghi sổ/change feed/nhật ký, các test hoãn từ M3–M4`.

### Task 11: Đồng bộ tài liệu, công cụ và cổng M5

**Files:**
- Modify:
  - `CLAUDE.md`, `.claude/CLAUDE.md` (dòng lịch sử 2026-11-24);
  - `.claude/rules/java-backend.md`, `.claude/rules/testing.md`, `.claude/rules/flyway-migrations.md` (nếu có);
  - `.claude/agents/mep-test-engineer.md`;
  - `.claude/skills/mep-document/SKILL.md`, `.claude/skills/mep-migration/SKILL.md`, `.claude/skills/mep-feature/SKILL.md` (bước outbox/chứng từ);
  - `docs/phases/base/README.md` (`[x] M5` + nhật ký), `docs/db/quy-uoc.md`, `docs/README.md`, `docs/adr/0017-…md` (rà lần cuối).

- [ ] **Step 1: `CLAUDE.md`.**
  - Mục "Hiện trạng": thêm M5.
  - Mục Lệnh: chạy `03-cross-tenant.sql` cho volume cũ.
  - Mục quy tắc, mỗi ý ngắn:
    - làm tròn chỉ qua `Amounts`;
    - `PlatformApi.publish`/`notifyChange` trong transaction;
    - `OutboxHandler` khai quyền, không giả định thứ tự;
    - khung chứng từ: `DocumentEntity` + `DocumentLifecycle`, không tự gọi `mark*`;
    - `@AuditTrail` chỉ ghi khi sửa qua JPA;
    - job: `JobRunner` + `@SchedulerLock` + `@Profile("worker")`;
    - hàm đa tenant: theo ADR 0016.
  - Mục Bẫy:
    - volume dev thiếu role `mep_cross_tenant`;
    - worker profile tắt Flyway (test bật lại);
    - change feed `reset`;
    - `FAILED` không tự chạy lại;
    - nhật ký không bắt câu SQL thuần;
    - đổi tenant giữa transaction bị chặn ở listener.
- [ ] **Step 2: Rules, agent, skill.** `mep-document` mô tả đúng API thật. `mep-migration` nêu trigger chặn lùi trạng thái và bảo vệ dòng. `testing.md` nêu profile `api,worker`, `mep.worker.scheduling.enabled=false`, `spring.flyway.enabled=true`, gọi `OutboxProcessor.processBatch()` thay vì chờ poller.
- [ ] **Step 3: Cổng cố ý phá** (mỗi lần: sửa, chạy đúng test nêu tên, ghi output đỏ, `git checkout -- <file>`, xác nhận cây sạch):
  - (a) bỏ dòng `revoke execute on function plt.claim_outbox_events … from public` khỏi migration outbox → `SchemaLintIT` đỏ `SECURITY_DEFINER_EXECUTABLE_BY_PUBLIC`;
  - (b) bỏ kiểm người duyệt trùng người lập trong `DefaultDocumentLifecycle` → `DocumentFlowGateIT.creatorCannotApprove` đỏ;
  - (c) đổi `Propagation.MANDATORY` của `OutboxStore.append` thành `REQUIRED` → `OutboxStoreIT.publishOutsideTransactionIsRejected` đỏ.
- [ ] **Step 4:** `./mvnw -B clean verify` toàn reactor (Docker chạy), ghi số test theo plugin và module; skipped = 0.
- [ ] **Step 5: `docs/phases/base/README.md`:** `[x] M5` kèm ADR 0015–0017; dòng nhật ký 2026-11-24 theo định dạng của các mốc trước. Dòng nhật ký gồm:
  - số test;
  - ba lần cố ý phá;
  - các quyết định có chủ ý 1–9;
  - việc chuyển sang M6 (metric dashboard, `forward-headers`), GĐ 0 (cấp số và luồng duyệt thật, sổ tenant) và GĐ 1 (ai đặt `POSTED`, công cụ đặt lại sự kiện `FAILED`).
- [ ] **Step 6:** Commit `docs(m5): quy ước M5 vào CLAUDE.md, rules, skill, agent; nhật ký M5 và đóng mốc` (có thể tách hai commit).
