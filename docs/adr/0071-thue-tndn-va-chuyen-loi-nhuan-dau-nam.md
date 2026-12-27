# ADR 0071: Thuế thu nhập doanh nghiệp và chuyển lợi nhuận đầu năm

- **Trạng thái:** Đã chấp nhận
- **Ngày:** 2026-12-27
- **Liên quan:** [mục 4](../spec/04-quy-trinh.md), [6](../spec/06-hach-toan.md), [8](../spec/08-nhan-su-luong.md); ADR 0027 (tham số pháp lý), 0036 (phiếu chi), 0040 (khấu trừ GTGT), 0042 (kết chuyển), 0043 (báo cáo tài chính); [bản yêu cầu bổ sung](../phases/bo-sung/yeu-cau.md) TX-1 đến TX-7, Q-23 đến Q-26

## Bối cảnh

Ba việc cuối kỳ còn phải làm bằng phiếu kế toán:

- Tính và ghi thuế thu nhập doanh nghiệp (82111 / 3334) theo quý và theo năm.
- Nộp thuế: phiếu chi hiện chỉ có thuế thu nhập cá nhân.
- Đầu năm chuyển lợi nhuận năm trước từ 4212 sang 4211. Quên thì 4212 gộp lợi nhuận hai năm.

Ba ràng buộc quyết định cách làm:

- Lợi nhuận kế toán khác thu nhập tính thuế. Phần khác (chi phí không được trừ, thu nhập miễn thuế, lỗ các năm trước) chỉ kế toán biết.
- Lỗ quý trước được bù vào lãi quý sau trong cùng năm, và sổ của quý trước còn có thể đổi sau khi đã tính thuế.
- `finance` không được gọi `accounting`, mà số còn phải nộp nằm trên sổ cái.

## Quyết định

1. **Tính lũy kế từ đầu năm.** Chứng từ `acc.income_tax_run` tính thuế của cả đoạn từ 01/01 tới cuối quý (hoặc cả năm), rồi trừ số các chứng từ trước trong năm đã ghi. Bút toán là phần chênh, tăng hoặc giảm.
2. **Hệ thống lấy lợi nhuận, kế toán nhập phần còn lại:** điều chỉnh tăng, giảm, thu nhập miễn thuế, lỗ được chuyển theo từng năm, thuế suất và phần trăm giảm thuế. Hệ thống gợi ý thuế suất, kế toán xác nhận.
3. **Thuế suất, ngưỡng doanh thu, số năm chuyển lỗ và tỷ lệ 80%** đọc từ `plt.legal_param`.
4. **Chuyển lợi nhuận là chứng từ riêng** `acc.profit_transfer`, ngày 01/01, tính từ số dư từng tài khoản 4212 cuối năm trước. Còn số chưa chuyển thì chưa khóa được tháng 1.
5. **Nộp thuế là một loại phiếu chi** (`TAX`), hạch toán theo sự kiện FIN-TAX. Số còn phải nộp đọc qua cổng `TaxBalances`: `finance` khai, `accounting` cài. Chiều ngược lại, `accounting` đọc số thuế đã nộp qua `FinanceApi`.
6. **Hai chứng từ kế toán ghi sổ trực tiếp** khi duyệt đủ cấp, không qua `acc.posting_rule`, như các chứng từ cuối tháng khác.

Phương án đã loại:

- **Tính riêng từng quý.** Lỗ quý trước không được bù, và bút toán ghi thêm vào quý đã tính thì không ai tính lại.
- **Lấy số dư 82111 trên sổ làm "đã ghi".** Phiếu kế toán sửa thuế của năm trước cũng nằm ở đó và sẽ bị bù trừ mất.
- **Tự nhận ra chi phí không được trừ.** Cần biết từng khoản chi có đủ chứng từ, trả bằng gì (Q-23).
- **Tự chọn thuế suất.** Năm đầu dùng hệ thống chưa có doanh thu năm trước; công ty con, công ty liên kết có luật riêng (Q-24).
- **Chỉ nhắc chuyển lợi nhuận.** Quên thì báo cáo cả năm sai mà không ai chặn (Q-26).

## Hệ quả

- Được: chạy lại quý sau là tự sửa sai của quý trước; không phải đảo.
- Được: tra được thuế của từng quý, từng khoản điều chỉnh, lỗ còn được chuyển.
- Mất: chỉ tính cho cả doanh nghiệp, không theo từng pháp nhân (Q-25), và chỉ một mức thuế suất cho mỗi chứng từ.
- Phải làm: `FinanceApi` có hàm đầu tiên, và quy tắc module 3 trong `CLAUDE.md` thêm việc `accounting` đọc hàm đó.
- Phải làm: đơn vị tham số mới `YEARS`.
- **[CM]** Chưa đọc được văn bản gốc của NĐ 252/2026, NĐ 320/2025, NĐ 398/2026; các số lấy từ bài phân tích. Định khoản 821, 3334, 421 lấy từ bản chép hướng dẫn của Thông tư 99.
- Xem lại khi: cần nhiều mức thuế suất trong một kỳ, tính theo pháp nhân, thuế hoãn lại (8212) hoặc thuế tối thiểu toàn cầu (82112).
