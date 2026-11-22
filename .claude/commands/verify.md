---
description: Build và chạy toàn bộ test MEP bằng Maven wrapper (JDK 21), rồi tóm tắt kết quả theo nguyên nhân
argument-hint: "[core|integration|contracts] [tham số Maven thêm]"
allowed-tools: Bash(./mvnw *), Bash(sh ./mvnw *), PowerShell(.\mvnw.cmd *), Bash(docker info*), Read, Grep, Glob
---

Chạy build + test của MEP và báo cáo trung thực. Tham số: `$ARGUMENTS`.

1. **JDK:** build cần JDK 21. Nếu `JAVA_HOME` chưa trỏ JDK 21 (hook đầu phiên đã báo), đặt lại theo mục Lệnh trong `CLAUDE.md` trước khi chạy.
2. **Docker:** chạy `docker info` để biết test Testcontainers (`SchemaMigrationIT` và test tích hợp DB) có chạy được không.
3. **Lệnh:**
   - Không tham số: `./mvnw -B verify`
   - `core` / `integration` / `contracts`: `./mvnw -B -pl mep-<tên> -am verify`
   - Tham số Maven còn lại nối thêm vào cuối lệnh.
   - Đang ở PowerShell thì dùng `.\mvnw.cmd` với cùng tham số.
4. **Báo cáo** (tiếng Việt, ngắn):
   - Kết quả: THÀNH CÔNG / THẤT BẠI, thời gian chạy.
   - Số test chạy / hỏng / lỗi / bỏ qua theo module (đọc `target/surefire-reports` và `target/failsafe-reports` nếu output bị cắt; test `*IT` nằm ở failsafe).
   - Test bị bỏ qua vì không có Docker: liệt kê, ghi rõ "chưa kiểm chứng".
   - Mỗi lỗi: test hoặc bước nào, thông điệp chính, nguyên nhân khả dĩ, file:dòng cần sửa.
     - `ModularityTests` hỏng → giải thích vi phạm theo bảng trong skill `mep-module-boundary`.
     - Lỗi Flyway → chỉ ra migration và câu lệnh lỗi.
     - `Unrecognized option: --add-exports` hoặc "Could not create the Java Virtual Machine" (từ `.mvn/jvm.config`) → `JAVA_HOME` đang là JDK 8; enforcer (`[21,)`) chỉ bắt JDK 9–20, báo cần JDK 21.
5. Không tự sửa code trong lệnh này. Đề xuất bước sửa và hỏi người dùng có làm tiếp không.
