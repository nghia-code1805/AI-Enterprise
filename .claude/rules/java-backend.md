---
paths:
  - "mep-core/src/main/java/**"
  - "mep-integration/src/main/java/**"
  - "mep-contracts/src/main/java/**"
---

# Quy ước Java backend

Bổ sung cách làm cụ thể cho mục "Quy tắc nghiệp vụ và kỹ thuật bắt buộc" của `CLAUDE.md` gốc (không nhắc lại phần đã có ở đó).

**Máy chặn, không chỉ nhắc:** các quy tắc dưới đây về `double`/`float`, `BigDecimal` (tạo từ `double`, `divide` thiếu scale), `Clock`, `@Profile` của controller và job, controller gọi repository, field injection, tenant từ request, chỗ được đổi phạm vi tenant (`TENANT_SCOPE_ONLY_IN_ENTRY_POINTS`) và `@NullMarked` do `ArchitectureRulesTest` chặn (`mep-core/src/test/java/vn/mep/`). Phạm vi chặn là code trong `mep-core` và `mep-contracts`; `mep-integration` chưa được kiểm (hook vẫn báo sớm ở đó). Hook sau mỗi lần ghi file chỉ báo sớm. Muốn thêm quy tắc thì thêm hằng `public static final ArchRule` vào `MepArchitectureRules`, đưa vào `ALL`, và thêm vào `archfixtures.ArchFixtures` một mẫu vi phạm cùng một mẫu hợp lệ kèm test tương ứng; quy tắc viết sai sẽ lộ ra ở hai mẫu đó.

Ba quy tắc được mở rộng ở M2 (đủ chi tiết ở [ADR 0009](../../docs/adr/0009-rao-chan-chat-luong-tu-dong.md) và `MepArchitectureRules`):

- **Giờ hệ thống:** ngoài `now()` không truyền `Clock`, còn cấm `System.currentTimeMillis()` ở mọi nơi và `Clock.systemUTC()`, `Clock.systemDefaultZone()`, `Clock.system(ZoneId)` ngoài lớp `@Configuration` (chỉ `TimeConfiguration` dựng `Clock` thật). `System.nanoTime()` vẫn dùng được để đo khoảng thời gian.
- **Controller và dữ liệu:** controller không phụ thuộc repository Spring Data, lớp gắn `@Repository` (kể cả repository tự viết bằng `JdbcClient`), `JdbcClient`, `JdbcTemplate`, `NamedParameterJdbcTemplate` hay `EntityManager`; đi qua service.
- **Field injection:** cấm field gắn `@Autowired`, `@Value`, `jakarta.inject.Inject` hay `jakarta.annotation.Resource`; tiêm qua constructor (thành phần của `record` được miễn).

## Tiền và số lượng

- Tạo `BigDecimal` từ chuỗi hoặc số nguyên: `new BigDecimal("1250.5")`, `BigDecimal.valueOf(1_000_000L)`. Không dùng `new BigDecimal(double)`: nó giữ nguyên sai số nhị phân.
- So sánh bằng `compareTo`, không bằng `equals` (`1.0` và `1.00` không `equals`).
- `divide` luôn có scale và `RoundingMode`. Đặc tả chưa chốt chế độ làm tròn; lần đầu cần thì đề xuất ADR và gom vào một chỗ dùng chung (ví dụ lớp tiện ích trong `platform`), không rải `RoundingMode` khắp nơi.
- JPA: `@Column(precision = 19, scale = 0)` cho tiền VND, `scale = 4` cho đơn giá/số lượng; khớp kiểu `numeric` trong migration.
- JSON: field DTO kiểu `BigDecimal`. Khi đọc payload động (`JsonNode`, `Map`) bật `DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS` để số không bị đọc thành `double`.

## Multi-tenant và phân quyền

- `tenant_id` lấy từ claim trong JWT (security context), không nhận từ path, query, header hay body. Client gửi `tenantId` thì bỏ qua hoặc từ chối.
- **Luồng xác thực của lõi** ([ADR 0013](../../docs/adr/0013-keycloak-xac-thuc-quyen-o-loi.md), gói `vn.mep.platform.internal.security`): JWT của Keycloak được kiểm chữ ký (khóa tải từ JWKS ở lần giải mã đầu, khởi động không gọi Keycloak), rồi kiểm issuer, audience `mep-core`, `exp` bắt buộc và hạn theo bean `Clock`, header `typ`, và từ chối token có claim `cnf` (ràng buộc khóa người gửi, lõi không hỗ trợ) (`MepJwtValidators`, dựng trên bộ kiểm mặc định của Spring Security) → `MepJwtAuthenticationConverter` dựng `MepAuthenticationToken`, principal là `CurrentUser` (token có `tenant_id`) hoặc `ServiceClient` (token không có `tenant_id`, `azp` nằm trong `mep.security.service-clients`) → `TenantContextFilter` bọc phần còn lại của chuỗi filter trong `TenantContext.runAs` **chỉ cho người dùng**. `sub` hoặc `tenant_id` không phải UUID, hoặc thiếu mà `azp` không phải client dịch vụ đã khai → 401. Token dịch vụ không có tenant nên truy cập DB thấy 0 dòng, đúng như thiết kế.
- **Tenant và người dùng trong code:** `CurrentUser.current()` (`Optional`, rỗng khi chưa đăng nhập hoặc là client dịch vụ) hoặc `CurrentUser.require()` (ném `IllegalStateException`) cho người dùng của request; `TenantContext` cho tenant và người dùng của transaction. Không đọc `SecurityContextHolder` rải rác. `error_description` của `WWW-Authenticate` là tiếng Anh ASCII ngắn (RFC 6750 mục 3), lý do tiếng Việt ghi ở log: ngoại lệ hẹp của quy ước thông điệp tiếng Việt.
- **Quy tắc `TENANT_SCOPE_ONLY_IN_ENTRY_POINTS`:** `TenantContext.runAs/callAs` (kể cả tham chiếu method) chỉ được gọi ở chính `TenantContext`, gói `vn.mep.platform.internal.security` và lớp gắn `@Profile("worker")`. Service, controller, listener… muốn chạy dưới tenant khác là cách vượt cách ly; cần thì đi qua job của worker.
- Tenant và người dùng của phiên nằm ở `TenantContext` (`vn.mep.platform.kernel`, module khác khai `"platform :: kernel"` trong `allowedDependencies`, ADR 0012). Request thật: `TenantContextFilter` điền từ JWT. Job của worker: `TenantContext.runAs(tenantId, TenantContext.SYSTEM_USER_ID, () -> …)`. Ngữ cảnh gắn với luồng và **không tự truyền sang luồng khác**: code chuyển việc sang executor tự mở lại phạm vi trong luồng đó.
- **Transaction tự đặt biến phiên.** `TenantSessionJpaDialect` chạy `set_config(…, true)` cho `app.tenant_id`, `lock_timeout` và `statement_timeout` ở đầu mọi transaction (ADR 0011): code nghiệp vụ không tự gọi `set_config`. Hệ quả: mọi truy cập database phải nằm trong transaction (ngoài transaction đọc, sửa, xóa thấy 0 dòng không báo lỗi, còn `insert` bị từ chối `42501`; CRUD kế thừa của repository Spring Data tự mở transaction, còn `JdbcClient`/`EntityManager` trần và phương thức truy vấn khai báo thêm `findBy…`/`@Query` thì phải nằm trong `@Transactional`); tenant đọc một lần lúc bắt đầu nên đổi `TenantContext` giữa chừng không đổi tenant của transaction đang chạy, muốn đổi thì mở transaction mới (`REQUIRES_NEW`) trong phạm vi mới. Timeout: api 5 giây khóa / 30 giây câu lệnh, worker 10 giây / 5 phút (`mep.db.*`).
- Thực thể kế thừa `TenantEntity`: lưu mới thì `tenantId` lấy từ `TenantContext`, flush khi tenant của phiên đã đổi sang tenant khác thì ném `IllegalStateException` ở tầng ứng dụng, trước lỗi vi phạm policy của database; thực thể detached lưu dưới tenant khác thì RLS cùng `@Version` chặn (`ObjectOptimisticLockingFailureException`); `tenantId` không bao giờ nhận từ request.
- Kiểm tra quyền ở tầng service: `@PreAuthorize("hasAuthority('sales.order:approve')")`, quyền dạng `<module>.<chức năng>:<hành động>` (mục 10.1). Controller không tự kiểm tra quyền; lớp mẫu dùng làm ví dụ chỉ có ở test, không có trong JAR. Quyền nạp ở lõi qua `PermissionResolver`, cache theo `(tenant, người dùng)` với TTL `mep.security.permission-cache-ttl` (60 giây): đổi quyền có hiệu lực trong vòng TTL. Nguồn quyền hiện là `mep.security.static-grants` ở profile `dev` (chạy `--spring.profiles.active=api,dev`); GĐ 0 thay bằng bảng `plt`, cache giữ nguyên.
- **Đường truy cập của lõi** (`SecurityConfiguration`): `/actuator/health/**` và `GET /.well-known/oauth-protected-resource` cùng mọi đường dẫn con của nó (metadata RFC 9728: `resource`, `authorization_servers` trỏ về issuer, `bearer_methods_supported`) công khai; actuator còn lại cần `platform.actuator:read`; `/api/**` cần đăng nhập; mọi đường dẫn khác bị từ chối. Không phiên, không CSRF (token ở header `Authorization`); CORS chỉ cho `/api/**` và origin `MEP_WEB_ORIGIN`.
- Phạm vi dữ liệu theo đơn vị (kho, phân xưởng) lọc trong truy vấn cùng lúc với tenant.

## Thực thể JPA

- Kế thừa `TenantEntity` (bảng có `tenant_id`) hoặc `BaseEntity` (bảng không có `tenant_id`): `id` UUID v7 do Hibernate cấp lúc lưu (không tự gán, chưa lưu thì `null`, chỗ bắt buộc đã lưu dùng `requireId()`), `version` `@Version Long`, nhật ký tạo/sửa do Spring Data auditing đặt theo `Clock` và `TenantContext` (ADR 0010). Cột khớp quy ước ở `docs/db/quy-uoc.md`.
- `equals` theo `id` (thực thể chưa lưu chỉ bằng chính nó), `hashCode` theo lớp; không ghi đè hai hàm này theo cách khác.
- Danh sách dòng con nạp lười: kiểm bằng `SqlCounter` để không bị N+1 (dùng `join fetch` hoặc nạp theo lô).

## Hai vai trò tiến trình

- `@RestController` gắn `@Profile("api")`. Job, `@Scheduled`, poller outbox gắn `@Profile("worker")`.
- Không gọi HTTP ra ngoài trong transaction ghi DB. Việc gửi sang integration-gateway đi qua outbox, do worker thực hiện.

## Transaction và đồng thời

- Kiểm tra lúc ghi (giữ hàng, hạn mức công nợ, cấp số chứng từ) khóa dòng: `@Lock(LockModeType.PESSIMISTIC_WRITE)` hoặc `SELECT … FOR UPDATE`. Poller outbox dùng `FOR UPDATE SKIP LOCKED`.
- Chứng từ và dòng `plt.outbox_event` ghi trong cùng một `@Transactional`.
- Sửa chứng từ dùng khóa lạc quan (`@Version`) để hai người sửa cùng lúc không ghi đè nhau.
- `spring.jpa.open-in-view` đã tắt: nạp đủ dữ liệu trong service, không lazy-load ở controller.

## Ngày giờ

- Inject `java.time.Clock`, không gọi `LocalDate.now()` trực tiếp trong logic nghiệp vụ (để test được ca chuyển giao tham số pháp lý, kỳ kế toán). Không tự dựng `Clock.system…` ở code nghiệp vụ: bean `Clock` thật chỉ có ở `TimeConfiguration` (múi giờ `Asia/Ho_Chi_Minh`).
- Ngày chứng từ (`doc_date`) quyết định kỳ kế toán và tham số pháp lý, không phải ngày hệ thống lúc ghi.

## Null

- Mọi package có `@NullMarked` (`org.jspecify.annotations.NullMarked` trong `package-info.java`): tham số, giá trị trả về, field mặc định không null. NullAway (Error Prone) chặn lúc build ở code main của `vn.mep`; code test tắt NullAway nhưng vẫn chạy Error Prone.
- NullAway kiểm theo `AnnotatedPackages=vn.mep`, nên package thiếu `@NullMarked` vẫn bị kiểm. `@NullMarked` là khai báo JSpecify cho IDE và công cụ khác, và được quy tắc `EVERY_PACKAGE_NULL_MARKED` bắt buộc.
- Giá trị có thể null phải ghi `@Nullable` của JSpecify (`org.jspecify.annotations.Nullable`), không dùng `@Nullable` của thư viện khác.
- Package mới phải có `package-info.java` gắn `@NullMarked`; `ArchitectureRulesTest` kiểm tra.
- Thêm annotation processor mới (MapStruct, Hibernate...) vào `annotationProcessorPaths` của `maven-compiler-plugin` ở pom cha: khi đã khai báo danh sách này, javac không tự tìm processor trên classpath.

## Đặt tên và ngôn ngữ

- Tên lớp, bảng, cột theo `docs/thuat-ngu.md`. Thuật ngữ mới thì thêm vào đó trước rồi mới đặt tên trong code.
- Javadoc, comment và thông điệp cho người dùng bằng tiếng Việt. Comment giải thích *vì sao*, dẫn mục đặc tả hoặc ADR khi có (ví dụ `// mục 10.3: người lập không được tự duyệt`).
