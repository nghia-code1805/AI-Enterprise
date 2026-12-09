# Đo tải bằng k6

Bộ kịch bản đo tải của M6: 500 người dùng cùng hỏi `GET /api/updates` mỗi 15 giây (ADR 0007) trong lúc luồng chứng từ (lập, gửi duyệt, duyệt) chạy song song. Ngưỡng của cổng: **p95 dưới 300 ms và lỗi dưới 0,1 %**, đo khi luồng ảo tắt và khi bật.

| Thành phần | Vai trò |
|---|---|
| `mep-core/src/test/java/vn/mep/testsupport/perf/PerfApplication.java` | Ứng dụng đo tải: lõi thật (api và worker **một JVM**) cộng chứng từ mẫu `/api/test/vouchers`, chạy từ classpath **test** (chứng từ mẫu không nằm trong JAR hay ảnh Docker) |
| `mep-core/src/test/resources/application-perf.yml` | Cấu hình profile `perf`: cổng, Flyway, quyền `tst.voucher:*`, không lấy mẫu span |
| `updates.js` | 500 VU hỏi `/api/updates?since=<version cuối>` rồi nghỉ 15 giây. Không cần chứng từ mẫu: chạy được cả trên lõi thường hay ảnh Docker |
| `voucher-flow.js` | Lập, gửi duyệt, duyệt chứng từ mẫu với tốc độ cố định (mặc định 5 chứng từ/giây). Cần ứng dụng đo tải |
| `all.js` | Hai kịch bản trên chạy **cùng lúc**: kịch bản của cổng |
| `run.sh` | Chạy một kịch bản bằng Docker (`grafana/k6:1.4.0`) và ghi kết quả vào `results/` (git-ignored) |

## Điều kiện

- JDK 21 (xem `CLAUDE.md`, mục Lệnh) và Docker đang chạy. k6 chạy trong Docker, không cần cài k6.
- Bash (Git Bash trên Windows, hoặc Linux/macOS) cho `run.sh`.
- Một PostgreSQL và một Keycloak dev. **Dùng project compose riêng cho đo tải, không dùng project dev `mep`** (lý do ở mục "Đừng dùng database dev").

## 1. Dựng PostgreSQL và Keycloak tạm

Project `mep-perf` với cổng khác cổng mặc định (tránh cổng dev 55432, 8280 và 5432/5433/8080/8081 của máy dev này):

```bash
export POSTGRES_PORT=57432 KEYCLOAK_PORT=8380
docker compose -p mep-perf up -d postgres keycloak
```

PowerShell: `$env:POSTGRES_PORT = '57432'; $env:KEYCLOAK_PORT = '8380'; docker compose -p mep-perf up -d postgres keycloak`.

Keycloak mất chừng một phút để nhập realm `mep`; đợi tới khi `docker compose -p mep-perf ps` báo cả hai `healthy`. Dọn xong thì `docker compose -p mep-perf down -v` (chỉ project này; **không bao giờ `down -v` ở project mặc định `mep`**).

## 2. Chạy ứng dụng đo tải

Từ thư mục gốc repo, trỏ ứng dụng vào database và Keycloak vừa dựng:

```bash
export JAVA_HOME='/c/Program Files/Java/jdk-21.0.12.1'; export PATH="$JAVA_HOME/bin:$PATH"   # Git Bash; xem CLAUDE.md cho PowerShell
export MEP_DB_URL=jdbc:postgresql://localhost:57432/mep
export MEP_OIDC_ISSUER=http://localhost:8380/realms/mep
./mvnw -B -pl mep-core -am spring-boot:test-run -Dspring-boot.run.profiles=api,worker,dev,perf
```

PowerShell: `$env:MEP_DB_URL = 'jdbc:postgresql://localhost:57432/mep'; $env:MEP_OIDC_ISSUER = 'http://localhost:8380/realms/mep'; .\mvnw.cmd -B -pl mep-core -am spring-boot:test-run "-Dspring-boot.run.profiles=api,worker,dev,perf"`. Biến môi trường của shell đi tiếp vào JVM của ứng dụng (goal fork một tiến trình con).

- Khi dòng log `Ứng dụng đo tải sẵn sàng: cổng ứng dụng=8180, cổng quản lý=8182, luồng ảo=…, pool chính=…` hiện ra là xong; lần đầu Flyway chạy toàn bộ migration của lõi và của test (schema `tst`).
- Profile `perf` **phải đứng cuối**: api và worker cùng một JVM nên cả `application-api.yml` lẫn `application-worker.yml` áp dụng và file đứng sau thắng; `application-perf.yml` đặt lại cho một tiến trình duy nhất.
- Cổng ứng dụng **8180** (k6 gọi cổng này), cổng quản lý **8182** (health, `/actuator/prometheus`, không cần token; mọi số liệu của api và worker ra ở đây dưới nhãn `role="api"`). Đổi bằng `MEP_API_PORT`, `MEP_API_MANAGEMENT_PORT`.
- Dừng bằng Ctrl+C. Worker chạy poller outbox mỗi 3 giây, nên chứng từ vừa duyệt sang `POSTED` sau vài giây.
- Biến môi trường chỉnh tham số đo (đặt trước khi chạy lệnh trên; mọi khóa Spring khác đặt được bằng biến dạng `SPRING_…` hay `-Dspring-boot.run.arguments=--khóa=giá-trị`):

| Biến | Mặc định | Ý nghĩa |
|---|---|---|
| `SPRING_THREADS_VIRTUAL_ENABLED` | không đặt (tắt) | `true` bật luồng ảo của Tomcat và scheduler. Cùng một lệnh đo được cả hai chế độ: chạy một lần không đặt biến, một lần đặt `true`. Dòng log khởi động ghi `luồng ảo=true/false` |
| `MEP_DB_POOL_SIZE` | 10 | Cỡ pool kết nối chính (`MEP_DB_POOL_MIN_IDLE` mặc định bằng nó) |
| `MEP_REPORTING_DB_POOL_SIZE` | 5 | Cỡ pool đọc của báo cáo |
| `MEP_TRACING_SAMPLING` | 0.0 | Tỷ lệ lấy mẫu span (mặc định lõi 0.1, dev 1.0); đo tải không lấy mẫu, `traceId` vẫn sinh |
| `MEP_DB_URL`, `MEP_DB_USER`, `MEP_DB_PASSWORD`, `MEP_DB_MIGRATION_USER`, `MEP_DB_MIGRATION_PASSWORD` | compose dev, cổng 55432 | Kết nối PostgreSQL |
| `MEP_OIDC_ISSUER` | `http://localhost:8280/realms/mep` | Phải khớp từng ký tự với `iss` của token |

PowerShell: `$env:SPRING_THREADS_VIRTUAL_ENABLED = 'true'`. Quên bỏ biến khi chuyển chế độ là lỗi hay gặp: kiểm dòng log khởi động.

### Quyền và người dùng

Quyền `tst.voucher:*` cấp sẵn cho bốn người dùng mẫu ở `application-perf.yml` (người lập khác người duyệt cùng tenant, vì người lập không tự duyệt được):

| Tenant | Lập, sửa, gửi duyệt | Duyệt |
|---|---|---|
| A | `sales.a` | `salesmgr.a` |
| B | `sales.b` | `admin.b` |

Quyền `platform.actuator:read` không cần cho đo tải: actuator chạy ở cổng quản lý riêng, không dùng token, nên `application-perf.yml` không cấp nó (cũng không cấp quyền quản trị người dùng cho `admin.b`).

### Đừng dùng database dev

Ứng dụng đo tải chạy thêm migration của test (schema `tst`) mà lõi thật không có. Nếu trỏ nó vào database dev của bạn (project `mep`, mặc định của `MEP_DB_URL`):

- Flyway của ứng dụng đo tải từ chối nếu database đã migrate bằng lõi thật (migration test có phiên bản cũ hơn migration đã chạy);
- nếu nó chạy được, lõi thật chạy sau đó sẽ từ chối vì lịch sử Flyway có migration test mà lõi không biết.

Vì vậy mỗi database chỉ dùng cho **một** loại: hoặc lõi thật, hoặc ứng dụng đo tải. Project `mep-perf` ở trên tránh được cả hai.

## 3. Chạy kịch bản

```bash
export KEYCLOAK_URL=http://host.docker.internal:8380      # khớp KEYCLOAK_PORT của bước 1
perf/k6/run.sh updates                                      # chỉ /api/updates, 500 VU, 5 phút
perf/k6/run.sh voucher-flow                                 # chỉ luồng chứng từ, 5 chứng từ/giây
perf/k6/run.sh all                                          # cả hai cùng lúc: kịch bản của cổng
perf/k6/run.sh all http://host.docker.internal:8180         # tham số thứ hai là BASE_URL (mặc định đúng như vậy)
```

PowerShell: chạy `bash perf/k6/run.sh …` (Git for Windows có sẵn `bash`) và đặt `$env:KEYCLOAK_URL = '…'`.

`BASE_URL` và `KEYCLOAK_URL` là địa chỉ **nhìn từ bên trong container k6**, nên dùng `host.docker.internal` (Docker Desktop có sẵn, `run.sh` thêm `--add-host=host.docker.internal:host-gateway` cho Linux/CI) thay cho `localhost`. `--network host` không chạy trên Docker Desktop cho Windows.

Biến tùy chọn (đều có mặc định): `VUS` (500, số người dùng của `updates.js`), `DURATION` (5m), `RATE` (5 chứng từ/giây), `PRE_ALLOCATED_VUS` (20) và `MAX_VUS` (200) của kịch bản chứng từ, `TENANTS` (`A,B`; `A` hoặc `B` để đo một tenant), `K6_IMAGE` (mặc định `grafana/k6:1.4.0`), `K6_OUT_JSON=1` (ghi thêm toàn bộ điểm đo vào `results/<thời điểm>-<kịch bản>.points.json`: rất lớn ở 500 VU).

Thử nhanh cho kịch bản không lỗi cú pháp: `VUS=20 DURATION=30s perf/k6/run.sh updates` (hết thời gian k6 còn chờ tối đa 15 giây cho vòng nghỉ cuối nên lệnh chạy lâu hơn `DURATION` chừng 15 giây).

Lưu ý `iss` của token phải bằng `MEP_OIDC_ISSUER` của ứng dụng. Compose dev đặt `KC_HOSTNAME=http://localhost:<KEYCLOAK_PORT>` nên `iss` cố định dù k6 gọi Keycloak qua `host.docker.internal`; Keycloak chạy kiểu khác không đặt `KC_HOSTNAME` thì token có `iss` theo host mà k6 dùng và lõi trả 401.

### Đọc kết quả

k6 in phần `THRESHOLDS` đầu tiên: `✓` là đạt, `✗` là vượt ngưỡng (mã thoát 99, `run.sh` chuyển nguyên mã đó).

| Ngưỡng | Nghĩa |
|---|---|
| `http_req_failed rate<0.001` | Dưới 0,1 % request lỗi (HTTP 4xx/5xx hay lỗi mạng), gồm cả request lấy token |
| `dropped_iterations count==0` | (`voucher-flow`, `all`) Không vòng chứng từ nào bị bỏ vì hết VU: bỏ vòng nghĩa là tải thật thấp hơn `RATE`, mọi ngưỡng độ trễ đo bài nhẹ hơn dự định. Tăng `MAX_VUS` nếu vượt |
| `http_req_duration{name:updates} p(95)<300` | p95 của `/api/updates` dưới 300 ms |
| `http_req_duration{name:voucher_create\|voucher_submit\|voucher_approve} p(95)<300` | p95 từng bước của luồng chứng từ dưới 300 ms |
| `checks rate>0.999` | Các kiểm tra nội dung (mã 200/201, có `ETag`, có `version`, chứng từ `APPROVED` có số) gần như luôn đạt |

Request lấy token gắn nhãn `name:token`, tách khỏi số liệu của API. Kết quả tóm tắt ghi vào `perf/k6/results/<thời điểm>-<kịch bản>.json` (`--summary-export`).

### Cách mỗi kịch bản làm việc

- **Người dùng chia đều tenant:** VU thứ i thuộc tenant `TENANTS[i mod số tenant]` rồi lần lượt qua người dùng mẫu của tenant đó (tenant A có 5, tenant B có 2).
- **Lệch pha:** vòng đầu của mỗi VU nghỉ ngẫu nhiên 0–15 giây trước khi hỏi, để 500 VU không đồng loạt gõ cửa cùng giây; sau đó mỗi vòng là một lần hỏi rồi `sleep(15)`. Nếu `hasMore=true` k6 hỏi tiếp ngay (như giao diện); `reset=true` chỉ cần nhận `version` mới.
- **Token (`lib/auth.js`):** đăng nhập mật khẩu 500 lần cùng lúc là điểm nghẽn riêng ở Keycloak, nên `setup()` chỉ đăng nhập một lần cho 7 người dùng mẫu (4 người khi chỉ chạy `voucher-flow`) và k6 sao **access token** (sống 300 giây) cho mọi VU. Realm dev xoay refresh token (`revokeRefreshToken=true`, `refreshTokenMaxReuse=0`): mỗi refresh token chỉ dùng một lần, nên các VU **không** dùng chung refresh token (chỉ một VU làm mới được, còn lại nhận 400). Mỗi VU làm mới khi token còn dưới 60 giây **cộng độ lệch ngẫu nhiên 0–120 giây riêng của nó**, tức tại 120–240 giây kể từ lúc cấp. Lần làm mới đầu của VU là đăng nhập mật khẩu (VU chưa có refresh token riêng), rải ~500 lần trong hai phút (chừng 4 lần mỗi giây); lần đó cho VU refresh token riêng, từ đó các lần làm mới dùng refresh token của VU (rẻ hơn: không băm mật khẩu). Kỳ vọng với 500 VU: sau đợt đăng nhập đầu, mỗi VU gọi Keycloak một lần mỗi 120–240 giây (trung bình 180 giây), tức chừng 2,8 lần mỗi giây, khoảng 170 lần mỗi phút. Request token gắn `name:token` và **vẫn tính** vào `http_req_failed` toàn cục (token lỗi dẫn tới 401 ở API: lỗi thật của bài đo); khi ngưỡng đó vượt, xem `http_req_failed{name:token}` để biết lỗi từ Keycloak hay từ lõi.
- **Chứng từ:** mỗi lần lặp lập (`POST`), gửi duyệt (`POST`), rồi duyệt (`POST` kèm `If-Match` là `ETag` của lần gửi duyệt). Mọi `POST` mang `Idempotency-Key` duy nhất theo lần chạy, lần lặp và bước. Số chứng từ do bộ cấp số thật cấp (`plt.doc_sequence`, ADR 0025): bộ đếm nằm trong database nên chạy lại ứng dụng trên cùng database vẫn nối tiếp dãy, không trùng số (mỗi lần duyệt cùng tenant, loại, năm xếp hàng ở dòng bộ đếm).

## Dọn dữ liệu đo

Mỗi lần chạy để lại dữ liệu ở tenant A và B của database: chứng từ mẫu, sự kiện outbox, dòng change feed, bản ghi `Idempotency-Key`, nhật ký thay đổi. Cách sạch nhất là bỏ cả project tạm: `docker compose -p mep-perf down -v`.

Muốn giữ database và chỉ xóa chứng từ mẫu: chứng từ đã duyệt không `delete` được (trigger chặn xóa chứng từ không còn là nháp) nên dùng `truncate` (bỏ qua RLS và trigger theo dòng; chủ bảng là `mep_owner`, mật khẩu trùng tên ở dev):

```bash
docker compose -p mep-perf exec -T postgres psql -U mep_owner -d mep -c "truncate tst.sample_voucher_line, tst.sample_voucher"
```

Các bảng còn lại tự dọn theo job của worker (change feed 24 giờ, `Idempotency-Key` 24 giờ, outbox đã xong 7 ngày); nhật ký thay đổi `plt.audit_log` chỉ thêm, không dọn.

## Prometheus và Grafana (tùy chọn)

Ngăn xếp quan sát của M6 (`infra/observability/README.md`) xem được ứng dụng đo tải: Prometheus kéo cổng quản lý **8182** của nó (target `mep-core-api` ở `host.docker.internal:8182`), số liệu worker (outbox, job) cũng ra ở cổng đó. Chạy cùng project tạm:

```bash
POSTGRES_PORT=57432 KEYCLOAK_PORT=8380 docker compose -p mep-perf --profile observability up -d
```

Grafana tại `http://localhost:3000` (admin/admin, dev), thư mục dashboard `MEP`. Hai target `mep-core-worker` (8183) và `mep-gateway` (8191) báo `down` vì ứng dụng đo tải không mở chúng (một JVM, một cổng quản lý): cảnh báo `TargetDown` của chúng kêu là bình thường khi đo tải. Nhớ đổi cổng nếu 9090 hay 3000 đã bị chiếm (`PROMETHEUS_PORT`, `GRAFANA_PORT`).

## Gỡ lỗi

| Hiện tượng | Nguyên nhân thường gặp |
|---|---|
| `Không lấy được token của sales.a…` ở `setup()` | `KEYCLOAK_URL` sai, Keycloak chưa `healthy`, hay realm chưa nhập |
| Mọi request 401 | `MEP_OIDC_ISSUER` của ứng dụng khác `iss` của token (cổng Keycloak) |
| 403 ở `/api/test/vouchers` | Chạy lõi thường thay vì ứng dụng đo tải, hay thiếu profile `perf` (không có quyền `tst.voucher:*`) |
| 404 ở `/api/test/vouchers` | Như trên: chứng từ mẫu chỉ có ở ứng dụng đo tải |
| Ứng dụng đo tải báo `Detected resolved migration not applied` (hay lõi thật báo `Detected applied migration not resolved locally`) | Database đã migrate bằng loại kia (xem "Đừng dùng database dev"); dùng project tạm |
| `Unable to find a suitable main class` | Chạy `spring-boot:test-run` ngoài `mep-core`; dùng đúng lệnh ở bước 2 (pom gốc tắt goal ở `mep-parent`, `mep-contracts`) |
| Cổng 8180/8182 bị chiếm | Đang chạy lõi dev hay một bản đo tải khác; đổi bằng `MEP_API_PORT`, `MEP_API_MANAGEMENT_PORT` |
