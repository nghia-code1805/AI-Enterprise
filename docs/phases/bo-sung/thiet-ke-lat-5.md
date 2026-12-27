# Bổ sung · Bản thiết kế lát 5: nộp thuế, thuế thu nhập doanh nghiệp, chuyển lợi nhuận, test cổng

- **Trạng thái:** Đã duyệt (2026-12-27): người dùng duyệt cả 20 quyết định `TK-186`…`TK-205` ở mục 9. Các điểm [CM] cần kế toán xác nhận.
- **Đầu vào:** [bản yêu cầu](yeu-cau.md) (TX-1…TX-7, Q-23…Q-26), [ADR 0071](../../adr/0071-thue-tndn-va-chuyen-loi-nhuan-dau-nam.md), [ADR 0040](../../adr/0040-khau-tru-thue-gtgt.md), [ADR 0042](../../adr/0042-ket-chuyen-xac-dinh-ket-qua-acc-close.md). Số tính tay ở [data/README.md](data/README.md), tình huống 33–40 và phần "Cổng".
- **[CM]** là điểm cần kế toán đối chiếu.

## 1. Phạm vi

| Có | Không |
|---|---|
| Phiếu chi nộp thuế: GTGT, thu nhập doanh nghiệp, các loại khác của nhóm 333 | Thuế thu nhập cá nhân: giữ đường riêng của bảng lương |
| Chứng từ thuế thu nhập doanh nghiệp theo quý và theo năm | Tờ khai, hoàn thuế, tính tiền chậm nộp |
| Gợi ý thuế suất; ô giảm thuế theo phần trăm | Tự nhận ra chi phí không được trừ; nhiều mức thuế suất trong một chứng từ |
| Bảng theo dõi năm: thuế từng quý, đã nộp, mức 80%, lỗ còn chuyển | Thuế hoãn lại (8212), thuế tối thiểu toàn cầu (82112) |
| Chuyển 4212 sang 4211 đầu năm | Chia lợi nhuận, trích quỹ |
| Test cổng `BoSungGateIT` | |

## 2. Căn cứ

Chưa đọc được văn bản gốc nào trong bảng này. Kế toán cần đối chiếu trước khi dùng thật.

| Nội dung | Nguồn |
|---|---|
| Tạm nộp quý: hạn là ngày cuối của tháng đầu quý sau. Bốn quý phải nộp ít nhất 80% số quyết toán năm; thiếu thì tính chậm nộp từ sau hạn quý 4 (NĐ 252/2026, Điều 24, từ 01/07/2026) | [MISA SME](https://sme.misa.vn/350067/tam-nop-thue-tndn/), [MISA ASP](https://asp.misa.vn/tt/kien-thuc/tam-nop-thue-tndn) |
| Mức 15% và 17% xét theo tổng doanh thu **năm trước**: bán hàng chưa trừ giảm trừ, cộng tài chính, cộng thu nhập khác. Năm trước chưa đủ 12 tháng thì quy đổi ra 12 tháng. Công ty con, công ty liên kết có thể bị loại (NĐ 320/2025, Điều 11) | [Báo Pháp luật](https://doanhnhan.baophapluat.vn/ap-dung-thue-suat-15-va-17-cho-doanh-nghiep-nho-quy-tac-tinh-doanh-thu-va-dieu-kien-loai-tru.md) |
| Lỗ chuyển tối đa 5 năm kể từ năm sau năm lỗ; lỗ quý trước bù vào quý sau cùng năm (NĐ 320/2025, Điều 7) | [MISA SME](https://sme.misa.vn/350011/nghi-dinh-320-ve-thue-tndn/) |
| Giảm 30% thuế phải nộp năm 2026 và 2027 khi doanh thu năm không quá 10 tỷ (NĐ 398/2026) | [Crowe](https://www.crowe.com/vn/vi-vn/news/30-percent-pit-and-cit-cut-for-the-2026-2027-for-business-with-under-vnd-10b-revenue), [Báo Hà Tĩnh](https://hatinh.gov.vn/vi/bai-viet/chinh-thuc-giam-30-thue-thu-nhap-doanh-nghiep-ho-kinh-doanh) |
| Tạm tính Nợ 8211 / Có 3334; quyết toán thấp hơn thì Nợ 3334 / Có 8211 (Thông tư 99) | [Kế toán Thiên Ưng, TK 821](https://ketoanthienung.net/cach-hach-toan-tk-821-theo-thong-tu-99.htm) |
| Đầu năm: lãi Nợ 4212 / Có 4211, lỗ Nợ 4211 / Có 4212 (Thông tư 99) | [MISA AMIS, TK 421](https://amis.misa.vn/256979/hach-toan-tai-khoan-421-theo-thong-tu-99/) |

**Hai nguồn nói khác nhau** về số tạm nộp quý: một bên tính theo kết quả riêng của quý, một bên tính lũy kế từ đầu năm. Bản này tính lũy kế (TK-186).

## 3. Dữ liệu

| Bảng | Nội dung |
|---|---|
| `fin.payment_tax_line` | Dòng của phiếu nộp thuế: loại thuế, số hiệu tài khoản, kỳ, số tiền |
| `acc.income_tax_run` | Chứng từ thuế: loại quý hay năm, kỳ, lợi nhuận lấy từ sổ, thuế suất, phần trăm giảm, thuế lũy kế, số đã ghi, số ghi kỳ này |
| `acc.income_tax_run_item` | Dòng nhập tay: điều chỉnh tăng, giảm, thu nhập miễn thuế, lỗ của một năm |
| `acc.profit_transfer`, `acc.profit_transfer_line` | Chứng từ chuyển lợi nhuận; mỗi tài khoản 4212 một dòng |
| `plt.legal_param` | Bảy tham số mới, đơn vị mới `YEARS` |

| Tham số | Giá trị nạp sẵn |
|---|---|
| `cit.rate.standard`, `cit.rate.small`, `cit.rate.micro` | 20%, 17%, 15% |
| `cit.revenue.small`, `cit.revenue.micro` | 50 tỷ, 3 tỷ |
| `cit.loss_carry.years` | 5 năm |
| `cit.provisional.min` | 80% |

## 4. Phiếu chi nộp thuế (TX-1, TX-2)

`POST /api/payments` với `kind = TAX`. Dùng chung quyền, dãy số, luồng duyệt, đăng nhập hai lớp, đảo phiếu và khớp sao kê với các phiếu chi khác. Người nhận là tên kho bạc hoặc cơ quan thuế, nhập tay. Phiếu này không vào lệnh chuyển tiền, như phiếu nộp bảo hiểm.

Mỗi phiếu 1–20 dòng: loại thuế, kỳ (`2026-06`, `2026-Q2` hoặc `2026`), số tiền. Tổng dòng bằng số chi.

| Loại thuế | Tài khoản |
|---|---|
| `VAT`, `VAT_IMPORT` | 33311, 33312 |
| `CORPORATE_INCOME` | 3334 |
| `EXCISE`, `CUSTOMS`, `NATURAL_RESOURCE`, `LAND` | 3332, 3333, 3336, 3337 |
| `ENVIRONMENT`, `OTHER` | 33381, 33382 |
| `FEE`: phí, lệ phí, tiền phạt, tiền chậm nộp | 3339 |

- Doanh nghiệp mở tài khoản chi tiết thì ghi số hiệu chi tiết ở dòng; số hiệu phải thuộc đúng nhóm.
- Tiền phạt, chậm nộp: kế toán ghi Nợ 811 / Có 3339 bằng phiếu kế toán trước, rồi mới nộp **[CM]**.

**Số còn phải nộp của một kỳ** = số dư Có tới cuối kỳ thuế − số đã nộp sau ngày đó. Nhờ vậy, thuế GTGT tháng 7 phát sinh trước ngày 20/07 không lẫn vào số phải nộp của tháng 6. Xem ở `GET /api/payments/tax-dues?period=`.

Cảnh báo, không chặn:

- Nộp nhiều hơn số còn phải nộp, có tính phiếu nộp thuế khác đang chờ duyệt hoặc chờ ghi sổ.
- Nộp GTGT mà cuối kỳ còn thuế đầu vào chưa khấu trừ: chưa chạy chứng từ khấu trừ của tháng.

## 5. Chứng từ thuế thu nhập doanh nghiệp (TX-3, TX-4)

`/api/income-tax-runs`, loại `INCOME_TAX_RUN`, số `TNDN-…`, lưu 10 năm, tách nhiệm `FULL`, quyền mới `accounting.income-tax:read|create|approve`. Luồng duyệt chọn theo giá trị tuyệt đối của số ghi kỳ này. Ngày chứng từ là ngày cuối quý, hoặc 31/12 với chứng từ năm.

### 5.1 Cách tính

| Bước | Cách lấy |
|---|---|
| 1. Lợi nhuận trước thuế | Sổ cái từ 01/01 tới ngày chứng từ, đúng chỉ tiêu 50 của B02 |
| 2. Thu nhập trước khi trừ lỗ | (1) + điều chỉnh tăng − điều chỉnh giảm − thu nhập miễn thuế |
| 3. Thu nhập tính thuế | (2) − lỗ được chuyển; âm thì lấy 0 |
| 4. Thuế lũy kế | (3) × thuế suất × (100% − phần trăm giảm), làm tròn một lần ở cuối |
| 5. Số ghi kỳ này | (4) − số các chứng từ thuế đã ghi sổ trong năm − số đã ghi ngoài chứng từ |

Số (5) dương thì Nợ 82111 / Có 3334, âm thì Nợ 3334 / Có 82111. Bằng 0 thì chứng từ vẫn duyệt được, không có bút toán. Người lập chọn được tài khoản chi tiết dưới 82111 và 3334.

### 5.2 Phần kế toán nhập

- **Dòng điều chỉnh** (tối đa 100) có loại, diễn giải và số tiền **lũy kế từ đầu năm**. Lập chứng từ mới thì hệ thống chép sẵn dòng của chứng từ trước trong năm.
- **Lỗ được chuyển:** mỗi dòng một năm lỗ, trong 5 năm trước. Tổng không vượt thu nhập ở bước 2 (`422 MEP-ACC-INCOME-TAX-INVALID`). Vượt số lỗ hệ thống biết của năm đó thì chỉ cảnh báo, vì năm đó có thể chưa dùng hệ thống.
- **Thuế suất:** hệ thống gợi ý từ doanh thu năm trước trên sổ (Có 511, 515, 711, không trừ 521). Sổ không có số liệu từ tháng 1 năm trước thì không gợi ý. Nhập khác gợi ý, hoặc không có gợi ý, thì phải nêu lý do.
- **Phần trăm giảm thuế** (0–100), kèm lý do, ví dụ 30 theo NĐ 398/2026.
- **Số liệu ngoài hệ thống:** lợi nhuận trước ngày chuyển đổi (chỉ khi bắt đầu dùng giữa năm), và thuế đã ghi 82111 bằng phiếu kế toán trong năm. Đều kèm lý do.

Trên chứng từ có thêm số phát sinh 82111 không thuộc chứng từ thuế nào, để kế toán biết khi nào cần nhập ô cuối.

### 5.3 Trình tự

- Mỗi năm một chứng từ chưa ghi sổ. Một kỳ có thể có nhiều chứng từ đã ghi sổ; chứng từ sau ghi phần chênh.
- Đã ghi sổ quý sau thì không lập quý trước nữa. Đã có chứng từ năm thì chỉ lập thêm chứng từ năm.
- Lúc trình và mỗi lần duyệt, số lấy từ sổ và từ chứng từ trước phải còn đúng (`409 MEP-ACC-INCOME-TAX-STALE`, `POST …/recalculate`).
- `POST …/{id}/reverse` chỉ cho chứng từ ghi sổ gần nhất của năm, cùng ngày với chứng từ gốc, duyệt cần đăng nhập hai lớp.
- Còn chứng từ thuế chưa ghi sổ thì không khóa được kỳ chứa ngày của nó.
- Kết chuyển làm sau thuế. Đã kết chuyển trước thì lập chứng từ kết chuyển bổ sung như hiện nay.
- Nếu B02 kết thúc ở cuối quý, có lãi mà quý đó chưa có chứng từ thuế, báo cáo kèm cảnh báo `INCOME_TAX_MISSING`.

**Quyết toán khi tháng 12 đã khóa [CM]:** mở lại kỳ rồi lập chứng từ năm. Chênh lệch nhỏ, kỳ không mở lại được thì kế toán ghi vào năm sau bằng phiếu kế toán; chứng từ thuế năm sau không lấy nhầm số đó.

### 5.4 Bảng theo dõi năm (TX-5)

`GET /api/income-tax-runs/summary?year=`:

- Từng quý và cả năm: thuế đã ghi, đã nộp, còn phải nộp.
- Mức 80%: tổng đã nộp cho bốn quý tới hết 31/01 năm sau, so với 80% thuế cả năm, và số thiếu. Đọc phiếu nộp thuế qua `FinanceApi`; số nộp ghi bằng phiếu kế toán không tính vào.
- Lỗ từng năm hệ thống biết: số lỗ, đã chuyển, còn lại, năm cuối được chuyển.

## 6. Chuyển lợi nhuận đầu năm (TX-6, TX-7)

`/api/profit-transfers`, loại `PROFIT_TRANSFER`, số `CLN-…`, lưu 10 năm, tách nhiệm `FULL`, quyền mới `accounting.profit-transfer:read|create|approve`. Người lập chọn năm; ngày luôn là 01/01.

- **Số còn phải chuyển** của mỗi tài khoản 4212 = số dư cuối năm trước − số đã chuyển sang 4211 trong năm. Tính cả bút toán chuyển mà kế toán tự ghi bằng phiếu kế toán.
- Dư Có thì Nợ 4212 / Có 4211, dư Nợ thì ngược lại. Bên nhận là 4211 hoặc một tài khoản chi tiết của nó.
- Năm trước phải kết chuyển xong: không còn số dư doanh thu, chi phí, 911 (`422 MEP-ACC-PROFIT-TRANSFER-INVALID`).
- Năm trước ghi thêm bút toán thì lập chứng từ bổ sung cho phần còn lại. Mỗi năm một chứng từ chưa ghi sổ.
- Lúc trình và mỗi lần duyệt, số tính lại phải trùng (`409 MEP-ACC-PROFIT-TRANSFER-STALE`).
- Đảo ghi cùng ngày 01/01, duyệt cần đăng nhập hai lớp.
- **Khóa tháng 1** bị chặn khi còn số phải chuyển, hoặc còn chứng từ chuyển chưa ghi sổ. Mở lại tháng 12 thì phải mở lại tháng 1 trước, nên lúc sửa năm trước điều kiện này được xét lại.

B01 không đổi cách lập: chỉ tiêu 421a, 421b đã tính đúng cả trước và sau khi chuyển (ADR 0043).

## 7. Hạch toán và báo cáo

| Việc | Nợ | Có | Cách ghi |
|---|---|---|---|
| Nộp thuế, FIN-TAX | Tài khoản thuế của từng dòng | Tài khoản quỹ | Quy tắc hạch toán, sự kiện mới |
| Đảo phiếu nộp thuế | Ảnh đổi bên | Ảnh đổi bên | FIN-PAY-REV có sẵn |
| Thuế tăng | 82111 | 3334 | Chứng từ ghi thẳng |
| Thuế giảm | 3334 | 82111 | Chứng từ ghi thẳng |
| Chuyển lãi | 4212 | 4211 | Chứng từ ghi thẳng |
| Chuyển lỗ | 4211 | 4212 | Chứng từ ghi thẳng |

**B03 [CM]:** nộp thuế GTGT hiện rơi vào chỉ tiêu 01 (trừ vào tiền bán hàng), vì sổ xếp 33311 theo khách hàng. Với phiếu chi, sửa thành chỉ tiêu 07. Phiếu đảo nộp thuế trừ vào đúng chỉ tiêu 05 hoặc 07 của phiếu gốc, không thành tiền thu khác.

Nộp thừa thì 3334 dư Nợ và hiện ở chỉ tiêu 153 của B01, như hiện nay.

## 8. Quyền

| Quyền mới | Nhân viên kế toán | Kế toán trưởng |
|---|---|---|
| `accounting.income-tax:read` | ✓ | ✓ |
| `accounting.income-tax:create` | ✓ | |
| `accounting.income-tax:approve` | | ✓ |
| `accounting.profit-transfer:read` | ✓ | ✓ |
| `accounting.profit-transfer:create` | ✓ | |
| `accounting.profit-transfer:approve` | | ✓ |

Phiếu nộp thuế dùng quyền phiếu chi sẵn có.

## 9. Quyết định đã duyệt

| Mã | Quyết định | Vì sao | Mục |
|---|---|---|---|
| TK-186 | Thuế tính lũy kế từ đầu năm rồi trừ số đã ghi **[CM]** | Lỗ quý trước tự bù; sổ quý trước đổi thì quý sau tự sửa | 5.1 |
| TK-187 | "Số đã ghi" chỉ lấy từ chứng từ thuế; 82111 ghi tay thì hiện ra để nhập | Không nuốt nhầm phần sửa thuế của năm trước | 5.2 |
| TK-188 | Điều chỉnh nhập lũy kế, chép sẵn từ chứng từ trước | Cùng cách với lợi nhuận; không phải nhập lại mỗi quý | 5.2 |
| TK-189 | Chỉ gợi ý thuế suất khi sổ có số liệu từ tháng 1 năm trước | Gợi ý từ số thiếu dễ ra mức thấp sai | 5.2 |
| TK-190 | Thêm ô phần trăm giảm thuế **[CM]** | Mức giảm 30% đang áp dụng cho năm 2026 và 2027; bản yêu cầu chưa có | 5.2 |
| TK-191 | Lỗ vượt số hệ thống biết thì chỉ cảnh báo | Lỗ có thể có từ trước khi dùng hệ thống | 5.2 |
| TK-192 | Cho duyệt chứng từ 0 đồng | Năm lỗ cần có chứng từ để theo dõi lỗ được chuyển | 5.1 |
| TK-193 | Nhiều chứng từ mỗi kỳ, không quay lại quý trước, đảo từ sau về trước | Số tính lũy kế nên thứ tự phải đúng | 5.3 |
| TK-194 | Quên lập thuế thì B02 cảnh báo, không chặn khóa kỳ | Có doanh nghiệp được miễn thuế hoặc tự ghi bằng phiếu kế toán | 5.3 |
| TK-195 | Tháng 12 đã khóa thì mở lại, hoặc ghi chênh lệch nhỏ sang năm sau **[CM]** | Theo hướng dẫn về sai sót không trọng yếu của 821 | 5.3 |
| TK-196 | Mức 80% tính trên số **đã nộp** cho bốn quý tới 31/01; không tính tiền chậm nộp **[CM]** | Theo cách hai nguồn diễn giải Điều 24 NĐ 252/2026 | 5.4 |
| TK-197 | Nộp thuế là loại phiếu chi mới, một phiếu nhiều loại thuế | Giấy nộp tiền thường gồm nhiều khoản | 4 |
| TK-198 | Số còn phải nộp tính theo kỳ thuế và cho cả doanh nghiệp | Không lẫn thuế phát sinh sau kỳ; cùng phạm vi với báo cáo tài chính | 4 |
| TK-199 | Cảnh báo khi chưa khấu trừ GTGT của kỳ | Nếu không sẽ nộp cả phần được khấu trừ | 4 |
| TK-200 | B03: nộp GTGT bằng phiếu chi vào chỉ tiêu 07 **[CM]** | Hiện đang làm giảm tiền thu bán hàng | 7 |
| TK-201 | Chuyển lợi nhuận theo từng tài khoản chi tiết 4212 | Doanh nghiệp có thể tách lợi nhuận theo hoạt động | 6 |
| TK-202 | Bút toán chuyển ghi tay cũng được tính là đã chuyển | Doanh nghiệp đang dùng có thể đã tự chuyển | 6 |
| TK-203 | Thêm sáu quyền ở mục 8 | Tách người lập và người duyệt như chứng từ cuối kỳ khác | 8 |
| TK-204 | Nạp sẵn bảy tham số ở mục 3 **[CM]** | Như tham số lương; sai thì bên vận hành thêm dòng mới | 3 |
| TK-205 | Test cổng gồm hai câu chuyện: thương mại cả năm và lương | Tính lương cần khai báo riêng; tách ra thì số tính tay kiểm được | 10 |

## 10. Chia phần, test, triển khai

| Phần | Nội dung |
|---|---|
| 5a | Phiếu chi nộp thuế, FIN-TAX, B03; chuyển lợi nhuận đầu năm |
| 5b | Tham số, chứng từ thuế thu nhập doanh nghiệp, bảng theo dõi năm, cảnh báo B02 |
| 5c | `BoSungGateIT` |

**Test phải có:**

- Tình huống 33–40 và phần "Cổng" ở [data/README.md](data/README.md), so đúng từng số.
- Lợi nhuận của chứng từ thuế bằng chỉ tiêu 50 của B02 cùng khoảng ngày.
- Từng điều kiện ở mục 5.3 và 6; hai lý do cùng lúc thì báo cả hai.
- Ghi bút toán vào quý giữa lúc trình và lúc duyệt: báo STALE, tính lại thì qua.
- Chạy cùng lúc: hai chứng từ thuế cùng năm; duyệt chuyển lợi nhuận và khóa tháng 1. Chỉ một bên qua.
- Số còn phải nộp: hai phiếu cùng kỳ, phiếu đang chờ duyệt, phiếu bị đảo.
- Phiếu nộp thuế không vào lệnh chuyển tiền, khớp được với sao kê, đảo được.
- Mã băm của phiếu chi loại cũ không đổi.
- Doanh nghiệp khác không thấy chứng từ, số nộp.

**Triển khai:**

- Một loại sự kiện mới: dừng core-worker cũ trước khi nâng cấp.
- Doanh nghiệp đang dùng thêm tay quy tắc FIN-TAX và giao sáu quyền mới.
- Doanh nghiệp chưa chuyển lợi nhuận năm nay mà tháng 1 còn mở thì sẽ bị chặn khóa tháng 1 cho tới khi chuyển.
