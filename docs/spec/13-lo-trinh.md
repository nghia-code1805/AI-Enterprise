# 13. Lộ trình triển khai

![Lộ trình · 6 giai đoạn, 5 cổng kiểm tra](images/roadmap.png)

Kế toán đi trước vì mọi phân hệ sau đều cần sổ cái để kiểm chứng bút toán của mình; mỗi giai đoạn nên có thư mục `docs/` riêng ghi lại những gì đã làm và bộ số liệu mẫu dùng để qua cổng (trong repo: [`docs/phases/`](../phases/)).

## Nội dung hình (bản chữ)

**Có thể bán sau giai đoạn 2; sản xuất và tiền lương nối tiếp trên cùng sổ cái.** Mỗi giai đoạn chỉ bắt đầu khi giai đoạn trước qua cổng kiểm tra.

| Giai đoạn | Phạm vi | Cổng kiểm tra để sang giai đoạn sau |
|---|---|---|
| **GĐ 0 · Nền tảng và dữ liệu chủ** | Hạ tầng: load balancer, 2 bản core-api, core-worker, PostgreSQL chính + bản sao chỉ đọc, integration-gateway. Tenant, phân quyền và phê duyệt, đánh số chứng từ, tham số pháp lý; danh mục và hệ thống tài khoản TT99 | Tạo doanh nghiệp thuê mới, nạp đủ danh mục mẫu; triển khai lại không làm gián đoạn người dùng |
| **GĐ 1 · Lõi kế toán – tài chính** | Sổ cái, phiếu kế toán, công nợ theo hóa đơn, thu chi, ngân hàng, thuế GTGT, TSCĐ. Bộ hạch toán theo sự kiện, khóa kỳ, báo cáo tài chính theo TT99; nhập số dư đầu kỳ | Lập báo cáo tài chính một kỳ mẫu khớp số tính tay |
| **GĐ 2 · Mua – Bán – Kho** | Đơn mua, nhập kho, hóa đơn mua vào; đơn bán, xuất kho, hóa đơn điện tử, hàng trả lại. Tồn theo lô và vị trí, tính giá xuất kho, hạch toán tự động | **Cổng MVP:** chạy hết vòng bán và mua; tồn trên sổ kho bằng số dư TK 152, 155, 156 |
| **GĐ 3 · Sản xuất và giá thành** | BOM nhiều cấp, routing, MPS, MRP, lệnh sản xuất, cấp phát NVL, báo cáo công đoạn, kiểm tra chất lượng. Tập hợp 621, 622, 627 theo lệnh, phân bổ, đánh giá dở dang, tính giá thành | Giá thành lệnh mẫu (ghế G01) khớp bảng tính tay |
| **GĐ 4 · Nhân sự – tiền lương** | Hồ sơ, hợp đồng, ca, chấm công, nghỉ phép, tăng ca, lương thời gian và lương khoán. Bảo hiểm, thuế TNCN theo tham số có ngày hiệu lực; hạch toán 334, 338 | Bảng lương mẫu khớp tính tay; lương khoán và giá thành dùng chung số liệu công đoạn |
| **GĐ 5 · Mở rộng** | Bảo trì thiết bị, lập lịch chi tiết (APS), kho nâng cao, BI, ứng dụng di động cho xưởng. Tích hợp máy chấm công, ngân hàng, thiết bị xưởng; tách module tải nặng khi cần | — |
