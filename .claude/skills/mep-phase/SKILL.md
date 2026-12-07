---
name: mep-phase
description: Ghi tiến độ giai đoạn MEP trong docs/phases/<base|gdN>/README.md — đánh dấu việc chính và cổng kiểm tra đã xong (chỉ khi đã kiểm chứng), thêm dòng nhật ký, cập nhật trạng thái giai đoạn, liệt kê bộ số liệu mẫu để qua cổng. Dùng sau khi hoàn thành hoặc làm dở một việc nghiệp vụ, khi người dùng nói "ghi nhật ký", "cập nhật tiến độ", "đánh dấu xong", "chốt giai đoạn", "qua cổng GĐ…", hoặc ở bước cuối của skill mep-feature. Chỉ xem tình hình mà không ghi → dùng /phase-status.
argument-hint: "<việc đã làm> [base|gdN]"
---

# Ghi tiến độ giai đoạn

Mỗi giai đoạn có `docs/phases/<base|gdN>/README.md` (`base` là nền tảng kỹ thuật làm trước GĐ 0) gồm: Trạng thái, Phạm vi, Việc chính (checklist), Cổng kiểm tra (checklist), Bộ số liệu mẫu, Nhật ký. Lộ trình và cổng: mục 13. `base` không có mốc trong mục 13 (lộ trình đặc tả), nên bước đối chiếu mục 13 chỉ áp cho `gdN`; trạng thái của base ghi dạng `Đang làm — Mx` (Mx là mốc đang làm).

## Các bước

1. Xác định giai đoạn và mục checklist khớp với việc vừa làm (`$ARGUMENTS`). Không khớp mục nào → chỉ ghi Nhật ký.
2. **Đánh dấu `- [x]`** chỉ khi: code + test đã có, test liên quan đã chạy và qua (nêu lệnh đã chạy). Làm một phần, hoặc test bị bỏ qua vì thiếu Docker → **không** đánh dấu; ghi Nhật ký phần đã làm và phần còn thiếu.
3. **Thêm dòng Nhật ký** cuối bảng: `| YYYY-MM-DD | <việc đã làm, ngắn> | <ghi chú: ADR mới, quyết định, việc còn lại, test bị bỏ qua> |`.
4. **Cập nhật dòng Trạng thái** khi đổi: `Chưa bắt đầu` → `Đang làm (từ YYYY-MM-DD)` → `Đã qua cổng ngày YYYY-MM-DD`. Riêng `base` ghi `Đang làm — Mx (M1–M(x-1) xong)` theo mốc đang làm (ví dụ `Đang làm — M8 (M1–M7 xong)`), xong hết thì `Xong — GĐ 0 có thể bắt đầu`.
5. **Cổng kiểm tra:** chỉ đánh dấu khi đã chạy kịch bản cổng với bộ số liệu mẫu đặt ở `docs/phases/<base|gdN>/data/` và kết quả khớp số tính tay; liệt kê các file đó trong mục "Bộ số liệu mẫu để qua cổng". Thiếu bộ số liệu → nói với người dùng, không đánh dấu.
6. Sửa phạm vi/việc chính của giai đoạn (thêm, bỏ việc) là thay đổi kế hoạch: hỏi người dùng; nếu lệch mục 13 thì sửa cả đặc tả (skill `mep-spec-sync`).

## Nguyên tắc

- Không bắt đầu giai đoạn sau khi giai đoạn trước chưa qua cổng, trừ khi người dùng đồng ý; ghi điều đó vào Nhật ký của cả hai giai đoạn.
- Nhật ký ghi sự thật: đã làm gì, đã kiểm chứng thế nào. Không ghi "xong" cho việc chưa chạy test.
