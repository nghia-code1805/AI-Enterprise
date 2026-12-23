# Bộ số liệu mẫu của GĐ 2: vòng mua và vòng bán quý 1/2027

Bộ này dùng cho hai cổng của GĐ 2 ([README](../README.md)):

1. chạy hết vòng bán và vòng mua;
2. tồn trên sổ kho bằng số dư TK 152, 153, 155, 156, 157.

Test cổng `Gd2GateIT` (`mep-core`, lát 6 của [bản thiết kế](../thiet-ke.md)) làm đúng các nghiệp vụ dưới đây qua API: người lập và người duyệt khác nhau, hóa đơn điện tử qua bản giả lập, sự kiện hạch toán do worker xử lý. Sau đó test so từng dòng tồn, từng bút toán, từng khoản mở và màn đối chiếu với cột "Mong đợi".

Số mong đợi tính tay và đã kiểm lại bằng phép tính `Decimal` độc lập (làm tròn `HALF_UP` về đồng), không lấy từ chương trình. Chạy hai lần: phương pháp **bình quân di động** (mặc định, mục 4–6) và **FIFO** (mục 7, chỉ ghi chỗ khác).

Đơn vị: đồng (VND). "tr" là triệu đồng. Số lượng theo đơn vị cơ sở (cái, kg).

## 1. Giả định

- Một tenant mới, năm tài chính 2027, kỳ tháng 1–3 mở, không có số dư đầu kỳ, không có tồn đầu kỳ.
- Tham số pháp lý `vat.rate.standard` = 10 (`PERCENT`) hiệu lực từ 01/01/2000; mọi mặt hàng có loại thuế `STANDARD`.
- Quy tắc hạch toán mặc định của bản thiết kế mục 10 (nạp khi khởi tạo tenant).
- Luồng duyệt:

| Loại | Luồng |
|---|---|
| `PURCHASE_ORDER` | Dưới 100tr: Trưởng phòng mua. Từ 100tr: Trưởng phòng mua rồi Giám đốc |
| `SUPPLIER_INVOICE` | Kế toán trưởng; lệch giá vượt dung sai thêm một cấp (Kế toán trưởng khác người) |
| `STOCK_RECEIPT`, `STOCK_ISSUE`, `STOCK_TRANSFER` | Thủ kho |
| `SALES_ORDER` | Trưởng phòng kinh doanh |
| `SALES_ORDER_EXCEPTION` | Trưởng phòng kinh doanh rồi Giám đốc |
| `SALES_INVOICE`, `SALES_RETURN`, `QUOTATION` | Kế toán trưởng / Trưởng phòng kinh doanh / Trưởng phòng kinh doanh |
| `STOCK_COUNT` | Kế toán trưởng rồi Giám đốc |

- Dung sai giá hóa đơn mua `price_tolerance_percent` = 0; chiết khấu tối đa `max_discount_percent` = 0.

| Dữ liệu chủ | Mã | Thuộc tính |
|---|---|---|
| Đơn vị | `DV1` | Công ty (gốc) |
| Kho | `K-HN` | `STANDARD`, đơn vị `DV1` |
| Kho | `K-DL` | `CONSIGNMENT` (hàng gửi đại lý), đơn vị `DV1` |
| Mặt hàng | `HH01` Máy bơm | `MERCHANDISE` (TK 156), cái, theo dõi `NONE` |
| Mặt hàng | `NVL01` Thép tấm | `RAW_MATERIAL` (TK 152), kg, theo dõi `LOT` |
| Nhà cung cấp | `NCC1` | Thời hạn trả 30 ngày |
| Khách hàng | `KH1` | Hạn mức 100.000.000, thời hạn thu 30 ngày |
| Khách hàng | `KH2` | Hạn mức 50.000.000, thời hạn thu 15 ngày |
| Quỹ | `NH01` | `BANK`, TK 112 |

## 2. Nghiệp vụ

| # | Ngày | Chứng từ | Nội dung | Kiểm thêm |
|---|---|---|---|---|
| 1 | 02/01 | Phiếu kế toán | Góp vốn: Nợ 112 / Có 41111 500.000.000 | |
| 2 | 03/01 | `DNM` đề nghị mua | HH01 100 cái, NVL01 1.000 kg | Trưởng bộ phận duyệt |
| 3 | 04/01 | `DMH-1` đơn mua NCC1 | HH01 100 × 1.000.000 = 100tr; NVL01 1.000 × 20.000 = 20tr; thuế 12tr; tổng 132tr | Hai cấp duyệt vì tổng ≥ 100tr |
| 4 | 06/01 | `PNK-1` nhập mua (từ `DMH-1`) | HH01 60 cái; NVL01 lô `L1` 950 kg đạt, 50 kg không đạt (`rejected_quantity`) | NV mua lập; NV mua (người lập đơn) duyệt bị `MEP-PUR-SELF-RECEIPT`; Thủ kho duyệt được |
| 5 | 10/01 | `PNK-2` nhập mua (từ `DMH-1`) | HH01 40 cái | Phiếu thứ ba nhận thêm HH01 bị chặn (quá phần còn lại) |
| 6 | 12/01 | `HDMV-1` hóa đơn mua (số NCC 0000123) | Dòng của `PNK-1`: HH01 60 × 1.000.000; NVL01 950 × 20.000; thuế 7.900.000; tổng 86.900.000; hạn trả 11/02 | Lập hóa đơn lần hai cho cùng dòng nhập bị chặn |
| 7 | 15/01 | `BG-1` báo giá KH1 | HH01 30 × 1.500.000 | |
| 8 | 16/01 | `DBH-1` đơn bán KH1 (từ `BG-1`) | HH01 30 × 1.500.000 = 45tr; thuế 4,5tr; tổng 49,5tr | Mức dùng 0 + 49,5tr ≤ 100tr: luồng thường. Giữ 30, ATP còn 70 |
| 9 | 18/01 | `PXK-1` xuất bán (từ `DBH-1`) | HH01 30 cái | Nhả giữ hàng |
| 10 | 20/01 | `HDB-1` hóa đơn bán | 45tr + thuế 4,5tr = 49,5tr; phát hành điện tử 20/01; hạn thu 19/02 | |
| 11 | 25/01 | `HDMV-2` hóa đơn mua | Dòng của `PNK-2`: HH01 40 × **1.050.000** = 42tr; thuế 4,2tr; tổng 46,2tr; hạn trả 24/02 | Lệch giá > 0%: thêm một cấp duyệt; chênh lệch +2.000.000 |
| 12 | 26/01 | `PT-1` phiếu thu KH1 | 40.000.000, đóng `HDB-1` 40.000.000 | |
| 13 | 28/01 | `PC-1` phiếu chi NCC1 | 86.900.000, đóng `HDMV-1` | |
| 14 | 01/02 | `DBH-2` đơn bán KH1 | HH01 60 × 1.500.000 = 90tr; thuế 9tr; tổng 99tr | Mức dùng 9,5tr + 0 + 99tr = 108,5tr > 100tr: luồng `SALES_ORDER_EXCEPTION`, TPKD rồi Giám đốc. Giữ 60, ATP còn 10 |
| 15 | 03/02 | `PXK-2` xuất bán (từ `DBH-2`) | HH01 50 cái (giao một phần) | Còn giữ 10 |
| 16 | 05/02 | `HDB-2` hóa đơn bán | 75tr + thuế 7,5tr = 82,5tr; phát hành 05/02; hạn thu 07/03 | |
| 17 | 06/02 | `PCK-1` chuyển kho | HH01 10 cái `K-HN` → `K-DL` | ATP `K-HN` vừa đủ 10 (tồn 20, giữ 10); chuyển thêm 1 cái bị chặn |
| 18 | 10/02 | `DBH-3` đơn bán KH2, kho `K-DL` | HH01 4 × 1.500.000 = 6tr; thuế 0,6tr; tổng 6,6tr | Luồng thường |
| 19 | 10/02 | `PXK-3` xuất bán từ `K-DL` | HH01 4 cái | Giá vốn ghi Có 157 |
| 20 | 12/02 | `HDB-3` hóa đơn bán | 6,6tr. Bản giả lập trả lỗi lần đầu ("chờ phát hành"), gửi lại 12/02 thành công; hạn thu 27/02 | Không có bút toán trước khi phát hành |
| 21 | 15/02 | `TL-1` hàng trả lại KH1 (`RETURN`, của `HDB-2`) | HH01 5 × 1.500.000 = 7,5tr; thuế 0,75tr; hóa đơn điều chỉnh phát hành 15/02 | |
| 22 | 16/02 | `PNK-3` nhập hàng trả lại (từ `TL-1`) | HH01 5 cái vào `K-HN` | Giá = giá vốn dòng `PXK-2` theo tỷ lệ |
| 23 | 20/02 | `PXK-4` xuất dùng chung | NVL01 lô `L1` 100 kg, tài khoản 6272 (627 là tài khoản tổng hợp, không hạch toán thẳng được), đơn vị `DV1` | |
| 24 | 28/02 | `KK-1` kiểm kê `K-HN` | NVL01 `L1` hệ thống 850, thực tế 845; HH01 hệ thống 15, thực tế 15 | Hai cấp duyệt; sửa số hệ thống giữa chừng (một phiếu ghi sổ sau khi lập) thì `MEP-INV-STOCK-COUNT-STALE` |
| 25 | 01/03 | Đóng `DBH-2` | Nhả 10 cái còn giữ | ATP `K-HN` = 15 |
| 26 | 10/03 | `PC-2` phiếu chi NCC1 | 46.200.000, đóng `HDMV-2` | |

## 3. Tính giá (bình quân di động, theo mặt hàng × kho)

| # | Chứng từ | Tính | Giá trị | Tồn sau (số lượng / giá trị) |
|---|---|---|---|---|
| 4 | `PNK-1` | HH01 60 × 1.000.000; NVL01 950 × 20.000 | 60.000.000; 19.000.000 | HH01@K-HN 60 / 60.000.000; NVL01@K-HN 950 / 19.000.000 |
| 5 | `PNK-2` | 40 × 1.000.000 | 40.000.000 | HH01@K-HN 100 / 100.000.000 |
| 9 | `PXK-1` | 100.000.000 × 30 / 100 | 30.000.000 | HH01@K-HN 70 / 70.000.000 |
| 11 | `HDMV-2` điều chỉnh | d = +2.000.000, qL = 40, Q = 70: phần tồn = 2.000.000 × min(70, 40) / 40 | tồn +2.000.000; 632 +0 | HH01@K-HN 70 / 72.000.000 |
| 15 | `PXK-2` | 72.000.000 × 50 / 70 = 51.428.571,43 | 51.428.571 | HH01@K-HN 20 / 20.571.429 |
| 17 | `PCK-1` | 20.571.429 × 10 / 20 = 10.285.714,5 | 10.285.715 | HH01@K-HN 10 / 10.285.714; HH01@K-DL 10 / 10.285.715 |
| 19 | `PXK-3` | 10.285.715 × 4 / 10 = 4.114.286 | 4.114.286 | HH01@K-DL 6 / 6.171.429 |
| 22 | `PNK-3` | 51.428.571 × 5 / 50 = 5.142.857,1 | 5.142.857 | HH01@K-HN 15 / 15.428.571 |
| 23 | `PXK-4` | 19.000.000 × 100 / 950 | 2.000.000 | NVL01@K-HN 850 / 17.000.000 |
| 24 | `KK-1` thiếu 5 kg | 17.000.000 × 5 / 850 | 100.000 | NVL01@K-HN 845 / 16.900.000 |

## 4. Bút toán mong đợi (bình quân di động)

| # | Mã sự kiện | Nợ | Có | Số tiền |
|---|---|---|---|---|
| 1 | (phiếu kế toán) | 112 | 41111 | 500.000.000 |
| 4 | PUR-GR | 156 60.000.000; 152 19.000.000 | 3388 (NCC1) | 79.000.000 |
| 5 | PUR-GR | 156 | 3388 (NCC1) | 40.000.000 |
| 6 | PUR-INV | 3388 (NCC1) 79.000.000; 1331 7.900.000 | 331 (NCC1) | 86.900.000 |
| 9 | SAL-DLV | 632 | 156 | 30.000.000 |
| 10 | SAL-INV | 131 (KH1) | 511 45.000.000; 33311 4.500.000 | 49.500.000 |
| 11 | PUR-INV | 3388 (NCC1) 40.000.000; 156 2.000.000; 1331 4.200.000 | 331 (NCC1) | 46.200.000 |
| 12 | FIN-RCV | 112 | 131 (KH1), đóng `HDB-1` | 40.000.000 |
| 13 | FIN-PAY | 331 (NCC1), đóng `HDMV-1` | 112 | 86.900.000 |
| 15 | SAL-DLV | 632 | 156 | 51.428.571 |
| 16 | SAL-INV | 131 (KH1) | 511 75.000.000; 33311 7.500.000 | 82.500.000 |
| 17 | INV-CSG-OUT | 157 | 156 | 10.285.715 |
| 19 | SAL-DLV | 632 | 157 | 4.114.286 |
| 20 | SAL-INV | 131 (KH2) | 511 6.000.000; 33311 600.000 | 6.600.000 |
| 21 | SAL-RET | 521 7.500.000; 33311 750.000 | 131 (KH1), đóng `HDB-2` | 8.250.000 |
| 22 | SAL-RET-GR | 156 | 632 | 5.142.857 |
| 23 | INV-OH | 6272 (DV1) | 152 | 2.000.000 |
| 24 | INV-ADJ | 1381 | 152 | 100.000 |
| 26 | FIN-PAY | 331 (NCC1), đóng `HDMV-2` | 112 | 46.200.000 |

Không có bút toán cho: đề nghị mua, báo giá, đơn mua, đơn bán, lần phát hành lỗi của `HDB-3`, đóng `DBH-2`, dòng HH01 không chênh của `KK-1`.

## 5. Mong đợi tại 31/03/2027 (bình quân di động)

**Số dư sổ cái** (Nợ dương, Có âm). Cộng bằng 0.

| TK | Số dư | TK | Số dư |
|---|---|---|---|
| 112 | 406.900.000 | 331 | 0 |
| 131 | 90.350.000 (KH1 83.750.000; KH2 6.600.000) | 3388 | 0 |
| 1331 | 12.100.000 | 33311 | −11.850.000 |
| 1381 | 100.000 | 41111 | −500.000.000 |
| 152 | 16.900.000 | 511 | −126.000.000 |
| 156 | 15.428.571 | 521 | 7.500.000 |
| 157 | 6.171.429 | 632 | 80.400.000 |
| 6272 | 2.000.000 | | |

**Sổ kho:**

| Mặt hàng × kho × lô | Số lượng | Giá trị | Đã giữ |
|---|---|---|---|
| HH01 × K-HN | 15 | 15.428.571 | 0 |
| HH01 × K-DL | 6 | 6.171.429 | 0 |
| NVL01 × K-HN × L1 | 845 | 16.900.000 | 0 |

**Đối chiếu tồn – sổ cái** (`GET /api/inventory-reconciliation?date=2027-03-31`): mọi dòng chênh lệch 0.

| Tài khoản | Sổ kho | Sổ cái |
|---|---|---|
| 152 | 16.900.000 | 16.900.000 |
| 153, 155 | 0 | 0 |
| 156 | 15.428.571 | 15.428.571 |
| 157 | 6.171.429 | 6.171.429 |
| Cộng | 38.500.000 | 38.500.000 |

Điểm kiểm giữa kỳ, đối chiếu tại 31/01: 152 = 19.000.000, 156 = 72.000.000, 157 = 0, 3388 = 0.

**Công nợ mở:**

| Đối tượng | Chứng từ | Phát sinh | Còn mở | Hạn |
|---|---|---|---|---|
| KH1 | `HDB-1` | 49.500.000 | 9.500.000 | 19/02 |
| KH1 | `HDB-2` | 82.500.000 | 74.250.000 | 07/03 |
| KH2 | `HDB-3` | 6.600.000 | 6.600.000 | 27/02 |
| NCC1 | `HDMV-1`, `HDMV-2` | | 0 | |

**Đơn hàng:**
- `DMH-1`: HH01 nhận 100, lập hóa đơn 100; NVL01 nhận 950, không đạt 50, lập hóa đơn 950.
- `DBH-1`: giao 30, lập hóa đơn 30.
- `DBH-2`: đã đóng; giao 50, lập hóa đơn 50, trả lại 5.
- `DBH-3`: giao 4, lập hóa đơn 4.

## 6. Kiểm tra chéo

- Tổng giá mua HH01 = 100.000.000 + 2.000.000 = 102.000.000, bằng giá vốn ròng (632) 80.400.000 cộng tồn 156 15.428.571 cộng 157 6.171.429.
- 632 = 30.000.000 + 51.428.571 + 4.114.286 − 5.142.857 = 80.400.000.
- NVL01: 19.000.000 = 6272 2.000.000 + 1381 100.000 + tồn 16.900.000.
- 33311 = 4.500.000 + 7.500.000 + 600.000 − 750.000 = 11.850.000.
- 112 = 500.000.000 + 40.000.000 − 86.900.000 − 46.200.000 = 406.900.000.

## 7. Chạy lại với FIFO

Cùng nghiệp vụ, `inv.costing_policy.method = FIFO` đặt trước phiếu kho đầu tiên. Chỉ HH01 khác. NVL01 có một lớp nên giống bình quân.

| # | Chứng từ | Lớp lấy ra | Giá trị |
|---|---|---|---|
| 9 | `PXK-1` | 30 từ lớp `PNK-1` (60 / 60tr) | 30.000.000 |
| 11 | `HDMV-2` điều chỉnh | lớp `PNK-2` còn 40/40: phần tồn = 2.000.000 × 40 / 40 | tồn +2.000.000 (lớp `PNK-2` thành 40 / 42.000.000) |
| 15 | `PXK-2` | 30 còn lại của `PNK-1` (30.000.000) + 20 của `PNK-2` (42.000.000 × 20 / 40 = 21.000.000) | 51.000.000 |
| 17 | `PCK-1` | 10 của `PNK-2` (21.000.000 × 10 / 20) | 10.500.000 (lớp mới ở K-DL) |
| 19 | `PXK-3` | 4 của lớp K-DL (10.500.000 × 4 / 10) | 4.200.000 |
| 22 | `PNK-3` | giá vốn dòng `PXK-2`: 51.000.000 × 5 / 50 | 5.100.000 (lớp mới) |

Khác so với bình quân:

| Chỉ tiêu | FIFO |
|---|---|
| 632 | 80.100.000 (= 30.000.000 + 51.000.000 + 4.200.000 − 5.100.000) |
| 156 | 15.600.000 (HH01 × K-HN: lớp `PNK-2` 10 / 10.500.000, lớp `PNK-3` 5 / 5.100.000) |
| 157 | 6.300.000 (HH01 × K-DL: 6 / 6.300.000) |
| Đối chiếu | cộng 38.800.000 cả hai bên |

Mọi số khác (công nợ, doanh thu, thuế, tiền, 152) giữ nguyên. Kiểm tra chéo: 80.100.000 + 15.600.000 + 6.300.000 = 102.000.000.

## 8. Điểm [CM] của bộ số liệu

Kế toán đối chiếu TT99 trước khi dùng số liệu thật:

- 3388 cho hàng về chưa có hóa đơn (ADR 0048).
- Kiểm kê thiếu chờ xử lý vào 1381.
- Giá nhập hàng trả lại theo giá vốn lần giao gốc.
- Hàng gửi đại lý qua 157.
