# ADR 0031: Staging cục bộ và triển khai cuốn chiếu không gián đoạn

- **Trạng thái:** Đã chấp nhận
- **Ngày:** 2026-12-11
- **Liên quan:** [ADR 0019](0019-van-hanh-quan-sat-va-cong-quan-ly.md) (probe, tắt êm), [ADR 0014](0014-quy-uoc-rest-api.md) (`Idempotency-Key`), [docs/ops/trien-khai.md](../ops/trien-khai.md), [docs/phases/gd0/README.md](../phases/gd0/README.md) (cổng "Triển khai lại không làm gián đoạn người dùng")

## Bối cảnh

Cổng GĐ 0 đòi chứng minh triển khai lại không làm gián đoạn người dùng. Base (M6) đã có ảnh Docker, probe liveness/readiness và tắt êm, nhưng chưa có môi trường nhiều bản chạy sau một bộ cân bằng tải để thử. Không có hạ tầng cloud: môi trường duy nhất là máy dev này (Docker Compose).

## Quyết định

**1. Staging là Docker Compose project riêng `mep-staging`** (`infra/staging/compose.staging.yml`): PostgreSQL, Keycloak, **hai** `core-api`, một `core-worker`, một `integration-gateway`, và nginx đứng trước hai `core-api`. Cổng gốc 18000 (nginx 18180), mọi cổng bind `127.0.0.1`, không bao giờ chạm project `mep` (dữ liệu dev). Cấu hình ứng dụng vẫn là cấu hình dev (profile `dev`, bí mật dev): đây là staging để thử cơ chế, không phải môi trường thật.

**2. nginx là nơi quyết định node nào nhận tải.** Danh sách node ở `nginx/dynamic/upstream.conf`, do script ghi (đổi tên nguyên tử) rồi `nginx -s reload`: tiến trình cũ làm nốt request đang chạy (`worker_shutdown_timeout 60s`). Node đang cuốn chiếu bị **bỏ hẳn khỏi danh sách**, không đánh dấu `down` (nginx vẫn phân giải tên máy của node `down` lúc nạp cấu hình, nên node đã dừng làm reload lỗi). `proxy_next_upstream` chỉ gồm `error timeout http_502 http_503`, tối đa 2 lần, và **không** có `non_idempotent`: `POST` đã gửi tới một node thì không bị nginx gửi lại sang node khác, nên không nhân đôi ghi (vẫn có `Idempotency-Key` của ADR 0014 cho client tự thử lại).

**3. Trình tự `rolling-deploy.sh <thẻ>`**, mỗi node api (`core-api-1` trước vì nó chạy Flyway, rồi `core-api-2`): rút khỏi upstream và reload → chờ `DRAIN_SECONDS` (5) → `stop -t 45` (SIGTERM, Spring chờ request đang chạy tối đa 30 giây, ADR 0019) → tạo lại bằng ảnh mới → chờ HEALTHCHECK (readiness) khỏe → đưa lại vào upstream. Rồi `core-worker` và `integration-gateway`. Node mới không khỏe trong `HEALTH_TIMEOUT` thì hoàn tác node đó về ảnh cũ và thoát lỗi; node còn lại phục vụ suốt thời gian đó. Từ chối cuốn chiếu khi một node api đang không khỏe.

**4. Migration phải tương thích ngược trong lúc cuốn chiếu.** Bản cũ và bản mới chạy cạnh nhau trên cùng database, nên migration của bản mới không được làm gãy bản cũ: thêm trước, xóa ở lần sau (đã là quy ước Flyway của dự án). Script không kiểm điều này; kỷ luật nằm ở người viết migration và review.

**5. Kịch bản kiểm chứng `rolling-scenario.sh`**: tải liên tục qua nginx (3 luồng đọc `GET /api/me` và `GET /api/uoms`, một luồng ghi `POST /api/uoms` với `Idempotency-Key` mới mỗi lần, lỗi thì gửi lại đúng khóa một lần) trong lúc chạy `rolling-deploy.sh`; đạt khi 0 request đọc lỗi, 0 lần ghi mất sau thử lại, số bản ghi trong database bằng số lần ghi thành công và đủ tải (≥ 200 request đọc). Script cũng in số lần ghi phải thử lại ở lần đầu (kỳ vọng 0).

## Hệ quả

- **Kết quả đo ngày 2026-12-11** (hai lần chạy thẻ `roll1` rồi `roll2`; lần đầu sai ở script đo, xem dưới): lần đạt có 1.569 request đọc và 249 lần ghi qua nginx trong lúc thay hai node api, worker và gateway; 0 lỗi, 0 lần ghi phải thử lại, 249 bản ghi đúng 249 lần ghi thành công; nginx chia tải đều (1.815 và 1.816 request cho hai node) và không có request nào bị thử sang node khác.
- Lần chạy đầu báo 1.557 "lỗi" đọc: đó là lỗi của script đo (curl của Windows thoát mã 23 vì không ghi được `/dev/null` dù đã nhận 200, và script cộng thêm một dòng `000` cho mỗi lần thoát mã khác 0), không phải lỗi của hệ thống; đã sửa để dùng mã trạng thái do `%{http_code}` tự in.
- **Giới hạn phải nói thẳng, không chứng minh được ở quy mô này:**
  - một máy, tải khoảng 20 request/giây, không phải tải sản xuất; hai node api ở 512 MB;
  - cùng một mã nguồn dưới thẻ khác (`roll1`, `roll2`), nên **chưa kiểm migration thật** giữa hai phiên bản; điều 4 là quy ước, không phải bằng chứng;
  - `integration-gateway` và `core-worker` chỉ một bản: chúng ngừng trong lúc khởi động lại (job của worker xếp lại ở lần chạy sau, gateway chưa có người dùng cuối); không có cuốn chiếu cho hai dịch vụ này;
  - nginx và PostgreSQL là điểm lỗi đơn; không có TLS, không có phiên sticky (không cần: lõi không giữ phiên);
  - request đang chạy dài hơn 30 giây khi tắt êm sẽ bị cắt (ADR 0019).
- Thay hạ tầng thật (Kubernetes, load balancer đám mây) thì giữ nguyên bốn bước ở điều 3: readiness làm điều kiện nhận tải, rút khỏi cân bằng tải trước khi SIGTERM, `terminationGracePeriodSeconds` lớn hơn thời gian tắt êm, `maxUnavailable=0`; script này không dùng cho môi trường thật.
- `infra/staging/` có thêm script `staging.sh` (`build`, `up`, `status`, `down`) và `lib.sh`; thẻ ảnh đang chạy lưu ở `infra/staging/.deployed` (gitignore).
