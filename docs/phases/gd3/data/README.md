# Bộ số liệu mẫu của GĐ 3: ba lệnh sản xuất, hai tháng giá thành

Bộ này dùng cho cổng của GĐ 3 ([README](../README.md)): giá thành lệnh mẫu khớp bảng tính tay, và sổ kho bằng sổ cái sau khi chốt giá thành.

Test cổng `Gd3GateIT` (`mep-core`, lát 6 của [bản thiết kế](../thiet-ke.md)) làm đúng các nghiệp vụ dưới đây qua API, người lập và người duyệt khác nhau, sự kiện hạch toán do worker xử lý. Sau đó test so bảng giá thành, bút toán, tồn kho và màn đối chiếu với cột mong đợi.

Số mong đợi tính tay và đã kiểm lại bằng phép tính `Decimal` độc lập (làm tròn `HALF_UP` về đồng), không lấy từ chương trình. Test đỏ thì đối chiếu lại, không sửa số cho khớp chương trình.

Đơn vị: đồng. "tr" là triệu đồng.

## 1. Giả định

- Tenant mới, năm tài chính 2027, kỳ tháng 1–3 mở, không có số dư đầu kỳ. Giá xuất kho bình quân di động.
- Thuế GTGT 10%, mọi mặt hàng loại `STANDARD`. Quy tắc hạch toán mặc định.
- `over_issue_percent` = 0, `over_production_percent` = 0. Không mặt hàng nào có tiêu chuẩn kiểm tra.
- Tiêu thức: nhân công của `PX2` theo tiền khoán (`PIECEWORK`); còn lại theo giờ công (mặc định).
- Phương pháp dở dang: theo NVL trực tiếp (`MATERIAL`).

| Đơn vị | Loại | Cấp trên |
|---|---|---|
| `DV1` | Công ty | |
| `NM` | Nhà máy | `DV1` |
| `PX1`, `PX2` | Phân xưởng | `NM` |

| Kho | Đơn vị | Dùng cho |
|---|---|---|
| `K-VT` | `NM` | Vật tư, bán thành phẩm, phế liệu |
| `K-PX` | `NM` | Sản phẩm vừa nhập |
| `K-TP` | `NM` | Hàng chờ bán |

| Mặt hàng | Nhóm | Đơn vị |
|---|---|---|
| `GO` Gỗ | NVL (152) | kg |
| `OC` Bộ ốc | NVL (152) | bộ |
| `SON` Sơn | NVL (152) | lít |
| `THUNG` Thùng | NVL (152) | cái |
| `PL` Phế liệu gỗ | NVL (152) | kg |
| `KG01` Khung ghế | Bán thành phẩm (154) | cái |
| `G01` Ghế thường | Sản phẩm (155) | cái |
| `G02` Ghế khung rời | Sản phẩm (155) | cái |

**Định mức cho 1 sản phẩm** (hiệu lực 01/01/2027, không hao hụt):

| BOM | Vật tư | Phế liệu dự kiến |
|---|---|---|
| `KG01` | `GO` 10 | `PL` 0,5, giá ước tính 10.000 |
| `G01` | `GO` 4; `OC` 1; `SON` 0,1 | |
| `G02` | `KG01` 1; `OC` 1; `SON` 0,5; `THUNG` 1 | |

**Công đoạn:**

| Routing | Công đoạn 1 (đơn giá khoán) | Công đoạn 2 (đơn giá khoán) |
|---|---|---|
| `KG01` (`PX2`) | Cắt (9.000) | Hàn (18.000) |
| `G01` (`PX1`) | Cắt (10.000) | Lắp (15.000) |
| `G02` (`PX2`) | Lắp (18.000) | Sơn (36.000) |

**Giá kế hoạch:** `G01` 155.000; `KG01` 240.000. `G02` không có, để kiểm cách tự tính.

Nhân viên: `NV1` ở `PX1`, `NV2` ở `PX2`.

## 2. Nghiệp vụ

| # | Ngày | Chứng từ | Nội dung | Kiểm thêm |
|---|---|---|---|---|
| 1 | 02/01 | Phiếu kế toán | Nợ 112 / Có 41111 500tr | |
| 2 | 03/01 | Mua, nhập `K-VT`, hóa đơn cùng giá | `GO` 4.000 × 20.000; `OC` 1.000 × 8.000; `SON` 150 × 120.000; `THUNG` 100 × 17.000. Cộng 107,7tr, thuế 10,77tr | |
| 3 | 04/01 | Lệnh `L1` | `G01` 600 cái, `PX1`, nhập `K-PX` | Người lập tự duyệt bị chặn. Giữ `GO` 2.400, `OC` 600, `SON` 60 |
| 4 | 04/01 | Lệnh `L2` | `KG01` 100 cái, `PX2`, nhập `K-VT` | |
| 5 | 05/01 | Xuất NVL cho `L1` | `GO` 2.400; `OC` 600; `SON` 60 | Nhả hết phần giữ |
| 6 | 05/01 | Xuất NVL cho `L2` | `GO` 1.000 | |
| 7 | 07/01 | Xuất thêm cho `L2` | `GO` 40 | Vượt định mức: luồng Giám đốc rồi Thủ kho |
| 8 | 10/01 | Trả NVL của `L2` | `GO` 15 | Trả 1.041 bị chặn |
| 9 | 12/01 | Nhập phế liệu của `L2` | `PL` 50 × 10.000 | |
| 10 | 12/01 | Báo công đoạn `PX2` | `L2`: cắt 100, hàn 100; 80 giờ công | |
| 11 | 12/01 | Nhập `KG01` từ `L2` | 100 cái | Nhập trước khi duyệt phiếu báo bị chặn |
| 12 | 13/01 | Đóng `L2` | | |
| 13 | 13/01 | Lệnh `L3` | `G02` 80 cái, `PX2`, nhập `K-PX` | |
| 14 | 14/01 | Xuất NVL cho `L3` | `KG01` 80; `OC` 80; `SON` 40; `THUNG` 80 | |
| 15 | 20/01 | Báo công đoạn `PX1` | `L1`: cắt đạt 550, hỏng 50; lắp đạt 500; 490 giờ công | Lắp quá 550 bị chặn |
| 16 | 20/01 | Nhập `G01` từ `L1` | 500 cái | |
| 17 | 21/01 | Chuyển kho | `G01` 300 cái, `K-PX` sang `K-TP` | Cùng đơn vị, không bút toán |
| 18 | 25/01 | Bán, giao, hóa đơn KH1 | `G01` 200 × 200.000 từ `K-TP`; 40tr, thuế 4tr | |
| 19 | 28/01 | Báo công đoạn `PX2` | `L3`: lắp 80, sơn 60; 116 giờ công | |
| 20 | 28/01 | Nhập `G02` từ `L3` | 60 cái | Giá tạm tự tính 379.000 |
| 21 | 31/01 | Phiếu kế toán | 622: `PX1` 15tr, `PX2` 7tr. 6271: `PX1` 5tr, `PX2` 2,9tr. Có 334 | Dòng 621 không có lệnh bị từ chối |
| 22 | 31/01 | Phiếu kế toán | 6277 của `NM` 7tr; 6278 của `PX1` 0,8tr. Có 112 | |
| 23 | 05/02 | Bán, giao KH1 | `G01` 60 cái từ `K-TP` | Giá vốn còn theo giá tạm 155.000 |
| 24 | 08/02 | **Giá thành tháng 1** | Dở dang `L1` nhập tay 5tr (kiểm kê); 6278 của `PX1` 0,8tr là chi phí vượt mức | Duyệt khi còn sự kiện chưa hạch toán bị chặn |
| 25 | 08/02 | Phiếu kho ngày 31/01 | | Bị chặn `MEP-ACC-COSTING-CLOSED` |
| 26 | 15/02 | Bán, giao KH1 | `G01` 10 cái từ `K-TP` | |
| 27 | 20/02 | Báo công đoạn, nhập, đóng `L1` | Lắp đạt 50; 90 giờ công; nhập 50 `G01` vào `K-PX`; đóng vì hỏng 50 | |
| 28 | 22/02 | Báo công đoạn, nhập, đóng `L3` | Sơn đạt 20; 50 giờ công; nhập 20 `G02` | Giá tạm tự tính 389.000 |
| 29 | 25/02 | Hóa đơn bán KH1 | Dòng 23 và 26: 70 × 200.000 = 14tr, thuế 1,4tr | |
| 30 | 28/02 | Phiếu kế toán | 622: `PX1` 1,6tr, `PX2` 1tr, Có 334. 6277 của `NM` 1,4tr, Có 112 | |
| 31 | 03/03 | **Giá thành tháng 2** | | |

## 3. Giá trị phiếu kho

| # | Tính | Giá trị |
|---|---|---|
| 5 | 48.000.000 + 4.800.000 + 7.200.000 | 60.000.000 |
| 6, 7 | 1.000 và 40 × 20.000 | 20.000.000; 800.000 |
| 8 | 20.800.000 × 15 / 1.040 | 300.000 |
| 9 | 50 × 10.000 | 500.000 |
| 11 | 100 × 240.000 | 24.000.000 |
| 14 | 19.200.000 + 640.000 + 4.800.000 + 1.360.000 | 26.000.000 |
| 16 | 500 × 155.000 | 77.500.000 |
| 17 | 300 × 155.000 | 46.500.000 |
| 18 | 200 × 155.000 | 31.000.000 |
| 20 | 240.000 + 8.000 + 60.000 + 17.000 + khoán 54.000 = 379.000; × 60 | 22.740.000 |
| 23 | 60 × 155.000 | 9.300.000 |
| 26 | 10 × 160.000 | 1.600.000 |
| 27 | 50 × 155.000 | 7.750.000 |
| 28 | 250.000 + 8.000 + 60.000 + 17.000 + 54.000 = 389.000; × 20 | 7.780.000 |

## 4. Giá thành tháng 1

**Chia 622 và 627:**

| Nguồn | Số tiền | Tiêu thức | `L1` | `L2` | `L3` |
|---|---|---|---|---|---|
| 622 `PX1` | 15.000.000 | Giờ công 490 | 15.000.000 | | |
| 622 `PX2` | 7.000.000 | Khoán 2.700.000 : 3.600.000 | | 3.000.000 | 4.000.000 |
| 6271 `PX1` | 5.000.000 | Giờ công 490 | 5.000.000 | | |
| 6271 `PX2` | 2.900.000 | Giờ công 80 : 116 | | 1.183.673 | 1.716.327 |
| 6277 `NM` | 7.000.000 | Giờ công 490 : 80 : 116 | 5.000.000 | 816.327 | 1.183.673 |
| Cộng 627 | 14.900.000 | | 10.000.000 | 2.000.000 | 2.900.000 |

Khoán của `L3` = 80 × 18.000 + 60 × 36.000. 6278 của `PX1` 800.000 không chia, vào thẳng 632.

**Bảng giá thành:**

| | `L1` (`G01`) | `L2` (`KG01`) | `L3` (`G02`) |
|---|---|---|---|
| Dở dang đầu | 0 | 0 | 0 |
| 621 trên sổ | 60.000.000 | 20.500.000 | 26.000.000 |
| Chênh lệch từ cấp dưới | 0 | 0 | 800.000 |
| 622 | 15.000.000 | 3.000.000 | 4.000.000 |
| 627 | 10.000.000 | 2.000.000 | 2.900.000 |
| Phế liệu | 0 | −500.000 | 0 |
| Dở dang cuối | −5.000.000 (nhập tay) | 0 (đã đóng) | −6.700.000 (26.800.000 × 20 / 80) |
| **Tổng giá thành** | **80.000.000** | **25.000.000** | **27.000.000** |
| Số nhập | 500 | 100 | 60 |
| **Giá thành đơn vị** | **160.000** | **250.000** | **450.000** |
| Giá tạm đã nhập | 77.500.000 | 24.000.000 | 22.740.000 |
| Chênh lệch | 2.500.000 | 1.000.000 | 4.260.000 |

**Chia chênh lệch:**

| Mặt hàng | Tồn cuối tháng / số nhập | Vào tồn | Đi nơi khác |
|---|---|---|---|
| `G01` | 300 / 500 | 1.500.000 (`K-PX` 200 cái: 1.000.000; `K-TP` 100 cái: 500.000) | 632: 1.000.000 |
| `KG01` | 20 / 100 | 200.000 | `L3`: 800.000 |
| `G02` | 60 / 60 | 4.260.000 | |

60 ghế bán ngày 05/02 nằm trong 100 cái ở `K-TP`: bút toán thứ hai ngày 08/02 chuyển 500.000 × 60 / 100 = **300.000** từ 155 sang 632.

## 5. Bút toán mong đợi của giá thành

**Tháng 1, ngày 31/01:**

| Nợ | Có | Số tiền |
|---|---|---|
| 632 | 6278 (`PX1`) | 800.000 |
| 154 (`L1`) | 621 60.000.000; 622 15.000.000; 6271 (`PX1`) 5.000.000; 6277 5.000.000 | 85.000.000 |
| 154 (`L2`) | 621 20.500.000; 622 3.000.000; 6271 (`PX2`) 1.183.673; 6277 816.327 | 25.500.000 |
| 621 (`L3`) | 154 (`L2`) | 800.000 |
| 154 (`L3`) | 621 26.800.000; 622 4.000.000; 6271 (`PX2`) 1.716.327; 6277 1.183.673 | 33.700.000 |
| 154 (không lệnh) | 154 (`L2`) | 200.000 |
| 155 1.500.000; 632 1.000.000 | 154 (`L1`) | 2.500.000 |
| 155 | 154 (`L3`) | 4.260.000 |

**Ngày 08/02** (`COSTING_LATE`): Nợ 632 / Có 155 300.000.

**Tháng 2, ngày 28/02:** `L1` = 5.000.000 + 1.600.000 + 900.000 = 7.500.000, **150.000 đ/ghế**, chênh lệch −250.000. `L3` = 6.700.000 + 1.000.000 + 500.000 = 8.200.000, **410.000 đ/ghế**, chênh lệch 420.000. 6277 chia theo giờ công 90 : 50.

| Nợ | Có | Số tiền |
|---|---|---|
| 154 (`L1`) | 622 1.600.000; 6277 900.000 | 2.500.000 |
| 154 (`L3`) | 622 1.000.000; 6277 500.000 | 1.500.000 |
| 154 (`L1`) | 155 | 250.000 |
| 155 | 154 (`L3`) | 420.000 |

`G01` tồn cuối tháng 280 cái, nhiều hơn 50 cái nhập trong tháng, nên cả −250.000 vào tồn: `K-PX` −223.214 (250 cái), `K-TP` −26.786 (30 cái).

## 6. Mong đợi

**Đối chiếu tồn – sổ cái** (hai bên bằng nhau ở mọi mốc):

| Tài khoản | 31/01 trước chốt | 31/01 sau chốt | 08/02 | 28/02 sau chốt |
|---|---|---|---|---|
| 152 | 20.900.000 | 20.900.000 | 20.900.000 | 20.900.000 |
| 154 không lệnh | 4.800.000 | 5.000.000 | 5.000.000 | 5.000.000 |
| 155 | 69.240.000 | 75.000.000 | 65.400.000 | 79.500.000 |

**154 theo lệnh:**

| Lệnh | 31/01 sau chốt | 28/02 sau chốt |
|---|---|---|
| `L1` | 5.000.000 | 0 |
| `L2` | 0 | 0 |
| `L3` | 6.700.000 | 0 |

**Số dư sổ cái cuối tháng 2** (Nợ dương, Có âm), cộng bằng 0; 621, 622, 627 bằng 0:

| TK | Số dư | TK | Số dư |
|---|---|---|---|
| 112 | 490.800.000 | 331 | −118.470.000 |
| 131 | 59.400.000 | 33311 | −5.400.000 |
| 1331 | 10.770.000 | 334 | −32.500.000 |
| 152 | 20.900.000 | 41111 | −500.000.000 |
| 154 | 5.000.000 | 511 | −54.000.000 |
| 155 | 79.500.000 | 632 | 44.000.000 |

**Sổ kho cuối tháng 2:**

| Mặt hàng × kho | Số lượng | Giá trị |
|---|---|---|
| `GO` × `K-VT` | 575 | 11.500.000 |
| `OC` × `K-VT` | 320 | 2.560.000 |
| `SON` × `K-VT` | 50 | 6.000.000 |
| `THUNG` × `K-VT` | 20 | 340.000 |
| `PL` × `K-VT` | 50 | 500.000 |
| `KG01` × `K-VT` | 20 | 5.000.000 |
| `G01` × `K-PX` | 250 | 39.526.786 |
| `G01` × `K-TP` | 30 | 4.773.214 |
| `G02` × `K-PX` | 80 | 35.200.000 |

## 7. Kiểm tra chéo

- Chi phí vào = NVL đã dùng 86.800.000 (107.700.000 − 20.900.000) + nhân công 24.600.000 + chi phí chung 17.100.000 = 128.500.000.
- Chi phí ra = 155 79.500.000 + 154 5.000.000 + 632 44.000.000 = 128.500.000.
- 632 = 31.000.000 + 800.000 + 1.000.000 + 9.300.000 + 300.000 + 1.600.000 = 44.000.000.

## 8. Đảo và FIFO

- **Đảo giá thành tháng 2 rồi chốt lại** phải ra đúng số ở mục 5 và 6. Đảo tháng 1 khi tháng 2 còn hiệu lực bị chặn.
- **FIFO:** mọi tổng ở mục 4–6 giữ nguyên, vì mỗi lần xuất trong bộ này đều lấy từ một lớp. Chỉ khác lớp giá: cuối tháng 2, `G01` × `K-PX` có lớp 200 cái (32.000.000) và lớp 50 cái (7.750.000 − 223.214 = 7.526.786). Trường hợp FIFO ra số khác bình quân kiểm ở test của lát 3b.

## 9. MRP

Ví dụ riêng, không nối với hai tháng giá thành ở trên. Hôm nay là 15/06/2026, chạy tới 31/07/2026. `MrpCalculatorTest` và `PlanningAndMrpIT` kiểm đúng các số này.

| Mặt hàng | Cách có | Thời gian chờ | Tồn an toàn | Bội số lô | Tồn kho | BOM |
|---|---|---|---|---|---|---|
| Ghế `G` | Làm | 5 ngày | 10 | — | 20 | 1 ghế: 1 `KG`, 8 `VIT` (hao hụt 5%), 2 `GO` |
| Khung `KG` | Làm | 4 ngày | 0 | 50 | 30 | 2 khung: 10 `GO` |
| Gỗ `GO` | Mua | 10 ngày | 50 | 100 | 100 | — |
| Vít `VIT` | Không có dòng thông số | 0 | 0 | — | 0 | — |

Kế hoạch: 100 `G` cần ngày 30/06. Đơn mua 200 `GO` dự kiến về 20/06.

1. `G` ngày 30/06: 20 − 100 = −80, thiếu so với tồn an toàn 10 − (−80) = 90 → **làm 90**, bắt đầu 25/06.
2. Nổ BOM ở 25/06: `KG` 90, `VIT` 90 × 8 × 1,05 = 756, `GO` 90 × 2 = 180.
3. `KG` ngày 25/06: 30 − 90 = −60, thiếu 60, làm tròn lô 50 → **làm 100**, bắt đầu 21/06. Nổ BOM ở 21/06: `GO` 100 × 10 ÷ 2 = 500.
4. `VIT` ngày 25/06: **mua 756**, không có thời gian chờ.
5. `GO`: ngày 20/06 còn 100 + 200 = 300. Ngày 21/06: 300 − 500 = −200, thiếu 250, làm tròn lô 100 → **mua 300**, phải đặt từ 11/06 nên **trễ**; còn 100. Ngày 25/06: 100 − 180 = −80, thiếu 130 → **mua 200**, đặt từ 15/06, vừa kịp.

Chuyển đổi cả năm đề xuất rồi chạy lại thì không còn đề xuất nào.

## 10. Kiểm tra chất lượng

Ví dụ riêng, `QualityIT` kiểm đúng các số này. Mua 10 thùng gỗ, mỗi thùng 12 cái; tiêu chuẩn đầu vào có cỡ mẫu 20 cái, độ ẩm từ 8 đến 10.

- Kiểm 20 cái, 1 cái hỏng: đạt 9,9167 thùng, không đạt 0,0833 thùng. Dòng phiếu nhập ghi đúng hai số này mới trình được; tồn tăng 9,9167 × 12 = 119,0004 cái.
- Lệnh 10 khung: đạt 8, không đạt 2 thì tồn tăng 8, lệnh ghi đã nhập 8 và hỏng 2.
- Phiếu kiểm tra có 3 thùng không đạt: hai NCR mỗi phiếu 2 thùng thì phiếu sau bị từ chối.

## 11. Dữ liệu đầu kỳ

Ví dụ riêng, tenant khác. `OpeningProductionIT` kiểm đúng các số này. Ngày chuyển đổi 01/02/2027. Ghế `GHE` dùng 4 kg `GO`, phế liệu dự kiến 0,1 kg `PL`; không có quy trình công đoạn.

**Lệnh đang làm và dở dang:**

| Lệnh cũ | Còn phải nhập | `GO` còn phải xuất | NVL | Nhân công | Chung | Cộng |
|---|---|---|---|---|---|---|
| `LSX-88` | 100 | 150 | 5.000.000 | 1.200.000 | 800.000 | 7.000.000 |
| `LSX-89` | 20 | 0 | 1.600.000 | 300.000 | 100.000 | 2.000.000 |

**Tồn đầu kỳ:** `GO` 300 kg = 6.000.000; `KHUNG` (bán thành phẩm) 10 cái = 2.400.000.

**Số dư:** Nợ 112 100.000.000; 152 6.000.000; 154 11.400.000. Có 41111 117.400.000. Đối chiếu 154: 7.000.000 + 2.000.000 + 2.400.000 = 11.400.000. Bút toán đầu kỳ tách 154 thành ba dòng: `LSX-88` 7.000.000, `LSX-89` 2.000.000, không lệnh 2.400.000.

**Tháng 2:** `LSX-88` xuất nốt 150 `GO` (3.000.000), nhập 75 ghế. `LSX-89` nhập đủ 20 ghế rồi đóng. Giá kế hoạch 100.000. 622 là 2.000.000, 6271 là 1.000.000, chia theo 621 nên vào `LSX-88` cả.

| | `LSX-88` | `LSX-89` |
|---|---|---|
| Dở dang đầu (NVL; nhân công; chung) | 5.000.000; 1.200.000; 800.000 | 1.600.000; 300.000; 100.000 |
| 621; 622; 627 | 3.000.000; 2.000.000; 1.000.000 | 0 |
| Dở dang cuối theo NVL | 8.000.000 × 25 / 100 = 2.000.000 | 0 (đã đóng) |
| Tổng giá thành | 11.000.000 | 2.000.000 |
| Chênh lệch so với giá tạm | 3.500.000 | 0 |

Cuối tháng: 95 `GHE` = 9.500.000 + 3.500.000 = 13.000.000; 154 của `LSX-88` còn 2.000.000. Nếu dở dang đầu không chia ba phần mà coi cả là NVL thì dở dang cuối là 2.500.000, nên ví dụ này kiểm được việc chia.

## 12. Điểm [CM]

- Kế toán đối chiếu TT99 trước khi dùng số liệu thật: phế liệu ghi giảm 154; chi phí vượt mức vào 632; bán thành phẩm trên 154; đánh giá dở dang theo NVL.
