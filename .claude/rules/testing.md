---
paths:
  - "mep-core/src/test/**"
  - "mep-integration/src/test/**"
  - "mep-contracts/src/test/**"
---

# Viết test

Agent `mep-test-engineer` làm theo các quy ước này.

## Loại test

| Loại | Khi nào | Cách |
|---|---|---|
| Unit | Logic thuần: tính tiền, công thức lương, chuyển trạng thái chứng từ | JUnit 5 + AssertJ, không Spring, không DB |
| Module | Một module với ranh giới thật | `@ApplicationModuleTest` (Spring Modulith); bean của module khác dùng mock |
| Tích hợp DB | RLS, khóa dòng, cấp số, trigger, migration, truy vấn native | `@SpringBootTest` + Testcontainers PostgreSQL 17 (`@ServiceConnection`, `disabledWithoutDocker = true` như `SchemaMigrationIT`), tên lớp `*IT` |
| Kiến trúc | Ranh giới module | `ModularityTests` — chỉ sửa danh sách module khi có ADR thêm module |

Không mock database cho test RLS, khóa dòng hay trigger: hành vi đó chỉ có ở PostgreSQL thật.

## Test bắt buộc theo loại thay đổi

- Bảng có `tenant_id`: phiên tenant B không đọc, không ghi được dữ liệu tenant A (cả truy vấn viết tay).
- Chứng từ: đi đúng vòng đời; người lập không tự duyệt được; số chứng từ chỉ cấp khi duyệt, không trùng khi hai người duyệt đồng thời; đã ghi sổ thì không sửa/xóa, chỉ đảo.
- Sự kiện hạch toán: bút toán đúng tài khoản theo mục 6, tổng Nợ = tổng Có; kỳ đã khóa hoặc thiếu quy tắc → sự kiện chuyển trạng thái lỗi; một sự kiện xử lý hai lần không sinh hai bút toán.
- Tham số pháp lý: tra theo ngày, ca chuyển giao giữa hai mức.
- Quyền: thiếu quyền → bị từ chối ở tầng service.

## Quy ước

- Đặt tên theo plugin chạy test: test cần Docker/Testcontainers đặt tên `*IT` (maven-failsafe-plugin, chạy ở `verify`); unit, module, kiến trúc đặt tên `*Test` / `*Tests` (maven-surefire-plugin). Failsafe hiện chỉ khai báo ở `mep-core`: module khác muốn có `*IT` phải khai báo thêm `maven-failsafe-plugin`, nếu không test không chạy.
- Báo cáo coverage JaCoCo: `target/site/jacoco` (unit) và `target/site/jacoco-it` (tích hợp) của từng module. Bỏ qua unit: `-DskipUTs`; bỏ qua IT: `-DskipITs`; bỏ qua cả hai: `-DskipTests`.
- So sánh `BigDecimal` bằng `isEqualByComparingTo`, không `isEqualTo`.
- Tên phương thức test tiếng Anh mô tả hành vi (như `ModularityTests`); Javadoc/comment tiếng Việt, dẫn mục đặc tả khi test một quy tắc nghiệp vụ.
- Dữ liệu mẫu theo doanh nghiệp mẫu của đặc tả: ghế G01 (khung gỗ, ốc vít, sơn, thùng carton; 5 công đoạn), lệnh LSX-0001 (mục 7), ví dụ lương 20 triệu (mục 8). Bộ số liệu dùng để qua cổng giai đoạn đặt ở `docs/phases/<base|gdN>/data/`.
- Inject `Clock` cố định thay vì phụ thuộc ngày chạy test.
- Không có Docker thì test Testcontainers tự bỏ qua — khi báo kết quả phải nói rõ test nào đã bị bỏ qua.
