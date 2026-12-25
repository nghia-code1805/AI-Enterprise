# Staging cục bộ và triển khai cuốn chiếu

[ADR 0031](../../docs/adr/0031-staging-va-trien-khai-cuon-chieu.md). Project compose riêng `mep-staging`, cổng gốc 18000 (đổi bằng `STAGING_BASE_PORT`), mọi cổng bind `127.0.0.1`; không bao giờ đụng project dev `mep`. Cấu hình ứng dụng là cấu hình DEV: chỉ để thử cơ chế.

```bash
bash infra/staging/staging.sh build            # dựng JAR và hai ảnh :staging (MEP_STAGING_SKIP_PACKAGE=1 dùng JAR có sẵn)
bash infra/staging/staging.sh up               # postgres, keycloak, core-api-1/2, core-worker, gateway, nginx
bash infra/staging/staging.sh status
bash infra/staging/staging.sh build roll1      # ảnh thẻ mới
bash infra/staging/rolling-deploy.sh roll1     # cuốn chiếu từng node, rút khỏi nginx trước khi dừng
bash infra/staging/rolling-scenario.sh roll2   # tải liên tục + cuốn chiếu + đếm lỗi (cổng "không gián đoạn")
bash infra/staging/staging.sh down             # down -v CHỈ project mep-staging
```

Báo cáo đọc từ một bản sao PostgreSQL thật (streaming replication, `compose.replica.yml`): project riêng `mep-replica`, cùng cổng gốc nên đừng chạy cùng lúc với staging; khoảng 2 phút rưỡi, tự dọn khi thoát. Chạy lại khi đổi pool đọc, `ReportingQueries` hoặc nâng bản PostgreSQL.

```bash
bash infra/staging/replica-scenario.sh staging # thẻ ảnh mep-core
```

| Dịch vụ | Địa chỉ |
|---|---|
| API qua nginx | `http://localhost:18180` |
| Keycloak | `http://localhost:18280` (dev: `admin`/`admin`; người dùng mẫu như dev) |
| PostgreSQL | `localhost:18432` |

Cổng quản lý (health, Prometheus) của ứng dụng không publish và không đi qua nginx; xem health bằng `staging.sh status`. Log truy cập nginx ghi node phục vụ: `docker compose -p mep-staging -f infra/staging/compose.staging.yml logs nginx`.

Chạy trên Git Bash (Windows) hoặc Linux; cần Docker, `curl`. Bước `build` cần JDK 21 (CLAUDE.md, mục Lệnh).
