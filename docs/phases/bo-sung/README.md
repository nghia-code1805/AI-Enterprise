# Bổ sung sau GĐ 5 · Nghiệp vụ còn thiếu trước khi dùng thật

- **Trạng thái:** Đang làm. Bản yêu cầu đã chốt; lát 1, 2, 3, 4 xong; kế tiếp là lát 5, bản thiết kế đã duyệt.
- **Tài liệu:** [bản yêu cầu](yeu-cau.md) · thiết kế [lát 1](thiet-ke-lat-1.md), [lát 2](thiet-ke-lat-2.md), [lát 3](thiet-ke-lat-3.md), [lát 4](thiet-ke-lat-4.md), [lát 5](thiet-ke-lat-5.md) · [số liệu tính tay](data/README.md)

## Việc chính

- [x] **Lát 1:** đảo phiếu thu, phiếu chi; phiếu thu hoàn lương; hủy tạm ứng
- [x] **Lát 2:** đảo hóa đơn mua; hàng trả nhà cung cấp; chi phí mua hàng
- [x] **Lát 3:** trả tiền khách; sửa thông tin đối tác; hủy, thay thế hóa đơn; hóa đơn thu nhập khác
- [x] **Lát 4:** thanh lý, ghi giảm; đảo ghi tăng tài sản và chi phí 242
- [ ] **Lát 5:** nộp thuế; thuế thu nhập doanh nghiệp; chuyển 4211; test cổng

## Cổng kiểm tra

- [ ] Bảy tình huống ở mục 10 của [bản yêu cầu](yeu-cau.md) khớp số tính tay (`BoSungGateIT`)

## Nhật ký

| Ngày | Việc |
|---|---|
| 2026-12-26 | Người dùng chốt 26 điểm của bản yêu cầu. Viết ADR 0067, thiết kế và số tính tay lát 1 |
| 2026-12-26 | Lát 1, phần 1a: đảo phiếu thu và phiếu chi nhà cung cấp (cơ chế đảo ở bộ hạch toán và công nợ, sao kê, lệnh chuyển tiền); đặc tả mục 6 và 14 (md, docx) và ADR 0049 dẫn NĐ 254/2026, TT 91/2026. Tình huống 1–3 khớp số tính tay (`FinanceReversalIT`). Kiểm: 1.283 test đơn vị, 1.338 test tích hợp qua, `ReportSpeedIT` bỏ qua; giao diện, smoke, nâng cấp từ bản 7b qua. Còn 1b: đảo phiếu chi lương, tạm ứng, bảo hiểm, thuế; phiếu thu hoàn lương; hủy tạm ứng |
| 2026-12-26 | Lát 1, phần 1b, xong lát 1: đảo phiếu chi lương, tạm ứng, bảo hiểm, thuế; phiếu thu hoàn lương (FIN-SAL-RET); hủy tạm ứng đã duyệt. Tình huống 4–7 khớp số tính tay (`SalaryReversalIT`, `PayrollIT`). Kiểm: 1.283 test đơn vị, 1.348 test tích hợp qua, `ReportSpeedIT` bỏ qua; giao diện, smoke, nâng cấp từ bản 1a qua. HawkScan không chạy được (tài khoản trả lỗi 402) |
| 2026-12-26 | Viết ADR 0068, thiết kế và số tính tay lát 2 (tình huống 8–14); người dùng duyệt 19 quyết định TK-129…TK-147 |
| 2026-12-26 | Lát 2, phần 2a: đảo hóa đơn mua hàng hóa, dịch vụ, tài sản (cổng điều kiện `SupplierInvoiceReversalCheck`, bút toán chia lại giá PUR-REVAL, thẻ tài sản "đã hủy", nhập lại được đúng số hóa đơn). Tình huống 10 và 12 khớp số tính tay (`SupplierInvoiceReversalIT`, `MaintenanceCostIT`). Kiểm: 1.283 test đơn vị, 1.357 test tích hợp qua, `ReportSpeedIT` bỏ qua; giao diện, smoke, nâng cấp từ bản 1b qua. HawkScan không chạy được (tài khoản trả lỗi 402). Còn 2b: hàng trả nhà cung cấp; 2c: chi phí mua hàng |
| 2026-12-26 | Lát 2, phần 2b: hàng trả nhà cung cấp (phiếu xuất `PURCHASE_RETURN`), chứng từ giảm công nợ (trả hàng, giảm giá), nhà cung cấp hoàn tiền (FIN-SUP-REF), danh sách lần nhận còn chờ bước nào. Tình huống 8, 9, 11 và phần trả hàng của 14 khớp số tính tay (`PurchaseReturnIT`). Kiểm: 1.283 test đơn vị, 1.368 test tích hợp qua, `ReportSpeedIT` bỏ qua; giao diện, smoke, nâng cấp từ bản 2a qua. HawkScan không chạy (tài khoản trả lỗi 402 từ trước). Còn 2c: chi phí mua hàng |
| 2026-12-26 | Lát 2, phần 2c, xong lát 2: chi phí mua hàng trên hóa đơn dịch vụ, chia cho các lần nhận theo giá trị, số lượng hoặc nhập tay (`pur.landed_cost_allocation`, thêm dòng vào quy tắc PUR-SVC). Tình huống 13 khớp số tính tay, cả bình quân và FIFO (`LandedCostIT`). Kiểm: 1.283 test đơn vị, 1.375 test tích hợp qua, `ReportSpeedIT` bỏ qua; giao diện, smoke, nâng cấp từ bản 2b qua. HawkScan không chạy (tài khoản trả lỗi 402 từ trước) |
| 2026-12-26 | Đọc Điều 10 Thông tư 91/2026 (bản Công báo) và Điều 7, 9 Nghị định 254/2026. Viết ADR 0069, thiết kế và số tính tay lát 3 (tình huống 15–22). Người dùng duyệt TK-148…TK-167 |
| 2026-12-26 | Lát 3, phần 3a: phiếu chi trả tiền khách hàng theo từng khoản đang nợ khách (`CUSTOMER_REFUND`, FIN-CUS-REF, cổng `CustomerCredits`), đề nghị sửa tên, mã số thuế đối tác đã duyệt (`md.partner_identity_change`), cặp tách nhiệm `SOD-CUSTOMER-BANK-PAYMENT`. Tình huống 15 và phần mã số thuế của 22 khớp (`CustomerRefundIT`, `PartnerIdentityChangeApiIT`). Kiểm: 1.283 test đơn vị, 1.386 test tích hợp qua, `ReportSpeedIT` bỏ qua; giao diện, smoke, nâng cấp từ bản 2c qua. HawkScan không chạy (tài khoản trả lỗi 402 từ trước). Còn 3b: hủy, thay thế hóa đơn; 3c: hóa đơn thu nhập khác |
| 2026-12-26 | Lát 3, phần 3b: hủy hóa đơn bán, chứng từ trả lại bị từ chối phát hành dứt khoát; hóa đơn thay thế (việc `EINVOICE_REPLACE`, SAL-INV-REV, tiền đã thu theo sang hóa đơn mới qua `acc.replaced_document`); bản chụp người mua trên hóa đơn; báo cáo doanh thu và phần chưa lên hóa đơn tính cả hóa đơn thay thế. Tình huống 16, 17, 19, 20 và phần hóa đơn của 22 khớp số tính tay; tình huống 18 kiểm với cỡ hóa đơn khác và thuế ưu đãi 5% của dữ liệu test (`InvoiceCancellationIT`, `InvoiceReplacementIT`). Kiểm: 1.283 test đơn vị, 1.399 test tích hợp qua, `ReportSpeedIT` bỏ qua; giao diện, smoke, nâng cấp từ bản 3a qua. HawkScan không chạy (tài khoản trả lỗi 402 từ trước). Còn 3c: hóa đơn thu nhập khác |
| 2026-12-26 | Lát 3, phần 3c, xong lát 3: hóa đơn thu nhập khác vào 711 (`sal.invoice.kind`, `sal.invoice_income_line`, SAL-OTH), đi chung đường phát hành, thu tiền, hủy, thay thế với hóa đơn bán hàng. Tình huống 21 khớp số tính tay (`OtherIncomeInvoiceIT`). Kiểm: 1.283 test đơn vị, 1.402 test tích hợp qua, `ReportSpeedIT` bỏ qua; giao diện, smoke, nâng cấp từ bản 3b qua. HawkScan không chạy (tài khoản trả lỗi 402 từ trước) |
| 2026-12-26 | Viết ADR 0070, thiết kế và số tính tay lát 4 (tình huống 23–32), người dùng duyệt TK-168…TK-185. Chưa đọc được hướng dẫn tài khoản và cách lập B02, B03 của Thông tư 99, nên các điểm liên quan ghi [CM] |
| 2026-12-27 | Lát 4, phần 4a: chứng từ ghi giảm tài sản cố định và chi phí chờ phân bổ (`acc.asset_disposal`, tự ghi nốt khấu hao tháng ghi giảm, phiếu đảo), trạng thái thẻ "đã ghi giảm", bảng khấu hao và phân bổ bỏ qua thẻ đã đóng, thiết bị có thẻ đã ghi giảm. Tình huống 23–28 khớp số tính tay (`AssetDisposalIT`, `MaintenanceCostIT`, `OpeningBalanceIT`). Kiểm: 1.283 test đơn vị, 1.421 test tích hợp qua, `ReportSpeedIT` bỏ qua; giao diện, smoke, nâng cấp từ bản 3c qua. HawkScan không chạy (tài khoản trả lỗi 402 từ trước). Còn 4b |
| 2026-12-27 | Lát 4, phần 4b, xong lát 4: gắn hóa đơn bán, hóa đơn mua vào lần ghi giảm (`acc.asset_disposal_invoice`, thu, chi phí, lãi lỗ, danh sách lần nhượng bán chưa gắn hóa đơn), B02 trình bày lãi, lỗ thanh lý theo số thuần, B03 đưa tiền thanh lý vào chỉ tiêu 22, hóa đơn mua dịch vụ nhận tài khoản 811, đảo chứng từ ghi tăng tài sản và ghi nhận chi phí 242. Tình huống 29–32 khớp số tính tay (`AssetDisposalInvoiceIT`, `CardSourceReversalIT`). Kiểm: 1.283 test đơn vị, 1.433 test tích hợp qua, `ReportSpeedIT` bỏ qua; giao diện, smoke, nâng cấp từ bản 4a qua. HawkScan không chạy (tài khoản trả lỗi 402 từ trước) |
| 2026-12-27 | Viết ADR 0071, thiết kế và số tính tay lát 5 (tình huống 33–40 và bộ số của cổng), người dùng duyệt TK-186…TK-205. Chưa đọc được văn bản gốc NĐ 252/2026, NĐ 320/2025, NĐ 398/2026, nên các điểm liên quan ghi [CM] |
