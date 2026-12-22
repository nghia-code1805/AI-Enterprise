# Bộ số liệu mẫu của GĐ 1: báo cáo tài chính quý 1/2027

Bộ này dùng cho cổng "Lập báo cáo tài chính một kỳ mẫu khớp số tính tay" ([ADR 0043](../../../adr/0043-bao-cao-tai-chinh-tt99.md)). Test `FinancialStatementIT` (`mep-core`, `quarterOneStatementsMatchTheHandComputedFigures`) ghi đúng các bút toán dưới đây, kết chuyển từng tháng bằng chứng từ ACC-CLOSE, khóa ba kỳ rồi so từng chỉ tiêu B01, B02, B03 với cột "Mong đợi". Số mong đợi do kế toán tính tay (agent `mep-accounting-expert`), không lấy từ chương trình.

Đơn vị: đồng (VND). Viết tắt "tr" là triệu đồng.

## Giả định

- Một tenant mới, năm tài chính 2027, không có số dư đầu kỳ (số đầu năm và cùng kỳ năm trước đều bằng 0).
- Khách hàng K1, K2; nhà cung cấp N1, N2 (đã duyệt). Dòng 131, 331 luôn có đối tượng.
- Tài khoản chi tiết `6351` "Lãi vay phải trả" mở dưới 635 với nhãn báo cáo `INTEREST`, trước khi có bút toán. Không tài khoản nào khác mang nhãn, nên 3411 là vay ngắn hạn.
- Thuế GTGT 10%. Chi phí thuế TNDN (#30) là số giả định cho ví dụ, không tính theo thuế suất; chương trình không tính thuế.

## Bút toán ghi tay (nguồn `MANUAL`)

| # | Ngày | Nợ | Có | Số tiền |
|---|---|---|---|---|
| 1 | 02/01 | 112 | 41111 | 1.000.000.000 |
| 2 | 05/01 | 112 | 3411 | 300.000.000 |
| 3 | 12/01 | 156 150tr, 1331 15tr | 331 (N1) | 165.000.000 |
| 4 | 15/01 | 331 (N2) | 112 | 50.000.000 |
| 5 | 20/01 | 131 (K1) | 511 150tr, 33311 15tr | 165.000.000 |
| 6 | 20/01 | 632 | 156 | 90.000.000 |
| 7 | 25/01 | 112 | 131 (K2) | 44.000.000 |
| 8 | 31/01 | 6421 | 334 | 20.000.000 |
| 9 | 05/02 | 111 | 112 | 50.000.000 |
| 10 | 05/02 | 334 | 111 | 20.000.000 |
| 11 | 10/02 | 211 240tr, 1332 24tr | 112 | 264.000.000 |
| 12 | 10/02 | 242 36tr, 1331 3,6tr | 112 | 39.600.000 |
| 13 | 15/02 | 112 | 131 (K1) | 110.000.000 |
| 14 | 15/02 | 131 (K2) | 511 25tr, 33311 2,5tr | 27.500.000 |
| 15 | 15/02 | 632 | 156 | 15.000.000 |
| 16 | 20/02 | 521 5tr, 33311 0,5tr | 131 (K1) | 5.500.000 |
| 17 | 28/02 | 6421 | 334 | 20.000.000 |
| 18 | 28/02 | 6351 | 112 | 2.500.000 |
| 19 | 10/03 | 331 (N1) | 112 | 100.000.000 |
| 20 | 15/03 | 111 | 511 10tr, 33311 1tr | 11.000.000 |
| 21 | 15/03 | 632 | 156 | 6.000.000 |
| 22 | 20/03 | 111 | 711 | 2.000.000 |
| 23 | 20/03 | 811 | 111 | 1.000.000 |
| 24 | 25/03 | 6417 4tr, 1331 0,4tr | 111 | 4.400.000 |
| 25 | 31/03 | 6424 | 2141 | 4.000.000 |
| 26 | 31/03 | 6427 | 242 | 3.000.000 |
| 27 | 31/03 | 6351 | 335 | 2.500.000 |
| 28 | 31/03 | 112 | 515 | 500.000 |
| 29 | 31/03 | 33311 | 1331 | 18.000.000 |
| 30 | 31/03 | 82111 | 3334 | 3.100.000 |

Cộng phát sinh ghi tay: 2.543.600.000.

## Kết chuyển (ACC-CLOSE, nguồn `CLOSING`)

| Tháng | Kết quả sau thuế |
|---|---|
| 1 | Lãi 40.000.000 |
| 2 | Lỗ 17.500.000 |
| 3 | Lỗ 11.100.000 |
| Quý | Lãi 11.400.000 |

## Mong đợi: B01-DN tại 31/03/2027

| Mã | Chỉ tiêu | Mong đợi |
|---|---|---|
| 110, 111 | Tiền | 986.000.000 |
| 131 | Phải thu ngắn hạn của khách hàng (K1) | 49.500.000 |
| 132 | Trả trước cho người bán ngắn hạn (N2) | 50.000.000 |
| 130 | Các khoản phải thu ngắn hạn | 99.500.000 |
| 140, 141 | Hàng tồn kho | 39.000.000 |
| 151 | Chi phí chờ phân bổ ngắn hạn (242) | 33.000.000 |
| 152 | Thuế GTGT được khấu trừ (1331 1tr, 1332 24tr) | 25.000.000 |
| 150 | Tài sản ngắn hạn khác | 58.000.000 |
| 100 | Tài sản ngắn hạn | 1.182.500.000 |
| 222 | Nguyên giá TSCĐ hữu hình | 240.000.000 |
| 223 | Giá trị hao mòn lũy kế | (4.000.000) |
| 200, 220, 221 | Tài sản dài hạn, TSCĐ, TSCĐ hữu hình | 236.000.000 |
| 270 | Tổng cộng tài sản | 1.418.500.000 |
| 311 | Phải trả người bán ngắn hạn (N1) | 65.000.000 |
| 312 | Người mua trả tiền trước ngắn hạn (K2) | 16.500.000 |
| 313 | Thuế và các khoản phải nộp Nhà nước (3334) | 3.100.000 |
| 314 | Phải trả người lao động | 20.000.000 |
| 315 | Chi phí phải trả ngắn hạn | 2.500.000 |
| 320 | Vay ngắn hạn | 300.000.000 |
| 300, 310 | Nợ phải trả, nợ ngắn hạn | 407.100.000 |
| 411, 411a | Vốn góp của chủ sở hữu | 1.000.000.000 |
| 421a | LNST chưa phân phối lũy kế đến cuối kỳ trước | 0 |
| 421, 421b | LNST chưa phân phối kỳ này | 11.400.000 |
| 400, 410 | Vốn chủ sở hữu | 1.011.400.000 |
| 440 | Tổng cộng nguồn vốn | 1.418.500.000 |

Công nợ không bù trừ giữa các đối tượng: 131 ròng 33.000.000 = K1 49.500.000 − K2 16.500.000; 331 ròng Có 15.000.000 = N1 65.000.000 − N2 50.000.000.

## Mong đợi: B02-DN quý 1/2027

| Mã | Mong đợi | Mã | Mong đợi |
|---|---|---|---|
| 01 | 185.000.000 | 25 | 4.000.000 |
| 02 | 5.000.000 | 26 | 47.000.000 |
| 10 | 180.000.000 | 30 | 13.500.000 |
| 11 | 111.000.000 | 31 | 2.000.000 |
| 20 | 69.000.000 | 32 | 1.000.000 |
| 21 | 500.000 | 40 | 1.000.000 |
| 22 | 5.000.000 | 50 | 14.500.000 |
| 23 | 5.000.000 | 51 | 3.100.000 |
| | | 52 | 0 |
| | | 60 | 11.400.000 |

## Mong đợi: B03-DN quý 1/2027 (trực tiếp)

| Mã | Mong đợi | Nguồn |
|---|---|---|
| 01 | 165.000.000 | #7, #13, #20 |
| 02 | (194.000.000) | #4, #12 (gồm 1331), #19, #24 (gồm 1331) |
| 03 | (20.000.000) | #10 |
| 04 | (2.500.000) | #18 (6351 mang nhãn lãi vay) |
| 06 | 2.000.000 | #22 |
| 07 | (1.000.000) | #23 |
| 20 | (50.500.000) | |
| 21 | (264.000.000) | #11 (gồm 1332) |
| 27 | 500.000 | #28 |
| 30 | (263.500.000) | |
| 31 | 1.000.000.000 | #1 |
| 33 | 300.000.000 | #2 |
| 40 | 1.300.000.000 | |
| 50 | 986.000.000 | |
| 60, 61 | 0 | |
| 70 | 986.000.000 | |

Bút toán #9 (rút tiền gửi về quỹ) là chuyển tiền nội bộ, không vào chỉ tiêu nào. Không bút toán nào rơi vào 06/07 vì thiếu quy tắc phân loại, nên báo cáo không có cảnh báo.

## Kiểm chéo

- B01 270 = 440 = 1.418.500.000.
- B02 60 = phát sinh ròng của 4212 từ ba chứng từ kết chuyển = 11.400.000 = B01 421b.
- B03 70 = B01 110 = 986.000.000.
- Báo cáo lập trước khi kết chuyển: 421b vẫn là 11.400.000 (gồm số dư chưa kết chuyển), kèm cảnh báo `UNCLOSED_RESULT` (`balanceSheetBeforeClosingCountsTheUnclosedResultInRetainedEarningsAndWarns`).
- Một bút toán doanh thu và bút toán đảo của nó trong cùng tháng không đổi chỉ tiêu nào (`reversedEntriesAndUntaggedInterestAndUnclassifiedCashFlowsAreReported`).
