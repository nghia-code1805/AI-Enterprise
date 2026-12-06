# GĐ 0 · Nền tảng và dữ liệu chủ

- **Trạng thái:** Chưa bắt đầu — khung code (11 module rỗng, 11 schema, ModularityTests) đã dựng ngày 2026-11-22.
- **Đặc tả:** [mục 13](../../spec/13-lo-trinh.md), [mục 3](../../spec/03-du-lieu-chu.md), [mục 9](../../spec/09-kien-truc.md), [mục 10](../../spec/10-phan-quyen.md), [mục 11](../../spec/11-so-du-dau-ky.md)
- **Module chạm tới:** platform (`plt`), masterdata (`md`), accounting (`acc`, chỉ hệ thống tài khoản)

## Phạm vi (theo lộ trình)

Hạ tầng: load balancer, 2 bản core-api, core-worker, PostgreSQL chính + bản sao chỉ đọc, integration-gateway. Tenant, phân quyền và phê duyệt, đánh số chứng từ, tham số pháp lý; danh mục và hệ thống tài khoản TT99.

## Việc chính

- [ ] Tenant + Row-Level Security, test cách ly tenant trong CI ([ADR 0004](../../adr/0004-multi-tenant-rls.md))
- [ ] Spring Security: JWT theo chuẩn OAuth2 resource server; `@PreAuthorize` ở tầng service
- [ ] Người dùng, vai trò, quyền, giao vai trò theo đơn vị (`plt.app_user, role, permission, role_permission, user_role`); quyền nhạy cảm tách riêng
- [ ] Luồng phê duyệt cấu hình được (`plt.approval_flow, approval_step`); chặn cứng "tự lập tự duyệt"; cảnh báo cặp tách nhiệm xung đột
- [ ] Đánh số chứng từ khi duyệt, theo tenant + loại + năm (`plt.doc_sequence`, khóa dòng)
- [ ] Nhật ký thay đổi không xóa được (`plt.audit_log`)
- [ ] Tham số pháp lý có ngày hiệu lực + nạp số liệu 2026 ([ADR 0006](../../adr/0006-tham-so-phap-ly-co-ngay-hieu-luc.md), [mục 8](../../spec/08-nhan-su-luong.md))
- [ ] Bảng `plt.outbox_event` và khung worker lấy sự kiện `FOR UPDATE SKIP LOCKED` ([ADR 0002](../../adr/0002-outbox-trong-postgresql.md))
- [ ] Dữ liệu chủ: tổ chức, khách hàng, nhà cung cấp, liên kết bù trừ, mặt hàng (nhóm hạch toán), đơn vị tính, kho, vị trí
- [ ] Hệ thống tài khoản TT99 (71 TK cấp 1) + tài khoản chi tiết của tenant (`acc.account`)
- [ ] Nhập danh mục qua `plt.import_batch` (mẫu Excel, vùng tạm, file lỗi theo dòng)
- [ ] Đăng nhập hai lớp cho vai trò duyệt tiền, khóa kỳ, quản trị
- [ ] Hạ tầng staging + rolling deploy

## Việc chuyển từ M7 (frontend)

Việc review cuối M7 đã hoãn có chủ ý, theo lúc cần làm (đánh dấu khi xong, không phải checklist của cổng):

- Khi có **endpoint danh sách hay chứng từ đầu tiên**: test kiểu cho bản chép `PageResult`/`DocumentStatus` (khẳng định kiểu sinh ra gán được cho bản chép, hoặc bỏ bản chép); hàm phân trang số học; `putWithETag`/`patchWithETag`/`postWithETag` ở `ApiClient`; thân `204` (null); trang rỗng sau khi xóa hết bản ghi của trang cuối; chuyển trạng thái chứng từ có cần `If-Match` không; `required` trên thân request của kiểu sinh; `StringSchema` (kiểu `decimal`) cho DTO tiền.
- Khi có **trường `LocalDate` đầu tiên**: `viDate` mới xử lý `Instant`/`OffsetDateTime`, thêm ca ngày không giờ.
- Khi có **xuất file đầu tiên**: thân lỗi dạng blob (đọc `problem+json` từ `Blob` để ra đúng `ApiError`).
- **Gói a11y và tra cứu**: `mep-money` đang `display: block`; id `aria` của `mep-field-error`; `aria-label` của ô tra cứu; kịch bản e2e tra cứu ("gõ ab, bấm mục đầu trong 300 ms…"); watchdog và nút "Quay lại" ở màn `logoutFailed`; liên kết "bỏ qua tới nội dung" (skip link); đích của `retryLogin('/')`.
- Khi lõi trả **tên tenant** ở `/api/me`: shell hiện tên thay cho mã.
- **Quyết định giấy phép PrimeNG/PrimeUI** trước khi phát hành thật (hiện e2e chạy với khóa tùy chọn qua môi trường, `MEP_E2E_PRIME_LICENSE_KEY`).
- **Lần chạy đầu của job CI `web-e2e` trên ubuntu** (mới chạy ở máy Windows dev): theo dõi thời gian, RAM VM Docker và artifact.

## Cổng kiểm tra

- [ ] Tạo doanh nghiệp thuê mới, nạp đủ danh mục mẫu
- [ ] Triển khai lại không làm gián đoạn người dùng

## Bộ số liệu mẫu để qua cổng

Chưa có. Đặt file (danh mục mẫu, kịch bản kiểm tra) vào `docs/phases/gd0/data/` và liệt kê ở đây.

## Nhật ký

| Ngày | Việc đã làm | Ghi chú |
|---|---|---|
| 2026-11-22 | Dựng khung code và tài liệu | Spring Boot 4.1.3, Spring Modulith 2.1.3 |
