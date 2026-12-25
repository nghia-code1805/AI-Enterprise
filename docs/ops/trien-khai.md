# Triển khai và vận hành lõi, gateway và giao diện

Dành cho người đưa MEP lên môi trường thật. Lý do của từng quyết định ở [ADR 0019](../adr/0019-van-hanh-quan-sat-va-cong-quan-ly.md) (giao diện: [ADR 0018](../adr/0018-frontend-angular-mep-ui.md)); ảnh Docker, compose và kiểm khói ở [infra/docker/README.md](../../infra/docker/README.md); Prometheus, Grafana, cảnh báo ở [infra/observability/README.md](../../infra/observability/README.md); đo tải ở [perf/k6/README.md](../../perf/k6/README.md). Tài liệu này không chép lại các file đó.

> Cấu hình của `docker-compose.yml` (profile `app`, `observability`, `dev`) và `smoke.sh` chỉ để **thử ở máy dev và trong CI**: nó dùng profile `dev`, người dùng mẫu, bí mật dev và cổng publish ở `127.0.0.1`. Đừng dùng nó làm mẫu triển khai thật. Ứng dụng đo tải (`PerfApplication`) chỉ có ở classpath test, không có trong JAR hay ảnh, và không bao giờ chạy trên database thật.

## Ba tiến trình và cổng

| Tiến trình | Profile | Cổng ứng dụng | Cổng quản lý | Ghi chú |
|---|---|---|---|---|
| core-api | `api` (mặc định) | `MEP_API_PORT` 8180 | `MEP_API_MANAGEMENT_PORT` 8182 | REST; **duy nhất chạy Flyway**; chạy hai bản sau load balancer |
| core-worker | `worker` | `MEP_WORKER_PORT` 8181 | `MEP_WORKER_MANAGEMENT_PORT` 8183 | outbox, job; `spring.flyway.enabled=false`; ít nhất một bản, nếu không bảng `plt.idempotency_record` và các bảng dọn phình dần và sự kiện outbox không được xử lý |
| integration-gateway | (không) | `MEP_GATEWAY_PORT` 8190 | `MEP_GATEWAY_MANAGEMENT_PORT` 8191 | không ghi sổ sách; chưa có database |

Lõi chỉ có một JAR/ảnh (`mep-core`), vai trò chọn bằng `SPRING_PROFILES_ACTIVE=api` hoặc `worker`.

### Cổng quản lý: không được route ra ngoài

Cổng quản lý (8182, 8183, 8191) phục vụ `/actuator/health/**`, `/actuator/info` và `/actuator/prometheus` **không cần token** và bind mọi giao diện. Vì vậy:

- Chỉ Prometheus và probe của hạ tầng (kubelet, load balancer nội bộ, health check của orchestrator) được tới nó, qua mạng nội bộ. **Không đưa vào cấu hình load balancer công cộng, ingress hay port-forward ra internet.**
- Cổng ứng dụng không phục vụ actuator (ở lõi `/actuator/health/**` là 404, mọi đường actuator khác là 401 khi chưa có token, 403 khi có token nhưng thiếu quyền và 404 khi có quyền (không bao giờ ra số liệu); gateway trả 403 cho mọi đường): đừng cấu hình probe hay scrape vào cổng ứng dụng, và đừng dựa vào quyền `platform.actuator:read` để mở actuator ở cổng đó.
- Đặt `MEP_*_MANAGEMENT_PORT` là một số khác cổng ứng dụng. Để trống hay trùng cổng ứng dụng thì luật mở cổng quản lý không khớp (đóng): ứng dụng vẫn an toàn nhưng không còn health/metric cho hạ tầng; đó là cấu hình sai, không phải cách tắt.
- Số liệu không mang `tenantId`/`userId`, nhưng vẫn lộ cấu trúc API và tải: giữ trong mạng nội bộ.

## Biến môi trường theo vai trò

Giá trị mặc định ở `application*.yml` chỉ hợp với máy dev (khớp `docker-compose.yml`). **Bắt buộc** nghĩa là không có giá trị mặc định dùng được ở production.

| Nhóm | Biến | core-api | core-worker | gateway | Ghi chú |
|---|---|---|---|---|---|
| Profile | `SPRING_PROFILES_ACTIVE` | `api` | `worker` | (trống) | **Không** thêm `dev` ở production |
| Database | `MEP_DB_URL` | bắt buộc | bắt buộc | | PostgreSQL 17 |
| | `MEP_DB_USER`, `MEP_DB_PASSWORD` | bắt buộc (`mep_app`) | bắt buộc (`mep_app`) | | Role chỉ DML, chịu RLS; lõi từ chối khởi động nếu role là superuser hay `BYPASSRLS` ([ADR 0011](../adr/0011-rls-bien-phien-va-role-database.md), [ADR 0016](../adr/0016-ham-security-definer-da-tenant.md)). Mật khẩu từ kho bí mật |
| | `MEP_DB_MIGRATION_USER`, `MEP_DB_MIGRATION_PASSWORD` | bắt buộc (`mep_owner`) | | | Chỉ Flyway của api; worker không có |
| | `MEP_REPORTING_DB_URL`, `MEP_REPORTING_DB_USER`, `MEP_REPORTING_DB_PASSWORD` | tùy chọn | tùy chọn | | Pool chỉ đọc (`mep-reporting`, tối đa 5); mặc định trỏ cùng database với `mep_readonly`. Trỏ sang bản sao đọc khi có. **Bản sao phải với tới được lúc khởi động**: guard role mở một kết nối ngay lúc dựng context, không với tới thì api/worker không khởi động |
| Pool | `MEP_DB_POOL_SIZE` (mặc định 10), `MEP_DB_POOL_MIN_IDLE` (mặc định bằng cỡ pool) | có | có | | Tổng kết nối của mọi bản chạy (cả pool đọc, tối đa 5 mỗi bản) phải nằm dưới `max_connections` của database. Mỗi `POST` của người dùng giữ một kết nối suốt request |
| OIDC | `MEP_OIDC_ISSUER` | bắt buộc | bắt buộc | bắt buộc | Issuer công khai của realm `mep`; khớp từng ký tự với `iss` của token |
| | `MEP_OIDC_JWK_SET_URI` | tùy chọn | tùy chọn | tùy chọn | Khi lõi hoặc gateway gọi Keycloak bằng địa chỉ nội bộ khác issuer công khai |
| | `MEP_OIDC_TOKEN_URI` | | tùy chọn | tùy chọn | Như trên, cho worker và gateway lấy token |
| | `MEP_WORKER_CLIENT_SECRET` | | bắt buộc | | Secret của client `mep-core-worker` ([ADR 0049](../adr/0049-hoa-don-dien-tu-va-cong-tich-hop.md)), từ kho bí mật. Trống thì worker vẫn chạy nhưng không gửi được hóa đơn điện tử: việc nằm chờ và job `integration-dispatch` `FAILED` |
| | `MEP_GATEWAY_CLIENT_SECRET` | | | bắt buộc | Từ kho bí mật. Gateway **không khởi động** nếu rỗng hoặc còn là secret dev mà không có profile `dev` |
| | `mep.security.user-clients` (khóa cấu hình, không phải biến) | có | có | | Client được cấp token người dùng; mặc định `mep-web`. Đặt bằng `MEP_SECURITY_USER_CLIENTS` hoặc file cấu hình; rỗng thì không khởi động |
| Web | `MEP_WEB_ORIGIN` | có | | | Origin của giao diện (CORS), cách nhau bằng dấu phẩy |
| | `MEP_CORE_URL` | | | có | Địa chỉ lõi mà gateway gọi |
| | `MEP_GATEWAY_URL` | | có | | Địa chỉ gateway mà worker gọi, mạng nội bộ |
| Hóa đơn điện tử | `MEP_GATEWAY_DB_URL`, `MEP_GATEWAY_DB_USER`, `MEP_GATEWAY_DB_PASSWORD` | | | bắt buộc | Database riêng `mep_gateway`, role là chủ database đó (`infra/db/init/04-gateway.sql`) |
| | `MEP_EINVOICE_PROVIDER` | | | bắt buộc | **Chưa có nhà cung cấp thật**: `simulated` chỉ chạy với profile `dev`, nên gateway chưa chạy được ở production cho tới khi chọn và cài nhà cung cấp |
| Proxy | `MEP_TRUSTED_PROXIES` | **bắt buộc ở production** | | | Regex Java khớp toàn bộ địa chỉ của proxy tin cậy (ví dụ `10\.0\.0\.5\|10\.0\.1\..*`). Chưa đặt thì Tomcat tin cả dải mạng riêng (xem checklist) |
| Cổng | `MEP_API_PORT`, `MEP_API_MANAGEMENT_PORT` | có | | | |
| | `MEP_WORKER_PORT`, `MEP_WORKER_MANAGEMENT_PORT` | | có | | |
| | `MEP_GATEWAY_PORT`, `MEP_GATEWAY_MANAGEMENT_PORT` | | | có | |
| Tracing | `MEP_OTLP_ENABLED` (mặc định `false`) | có | có | có | `true` mới xuất span ra ngoài |
| | `MEP_OTLP_ENDPOINT` | khi bật xuất | khi bật xuất | khi bật xuất | URL http(s), ví dụ `http://collector:4318/v1/traces`; bật mà thiếu thì không khởi động. **Hai biến, không phải một** |
| | `MEP_TRACING_SAMPLING` (mặc định 0.1) | có | có | có | Tỷ lệ lấy mẫu span để xuất; `traceId` vẫn lan truyền và vào log dù không được lấy mẫu |
| Log | `LOGGING_STRUCTURED_FORMAT_CONSOLE` | không đặt | không đặt | không đặt | Mặc định đã là JSON ECS; chỉ đặt `ecs` khi chạy với profile `dev` mà vẫn muốn JSON |
| Khác | `SPRING_THREADS_VIRTUAL_ENABLED` | không đặt (tắt) | không đặt | không đặt | Giữ tắt theo số đo ([ADR 0019](../adr/0019-van-hanh-quan-sat-va-cong-quan-ly.md)) |
| Ảnh | `JAVA_TOOL_OPTIONS`, `TZ` | đặt sẵn trong ảnh (`-XX:MaxRAMPercentage=75 -XX:+ExitOnOutOfMemoryError`, `Asia/Ho_Chi_Minh`) | | | Cron của job theo `mep.jobs.zone`, không theo `TZ`. Giới hạn `mem_limit` của compose chỉ dành cho dev: `MaxRAMPercentage=75` chỉ chừa 128 MB ngoài heap ở 512m trong khi phần ngoài heap đo khoảng 150 MB, nên production phải chừa ít nhất khoảng 200 MB ngoài heap hoặc hạ `MaxRAMPercentage` xuống 60–65 (số đo ở [infra/docker/README.md](../../infra/docker/README.md)) |

Số liệu và log đều không có `tenantId` hay `userId` trong **nhãn** metric; `tenantId`, `userId` (api) hay `actor` + `tenantId` (worker) chỉ xuất hiện trong dòng log.

## Bên vận hành tenant (`mep-ops`)

Đăng ký, tạm ngưng và kích hoạt lại tenant ([ADR 0021](../adr/0021-so-tenant-plt-tenant.md)) là việc của đội vận hành SaaS, không phải của người dùng trong tenant:

- Tạo client dịch vụ `mep-ops` (client credentials) ở Keycloak; token không có `tenant_id`. Realm dev không có client này.
- Khai ở lõi (chỉ môi trường cần): `mep.security.service-clients.mep-ops: [operator.tenant:create, operator.tenant:update]`. Thêm `operator.legal-param:create` vào cùng danh sách nếu `mep-ops` cũng cập nhật tham số pháp lý ([ADR 0027](../adr/0027-tham-so-phap-ly-chi-ben-van-hanh-ghi.md)). Các quyền `operator.*` **không** nằm trong `plt.permission`, nên vai trò của tenant không giao được và quản trị doanh nghiệp không tự tạo tenant khác.
- Gọi `POST /api/operator/tenants` (đăng ký; tùy chọn kèm quản trị viên đầu tiên `adminUserId` + `adminDisplayName`, id là `sub` của tài khoản Keycloak đã mang `tenant_id` của tenant mới), `POST /api/operator/tenants/{id}/suspend` (kèm `reason`) và `/reactivate`. Tài khoản Keycloak vẫn do vận hành tạo (`tenant_id` đặt tay).
- **Cần ít nhất một bản core-worker**: job `tenant-provisioning` (mỗi phút, `mep.jobs.tenant-provisioning.cron`) mới tạo vai trò mẫu và quản trị viên đầu tiên cho tenant vừa đăng ký; chưa có worker thì tenant hoạt động nhưng chưa có vai trò nào.
- Tạm ngưng có hiệu lực chậm nhất `mep.tenant.status-cache-ttl` (mặc định 30 giây) ở các bản api khác bản đã xử lý lệnh; kích hoạt lại thì bản api nào cũng thấy ngay ở lần kiểm kế tiếp sau khi cache hết hạn (cache chỉ giữ tenant đang hoạt động).
- Tenant mới mãi không có vai trò mẫu và job `tenant-provisioning` báo `FAILED` mỗi lần: thường do `adminUserId` đã là hồ sơ của tenant khác (hoặc tài khoản trùng). Gỡ bằng cách tạm ngưng tenant đó (`/suspend`, tenant tạm ngưng không được khởi tạo) rồi đăng ký lại tenant với tài khoản khác. Lần gửi lại đăng ký bị 409 mà không biết `id`: tìm ở `plt.tenant_event` (`event_type = 'REGISTERED'`) hoặc log của lần gọi đầu.
- Tenant tạm ngưng vẫn được worker xử lý outbox (dữ liệu của họ không mất); chỉ request của người dùng bị chặn.
- **Yêu cầu tài khoản của tenant** ([ADR 0024](../adr/0024-tai-khoan-nguoi-dung-hang-doi-yeu-cau.md)): quản trị doanh nghiệp không tạo được tài khoản Keycloak; họ gửi yêu cầu (`/api/account-requests`, từng người hoặc CSV) và `mep-ops` xử lý. Thêm `operator.account-request:read` và `operator.account-request:process` vào `mep.security.service-clients.mep-ops`. Quy trình mỗi yêu cầu: `GET /api/operator/account-requests?status=PENDING`, `POST …/{id}/claim`, tạo tài khoản ở Keycloak (đặt `tenant_id`, `username`, bắt buộc đổi mật khẩu và cấu hình OTP ở lần đăng nhập đầu), `POST …/{id}/complete` kèm `keycloakSub` là `sub` của tài khoản vừa tạo (hoặc `…/reject` kèm lý do); yêu cầu khóa (`DISABLE_USER`) thì khóa tài khoản Keycloak rồi `complete` với thân `{}`. Lõi không giữ credential ghi Keycloak; credential đó chỉ ở `mep-ops` (công cụ này nằm ngoài repo, chưa có).
- **Cần core-worker cho yêu cầu tài khoản:** job `account-provisioning` (mỗi phút, `mep.jobs.account-provisioning.cron`) tạo hồ sơ người dùng ở lõi sau khi `mep-ops` báo xong; chưa có worker thì tài khoản đã tạo ở Keycloak nhưng đăng nhập vào lõi vẫn không có quyền nào (chưa có hồ sơ). Hàm báo xong đã từ chối `keycloakSub` thuộc doanh nghiệp khác (409 `MEP-PLT-ACCOUNT-REQUEST-ACCOUNT-TAKEN`); job chỉ còn `FAILED` khi hồ sơ của doanh nghiệp khác xuất hiện **sau** lúc báo xong (cuộc đua hiếm). Khi đó yêu cầu kẹt (`status = DONE`, `provisioned_at is null`) và job báo `FAILED` mỗi lần; gỡ ở database bằng `mep_owner` trong **một** transaction có đặt tenant: `select set_config('app.tenant_id', '<tenant của yêu cầu>', true); update plt.account_request set provisioned_at = now() where id = '<id>';` (thiếu `set_config` thì `update` trúng 0 dòng mà không báo lỗi, vì `force row level security`), rồi gửi yêu cầu mới với tài khoản đúng; giao diện của tenant sẽ hiện yêu cầu đó là đã tạo hồ sơ dù không có, nên báo lại cho quản trị doanh nghiệp. Tên đăng nhập là duy nhất trong cả realm Keycloak: hai doanh nghiệp xin cùng một tên thì `mep-ops` từ chối yêu cầu sau bằng lý do trung tính (đừng nêu doanh nghiệp đang giữ tên); khuyến nghị tiền tố mã tenant.
- **Sự kiện outbox `FAILED`** ([ADR 0033](../adr/0033-bo-hach-toan-theo-su-kien.md), mục 4): sự kiện thất bại `mep.outbox.max-attempts` (10) lần thì thành `FAILED` và không tự chạy lại; đó luôn là lỗi kỹ thuật (lỗi nghiệp vụ của bộ hạch toán nằm ở hàng đợi `acc.posting_event` của tenant, kế toán tự xử lý). Thêm `operator.outbox-event:read` và `operator.outbox-event:update` vào `mep.security.service-clients.mep-ops`. Xem bằng `GET /api/operator/outbox-events?limit=100` (id, tenant, loại sự kiện, số lần thử, thời điểm; không có nội dung sự kiện), sửa nguyên nhân (đọc log `ERROR` của core-worker theo id sự kiện), rồi `POST /api/operator/outbox-events/{id}/retry` (204; 404 khi sự kiện không còn `FAILED`) đưa sự kiện về `PENDING` với số lần thử 0. Handler đã xong của sự kiện đó không chạy lại.

## Danh sách bắt buộc trước khi mở cho người dùng thật

- [ ] **HTTPS** ở load balancer hay ingress; lõi chỉ nhận HTTP sau proxy. Keycloak chạy `start` với HTTPS và hostname (compose dùng `start-dev`, chỉ dev).
- [ ] **Realm Keycloak của production không có người dùng mẫu** (`admin.a`, `sales.a`, … mật khẩu trùng tên) **và không có client `mep-dev-cli`** (lấy token bằng mật khẩu). `infra/keycloak/realm-mep.json` là realm dev; dựng realm production riêng từ nó (bỏ người dùng mẫu, đổi secret `mep-integration`, đặt redirect URI của giao diện thật).
- [ ] **`mep.security.user-clients`** chỉ liệt kê client cấp token người dùng thật (mặc định `mep-web`). Không thêm `mep-dev-cli`; không chạy profile `dev` ở production (nó nạp `static-grants` và thêm `mep-dev-cli`).
- [ ] **Bí mật từ kho bí mật** của nền tảng (mật khẩu `mep_app`, `mep_owner`, `mep_readonly`, `MEP_GATEWAY_CLIENT_SECRET`, `GRAFANA_ADMIN_PASSWORD`). Không dùng mật khẩu trùng tên role của dev. Gateway tự từ chối secret dev, nhưng đừng dựa vào đó.
- [ ] **`MEP_TRUSTED_PROXIES`** đặt đúng địa chỉ proxy thật. Chưa đặt thì mặc định của Tomcat tin cả loopback và mọi dải riêng (10/8, 172.16/12, 192.168/16, 169.254/16, 100.64/10, IPv6 riêng), gồm cả mạng nội bộ của cluster: bất kỳ client nào trong dải đó nối thẳng vào lõi giả được `X-Forwarded-For`, nên `client_ip` của nhật ký thay đổi và `resource` của metadata RFC 9728 giả được. Gateway chưa có valve này.
- [ ] **Cổng quản lý không route ra ngoài** (mục trên); probe và Prometheus đi qua mạng nội bộ.
- [ ] **Tracing:** quyết định có xuất span không. Có thì đặt cả `MEP_OTLP_ENABLED=true` và `MEP_OTLP_ENDPOINT`, chọn `MEP_TRACING_SAMPLING` (0.1 là mặc định); lưu ý client gửi `traceparent` có cờ `01` ép lấy mẫu khi đang xuất. Không có backend thì để tắt: `traceId` vẫn có ở log, `ProblemDetail` và `plt.audit_log`.
- [ ] **DataSource đọc cho báo cáo:** trỏ `MEP_REPORTING_DB_*` sang bản sao đọc (production có PITR + một bản sao chỉ đọc, mục 9.2 đặc tả) với role `mep_readonly`. Role vẫn phải không superuser và không `BYPASSRLS`. Guard của pool đọc mở một kết nối lúc khởi động: bản sao không với tới thì tiến trình không khởi động được (cố ý, để role sai không lọt); chỉ khi tiến trình đang chạy thì bản sao hỏng mới không ảnh hưởng readiness (nên triển khai/khởi động lại khi bản sao còn sống, hoặc tạm trỏ `MEP_REPORTING_DB_*` về database chính). Role mới phải được `grant connect on database mep` riêng (PUBLIC không còn `CONNECT`).
- [ ] **Role database:** chạy `infra/db/init/*.sql` (role `mep_owner`, `mep_app`, `mep_readonly`, `mep_cross_tenant`; thu `CONNECT`/`TEMPORARY` của PUBLIC) trước migration đầu tiên; thiếu `mep_cross_tenant` thì migration dừng với thông báo nói rõ.
- [ ] **`max_connections`** của database lớn hơn tổng pool của mọi bản (api 10 + đọc 5, worker 10 + đọc 5, trừ khi đổi) cộng dư địa cho Flyway, công cụ báo cáo và Keycloak.
- [ ] **Ít nhất một bản core-worker chạy** và có cảnh báo cho nó (`TargetDown`).
- [ ] **Thời gian chờ tắt của nền tảng lớn hơn 30 giây** cho cả ba tiến trình (xem "Tắt êm").
- [ ] **Giao diện** (mục "Giao diện (`mep-web`)"): `config.json` của môi trường (có khóa PrimeUI, không lấy từ repo), cache đúng (`index.html`, `config.json` không cache), CSP như e2e, `MEP_WEB_ORIGIN` là origin thật, client `mep-web` của realm chỉ có URI của tên miền thật và không có `offline_access`.
- [ ] **Alertmanager hoặc kênh nhận cảnh báo:** repo chỉ có luật và dashboard (xem "Cảnh báo"); định tuyến thông báo do hạ tầng triển khai.

## Triển khai cuốn chiếu

Bản cũ và bản mới chạy cạnh nhau trên cùng database trong lúc cuốn chiếu, nên migration phải tương thích ngược (thêm trước, xóa ở lần sau). Với mỗi bản api: rút khỏi bộ cân bằng tải, chờ request còn lại, SIGTERM (tắt êm 30 giây), dựng bản mới, chờ readiness `UP`, đưa lại vào cân bằng tải; bản api đầu tiên chạy Flyway nên đi trước. Chưa cho bản kế tiếp đi khi bản vừa thay chưa khỏe; không khỏe thì hoàn tác. Cần ít nhất hai bản api để không gián đoạn; core-worker và integration-gateway chỉ một bản thì ngừng trong lúc khởi động lại.

**Bản phát hành thêm handler outbox, cho loại sự kiện đã có hay cho loại sự kiện mới** (ví dụ handler kế toán cho sự kiện đã phát hành ở bản trước, [ADR 0033](../adr/0033-bo-hach-toan-theo-su-kien.md); hay loại sự kiện mới như PUR-GR, PUR-INV, INV-TRF, SAL-DLV của GĐ 2, vì worker không có handler nào cho một loại thì đặt `DONE` ngay cho sự kiện loại đó): dừng **hết** core-worker bản cũ **trước** khi thay bản api đầu tiên, rồi chỉ chạy core-worker bản mới sau khi mọi bản api đã thay. Mỗi worker chỉ biết handler của chính nó và đặt `DONE` khi đủ các handler đó, nên worker cũ còn chạy sẽ đặt `DONE` cho sự kiện mà handler mới chưa xử lý, và handler mới không bao giờ chạy cho sự kiện đó (không báo lỗi). Trong lúc không có worker, sự kiện nằm `PENDING` (metric `mep.outbox.pending.oldest.age` tăng, cảnh báo có thể bật) và chạy khi worker mới lên. Ở staging: `STOP_WORKERS_FIRST=1 bash infra/staging/rolling-deploy.sh <thẻ>`. Ghi chú phát hành của bản đó phải nói rõ cần bước này.

**Tenant đã khởi tạo từ trước một bản phát hành** không nhận các mặc định mới của bản đó: quyền mới không tự vào vai trò mẫu đã tạo, quy tắc hạch toán mặc định (`DefaultPostingRules`) và luồng duyệt mẫu (`DefaultApprovalFlows`) chỉ nạp lúc khởi tạo tenant. Ghi chú phát hành liệt kê việc làm tay cho mỗi tenant đã có; ví dụ bản lát 3 của GĐ 2 (bán hàng): giao quyền `sales.price-list:*`, `sales.quote:read|approve`, `sales.order:cancel`, `sales.setting:*` cho vai trò; tạo ba luồng `SALES_ORDER`, `SALES_ORDER_EXCEPTION`, `QUOTATION` ở `/api/approval-flows` (thiếu `SALES_ORDER_EXCEPTION` thì đơn vượt hạn mức hoặc chiết khấu không trình được); thêm hai quy tắc SAL-DLV, SAL-DLV-REV ở `/api/posting-rules`. Bản lát 4 (hóa đơn điện tử): giao quyền `sales.invoice:*`, `platform.integration-job:read`; thêm quy tắc SAL-INV; thêm vào quy tắc FIN-RCV một dòng Có 131 lặp `salesInvoiceLines`, đóng `SALES_INVOICE`; khai mã số thuế của pháp nhân ở cây tổ chức; tạo client `mep-core-worker` ở realm và database `mep_gateway` trước khi đưa bản mới lên. Bản lát 5a (hàng bán bị trả lại): giao quyền `sales.return:*`; thêm quy tắc SAL-RET, SAL-RET-GR, SAL-RET-REV. Bản lát 5b (kiểm kê, xuất dùng chung): giao quyền `inventory.stock-count:*`; tạo luồng `STOCK_COUNT` hai cấp Kế toán trưởng rồi Giám đốc (thiếu luồng thì không trình được biên bản kiểm kê); thêm quy tắc INV-OH, INV-OH-REV, INV-ADJ. Bản lát 5c (mua dịch vụ, tài sản cố định, yêu cầu báo giá): giao quyền `purchasing.rfq:*`; thêm quy tắc PUR-SVC, FA-ACQ. Bản lát 6a (tồn đầu kỳ, đối chiếu tồn – sổ cái): giao quyền `accounting.inventory-reconciliation:read`; không có loại sự kiện mới. Bản lát 0 của GĐ 3 (nhân viên, định mức sản xuất): giao quyền `hr.employee:*`, `manufacturing.work-center:*`, `manufacturing.bom:*`, `manufacturing.routing:*`, `manufacturing.plan:*` và, cho kế toán, `manufacturing.planned-cost:*` (nhạy cảm); không có loại sự kiện mới. Bản lát 1 của GĐ 3 (lệnh sản xuất): giao quyền `manufacturing.order:*` (người duyệt khác người lập), cho người lập phiếu kho của lệnh thêm `inventory.stock-move:read|create|update`, cho người duyệt xuất vượt thêm `inventory.stock-move:approve`; tạo luồng `STOCK_ISSUE_OVER_NORM` (Giám đốc rồi Thủ kho; thiếu luồng thì phiếu xuất vượt định mức không trình được); thêm sáu quy tắc MFG-ISS, MFG-RET, MFG-RCV, MFG-RCV-REV, MFG-SCR, MFG-SCR-REV. Sáu loại sự kiện mới nên dừng core-worker cũ trước (`STOP_WORKERS_FIRST=1`). Từ bản này phiếu kế toán ghi tài khoản 621 phải chọn lệnh sản xuất. Bản lát 2 của GĐ 3 (phiếu báo công đoạn): giao quyền `manufacturing.operation-report:read|create` cho người lập, `:read|approve` cho người duyệt (khác người lập); không có loại sự kiện mới. Bản lát 3a của GĐ 3 (tính giá thành): giao quyền `accounting.costing:read|create` cho kế toán giá thành, `:read|approve` cho Kế toán trưởng, `:read` cho Giám đốc (`:read` là quyền nhạy cảm); đặt tiêu thức chia 622, 627 ở `/api/cost-allocation-bases` cho đơn vị không chia theo giờ công; không có loại sự kiện mới. Bản lát 3b của GĐ 3 (ghi sổ giá thành): không thêm quyền, quy tắc hay loại sự kiện; dừng core-worker cũ trước không bắt buộc. Báo cho kế toán hai điều đổi cách làm: khóa kỳ đòi 621, 622, 627 hết số dư (doanh nghiệp không sản xuất mà có 627 cũng lập chứng từ giá thành, đưa số đó vào 632 bằng phần vượt mức), và thứ tự cuối tháng là khấu hao, phân bổ 242, đủ phiếu kho và phiếu báo công đoạn, **giá thành**, khấu trừ GTGT và đánh giá lại ngoại tệ, rồi kết chuyển, rồi khóa kỳ. Bản lát 4 của GĐ 3 (kế hoạch và MRP): một loại sự kiện mới `mfg.MrpRequested` nên dừng core-worker cũ trước (`STOP_WORKERS_FIRST=1`), nếu không lần chạy MRP đầu tiên bị worker cũ bỏ qua (yêu cầu lại được sau 15 phút); không thêm quyền: người lập kế hoạch cần `manufacturing.plan:read|create|update`, và `purchasing.requisition:create`, `manufacturing.order:create` để chuyển đổi đề xuất. MRP chỉ chạy ở core-worker. Bản lát 5 của GĐ 3 (chất lượng): tạo vai trò "Nhân viên chất lượng" và giao `quality.inspection-plan:read|create|update`, `quality.inspection:read|create|update`, `quality.ncr:read|create` cùng `inventory.stock-move:read`, `manufacturing.order:read` và quyền đọc mặt hàng, đơn vị tính, kho, đơn vị tổ chức; giao Quản đốc `quality.inspection-plan:read`, `quality.inspection:read`, `quality.ncr:read|approve`. Không có quy tắc hạch toán, luồng duyệt hay loại sự kiện mới. Chưa đưa tiêu chuẩn nào vào dùng thì nhập kho như trước. Bản lát 0 của GĐ 4 (hồ sơ, hợp đồng): tạo vai trò "Trưởng phòng nhân sự" (`hr.contract:approve` cùng các quyền đọc); giao `hr.employee-private:*`, `hr.employee-bank-account:*`, `hr.dependent:*`, `hr.contract:read|create` cho vai trò Nhân sự. Trước khi nâng bản, kiểm không ai vừa giữ `hr.employee-bank-account:update` vừa giữ `finance.payment:approve` (cặp tách nhiệm mới). Từ bản này role `mep_readonly` không đọc được `plt.import_row` và các bảng dữ liệu cá nhân, hợp đồng của `hr`: báo cáo ngoài nào đang đọc vùng tạm nhập thì phải đổi. GĐ 4 (chấm công): giao `hr.setting:read|update`, `hr.timesheet:read|create`, `hr.leave:read|create` cho vai trò Nhân sự; `hr.setting:read`, `hr.timesheet:read|approve`, `hr.leave:read|approve` cho Trưởng phòng nhân sự; `hr.setting:read`, `hr.timesheet:read|create`, `hr.leave:read|create` cho Quản đốc. Trước tháng đầu tiên chấm công, nhân sự nhập ngày lễ của năm, ca mặc định và vùng lương của đơn vị. GĐ 4 (khoản lương): giao `hr.pay-component:read|create|update` cho vai trò Nhân sự, `hr.pay-component:read` cho Trưởng phòng nhân sự; không có quy tắc hạch toán, luồng duyệt hay loại sự kiện mới. GĐ 4 (bảng lương): giao `hr.payroll:read|create|update|export` cho vai trò Nhân sự, `hr.payroll:read|approve` cho Trưởng phòng nhân sự và Giám đốc, `hr.payroll:read` cho Kế toán trưởng; tạo luồng `PAYROLL` (Trưởng phòng nhân sự rồi Giám đốc), thiếu luồng thì không trình được bảng lương. Có loại sự kiện mới `hr.PayrollCalculationRequested`: dừng hết core-worker cũ trước khi thay core-api (`STOP_WORKERS_FIRST=1`). GĐ 4 (hạch toán lương): thêm tay bốn quy tắc HR-PAY, HR-INS, HR-PAY-REV, HR-INS-REV (dòng ở `DefaultPostingRules`), thiếu thì sự kiện vào hàng đợi lỗi và bảng lương đứng ở đã duyệt. Bốn loại sự kiện mới `hr.PayrollApproved`, `hr.PayrollContributionsAccrued`, `hr.PayrollReversed`, `hr.PayrollContributionsReversed` nên cũng dừng core-worker cũ trước. Bảng lương đã duyệt từ bản trước không phát lại sự kiện: hạch toán chúng bằng phiếu kế toán. Từ bản này lương phải duyệt và vào sổ xong thì mới tính được giá thành và khóa được kỳ. GĐ 4 (chi lương): giao tay `hr.salary-advance:read|create|approve`, `accounting.payroll-reconciliation:read`, thêm tay quy tắc FIN-SAL (dòng ở `DefaultPostingRules`), và thêm luồng duyệt `SALARY_ADVANCE` nếu cần hơn một cấp. Loại sự kiện mới `fin.SalaryPaid` nên dừng core-worker cũ trước. Migration cho `fin.payment.supplier_id` nhận giá trị trống: core-api cũ đọc phiếu chi lương sẽ lỗi, nên chỉ lập phiếu chi lương khi mọi bản core-api đã thay. GĐ 4 (dữ liệu đầu kỳ, tổng hợp thuế năm): không có quyền, quy tắc, luồng duyệt hay loại sự kiện mới. Người nhập tệp nhân sự (hợp đồng, bảng công, phép năm, thuế lũy kế…) cần thêm `platform.import-batch:read|create|post`, vai trò mẫu Nhân sự chưa có. Doanh nghiệp chuyển sang MEP giữa năm phải nhập `TAX_OPENING` **trước khi duyệt bảng lương đầu tiên**: sau đó hệ thống từ chối.

Cơ chế đã thử ở staging cục bộ (`infra/staging/`, [ADR 0031](../adr/0031-staging-va-trien-khai-cuon-chieu.md)): 1.569 request đọc và 249 lần ghi qua nginx trong lúc thay cả bốn dịch vụ, 0 lỗi. Giới hạn: một máy, tải nhẹ, cùng mã nguồn nên chưa kiểm migration thật. Hạ tầng thật giữ bốn bước trên (readiness làm điều kiện nhận tải, rút khỏi cân bằng tải trước SIGTERM, `terminationGracePeriodSeconds` lớn hơn 30 giây, `maxUnavailable=0`).

## Thứ tự khởi động

1. PostgreSQL (role đã tạo), Keycloak.
2. **core-api trước:** chỉ api chạy Flyway (có advisory lock nên hai bản api khởi động cùng lúc vẫn an toàn). Chờ readiness của api là `UP`.
3. **core-worker sau khi api migrate xong:** cả hai profile chạy Hibernate với `ddl-auto: validate`, còn worker tắt Flyway (`application-worker.yml`), nên worker lên trước trên database mới sẽ báo thiếu bảng hoặc cột. Khi nâng phiên bản có migration mới, đưa api lên trước (hoặc cả hai cùng lúc nhưng worker chờ api sẵn sàng); worker bản cũ vẫn chạy với schema mới khi migration chỉ thêm.
4. integration-gateway: chờ lõi sẵn sàng (nó gọi lõi bằng token dịch vụ; khởi động không gọi Keycloak).

Probe: liveness `GET /actuator/health/liveness` (chỉ trạng thái tiến trình, không chạm database), readiness `GET /actuator/health/readiness` (lõi gồm `db/dataSource` của pool chính; pool đọc cố ý không thuộc readiness; readiness của gateway chỉ là trạng thái tiến trình), cả hai ở cổng quản lý. Ảnh có `HEALTHCHECK` gọi readiness.

## Tắt êm

`server.shutdown: graceful`: khi nhận SIGTERM, readiness chuyển sang không nhận request để load balancer thôi gửi tới, rồi tiến trình chờ request đang chạy xong tối đa 30 giây (`spring.lifecycle.timeout-per-shutdown-phase`); cổng quản lý cũng tắt êm. Worker thêm `await-termination` tối đa 30 giây cho job đang chạy, rồi đóng pool. Vì vậy `terminationGracePeriodSeconds` (Kubernetes) hay `stop_grace_period` (compose) phải **lớn hơn 30 giây** cho **cả ba** tiến trình, nên 45–60 giây; mặc định 10 giây của Docker sẽ SIGKILL giữa chừng. (Compose dev đặt 45 giây cho cả ba dịch vụ; nó là cấu hình thử, không phải mẫu.) `java` là PID 1 trong ảnh nên nhận tín hiệu trực tiếp. Job bị cắt giữa chừng không để lại dữ liệu nửa vời vì mỗi tenant một transaction, nhưng dòng `plt.job_run` có thể kẹt ở `RUNNING`.

## Giao diện (`mep-web`)

Giao diện là file tĩnh (`npm run build` trong `mep-web/`, ra `dist/mep-web/browser/`), phục vụ qua CDN hay máy chủ tĩnh, không có tiến trình riêng. Lý do của từng quyết định ở [ADR 0018](../adr/0018-frontend-angular-mep-ui.md); cách build và chạy ở [mep-web/README.md](../../mep-web/README.md).

**Một bản build cho mọi môi trường.** Cấu hình đọc lúc chạy từ `/config.json` đặt cạnh `index.html`; mỗi môi trường tự đặt file này (không build lại, không lấy từ repo: `public/config.json` của repo là cấu hình máy dev):

```json
{
  "apiBaseUrl": "https://api.vi-du.vn",
  "oidc": { "authority": "https://id.vi-du.vn/realms/mep", "clientId": "mep-web", "scope": "openid profile email" },
  "primeLicenseKey": "<khóa PrimeUI của môi trường>"
}
```

- `apiBaseUrl` là origin công khai của core-api (qua load balancer), không đường dẫn, không `/` cuối. `oidc.authority` trùng từng ký tự với `MEP_OIDC_ISSUER` của lõi. `scope` phải có `openid` và không có `offline_access` (giao diện từ chối).
- `primeLicenseKey`: khóa giấy phép PrimeUI (PrimeNG 22 không phải mã nguồn mở; điều kiện ở ADR 0018, mục "Giấy phép PrimeNG"). Khóa **không bao giờ nằm trong repo**; đặt bằng công cụ triển khai từ kho bí mật hay cấu hình môi trường. Khóa trong `config.json` công khai là bình thường (mã giao diện chạy ở trình duyệt). Thiếu khóa thì giao diện vẫn chạy nhưng hiện biểu ngữ "Invalid PrimeUI License". Ai cấp khóa cho production còn là điểm chưa chốt (`.claude/CLAUDE.md`).
- Bản build không bao giờ chứa `config.local.json` (file khóa của máy dev; `check:dist` đỏ nếu lọt). Đừng chép `public/` của máy dev lên máy chủ.

**Cache.**

| File | `Cache-Control` | Vì sao |
|---|---|---|
| `index.html`, `config.json` | `no-cache` (hoặc `no-store`) | Trỏ tới tên file có băm của bản mới nhất; cấu hình đổi được mà không build lại. `main.ts` cũng tải `config.json` với `cache: 'no-store'` |
| File có băm trong tên (`main-*.js`, `chunk-*.js`, `styles-*.css`, `media/*`) | `public, max-age=31536000, immutable` | Nội dung đổi thì tên đổi (`outputHashing: all`) |
| File khác (`favicon.ico`) | thời gian ngắn | Không có băm |

Đường dẫn không có phần mở rộng (route của SPA như `/sales`, `/khong-co-quyen`) trả về `index.html`; file có phần mở rộng không tồn tại trả 404 (không trả `index.html`, để lỗi tải chunk lộ ra).

**Header bảo mật.** Phục vụ dưới đúng CSP mà e2e dùng (`mep-web/e2e/serve-dist.mjs`), thay `<lõi>` bằng origin của `apiBaseUrl` và `<Keycloak>` bằng origin của `oidc.authority`:

```text
Content-Security-Policy: default-src 'self'; script-src 'self'; style-src 'self' 'unsafe-inline'; connect-src 'self' <lõi> <Keycloak>; img-src 'self' data:; font-src 'self' data:; frame-ancestors 'none'; base-uri 'self'; form-action 'self' <Keycloak>
X-Content-Type-Options: nosniff
```

Không thêm `script-src 'unsafe-inline'`: token nằm ở `sessionStorage`, CSP chặt là lớp chống XSS chính. `style-src 'unsafe-inline'` cần cho PrimeNG. Bản production đặt `inlineCritical: false` để chạy được dưới `script-src 'self'`; đừng bật lại. Bật HTTPS (bắt buộc: `crypto.randomUUID` sinh `Idempotency-Key` chỉ chạy trong ngữ cảnh an toàn).

**Lõi và realm.**

- `MEP_WEB_ORIGIN` của core-api là origin thật của giao diện (ví dụ `https://app.vi-du.vn`, nhiều origin cách nhau bằng dấu phẩy). CORS của lõi chỉ cho bốn header gửi lên (`Authorization`, `Content-Type`, `Idempotency-Key`, `If-Match`) và cho đọc `ETag`, `Location`, `Idempotent-Replayed`; proxy hay CDN đứng trước lõi không được bỏ các header này.
- `mep.security.user-clients=mep-web` (mặc định): chỉ token của client `mep-web` là token người dùng.
- Client `mep-web` của realm production: public, authorization code + PKCE `S256`, không direct grant; **Valid redirect URIs** và **Valid post logout redirect URIs** chỉ `https://<tên miền giao diện>/*`; **Web origins** chỉ `https://<tên miền giao diện>`; **không có `offline_access`** (bỏ khỏi optional client scope); giữ scope mặc định `basic` (thiếu nó access token mất `sub`), audience `mep-core`, mapper `tenant_id`. Bỏ hết `http://localhost:4200` và `http://localhost:4300` của realm dev. Giữ cấu hình token của realm dev: access token 300 giây, refresh token xoay vòng (`revokeRefreshToken`, dùng lại 0 lần).
- **Đăng nhập hai lớp ([ADR 0023](../adr/0023-bat-buoc-mfa-theo-quyen.md)):** realm production giữ `acr.loa.map` `{"mep-mfa":"2"}`, hai luồng con `Level 1`/`Level 2` trong luồng `forms` (OTP `loa-max-age` 0), scope `acr` ở client `mep-web`, và lõi **không** đặt `mep.security.mfa.enabled=false` (chỉ profile `dev` cho phép). Người dùng giữ quyền nhạy cảm phải được đăng ký OTP trước khi giao vai trò: nếu để Keycloak mời đăng ký ở lần step-up đầu thì ai biết mật khẩu cũng tự đăng ký được OTP của mình.
- Sau đăng xuất, access token đã phát vẫn được lõi nhận tới hết hạn (tối đa 330 giây: sống 300 giây cộng 30 giây lệch đồng hồ, [ADR 0013](../adr/0013-keycloak-xac-thuc-quyen-o-loi.md); lõi kiểm JWT cục bộ).

## Đọc dashboard

Mở Grafana (thư mục `MEP`), chọn `application`, `role`, `instance` ở đầu trang; muốn nhìn cả dịch vụ thì bỏ lọc `instance`. Chi tiết panel ở [infra/observability/README.md](../../infra/observability/README.md).

- **`MEP - Tổng quan`:** `up` của ba target (0 là tiến trình hay cổng quản lý không với tới); request/giây và p95 theo `uri` (nội suy giữa các mốc 25 ms … 10 s, nên p95 chính xác ở độ phân giải mốc; mốc 300 ms là mục tiêu của M6); tỉ lệ 5xx; **lỗi API theo mã** `MEP-…` (`mep_api_errors_total`, chỉ có sau lỗi đầu tiên) để biết lỗi nào nhiều; JVM (heap, GC, luồng, CPU); Hikari đang dùng/tối đa và đang chờ theo pool `mep-app` và `mep-reporting`.
- **`MEP - Outbox và job`:** sự kiện outbox theo trạng thái (`pending`, `failed`, `done`), tuổi của sự kiện chờ cũ nhất, lần quét lỗi, độ trễ xử lý (`mep_outbox_lag_seconds`: chỉ có tổng, số lượng và lớn nhất, không có p95), kết quả handler, job theo kết quả và thời lượng (tên job nền ở nhãn `exported_job`, không phải `job`).
- Mỗi bản worker báo cùng số liệu toàn cục của outbox (hàng đợi dùng chung): gộp nhiều bản bằng `max`, không `sum`. `increase()`/`rate()` ra rỗng hay `NaN` ngay sau khi khởi động: đợi vài chu kỳ 15 giây.
- Một cảnh báo hiện ở Prometheus (`/alerts`) và ở Grafana (Alerting); không có Alertmanager nên **không có thông báo tự động** cho tới khi hạ tầng nối kênh thông báo.

## Cảnh báo: việc đầu tiên

Bảy luật ở `infra/observability/prometheus/alerts.yml`; điều kiện và ngưỡng đầy đủ ở bảng trong [infra/observability/README.md](../../infra/observability/README.md). Dưới đây là việc làm đầu tiên.

| Cảnh báo | Việc đầu tiên |
|---|---|
| `OutboxOldestPendingTooOld` (warning) | Sự kiện chờ quá 5 phút. Kiểm tra core-worker còn chạy không (`TargetDown`, `up{role="worker"}`), log `ERROR` của handler theo `traceId` của sự kiện, và `plt.outbox_event` (cột `attempts`, `available_at`: sự kiện đang chờ thử lại sau lỗi cũng tính). Worker bị kẹt thì khởi động lại bản đó |
| `OutboxFailedEvents` (critical) | Có sự kiện đã hết `mep.outbox.max-attempts` (10 lần) và chuyển `FAILED`: **không tự chạy lại và chưa có công cụ đặt lại** (làm ở GĐ 1, trước handler kế toán đầu tiên; điểm chưa chốt ở `.claude/CLAUDE.md`). Tìm nguyên nhân trong log worker theo `traceId`, sửa lỗi gốc; chứng từ liên quan sẽ chưa sang `POSTED`. Đặt lại sự kiện bằng tay chỉ khi hiểu rõ handler chạy lại được (handler đã phải chịu chạy lại) và qua người có quyền sửa dữ liệu hệ thống |
| `OutboxScanFailing` (critical) | Poller outbox quét lỗi, thường vì worker không với tới database (`mep_outbox_scan_errors_total` tăng). Các gauge hàng đợi giữ giá trị lần quét thành công cuối nên nhìn riêng chúng vẫn "bình thường". Xem log `ERROR` của worker, kiểm tra database và kết nối (`hikaricp_connections_*` của pool `mep-app` ở worker) |
| `JobFailing` (warning) | Một job nền thất bại trong giờ qua; tên job ở `exported_job`. Xem `plt.job_run` (dòng `FAILED`; `error_message` chỉ có tên lớp và SQLState, không có thông điệp SQL) rồi log `ERROR` theo `traceId`. Giới hạn: lần bị bỏ qua vì không ghi được `plt.job_run` (mất database) không được đếm, chỉ có log `ERROR` |
| `TargetDown` / readiness | `up == 0` quá 2 phút: tiến trình dừng hoặc cổng quản lý không với tới. Kiểm tra tiến trình (OOM kill, `ExitOnOutOfMemoryError`), `GET /actuator/health/readiness` trên cổng quản lý, rồi mạng giữa Prometheus và cổng quản lý. Scrape vẫn thành công khi readiness là 503 nên `TargetDown` **không** phủ trường hợp database mất mà tiến trình còn sống: probe của hạ tầng (`HEALTHCHECK`, readiness) lo việc đó, hoặc thêm blackbox exporter. Gateway không chạy cạnh stack này (ví dụ chạy ngoài compose) thì `TargetDown` của `mep-gateway` kêu đúng nghĩa |
| `ApiHighErrorRate` (critical) | 5xx quá 1% trong 10 phút. Xem panel "Lỗi API theo mã" để biết mã `MEP-…` nào (`MEP-API-INTERNAL`, `MEP-API-BUSY` 503 khi database chậm hay hết kết nối…), rồi log `ERROR` theo `traceId` trong `ProblemDetail` của một request lỗi. 503 `MEP-API-BUSY` thì xem `HikariPoolSaturated` và database |
| `HikariPoolSaturated` (warning) | Pool dùng từ 90% trong 5 phút, request sắp chờ kết nối (`hikaricp_connections_pending`; chờ quá 5 giây là 503). Tìm truy vấn chậm hoặc transaction giữ kết nối lâu (`pg_stat_activity`); nhớ mỗi `POST` giữ một kết nối suốt request kể cả lúc chờ advisory lock. Tăng `MEP_DB_POOL_SIZE` chỉ khi `max_connections` còn chỗ |

## Hiệu năng đã đo

Số đo của cổng k6 (500 người dùng hỏi `/api/updates` mỗi 15 giây cùng 5 chứng từ/giây, 10 phút) và các giới hạn của nó ở [ADR 0019](../adr/0019-van-hanh-quan-sat-va-cong-quan-ly.md): p95 `updates` dưới 7 ms, lỗi 0, trên một máy. Đó là tải nhẹ so với phần cứng, không phải bảo đảm cho tải lớn hơn; đo lại bằng [perf/k6/README.md](../../perf/k6/README.md) trên môi trường của bạn trước khi dựa vào.
