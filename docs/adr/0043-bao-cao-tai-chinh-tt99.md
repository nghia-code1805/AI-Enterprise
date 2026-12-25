# ADR 0043: Báo cáo tài chính theo TT99 (B01, B02, B03) và xuất PDF/Excel

- **Trạng thái:** Đã chấp nhận
- **Ngày:** 2026-12-22
- **Liên quan:** [mục 4.5](../spec/04-quy-trinh.md) bước 7, [mục 12](../spec/12-luu-tru.md), [mục 14](../spec/14-phap-ly.md); [ADR 0029](0029-he-thong-tai-khoan-tt99.md), [ADR 0032](0032-so-cai-phieu-ke-toan-va-ky-ke-toan.md), [ADR 0041](0041-ngoai-te-ty-gia-va-danh-gia-lai-acc-fx.md), [ADR 0042](0042-ket-chuyen-xac-dinh-ket-qua-acc-close.md)

## Bối cảnh

Việc 7 của GĐ 1 cần lập Báo cáo tình hình tài chính (B01-DN, tên mới của Bảng cân đối kế toán theo TT99), Báo cáo kết quả hoạt động kinh doanh (B02-DN) và Báo cáo lưu chuyển tiền tệ (B03-DN), và xuất được PDF, Excel theo mẫu (mục 12). Cổng của GĐ 1 là "lập báo cáo tài chính một kỳ mẫu khớp số tính tay".

Các ràng buộc:

- Sổ cái chỉ có số hiệu tài khoản, đối tượng công nợ và loại chứng từ nguồn. Dòng tiền không mang mã luồng tiền, và tài khoản không mang kỳ hạn còn lại.
- Kết chuyển ACC-CLOSE đưa số dư doanh thu và chi phí về 0 mỗi tháng bằng bút toán nguồn `CLOSING` (ADR 0042).
- Mã số chỉ tiêu của mẫu biểu TT99 chưa được đối chiếu với văn bản gốc. Khung dưới đây theo TT200. Mọi điểm đánh dấu **[CM]** phải được kế toán đối chiếu trước khi nộp báo cáo thật.
- Lõi có fastexcel để ghi Excel nhưng chưa có thư viện PDF.

## Quyết định

1. **Module.** Báo cáo đặt ở `accounting` (`vn.mep.accounting.internal.report`). Nó đọc sổ cái trong transaction của request, dưới RLS. Module `reporting` (GĐ 5, đọc bản sao) không làm chủ báo cáo tài chính (mục 9: accounting lập báo cáo tài chính).

2. **Tính lúc xem, không lưu bản.** `GET /api/financial-statements/{form}?from=&to=` (form là `B01`, `B02` hoặc `B03`) tính từ sổ cái cho một khoảng tháng trong cùng một năm tài chính:
   - `from` là ngày đầu tháng, `to` là ngày cuối tháng, cùng năm; sai thì trả `400 MEP-API-VALIDATION`.
   - Báo cáo được gắn **`official = true`** chỉ khi mọi kỳ từ tháng `from` đến tháng `to` đã khóa. Khóa kỳ đã đòi hết số dư chưa kết chuyển (ADR 0042), nên báo cáo chính thức không còn lãi lỗ treo. Ngược lại, báo cáo là bản quản trị, số liệu tạm.
   - Bản đã ký (snapshot có mã băm, nhãn R10) để sau, cùng gói lưu trữ của mục 12.
   - Quyền:
     - `accounting.financial-statement:read` để xem;
     - `:export` để tải `GET …/{form}/export?from=&to=&format=PDF|XLSX`;
     - không nhạy cảm, không MFA.
   - Xuất file chạy đồng bộ (không handler bất đồng bộ, ADR 0014).

3. **Mẫu báo cáo là code.** Chỉ tiêu, thứ tự và công thức nằm ở `StatementTemplates`. Công thức chỉ dùng các phép đọc có cấu trúc dưới đây; người dùng không nhập được biểu thức nào.

   **Đọc số dư lũy kế đến ngày báo cáo** (gồm mọi nguồn, có `OPENING` và `CLOSING`):
   - `NET`: Nợ trừ Có. `CNET` là số đối của `NET`.
   - `DR` / `CR`: tổng phần dư Nợ / dư Có, tính theo **từng số hiệu hạch toán**.
   - `PDR` / `PCR`: tổng phần dư Nợ / dư Có, tính theo từng cặp (số hiệu, đối tượng). Ví dụ: khách hàng trả trước làm 131 dư Có ở khách đó, phần này lên chỉ tiêu 312. Số dư lấy từ `acc.journal_line`, **không** từ `acc.open_item`, vì khoản mở là ảnh hiện tại còn báo cáo cần số dư đúng ngày.

   **Đọc phát sinh trong kỳ:**
   - `PL`: Nợ trừ Có phát sinh trong kỳ, **loại nguồn `CLOSING` và `OPENING`**. Dùng cho B02.
   - Vì là số ròng nên phiếu đảo tự trừ vào doanh thu (chỉ tiêu 01), không đi vào giảm trừ (02). Chỉ tiêu 02 chỉ lấy từ 521.

   **Tổng hợp:** `SUM` cộng trừ các chỉ tiêu khác.

   Chỉ tiêu điều chỉnh giảm (hao mòn, dự phòng, cổ phiếu quỹ) dùng `NET`, nên tự ra số âm; PDF và Excel in số âm trong ngoặc. Mỗi tài khoản lá loại 1–4 của Phụ lục II, ứng với mỗi nhãn hợp lệ của nó, rơi vào đúng một chỉ tiêu B01 ở mỗi bên số dư. `StatementTemplatesTest` ghim điều này.

4. **Ngắn hạn, dài hạn, tương đương tiền, lãi vay: nhãn trên tài khoản chi tiết.** `acc.account.report_tag` nhận một trong ba giá trị dưới đây; trống nghĩa là ngắn hạn. Nhãn được kiểm theo nút danh mục (`422 MEP-ACC-REPORT-TAG-INVALID`):

   | Nhãn | Nghĩa | Đặt được dưới |
   |---|---|---|
   | `LONG_TERM` | Dài hạn | 1281, 1282, 1283, 1288, 131, 331, 1362, 1363, 1368, 3362, 3363, 3368, 1388, 338, 141, 244, 344, 242, 335, 3411, 3412, 3431, 352, 153, 154, 2288, 2293 |
   | `CASH_EQUIVALENT` | Tương đương tiền (chỉ tiêu 112, và là tiền của B03) | 1281, 1288 |
   | `INTEREST` | Chi phí lãi vay (chỉ tiêu 23 của B02 và 04 của B03) | 635, 335, 242 |

   Nhãn của một số hiệu hạch toán là nhãn của tài khoản chi tiết dài nhất làm tiền tố của nó (kể cả chính nó) mà có nhãn. Nhãn sửa được (`PUT /api/accounts/{id}`) và áp cho mọi kỳ, cả kỳ đã khóa.

   MEP không cho mở tài khoản con dưới tài khoản đã có bút toán (ADR 0032). Vì vậy tenant muốn tách 131, 331, 3411 dài hạn hoặc tách chi phí lãi vay khỏi 635 phải mở tài khoản chi tiết **trước** bút toán đầu tiên. Vay dài hạn đến hạn trả trong 12 tháng tới chuyển bằng phiếu kế toán giữa hai tài khoản chi tiết.

5. **Lợi nhuận chưa phân phối (421a, 421b).** Chưa có bút toán chuyển 4212 sang 4211 đầu năm, nên tách như sau:
   - Ký hiệu:
     - O = dư Có 4212 đến 31/12 năm trước;
     - T = số chuyển Nợ 4212 / Có 4211 trong năm, tính theo từng bút toán;
     - U = dư Có ròng của mọi tài khoản loại 5–9 đến ngày báo cáo (lãi, lỗ chưa kết chuyển); U₀ = phần đó đến 31/12 năm trước (lãi, lỗ năm trước chưa kết chuyển).
   - Công thức:
     - 421a = CNET(4211) + O − T + U₀;
     - 421b = CNET(4212) − O + T + U − U₀.
   - Có U nên B01 vẫn cân (270 = 440) cả khi tháng chưa kết chuyển. Báo cáo kèm cảnh báo `UNCLOSED_RESULT` khi U ≠ 0.

6. **Lưu chuyển tiền tệ theo phương pháp trực tiếp**, suy từ đối ứng trong từng bút toán:
   - **Tiền:** 111, 112, 113 và tài khoản mang nhãn `CASH_EQUIVALENT`.
   - **Bút toán được xét:** bút toán trong kỳ có dòng tiền, trừ nguồn `OPENING`. Mỗi dòng **không phải tiền** đóng góp (Có − Nợ) vào chỉ tiêu theo tài khoản của nó. Bút toán cân nên tổng đóng góp đúng bằng biến động tiền của bút toán, không cần phân bổ tỷ lệ.
   - **Không trình bày:** bút toán chỉ có dòng tiền (chuyển giữa 111 và 112).
   - **Chênh lệch tỷ giá:** bút toán của `FX_REVALUATION_RUN` dồn cả biến động tiền vào chỉ tiêu 61.
   - **Tiền đầu kỳ (60):** số dư tiền đến ngày trước kỳ, cộng dòng tiền `OPENING` trong kỳ. Vì vậy 70 = 50 + 60 + 61 bằng số dư tiền cuối kỳ (chỉ tiêu 110 của B01).
   - **Bảng phân loại** (`CashFlowClassifier`; khớp tiền tố dài nhất, quy tắc có nhãn đứng trước):

   | Tài khoản đối ứng | Thu | Chi |
   |---|---|---|
   | 511, 521, 131, 3387, 33311, 121 | 01 | 01 (số âm) |
   | 331, 15x, 62x, 632, 64x, 1331, 242, 335 | 02 | 02 |
   | 334 | 03 | 03 |
   | 635, 335, 242 mang nhãn `INTEREST` | 04 | 04 |
   | 3334 | 06 | 05 |
   | 333 khác, 136, 138, 141, 244, 336, 338, 344, 352, 353, 635 không nhãn, 711, 811 | 06 | 07 |
   | 211, 212, 213, 215, 217, 241, 1332 | 22 | 21 |
   | 1281, 1282, 1283, 1288 | 24 | 23 |
   | 221, 222, 2281, 2288 | 26 | 25 |
   | 515 | 27 | 27 |
   | 41111, 41112, 4112, 4118, 419 | 31 | 32 |
   | 3411, 3431, 3432 | 33 | 34 |
   | 3412 | 33 | 35 |
   | 332, 4211, 4212 | 36 | 36 |
   | 413 | 61 | 61 |

   - Tài khoản ngoài bảng thì vào 06 nếu là thu, 07 nếu là chi, kèm cảnh báo `UNCLASSIFIED_CASH_FLOW` liệt kê bút toán (tối đa 50).
   - Bút toán tiền gộp cặp phi tiền khác chỉ tiêu, như phiếu bán lẻ ghi cả giá vốn, làm luồng tiền bị thổi lên. Kế toán tránh bằng cách tách bút toán.
   - Phương pháp gián tiếp để sau.

7. **Cột so sánh** [CM]:
   - B01: số cuối kỳ (đến `to`) và số đầu năm (đến 31/12 năm trước).
   - B02 và B03: kỳ này và cùng kỳ năm trước. Tenant mới chuyển sang MEP không có số năm trước trong sổ cái nên cột này bằng 0 (nhập số liệu so sánh làm cùng việc nhập số dư đầu kỳ).

8. **Cảnh báo kèm báo cáo** (không chặn lập):
   - `UNCLOSED_RESULT`: còn số dư loại 5–9.
   - `UNCLASSIFIED_CASH_FLOW`.
   - `INTEREST_UNTAGGED`: 635 có phát sinh trong kỳ mà không tài khoản chi tiết nào dưới 635 mang nhãn lãi vay, nên chỉ tiêu 23 bằng 0.
   - `UNBALANCED`: 270 ≠ 440. Không xảy ra khi mọi số hiệu được phủ; nếu xuất hiện thì là lỗi của mẫu.

9. **Xuất file.**
   - PDF dựng bằng **Apache PDFBox 3** (Apache 2.0) với phông Liberation Sans đi kèm thư viện (SIL OFL), đủ dấu tiếng Việt.
   - Excel dựng bằng fastexcel (đã có).
   - Đầu trang ghi tên doanh nghiệp (`PlatformApi.tenantName()`), tên và mã mẫu, kỳ, nhãn "chính thức" hoặc "số liệu tạm", đơn vị tính VND.
   - Cuối trang có chỗ ký cho người lập biểu, kế toán trưởng và giám đốc.

## Hệ quả

**Được:**
- Ba báo cáo lập được cho bất kỳ khoảng tháng nào trong năm, từ sổ cái, không cần bảng mới ngoài một cột nhãn.
- Bộ số liệu tính tay quý 1/2027 ([`docs/phases/gd1/data/`](../phases/gd1/data/README.md)) chạy qua API phải ra đúng từng chỉ tiêu (`FinancialStatementIT`). Đó là cổng của GĐ 1.

**Giới hạn đã biết** (làm sau hoặc đối chiếu):
- Mã số và tên chỉ tiêu theo TT200 [CM].
- Chỉ tiêu tài sản sinh học (215, 2295) tạm ở mã 264 trong nhóm "Tài sản dài hạn khác" [CM].
- 332 vào 136 (khi dư Nợ) và 319 (khi dư Có) [CM]; 1383 vào 153 [CM].
- Không có 340 (cổ phiếu ưu đãi phân loại là nợ phải trả), 70/71 (lãi trên cổ phiếu) và nhóm nguồn kinh phí (TT99 bỏ tài khoản nguồn).
- Không có bản thuyết minh B09.
- Không có mẫu giữa niên độ dạng tóm lược. B02 giữa niên độ dạng đầy đủ chỉ có hai cột (thiếu cột lũy kế từ đầu năm).
- B03 xếp trả nợ mua TSCĐ qua 331 vào 02, không vào 21: sổ cái không biết khoản 331 nào là mua TSCĐ. Khi phiếu chi đóng được chứng từ ghi tăng thì phân loại theo chứng từ được đóng.
- Lỗi phân loại do bút toán gộp chỉ được phát hiện khi kế toán soát.
- Mỗi tài khoản chi tiết một nhãn: lãi vay trả trước hay phải trả dài hạn (242, 335) không mang được cả `LONG_TERM` lẫn `INTEREST`, nên lên chỉ tiêu ngắn hạn.
- Nhãn sửa bằng `PUT /api/accounts/{id}` (bỏ trống là gỡ) và áp ngược cho cả kỳ đã khóa: báo cáo xem lại của kỳ cũ có thể khác bản đã nộp cho tới khi có bản báo cáo đã ký.
- B01 đọc số dư bốn lần (hai cột, mỗi cột hai ngày) và B03 nạp mọi dòng của bút toán có tiền: tenant lớn xem cả năm có thể chạm `statement_timeout` 30 giây; đo lại khi có tải thật, khi đó gom số trong SQL.
- Bản PDF chưa có số trang.

**Phải làm thêm:**
- Chứng từ chuyển 4212 sang 4211 đầu năm.
- Bản báo cáo đã ký có mã băm (R10).
- Nhập số liệu so sánh năm trước.
- Bảng cân đối số phát sinh.
- Thuyết minh.

**Xem lại** khi:
- văn bản gốc TT99 được đối chiếu;
- có MFG-CLOSE (621, 622, 627, 154 sau kết chuyển giá thành);
- có hóa đơn và phiếu kho (dòng tiền theo chứng từ nguồn).

## Cập nhật 2026-12-25: sổ kế toán theo mẫu

Bảng cân đối số phát sinh và sáu sổ khác của Phụ lục III TT99 làm ở GĐ 5 lát 1b ([thiết kế GĐ 5 mục 10](../phases/gd5/thiet-ke.md)), cùng cách với báo cáo tài chính: tính từ sổ cái lúc xem, không lưu bản, xuất PDF và Excel. Điều 12, 13 TT99 (sửa mẫu, ký và lưu sổ điện tử) chưa đối chiếu toàn văn **[CM]**.
