# Ảnh Docker và compose profile `app`

Hai ảnh: `mep-core` (một ảnh cho cả `core-api` và `core-worker`, chọn vai trò bằng `SPRING_PROFILES_ACTIVE=api` hoặc `worker`) và `mep-integration` (integration-gateway). Ảnh đóng gói JAR đã dựng sẵn, không dựng lại bằng Maven trong Docker. Profile `app` của `docker-compose.yml` chạy ba dịch vụ này cạnh PostgreSQL và Keycloak, **chỉ để thử đường Docker** ở máy dev và trong CI: cấu hình đó là cấu hình dev (profile `dev`, bí mật dev), không phải mẫu triển khai thật (triển khai thật: `docs/ops/trien-khai.md`).

## Dựng và chạy

JDK 21 trước (xem CLAUDE.md, mục Lệnh), ngữ cảnh dựng là thư mục gốc repo:

```bash
./mvnw -B package -DskipTests
docker build -f mep-core/Dockerfile -t mep-core:dev .
docker build -f mep-integration/Dockerfile -t mep-integration:dev .
docker compose --profile app up -d      # thêm ba dịch vụ; `docker compose up -d` (không profile) vẫn chỉ postgres + keycloak
```

Kiểm khói toàn đường (dựng JAR, dựng ảnh, chạy compose ở project riêng `mep-m6check` với cổng khác, kiểm health, lấy token Keycloak thật, gọi `/api/me`, đọc log, tự dọn bằng `down -v` của đúng project đó): `bash infra/docker/smoke.sh` (Git Bash hoặc Linux; cần Docker và JDK 21; chừng 5 phút lần đầu). CI chạy nó ở job `docker-build`. Không bao giờ `docker compose down -v` ở project mặc định `mep` (dữ liệu dev).

Tùy chọn của `smoke.sh`: `MEP_SMOKE_SKIP_PACKAGE=1` (dùng JAR có sẵn), `MEP_SMOKE_KEEP_IMAGES=1` (giữ hai ảnh `…:m6check`), `MEP_SMOKE_PORT_BASE=18000` (cổng gốc của project thử, đổi khi trùng).

## Cổng

Tất cả cổng publish bind `127.0.0.1` (không `0.0.0.0`). Biến ở cột "Biến" đổi cổng phía máy chủ; cổng trong container cố định.

| Dịch vụ | Cổng ứng dụng | Cổng quản lý | Biến (máy chủ) | Ghi chú |
|---|---|---|---|---|
| `postgres` | 55432 | | `POSTGRES_PORT` | |
| `keycloak` | 8280 | | `KEYCLOAK_PORT` | dev: admin/admin |
| `core-api` | 8180 | 8182 | `MEP_API_PORT`, `MEP_API_MANAGEMENT_PORT` | |
| `core-worker` | 8181 | 8183 | `MEP_WORKER_PORT`, `MEP_WORKER_MANAGEMENT_PORT` | |
| `integration-gateway` | 8190 | 8191 | `MEP_GATEWAY_PORT`, `MEP_GATEWAY_MANAGEMENT_PORT` | |

## Cổng quản lý: không xác thực, không mở ra ngoài

Health, probe và `/actuator/prometheus` chỉ có ở cổng quản lý (8182/8183/8191), **không cần token**. Ở cổng ứng dụng của lõi `/actuator/health/**` là 404, đường actuator khác là 401 khi chưa có token (404 khi có token và quyền); gateway trả 403 cho mọi đường. Vì thế:

- compose chỉ publish cổng quản lý ở `127.0.0.1`; smoke kiểm điều đó. Prometheus (profile `observability`, [infra/observability/README.md](../observability/README.md)) và probe của hạ tầng đi qua mạng compose hoặc loopback, không qua cổng ứng dụng.
- Triển khai thật: không route cổng quản lý ra load balancer công cộng hay internet; chỉ mạng nội bộ của hạ tầng.
- Không bao giờ truyền biến `MEP_*_MANAGEMENT_PORT` rỗng (mẫu `${VAR:-}`): rỗng hoặc trùng cổng ứng dụng thì mã đóng (áp luật của cổng ứng dụng), nhưng đó là cấu hình sai chứ không phải cách tắt.

## Biến môi trường theo dịch vụ

| Dịch vụ | Biến đặt trong compose | Ý nghĩa |
|---|---|---|
| `core-api` | `SPRING_PROFILES_ACTIVE=api,dev` | `dev` nạp quyền của người dùng mẫu (`application-dev.yml`) và client `mep-dev-cli`; CHỈ dev |
| | `LOGGING_STRUCTURED_FORMAT_CONSOLE=ecs` | profile `dev` đổi log về văn bản; biến môi trường đè lại để ra JSON (ECS) như môi trường thật |
| | `MEP_DB_URL`, `MEP_DB_USER/PASSWORD` (`mep_app`), `MEP_DB_MIGRATION_USER/PASSWORD` (`mep_owner`) | role dev của `infra/db/init/01-roles.sql` |
| | `MEP_OIDC_ISSUER=http://localhost:<KEYCLOAK_PORT>/realms/mep` | khớp từng ký tự với `iss` của token |
| | `MEP_OIDC_JWK_SET_URI=http://keycloak:8080/realms/mep/protocol/openid-connect/certs` | lấy khóa kiểm chữ ký qua mạng compose |
| `core-worker` | `SPRING_PROFILES_ACTIVE=worker`, cùng nhóm DB và OIDC (không có biến Flyway) | worker không chạy migration; lên sau khi `core-api` khỏe |
| | `MEP_GATEWAY_URL`, `MEP_WORKER_CLIENT_SECRET`, `MEP_OIDC_TOKEN_URI` | gửi việc tích hợp sang gateway bằng client `mep-core-worker` (ADR 0049); secret dev của realm |
| `integration-gateway` | `SPRING_PROFILES_ACTIVE=dev` | `GatewayStartupGuard` từ chối secret dev nếu thiếu profile `dev`; CHỈ dev |
| | `MEP_CORE_URL=http://core-api:8180`, `MEP_OIDC_ISSUER`, `MEP_OIDC_TOKEN_URI=http://keycloak:8080/realms/mep/protocol/openid-connect/token` | |
| | `MEP_OIDC_JWK_SET_URI`, `MEP_GATEWAY_DB_URL/USER/PASSWORD` (`mep_gateway`), `MEP_EINVOICE_SIMULATED_MODE`, `MEP_BANK_SIMULATED_MODE` | kiểm token của core-worker; database riêng của gateway (`infra/db/init/04-gateway.sql`); hóa đơn điện tử và ngân hàng giả lập (`OK`, `UNAVAILABLE`, `REJECT`), chỉ dev |
| mọi ảnh | `JAVA_TOOL_OPTIONS=-XX:MaxRAMPercentage=75 -XX:+ExitOnOutOfMemoryError`, `TZ=Asia/Ho_Chi_Minh` | đặt trong ảnh; hết bộ nhớ thì tiến trình thoát để orchestrator khởi động lại |

Không bí mật nào nằm trong ảnh. Môi trường thật: `MEP_GATEWAY_CLIENT_SECRET`, mật khẩu database, v.v. lấy từ kho bí mật của nền tảng triển khai, không đặt trong compose này.

Giới hạn bộ nhớ trong compose (`mem_limit`): core-api 512m, core-worker 448m, gateway 320m (heap tối đa 75% giới hạn). Số đo lúc rỗi, sau vài request và chưa có tải:

| Dịch vụ | Dùng thực | Giới hạn | Tỉ lệ |
|---|---|---|---|
| core-api | 363,8 MiB | 512m | 71% |
| core-worker | 323,2 MiB | 448m | 72% |
| integration-gateway | 182,6 MiB | 320m | 57% |

**Các giới hạn này chỉ dành cho dev, không phải mẫu cho production.** `MaxRAMPercentage=75` ở giới hạn 512m chỉ chừa 128 MB ngoài heap, trong khi phần ngoài heap (metaspace, mã đã biên dịch, ngăn xếp luồng, bộ đệm trực tiếp) đo được khoảng 150 MB: khi heap nở sát trần, cgroup có thể giết tiến trình (exit 137) trước khi `ExitOnOutOfMemoryError` kịp tác dụng. Production phải chừa ít nhất khoảng 200 MB ngoài heap (nâng giới hạn container) hoặc hạ `MaxRAMPercentage` xuống 60–65, rồi đo lại dưới tải thật.

## Keycloak: `iss` công khai và đường nội bộ

Token do client ngoài (trình duyệt, curl ở máy chủ) lấy có `iss` là `http://localhost:<KEYCLOAK_PORT>/realms/mep`, còn container gọi Keycloak ở `http://keycloak:8080`. Hai địa chỉ khác nhau nên:

- Keycloak đặt `KC_HOSTNAME=http://localhost:<KEYCLOAK_PORT>` (URL công khai) và `KC_HOSTNAME_BACKCHANNEL_DYNAMIC=true`: `iss` luôn là URL công khai dù người gọi dùng địa chỉ nào, còn `jwks_uri`/`token_endpoint` trong discovery theo địa chỉ người gọi.
- Lõi lấy khóa ở `MEP_OIDC_JWK_SET_URI` (mạng compose) nhưng kiểm `iss` với `MEP_OIDC_ISSUER`; gateway lấy token ở `MEP_OIDC_TOKEN_URI`.

Healthcheck của Keycloak đọc `/health/ready` ở cổng quản lý 9000 của Keycloak bằng bash (ảnh Keycloak không có `curl`).

## HEALTHCHECK của ảnh ứng dụng

Ảnh nền `eclipse-temurin:<tag>-jre` (Ubuntu) **có sẵn `curl`**, nên `HEALTHCHECK` dùng nó, không cài thêm gì. Nó gọi `GET /actuator/health/readiness` ở `127.0.0.1` trên cổng quản lý của đúng vai trò: `mep-core` chọn cổng worker (`MEP_WORKER_MANAGEMENT_PORT`, mặc định 8183) khi `SPRING_PROFILES_ACTIVE` có `worker`, còn lại cổng api (`MEP_API_MANAGEMENT_PORT`, 8182); gateway dùng `MEP_GATEWAY_MANAGEMENT_PORT` (8191). Readiness của lõi gồm cả database; của gateway chỉ là trạng thái tiến trình. `core-worker` và `integration-gateway` chờ `core-api` ở trạng thái `healthy` (chỉ api chạy Flyway).

## Tắt êm

`java` là PID 1 (ENTRYPOINT dạng exec) nên nhận SIGTERM trực tiếp. Api chờ request đang chạy tối đa 30 giây; worker chờ job đang chạy tối đa 30 giây (`await-termination-period`). Thời gian chờ của nền tảng (`stop_grace_period` của compose, `terminationGracePeriodSeconds` của Kubernetes) phải **lớn hơn 30 giây** (compose đặt 45 giây cho cả ba dịch vụ; mặc định 10 giây của Docker sẽ SIGKILL giữa chừng). Khi bắt đầu tắt, readiness chuyển sang không nhận request trước.

## `MEP_TRUSTED_PROXIES`: chạy sau reverse proxy

Lõi lấy `client_ip` và scheme/host công khai từ `X-Forwarded-*` **chỉ khi** kết nối đến từ proxy tin cậy. Biến `MEP_TRUSTED_PROXIES` (regex Java khớp toàn bộ địa chỉ, ví dụ `10\.0\.0\.5|10\.0\.1\..*`) đặt danh sách đó. Compose này KHÔNG đặt nó, nên mặc định của Tomcat áp dụng: tin mọi địa chỉ riêng (10/8, 172.16/12, 192.168/16, loopback…), tức cả dải mạng bridge của Docker. Hệ quả: trong compose, bất kỳ container nào cùng mạng đều giả được `X-Forwarded-For` và làm sai `client_ip` của nhật ký thay đổi. Chấp nhận được cho thử ở dev (không có proxy, không có client không tin cậy cùng mạng); **ở production phải đặt `MEP_TRUSTED_PROXIES` đúng địa chỉ proxy thật**.

## Ảnh

- Nhiều giai đoạn, JAR tách lớp bằng chế độ công cụ của Boot (`java -Djarmode=tools -jar app.jar extract --layers --launcher --destination extracted`): lớp thư viện được cache, chỉ lớp `application` dựng lại khi mã đổi. Khởi động bằng `java org.springframework.boot.loader.launch.JarLauncher`.
- Chạy bằng người dùng `mep` (UID 10001), không root. Nền ghim `eclipse-temurin:21.0.13.1_2-jre` (đổi bằng `--build-arg TEMURIN_TAG=…`).
- `.dockerignore` loại hết trừ hai JAR: ngữ cảnh dựng chỉ vài chục MB, không chứa `.git`, tài liệu, `.env`. JAR chạy thật không chứa mã đo tải hay chứng từ mẫu (chỉ ở classpath test); smoke kiểm điều này.
