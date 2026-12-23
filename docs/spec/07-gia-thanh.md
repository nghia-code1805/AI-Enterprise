# 7. Tính giá thành sản xuất

Giá thành tính theo lệnh sản xuất: NVL và nhân công trực tiếp gắn thẳng vào lệnh, chi phí sản xuất chung tập hợp theo phân xưởng rồi phân bổ, và cuối kỳ chạy theo một thứ tự cố định.

| Khoản mục | Tập hợp từ | Cách gán vào lệnh |
|---|---|---|
| NVL trực tiếp (621) | Phiếu xuất NVL có mã lệnh | Trực tiếp |
| Nhân công trực tiếp (622) | Bảng lương và bảo hiểm phần doanh nghiệp | Lương khoán: theo báo cáo công đoạn của lệnh; lương thời gian: phân bổ theo giờ công báo cáo |
| Sản xuất chung (627) | Khấu hao máy xưởng, điện, lương quản lý xưởng, CCDC | Phân bổ theo tiêu thức chọn cho từng phân xưởng: giờ máy, giờ công hoặc chi phí NVL |

Công thức giá thành đơn vị của một lệnh:

```math
Z_{\text{đơn vị}} = \frac{D_{\text{đầu kỳ}} + C_{621} + C_{622} + C_{627} - D_{\text{cuối kỳ}} - P_{\text{thu hồi}}}{Q_{\text{nhập kho}}}
```

D là chi phí dở dang, P là giá trị phế liệu thu hồi, Q là số sản phẩm đạt nhập kho. Dở dang cuối kỳ mặc định đánh giá theo NVL trực tiếp; doanh nghiệp có thể chuyển sang sản lượng tương đương.

**Ví dụ minh họa:** lệnh LSX-0001 làm 500 ghế G01, NVL 60 triệu, nhân công 15 triệu, sản xuất chung phân bổ 10 triệu, dở dang cuối kỳ 5 triệu → tổng giá thành 80 triệu, tức 160.000 đ/ghế.

## Thứ tự chạy cuối kỳ (sai thứ tự là sai giá vốn)

1. Tính đơn giá xuất NVL (bình quân cuối kỳ, bình quân di động hoặc FIFO, theo cấu hình) và cập nhật giá cho phiếu xuất.
2. Lấy chi phí 622 từ bảng lương đã duyệt.
3. Phân bổ 627 cho các lệnh.
4. Tính giá thành theo cấp BOM từ dưới lên: bán thành phẩm trước, sản phẩm sau, vì giá bán thành phẩm là giá NVL của cấp trên.
5. Điều chỉnh giá nhập kho sản phẩm từ tạm tính sang thực tế.
6. Tính giá bình quân sản phẩm và giá vốn 632 cho hàng đã bán trong kỳ.
7. Đối chiếu: số dư 152, 154, 155 trên sổ cái phải bằng giá trị tồn trên sổ kho, rồi mới khóa kỳ.

Về kỹ thuật, các bước chạy trong một chứng từ giá thành mỗi tháng: hệ thống tính, bản nháp tính lại được nhiều lần cho cùng kỳ (thay kết quả cũ), ghi vào `acc.cost_sheet` và chỉ sinh bút toán khi chứng từ được duyệt đủ cấp (lần chốt).
