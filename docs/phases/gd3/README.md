# GĐ 3 · Sản xuất và giá thành

- **Trạng thái:** Chưa bắt đầu (GĐ 2 đã qua cổng ngày 2026-12-23)
- **Đặc tả:** [mục 13](../../spec/13-lo-trinh.md), [mục 4.3](../../spec/04-quy-trinh.md), [mục 7](../../spec/07-gia-thanh.md)
- **Module chạm tới:** manufacturing (`mfg`), quality (`qms`), accounting (giá thành, `acc.cost_sheet`)

## Phạm vi (theo lộ trình)

BOM nhiều cấp, routing, MPS, MRP, lệnh sản xuất, cấp phát NVL, báo cáo công đoạn, kiểm tra chất lượng. Tập hợp 621, 622, 627 theo lệnh, phân bổ, đánh giá dở dang, tính giá thành.

## Việc chính

- [ ] BOM nhiều cấp có phiên bản và ngày hiệu lực, tỷ lệ hao hụt; routing có thời gian chuẩn, đơn giá khoán công đoạn
- [ ] MPS gộp dự báo + đơn hàng; MRP nổ BOM, trừ tồn và hàng đang về → đề nghị mua + lệnh dự kiến
- [ ] Lệnh sản xuất; xuất NVL theo định mức (xuất vượt phải duyệt) → MFG-ISS; nhập kho sản phẩm giá tạm tính → MFG-RCV
- [ ] Báo cáo công đoạn: giờ máy, giờ công, số đạt, số hỏng, người làm (dùng chung cho lương khoán GĐ 4)
- [ ] Chất lượng: tiêu chuẩn kiểm tra, IQC/IPQC/QC thành phẩm, NCR
- [ ] Giá thành theo lệnh, chạy đúng thứ tự 7 bước của [mục 7](../../spec/07-gia-thanh.md); mỗi bước là job chạy lại được; MFG-CLOSE chỉ sinh bút toán ở lần chốt
- [ ] Nhập lệnh đang làm và chi phí dở dang đầu kỳ (= số dư 154)

## Cổng kiểm tra

- [ ] Giá thành lệnh mẫu (ghế G01) khớp bảng tính tay — ví dụ đặc tả: LSX-0001, 500 ghế, NVL 60 tr, nhân công 15 tr, SXC 10 tr, dở dang cuối kỳ 5 tr → 160.000 đ/ghế

## Bộ số liệu mẫu để qua cổng

Chưa có. Đặt BOM/routing ghế G01 và bảng tính tay vào `docs/phases/gd3/data/`.

## Nhật ký

| Ngày | Việc đã làm | Ghi chú |
|---|---|---|
