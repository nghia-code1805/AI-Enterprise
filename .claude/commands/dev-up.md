---
description: Bật môi trường dev — PostgreSQL và Keycloak (docker compose, cổng 55432 và 8280) và tùy chọn core-api/core-worker/gateway, rồi kiểm tra health
argument-hint: "[db|api|worker|gateway|all]  (mặc định: db)"
allowed-tools: Bash(docker info*), Bash(docker compose ps*), Bash(docker compose up -d*), Bash(docker compose logs*), Bash(./mvnw *), Bash(curl -s http://localhost:*), Read, Glob
---

Bật môi trường dev của MEP. Lựa chọn: `$ARGUMENTS` (trống = `db`).

1. `docker info` — Docker chưa chạy thì dừng, nhờ người dùng bật Docker Desktop.
2. `docker compose up -d` rồi chờ `docker compose ps` báo `postgres` ở trạng thái healthy (tối đa ~60 giây). PostgreSQL dev ở cổng **55432** (không phải 5432/5433 — máy này đã có PostgreSQL khác dùng các cổng đó). Keycloak dev ở cổng **8280**, mất thêm ~30–60 giây để nhập realm `mep`; sẵn sàng khi `curl -s http://localhost:8280/realms/mep/.well-known/openid-configuration` trả JSON. Volume dev cũ thiếu database `keycloak` hoặc role `mep_*` thì Keycloak/lõi không lên: xem mục Lệnh của `CLAUDE.md`, đừng tự chạy `down -v`.
3. Nếu cần chạy ứng dụng (`api`, `worker`, `gateway`, `all`):
   - Chưa có JAR trong `mep-core/target` / `mep-integration/target` thì build: `./mvnw -B -DskipTests package`.
   - Chạy bằng `"$JAVA_HOME/bin/java" -jar …` (không dùng `java` trên PATH — máy dev mặc định JDK 8), ở chế độ nền (`run_in_background`):
     - api (cổng 8180, chạy Flyway): `"$JAVA_HOME/bin/java" -jar mep-core/target/mep-core-0.1.0-SNAPSHOT.jar`; muốn gọi `/api/me` bằng người dùng mẫu thì thêm `--spring.profiles.active=api,dev` (quyền cấu hình sẵn ở `application-dev.yml`)
     - worker (cổng 8181): thêm `--spring.profiles.active=worker`; khởi động **sau** api để migration đã chạy xong.
     - gateway (cổng 8190): `"$JAVA_HOME/bin/java" -jar mep-integration/target/mep-integration-0.1.0-SNAPSHOT.jar --spring.profiles.active=dev` (thiếu `dev` thì `GatewayStartupGuard` từ chối secret dev)
   - Kiểm tra `curl -s http://localhost:<cổng quản lý>/actuator/health/readiness` cho từng tiến trình: api 8182, worker 8183, gateway 8191 (cổng quản lý, không cần token; cổng ứng dụng 8180/8181/8190 không có actuator).
4. Báo cáo: dịch vụ nào đang chạy, cổng, kết quả health; lỗi khởi động thì trích log liên quan.

Không chạy `docker compose down -v` (xóa dữ liệu dev) trừ khi người dùng yêu cầu rõ.
