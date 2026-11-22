# GĐ 4 · Nhân sự – tiền lương

- **Trạng thái:** Chưa bắt đầu (chờ qua cổng GĐ 3)
- **Đặc tả:** [mục 13](../../spec/13-lo-trinh.md), [mục 4.4](../../spec/04-quy-trinh.md), [mục 8](../../spec/08-nhan-su-luong.md)
- **Module chạm tới:** hr (`hr`), finance (FIN-SAL), integration-gateway (BHXH, ngân hàng, máy chấm công)

## Phạm vi (theo lộ trình)

Hồ sơ, hợp đồng, ca, chấm công, nghỉ phép, tăng ca, lương thời gian và lương khoán. Bảo hiểm, thuế TNCN theo tham số có ngày hiệu lực; hạch toán 334, 338.

## Việc chính

- [ ] Hồ sơ, hợp đồng, người phụ thuộc, tài khoản nhận lương
- [ ] Ca, chấm công, nghỉ phép, tăng ca (150% / 200% / 300%; phần trả cao hơn không chịu thuế)
- [ ] Khoản lương có công thức (`hr.pay_component`), tính theo thứ tự phụ thuộc; lương thời gian + lương khoán từ báo cáo công đoạn
- [ ] Bảo hiểm 10,5% / 21,5%, KPCĐ 2%, trần 20 lần mức tham chiếu; thuế TNCN 5 bậc, giảm trừ 15,5 / 6,2 tr — tất cả đọc từ `plt.legal_param`
- [ ] `hr.payslip` lưu bản chụp tham số đã dùng
- [ ] Sự kiện HR-PAY, HR-INS; chi lương FIN-SAL; 622 chi tiết theo lệnh cho giá thành
- [ ] Nhập dữ liệu nhân sự đầu kỳ, kể cả thu nhập và thuế TNCN lũy kế nếu chuyển giữa năm

## Cổng kiểm tra

- [ ] Bảng lương mẫu khớp tính tay — ví dụ đặc tả: lương 20 tr, không NPT → bảo hiểm 2,1 tr, thuế 120.000 đ, thực nhận 17,78 tr; doanh nghiệp chi thêm 4,3 tr bảo hiểm + 0,4 tr KPCĐ
- [ ] Lương khoán và giá thành dùng chung số liệu công đoạn

## Bộ số liệu mẫu để qua cổng

Chưa có. Đặt bảng lương mẫu tính tay vào `docs/phases/gd4/data/`.

## Nhật ký

| Ngày | Việc đã làm | Ghi chú |
|---|---|---|
