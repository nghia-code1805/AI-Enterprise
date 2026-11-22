# Làm việc với Claude trong repo MEP

File này bổ sung cho `CLAUDE.md` ở thư mục gốc — Claude Code nạp cả hai mỗi phiên. Quy tắc dự án chỉ ghi ở file gốc; ở đây là cách làm việc và các điểm còn mở. Cấu trúc thư mục `.claude/`: `.claude/README.md`.

## Cách làm việc

- Việc nghiệp vụ (một mục trong checklist GĐ, chứng từ, bảng, API) → skill `mep-feature`. Tra cứu đặc tả → `/spec`. Xem tiến độ → `/phase-status`.
- Kiểm chứng trước khi báo xong: `/verify` (hoặc `/modularity` khi chỉ đổi ranh giới module). Báo đúng kết quả, kể cả test bị bỏ qua vì không có Docker.
- Review theo quy tắc dự án trước khi commit: `/review-mep`.
- Gặp chỗ đặc tả chưa nói, hoặc một điểm trong bảng dưới → hỏi người dùng hoặc đề xuất ADR (skill `mep-adr`); không tự quyết ngầm trong code.

## Hook đang bật (`.claude/settings.json`)

- **Đầu phiên:** nhánh git, JDK của `JAVA_HOME`, giai đoạn đang làm và việc kế tiếp.
- **Sau mỗi lần ghi file:** soát quy ước (ranh giới module, migration, BigDecimal, tham số pháp lý, `@Profile`, tenant lấy từ request…). Thông báo "vi phạm quy tắc bắt buộc" thì sửa ngay; "dấu hiệu cần tự kiểm tra" thì xét, là dương tính giả thì bỏ qua.
- **Trước khi sửa migration đã lên `main`:** hỏi lại người dùng.

## Điểm chưa chốt

Chốt điểm nào thì viết ADR và xóa dòng đó khỏi bảng này.

| Điểm | Chốt khi | Ghi chú |
|---|---|---|
| Kiểu khóa chính, kiểu `tenant_id` | Bảng `plt` đầu tiên (GĐ 0) | Khung migration đang đề xuất `uuid` (dễ chuyển tenant sang database riêng — ADR 0004) |
| Biến phiên RLS và cách đặt trong transaction | Tenant + RLS (GĐ 0) | ADR 0004 ghi "ví dụ `app.tenant_id`" |
| Chế độ làm tròn `BigDecimal` | Lần đầu có phép chia, tính thuế | Gom vào một chỗ dùng chung |
| Định dạng số chứng từ | `plt.doc_sequence` (GĐ 0) | Theo tenant + loại + năm |
| Ai đặt trạng thái `POSTED` cho chứng từ nghiệp vụ | Bộ hạch toán (GĐ 1) | accounting không được sửa dữ liệu nghiệp vụ; module nghiệp vụ không được phụ thuộc accounting |
| sales đọc dư nợ để kiểm tra hạn mức công nợ | GĐ 2 | Checklist GĐ 2 đã ghi "Quyết định cần chốt"; mẫu đảo phụ thuộc trong skill `mep-module-boundary` |
| Scale ngoại tệ và tỷ giá | Lần đầu có ngoại tệ (ACC-FX) | Đặc tả mới chốt VND scale 0; đơn giá, số lượng scale 4 |
| Phiên bản Angular, thư viện UI | Khởi tạo `mep-web` | Quy ước đã có ở `mep-web/README.md` |

## Bộ công cụ Claude (harness)

**Mục tiêu:** mỗi việc của MEP đi hết đặc tả → thiết kế → code → test → review → ghi tiến độ mà không phá quy tắc dự án.

**Kích hoạt:** việc triển khai nghiệp vụ dùng skill `mep-feature`; skill này gọi các skill và agent còn lại khi cần. Câu hỏi đơn giản thì trả lời trực tiếp.

**Lịch sử thay đổi:**

| Ngày | Thay đổi | Đối tượng | Lý do |
|---|---|---|---|
| 2026-11-22 | Khởi tạo `.claude/`: CLAUDE.md, settings, 9 rules, 8 skills, 5 agents, 6 commands, 3 hooks | toàn bộ | Dựng bộ công cụ trước khi bắt đầu GĐ 0 |
| 2026-11-22 | Hook `session-context` nhận giai đoạn `base` (đứng trước `gd0`); `/phase-status` và skill `mep-phase` nhận `base`. `check-conventions` chỉ còn báo sớm, chốt chặn là `ArchitectureRulesTest`, NullAway, Spotless và enforcer trong build (ADR 0009); `rules/java-backend.md`, `rules/testing.md`, agent `mep-test-engineer` cập nhật theo | hook, commands, skills, rules, agents | Xong M1 của base: rào chắn chất lượng chuyển từ hook sang build, hai nơi không được mâu thuẫn |
