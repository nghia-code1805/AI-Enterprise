# MEP – Hệ thống quản trị doanh nghiệp sản xuất

ERP cho doanh nghiệp sản xuất rời rạc (MTS + MTO), bán dạng SaaS multi-tenant, kế toán theo Thông tư 99/2025/TT-BTC. Chín phân hệ nghiệp vụ — Bán hàng, Mua hàng, Kho, Kế hoạch & Sản xuất, Chất lượng, Nhân sự – Tiền lương, Kế toán, Tài chính, Báo cáo — dùng chung một lớp dữ liệu chủ và một sổ cái: mọi phiếu kho, lệnh sản xuất, hóa đơn, bảng lương tự sinh bút toán.

> **Trạng thái:** khung dự án (tài liệu + Maven multi-module build được). Nghiệp vụ bắt đầu từ [GĐ 0](docs/phases/gd0/README.md).

## Kiến trúc tóm tắt

- **mep-core:** modular monolith (Spring Boot 4.1.3, Spring Modulith 2.1.3, Java 21), một JAR chạy hai vai trò: `api` (REST, 2 bản) và `worker` (hạch toán từ outbox, MRP, giá thành, lương, job cuối kỳ).
- **mep-integration:** gateway tới hóa đơn điện tử, ngân hàng, BHXH, máy chấm công.
- **PostgreSQL:** một database chính, mỗi module một schema, Flyway migration; bản sao chỉ đọc cho báo cáo.
- Ranh giới module được kiểm tra tự động (`ModularityTests`) — vi phạm là hỏng build.

Chi tiết: [docs/spec/09-kien-truc.md](docs/spec/09-kien-truc.md).

## Cấu trúc repo

```text
.
├── CLAUDE.md                 quy tắc làm việc (đọc trước khi code)
├── .claude/                  bộ công cụ Claude Code: skills, agents, commands, rules, hooks — xem .claude/README.md
├── docs/                     đặc tả, ADR, thuật ngữ, giai đoạn — xem docs/README.md
├── mep-core/                 lõi: vn.mep.{platform, masterdata, sales, purchasing, inventory,
│                             manufacturing, quality, hr, accounting, finance, reporting}
├── mep-integration/          integration-gateway
├── mep-contracts/            DTO dùng chung lõi ↔ gateway
├── mep-web/                  frontend Angular 22 (npm, Node 24) — xem mep-web/README.md
├── docker-compose.yml        PostgreSQL và Keycloak cho dev
└── Mô hình hệ thống doanh nghiệp sản xuất (MEP).docx   đặc tả gốc
```

## Bắt đầu

Cần: JDK 21, Docker. Maven không bắt buộc (dùng wrapper `mvnw`).

```powershell
# 1. Trỏ JAVA_HOME tới JDK 21
$env:JAVA_HOME = 'C:\Program Files\Java\jdk-21.0.12.1'; $env:Path = "$env:JAVA_HOME\bin;$env:Path"

# 2. Build và chạy toàn bộ test (cần Docker cho test migration)
.\mvnw.cmd -B verify

# 3. Chạy PostgreSQL + Keycloak dev (cổng 55432 và 8280) và core-api
docker compose up -d
java -jar mep-core/target/mep-core-0.1.0-SNAPSHOT.jar
# → http://localhost:8182/actuator/health/readiness (cổng quản lý, không cần token; cổng ứng dụng 8180 không có actuator)
# Muốn đăng nhập thử bằng người dùng mẫu (sales.a…) thì thêm --spring.profiles.active=api,dev;
# lấy token và gọi /api/me: xem bảng Lệnh trong CLAUDE.md

# core-worker (cổng 8181, quản lý 8183) và gateway (cổng 8190, quản lý 8191; ở máy dev cần profile dev vì secret dev)
java -jar mep-core/target/mep-core-0.1.0-SNAPSHOT.jar --spring.profiles.active=worker
java -jar mep-integration/target/mep-integration-0.1.0-SNAPSHOT.jar --spring.profiles.active=dev
```

Trên Linux/macOS dùng `./mvnw` và `export JAVA_HOME=…`.

Giao diện (cần Node 24 theo `mep-web/.nvmrc`; lõi chạy `api,dev` và Keycloak như trên): trong `mep-web/` chạy `npm ci` rồi `npm start`, mở `http://localhost:4200`. Chi tiết: [mep-web/README.md](mep-web/README.md).

## Tài liệu

| Tài liệu | Nội dung |
|---|---|
| [docs/README.md](docs/README.md) | Mục lục đặc tả 14 mục, ADR, giai đoạn |
| [CLAUDE.md](CLAUDE.md) | Lệnh, quy tắc module, quy tắc nghiệp vụ bắt buộc, bẫy đã biết |
| [.claude/README.md](.claude/README.md) | Bộ công cụ Claude Code: lệnh `/verify`, `/review-mep`…, skills, agents, hooks |
| [docs/thuat-ngu.md](docs/thuat-ngu.md) | Thuật ngữ Việt ↔ tên trong code, mã sự kiện hạch toán |
| [docs/spec/13-lo-trinh.md](docs/spec/13-lo-trinh.md) | Lộ trình 6 giai đoạn, 5 cổng kiểm tra |
