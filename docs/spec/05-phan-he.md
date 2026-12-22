# 5. Chi tiết từng phân hệ

Mỗi phân hệ sở hữu một schema PostgreSQL riêng (trong ngoặc ở cột đầu); chỉ phân hệ đó được ghi vào các bảng của mình.

| Phân hệ | Chức năng chính | Chứng từ chính | Bảng dữ liệu cốt lõi |
|---|---|---|---|
| Nền tảng (`plt`) | Tenant và gói thuê bao; người dùng, vai trò, quyền theo đơn vị; luồng phê duyệt cấu hình được; đánh số chứng từ; nhật ký thay đổi; đính kèm; tham số pháp lý | — | `tenant, app_user, role, approval_flow, doc_sequence, audit_log, legal_param` |
| Dữ liệu chủ (`md`) | Xem [mục 3](03-du-lieu-chu.md) | — | `org_unit, uom, customer, supplier, customer_bank_account, supplier_bank_account, customer_supplier_link, item, uom_conversion, warehouse, location, currency, exchange_rate` |
| Bán hàng (`sal`) | Bảng giá, chiết khấu, báo giá, đơn hàng, hạn mức công nợ, giao hàng, hóa đơn điện tử, hàng trả lại; CRM cơ bản (cơ hội, lịch chăm sóc) | Báo giá, đơn bán, hóa đơn | `price_list, quotation, sales_order, sales_order_line, invoice, invoice_line, sales_return` |
| Mua hàng (`pur`) | Đề nghị mua, báo giá nhà cung cấp, đơn mua, đối chiếu 3 chiều, đánh giá nhà cung cấp | Đề nghị mua, đơn mua, hóa đơn mua vào | `requisition, rfq, purchase_order, purchase_order_line, supplier_invoice` |
| Kho (`inv`) | Nhập, xuất, chuyển kho, kiểm kê; tồn theo lô, serial, vị trí; giữ hàng; tính giá xuất kho | Phiếu nhập, xuất, chuyển kho, kiểm kê | `stock_move` (một bảng cho mọi biến động), `stock_balance, lot, reservation, cost_layer` |
| Kế hoạch & Sản xuất (`mfg`) | BOM, routing, kế hoạch tổng (MPS), MRP, lệnh sản xuất, cấp phát NVL, báo cáo công đoạn, tiến độ, hiệu suất thiết bị (OEE) cơ bản | Lệnh sản xuất, phiếu báo công đoạn | `bom, bom_line, routing, routing_op, work_center, mrp_run, production_order, operation_report` |
| Chất lượng (`qms`) | Tiêu chuẩn kiểm tra theo mặt hàng; kiểm tra đầu vào, trong quá trình, thành phẩm; xử lý hàng không phù hợp | Phiếu kiểm tra, phiếu xử lý lỗi (NCR) | `inspection_plan, inspection, ncr` |
| Nhân sự – Tiền lương (`hr`) | Hồ sơ, hợp đồng, ca, chấm công, nghỉ phép, tăng ca, lương thời gian và lương sản phẩm, bảo hiểm, thuế TNCN | Hợp đồng, bảng công, bảng lương | `employee, contract, dependent, timesheet, leave_request, pay_period, pay_component, payslip, payslip_line` |
| Kế toán (`acc`) | Sổ cái; công nợ phải thu, phải trả theo từng hóa đơn; TSCĐ và khấu hao; chi phí chờ phân bổ; giá thành; thuế; báo cáo tài chính theo TT99; khóa sổ | Phiếu kế toán, chứng từ bù trừ công nợ, chứng từ ghi tăng TSCĐ, chứng từ chạy khấu hao, chứng từ ghi nhận chi phí chờ phân bổ, chứng từ chạy phân bổ, chứng từ khấu trừ thuế GTGT, chứng từ đánh giá lại ngoại tệ, chứng từ kết chuyển xác định kết quả, bảng giá thành | `system_account, account, posting_rule, journal_entry, journal_line, journal_voucher, journal_voucher_line, open_item, clearing, clearing_line, netting_voucher, netting_voucher_line, fixed_asset, asset_acquisition, depreciation_run, depreciation_run_line, deferred_expense, deferred_expense_recognition, allocation_run, allocation_run_line, vat_deduction_run, vat_deduction_run_line, fx_revaluation_run, fx_revaluation_run_line, closing_run, closing_run_line, cost_sheet, fiscal_period` |
| Tài chính (`fin`) | Quỹ tiền mặt, tài khoản ngân hàng, thu chi, đối chiếu sao kê, kế hoạch dòng tiền, ngân sách, khoản vay | Phiếu thu, phiếu chi, ủy nhiệm chi | `cash_account, receipt, receipt_line, payment, payment_line, bank_statement, bank_statement_line, budget, loan` |
| Báo cáo & phân tích (`bi`) | Chỉ đọc: doanh thu, biên lợi nhuận theo sản phẩm, vòng quay tồn kho, tỷ lệ phế phẩm, chi phí nhân công trên sản phẩm, dòng tiền | — | Bảng tổng hợp, materialized view |

Bảo trì thiết bị (CMMS), lập lịch chi tiết (APS), kho nâng cao (WMS), quản lý vòng đời sản phẩm (PLM) để ở giai đoạn mở rộng ([mục 13](13-lo-trinh.md)).

> Bảng `system_account` của `acc` là bảng dùng chung mọi tenant (không có `tenant_id`, ứng dụng chỉ đọc): danh mục tài khoản theo Thông tư 99 (Phụ lục II), mỗi số hiệu một dòng, đổi bằng migration. Bảng `account` là tài khoản chi tiết của từng tenant, mở dưới một tài khoản cấp 1 của danh mục ([ADR 0029](../adr/0029-he-thong-tai-khoan-tt99.md)).

> Bảng `plt` còn có thêm (nêu ở các mục khác): `permission, role_permission, user_role, approval_flow_level, document_event` ([mục 10](10-phan-quyen.md)), `outbox_event` ([mục 9.4](09-kien-truc.md#94-luồng-sự-kiện--bút-toán-hàng-đợi-nằm-trong-postgresql)), `import_batch` ([mục 11](11-so-du-dau-ky.md)).
