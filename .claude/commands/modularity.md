---
description: Chỉ chạy ModularityTests (ranh giới module Spring Modulith) và giải thích vi phạm nếu có
allowed-tools: Bash(./mvnw *), Bash(sh ./mvnw *), PowerShell(.\mvnw.cmd *), Read, Grep, Glob
---

Kiểm tra nhanh ranh giới module của `mep-core`.

1. Chạy (JDK 21):
   `./mvnw -B -pl mep-core -am test "-Dtest=ModularityTests" "-Dsurefire.failIfNoSpecifiedTests=false"`
   (PowerShell: `.\mvnw.cmd` với cùng tham số.)
2. Qua: báo ngắn, kèm đường dẫn sơ đồ module `mep-core/target/spring-modulith-docs/` (PlantUML) để người dùng xem phụ thuộc hiện tại.
3. Hỏng: với từng vi phạm, nêu
   - module nguồn → module/kiểu đích, file:dòng đang dùng;
   - quy tắc bị phá (CLAUDE.md "Quy tắc module" / `package-info.java` nào);
   - cách sửa theo bảng "Đọc lỗi ModularityTests" trong skill `mep-module-boundary` (đưa kiểu ra API, đảo phụ thuộc + ADR, sửa chiều phụ thuộc).
4. Không nới `allowedDependencies` chỉ để test qua. Không sửa code khi chưa hỏi người dùng.
