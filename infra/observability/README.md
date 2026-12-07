# Ngăn xếp quan sát: Prometheus, Grafana, cảnh báo

Compose profile `observability` chạy hai dịch vụ cạnh các dịch vụ khác của `docker-compose.yml`: **Prometheus** (kéo số liệu 15 giây một lần, đánh giá luật cảnh báo) và **Grafana** (hai dashboard dựng sẵn). Nguồn số liệu là `/actuator/prometheus` ở **cổng quản lý** của ba tiến trình (lõi api, lõi worker, gateway); xem `infra/docker/README.md` (mục "Cổng quản lý") và ADR 0019 cho lý do dùng cổng quản lý không token.

> **CHỈ DÀNH CHO DEV.** Mật khẩu Grafana mặc định `admin`/`admin`, giao diện Prometheus không xác thực, hai cổng chỉ bind `127.0.0.1`. Môi trường thật đặt mật khẩu từ kho bí mật (`GRAFANA_ADMIN_PASSWORD`), không mở Prometheus ra mạng ngoài, và triển khai theo `docs/ops/trien-khai.md`.

## Chạy

```bash
# Ba ứng dụng chạy ngoài compose (IDE hoặc java -jar, cổng quản lý 8182, 8183, 8191): Prometheus scrape qua host.docker.internal.
docker compose --profile observability up -d

# Ba ảnh ứng dụng chạy trong compose (profile app, infra/docker/README.md): Prometheus scrape theo tên service.
PROMETHEUS_CONFIG=prometheus.compose.yml docker compose --profile app --profile observability up -d
```

PowerShell: `$env:PROMETHEUS_CONFIG = 'prometheus.compose.yml'; docker compose --profile app --profile observability up -d`. `docker compose up -d` (không profile) vẫn chỉ chạy postgres và keycloak; `--profile app` không đổi.

| Dịch vụ | Địa chỉ | Biến (máy chủ) | Ghi chú |
|---|---|---|---|
| Prometheus | `http://localhost:9090` | `PROMETHEUS_PORT` | `/targets` (trạng thái scrape), `/alerts` (cảnh báo), `/rules`; lưu 7 ngày |
| Grafana | `http://localhost:3000` | `GRAFANA_PORT`, `GRAFANA_ADMIN_PASSWORD` | dev: `admin`/`admin`; không cho truy cập ẩn danh; thư mục dashboard `MEP` |

Hai cổng bind `127.0.0.1` (không `0.0.0.0`). Ứng dụng chạy ngoài compose phải mở cổng quản lý trên mọi giao diện (mặc định đã vậy): Prometheus trong container tới chúng qua `host.docker.internal` (Docker Desktop có sẵn; compose thêm `extra_hosts: host.docker.internal:host-gateway` cho Linux). Cổng quản lý của ba ảnh trong compose **không** được publish thêm ở đâu ngoài những gì `docker-compose.yml` đã làm (loopback).

## Scrape

Cả hai cấu hình dùng `scrape_interval: 15s` (khớp chu kỳ hỏi 15 giây của giao diện, ADR 0007) và `metrics_path: /actuator/prometheus`.

| Scrape job | Cổng quản lý | `prometheus.yml` (ngoài compose) | `prometheus.compose.yml` (profile app) |
|---|---|---|---|
| `mep-core-api` | 8182 | `host.docker.internal:8182` | `core-api:8182` |
| `mep-core-worker` | 8183 | `host.docker.internal:8183` | `core-worker:8183` |
| `mep-gateway` | 8191 | `host.docker.internal:8191` | `integration-gateway:8191` |

Không scrape cổng ứng dụng (8180/8181/8190): ở đó `/actuator/prometheus` cần token hoặc không có. Hai tệp tách nhau vì một tệp gom cả hai kiểu địa chỉ thì luôn có một nửa số target `down` và `TargetDown` luôn kêu.

Nhãn `application` (`mep-core`, `mep-integration`) và `role` (`api`, `worker`, `gateway`) do **ứng dụng** gắn vào mọi số liệu (`management.metrics.tags`), không đặt lại trong `prometheus.yml`. Không có `tenantId` hay `userId` trong nhãn nào (Global Constraints).

### Nhãn `job` và `exported_job` (đọc kỹ trước khi viết PromQL)

Scrape job của Prometheus gắn nhãn `job="mep-core-worker"` lên mọi chuỗi, mà số liệu `mep_job_*` cũng có nhãn `job` (tên job nền, ví dụ `idempotency-purge`). Khi trùng, Prometheus (không `honor_labels`) giữ nhãn của target và đổi nhãn của số liệu thành **`exported_job`**. Hệ quả:

- `job` luôn là scrape job (`mep-core-api`, `mep-core-worker`, `mep-gateway`), kể cả trên `up`.
- Tên job nền nằm ở **`exported_job`**: `sum by (exported_job) (rate(mep_job_duration_seconds_sum[5m]))`.
- **Không bật `honor_labels: true`**: khi đó `job` của `mep_job_*` là tên job nền còn `job` của mọi chuỗi khác (JVM, HTTP…) lại là scrape job, nhãn `job` mất nghĩa thống nhất.

`ObservabilityAssetsIT` không thấy được phép đổi tên này (nó chỉ đọc thân scrape), nên giữ hai điều thay: hai tệp cấu hình không có `honor_labels: true`, và biểu thức nào dùng `mep_job_*` không chứa nhãn `job` trần.

**Mẹo PromQL.** `increase()`/`rate()` cần ít nhất hai mẫu trong khoảng, nên lúc mới chạy hay khi vừa có sự kiện đầu tiên có thể ra rỗng hoặc `NaN` (`histogram_quantile` trên tốc độ bằng 0 cũng ra `NaN`): đợi vài chu kỳ 15 giây. Các chuỗi đếm của job, handler outbox và lỗi quét được đăng ký giá trị 0 ngay lúc khởi động để `increase()` thấy chuỗi từ đầu; riêng `mep_api_errors_total` chỉ xuất hiện sau lỗi API đầu tiên. Mỗi bản worker báo cùng số liệu toàn cục của outbox (hàng đợi dùng chung): gộp nhiều bản bằng `max`, không `sum`. `instance` là địa chỉ target; muốn nhìn một bản thì lọc `instance`, muốn nhìn cả dịch vụ thì `by (application, role)`.

## Cảnh báo (`prometheus/alerts.yml`)

Không có Alertmanager: cảnh báo hiện ở `http://localhost:9090/alerts` và ở Grafana (mục Alerting, nguồn Prometheus). Định tuyến thông báo (email, chat, trực) thuộc hạ tầng triển khai thật, ngoài phạm vi M6.

| Luật | Điều kiện | Mức | Ý nghĩa và việc đầu tiên |
|---|---|---|---|
| `OutboxOldestPendingTooOld` | `max by (application) (mep_outbox_pending_oldest_age_seconds) > 300` trong 5 phút | warning | Sự kiện chờ cũ nhất quá 5 phút: có việc kẹt (kể cả sự kiện đang chờ thử lại). Kiểm tra core-worker còn chạy không (`TargetDown`), log handler lỗi, `plt.outbox_event` |
| `OutboxFailedEvents` | `mep_outbox_events{status="failed"} > 0` trong 1 phút | critical | Có sự kiện hết số lần thử (`FAILED`), không tự chạy lại. Tìm nguyên nhân trong log worker theo `traceId` của sự kiện; chưa có công cụ đặt lại (điểm chưa chốt ở `.claude/CLAUDE.md`) |
| `OutboxScanFailing` | `increase(mep_outbox_scan_errors_total[5m]) > 0` | critical | Poller outbox quét lỗi (thường database không với tới). Các gauge hàng đợi giữ giá trị lần quét thành công cuối nên nhìn riêng chúng thì vẫn bình thường. Xem log `ERROR` của worker |
| `JobFailing` | `increase(mep_job_runs_total{result="failure"}[1h]) > 0` | warning | Một job nền thất bại trong giờ qua; tên job ở `exported_job`. Xem `plt.job_run` (dòng `FAILED`, `error_message` chỉ có tên lớp và SQLState) và log `ERROR` theo `traceId` |
| `TargetDown` | `up == 0` trong 2 phút | critical | Prometheus không đọc được cổng quản lý của một tiến trình: tiến trình dừng hoặc cổng không với tới. Kiểm tra tiến trình và `/actuator/health/readiness` |
| `ApiHighErrorRate` | 5xx / tổng request > 1% trong 10 phút, theo `application`, `role`, giữ 5 phút | critical | Xem panel "Lỗi API theo mã" để biết mã `MEP-…` nào, rồi log `ERROR` theo `traceId` |
| `HikariPoolSaturated` | `hikaricp_connections_active / hikaricp_connections_max >= 0.9` trong 5 phút | warning | Pool sắp cạn, request sắp chờ kết nối (`hikaricp_connections_pending`). Tìm truy vấn chậm hoặc transaction giữ kết nối lâu; nhớ mỗi `POST` giữ một kết nối suốt request (CLAUDE.md, mục Bẫy) |

Readiness của ứng dụng (`/actuator/health/readiness`, gồm database) không do Prometheus đo (scrape vẫn thành công khi readiness là 503): probe của hạ tầng và `HEALTHCHECK` của ảnh lo việc đó. Muốn cảnh báo theo readiness thì thêm blackbox exporter, ngoài M6.

Đối chiếu luật với số liệu thật bằng `promtool`:

```bash
docker run --rm --entrypoint promtool -v "$PWD/infra/observability/prometheus:/etc/prometheus:ro" prom/prometheus:v3.5.0 check rules /etc/prometheus/alerts.yml
docker run --rm --entrypoint promtool -v "$PWD/infra/observability/prometheus:/etc/prometheus:ro" prom/prometheus:v3.5.0 check config /etc/prometheus/prometheus.yml
```

(Git Bash cần `MSYS_NO_PATHCONV=1` và đường dẫn dạng Windows cho `-v`.) Cú pháp luật do `promtool` kiểm; **tên metric** do `ObservabilityAssetsIT` kiểm.

## Dashboard (`grafana/dashboards`)

Hai dashboard JSON viết tay, nạp tự động vào thư mục `MEP` (nguồn dữ liệu `Prometheus`, uid `mep-prometheus`, mặc định). File JSON là nguồn thật: sửa trên giao diện không ghi ngược lại (`allowUiUpdates: false`); muốn đổi thì sửa file. Biến `application`, `role`, `instance` lọc theo ứng dụng, vai trò và bản.

| Dashboard (uid) | Nội dung |
|---|---|
| `MEP - Tổng quan` (`mep-overview`) | target `up`; request/giây và p95 theo `uri`; tỉ lệ 5xx; lỗi API theo mã `MEP-…` (`mep_api_errors_total`); JVM heap, GC, luồng, CPU; Hikari đang dùng/tối đa và đang chờ theo pool (`mep-app`, `mep-reporting`) |
| `MEP - Outbox và job` (`mep-outbox-jobs`) | sự kiện `failed`, tuổi cũ nhất, lần quét lỗi, job thất bại; sự kiện theo trạng thái; độ trễ xử lý (`mep_outbox_lag_seconds`); kết quả handler; job theo kết quả và thời lượng (`exported_job`) |

**p95 của HTTP** lấy từ `http_server_requests_seconds_bucket`. Spring Boot không xuất bucket mặc định, nên `application.yml` của lõi và gateway đặt `management.metrics.distribution.slo.http.server.requests` với 10 mốc (25 ms, 50 ms, 100 ms, 200 ms, 300 ms, 500 ms, 1 s, 2,5 s, 5 s, 10 s). Dùng mốc SLO thay cho `percentiles-histogram` (hàng chục bucket) để số chuỗi thời gian vừa với Prometheus dev; p95 là nội suy giữa hai mốc nên chỉ chính xác ở độ phân giải đó (có mốc 300 ms vì mục tiêu p95 của M6 là dưới 300 ms). Số đo của cổng chịu tải (k6, `perf/k6/README.md`) lấy p95 từ k6, không từ các dashboard này.

## Chống lệch giữa code và cấu hình

`mep-core/src/test/java/vn/mep/platform/ObservabilityAssetsIT.java` (không cần Prometheus hay Grafana đang chạy): chạy lõi thật (`api,worker`), tạo lỗi API và một lần chạy job, đọc thân `/actuator/prometheus` ở cổng quản lý (không token, như Prometheus), rồi

- trích tên metric trong **mọi** `expr` của `alerts.yml` và mọi truy vấn dashboard (kể cả `label_values` của biến) và đòi chúng có trong thân scrape; ngoại lệ duy nhất là `up` do Prometheus tự sinh. Biểu thức không ra tên metric nào thì test đỏ;
- đòi giá trị nhãn so khớp chính xác (`status="failed"`, `result="failure"`, `area="heap"`…) có thật trên metric đó, và nhãn dùng với `=~` tồn tại;
- đòi đủ bảy luật, giữ nguyên văn các biểu thức trọng yếu, mỗi luật có `for`, `severity`, `summary`, `description`;
- kiểm dashboard là JSON hợp lệ, `uid` không trùng, mọi panel có `title`, mọi tham chiếu nguồn dữ liệu trỏ đúng uid đã provisioning; hai tệp Prometheus trỏ đúng ba cổng quản lý, không `honor_labels`.

Đổi tên metric trong code hoặc đổi tên giá trị nhãn mà quên sửa luật hay dashboard thì `./mvnw verify` đỏ. Thân scrape của lần chạy gần nhất nằm ở `mep-core/target/observability/scrape.txt` để đối chiếu bằng mắt. Test **không** thấy được phép đổi tên `job` → `exported_job` của Prometheus (xem trên).

## Thêm số liệu hay luật mới

1. Đặt metric ở code (nhãn hữu hạn, không `tenantId`/`userId`); chuỗi chỉ xuất hiện sau sự kiện thì đăng ký giá trị 0 lúc khởi động (như `JobRunner.register`) để `increase()` thấy.
2. Thêm luật vào `prometheus/alerts.yml` (`for`, `severity`, `summary`, `description` tiếng Việt có dấu) hoặc panel vào dashboard JSON; chạy `./mvnw -pl mep-core -am verify -DskipUTs "-Dit.test=ObservabilityAssetsIT" "-Dfailsafe.failIfNoSpecifiedTests=false" "-Dsurefire.failIfNoSpecifiedTests=false"` và `promtool check rules`.
3. Luật mới là luật bắt buộc thì thêm tên vào danh sách của `alertRulesAreCompleteAndKeepTheAgreedExpressions`.
