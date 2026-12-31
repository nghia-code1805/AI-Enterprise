# Thuật ngữ và tên trong code

Tài liệu viết tiếng Việt, code đặt tên tiếng Anh. Bảng này giữ hai bên khớp nhau. Tên bảng lấy đúng từ đặc tả ([mục 5](spec/05-phan-he.md)); tên lớp Java là tên dự kiến, đổi thì sửa ở đây trước.

## Đối tượng nghiệp vụ

| Tiếng Việt | Lớp Java (dự kiến) | Bảng | Module |
|---|---|---|---|
| Doanh nghiệp thuê | `Tenant` | `plt.tenant` | platform |
| Nhật ký trạng thái tenant (đăng ký, tạm ngưng, kích hoạt lại; chỉ thêm) | — | `plt.tenant_event` | platform |
| Đăng ký / tạm ngưng tenant bởi bên vận hành SaaS | `TenantOperatorService` (quyền `operator.tenant:create`/`update`, chỉ client dịch vụ) | — | platform |
| Danh sách tenant hoạt động cho job; kiểm tenant còn hoạt động | `TenantDirectory`; `TenantStatusChecker` | — | platform |
| Khởi tạo tenant mới (vai trò mẫu, quản trị viên đầu tiên) | `TenantProvisioner`, job `tenant-provisioning` | — | platform |
| Người dùng | `AppUser` | `plt.app_user` | platform |
| Vai trò / quyền / giao vai trò | `Role` / `Permission` / `UserRole` | `plt.role`, `plt.permission`, `plt.role_permission`, `plt.user_role` | platform |
| Cặp việc cần tách nhiệm | `DutyPair` (`DutyPairs`) | — | platform |
| Ngoại lệ tách nhiệm | `DutyException` | `plt.duty_exception` | platform |
| Vai trò mẫu | `DefaultRoleTemplates` / `DefaultRoleProvisioner` | — | platform |
| Luồng phê duyệt / cấp duyệt | `ApprovalFlow` / `ApprovalFlowLevel` | `plt.approval_flow`, `plt.approval_flow_level` | platform |
| Lịch sử hành động trên chứng từ (sửa, trình, trả về, duyệt) | `DocumentEvent` / `DocumentAction` | `plt.document_event` | platform |
| Sự cố toàn vẹn chứng từ (chứng từ đã ghi sổ có mã băm tính lại khác mã lưu lúc ghi sổ; job `document-integrity` hằng tháng; ADR 0044) | `DocumentIntegrityIssue`, `DocumentIntegrityJob` | `plt.document_integrity_issue` | platform |
| Mức tách nhiệm của người duyệt | `SeparationLevel` (`CREATOR`/`WORKFLOW`/`FULL`) | — | platform |
| Dòng con của chứng từ (đánh dấu để ghi lịch sử sửa) | `DocumentLine` | — | platform |
| Ngoại lệ tách nhiệm của Giám đốc (người duyệt đã sửa hoặc trình) | `SeparationException` | `plt.separation_exception` | platform |
| Ngoại lệ tách nhiệm lúc giao vai trò (một người giữ cả hai phía của một cặp việc) | `DutyExceptionReport`, `DutyPairs` | `plt.duty_exception` | platform |
| Người quản trị doanh nghiệp và ba luật quản trị (phạm vi, tự nâng quyền, người cuối cùng) | `AdminGuard` | — | platform |
| Loại luồng duyệt và cảnh báo cấu hình luồng | `ApprovalFlowTypes`, `FlowCoverage` | — | platform |
| Cài đặt của tenant | `TenantSetting` / `TenantSettingKey` | `plt.tenant_setting` | platform |
| Dãy số chứng từ | `DocSequence` | `plt.doc_sequence` | platform |
| Mã loại đứng đầu số chứng từ | `numberPrefix` | — (`DocumentEntity.numberPrefix()`) | platform |
| Loại luồng duyệt của chứng từ (chọn `plt.approval_flow` theo loại này thay cho loại chứng từ, ví dụ đơn bán vượt hạn mức đi luồng ngoại lệ) và cờ bắt buộc có luồng đã cấu hình (thiếu thì `MEP-PLT-APPROVAL-FLOW-MISSING`; GĐ 2, D-9) | `approvalFlowType`, `requiresConfiguredFlow` | — (`DocumentEntity`) | platform (`kernel`) |
| Ý kiến của người trình, trả về, duyệt | `comment` | `plt.document_event.comment` | platform |
| Cổng đặt "Đã ghi sổ" cho chứng từ nguồn, module nguồn cài, bộ hạch toán gọi cùng transaction ghi sổ (ADR 0033) | `DocumentPostingTarget` | — | platform (`kernel`) |
| Các trường chung mà sự kiện mang bút toán phải có (`documentType`, `documentId`, `docNo`, `docDate`, `orgUnitId`; ADR 0033) | `PostableEvent` | — | platform (`kernel`) |
| Dòng lịch sử chứng từ trả cho module nghiệp vụ | `DocumentHistoryEntry` | `plt.document_event` (`DocumentLifecycle.history`) | platform |
| Cổng đòi đăng nhập hai lớp trong code nghiệp vụ | `StepUp` | `platform.kernel.StepUp` (cài ở `internal.security`) | platform |
| Chữ người dùng gõ để tìm trong danh sách (`q`; không phân biệt dấu; ADR 0072) | `TextSearch` | hàm `plt.fold`, cột `search_text` của các danh mục | platform (`kernel`) |
| Mã và tên của một bản ghi để hiện thay cho id (`GET /api/labels/{loại}`; ADR 0072) | `EntityLabel`, `LabelSource` | — | platform (`kernel`), mỗi module cài loại của mình |
| Bản in của chứng từ, nội dung do module mô tả (ADR 0075) | `PrintedDocument`, `DocumentPrinter`, `PrintedFile` | — | platform |
| Mục lục chứng từ (một dòng mỗi chứng từ của mọi module, chỉ để tra cứu; ADR 0073) | `DocumentIndexRow`, `DocumentIndexWriter` | `plt.document_index` | platform |
| Mã chức năng của loại chứng từ (gốc của quyền xem, quyền duyệt) | `DocumentEntity.permissionBase()` | — | platform (`kernel`) |
| Hàng chờ duyệt của tôi (`GET /api/approvals/inbox`) | `ApprovalInboxService`, `ApprovalInboxItem` | — | platform |
| Việc chờ duyệt không phải chứng từ, do module góp vào hàng chờ | `ApprovalSource`, `ApprovalRequest` | — | platform (`kernel`), masterdata cài |
| Trạng thái duyệt của một chứng từ đối với người xem, và lý do không duyệt được | `DocumentApproval`, `ApprovalBlocker` | — | platform |
| Phạm vi đơn vị của một quyền (ADR 0074) | `DataScope`, `DataScopes` | — | platform (`kernel`) |
| Quyền chỉ có hiệu lực khi giao ở toàn doanh nghiệp (ADR 0074) | (`Permission.wholeTenant`) | `plt.permission.whole_tenant` | platform |
| Việc gửi sang hệ thống ngoài qua integration-gateway và kết quả gateway ghi về (ADR 0049) | `IntegrationJob`, `IntegrationResult` | `plt.integration_job`, `plt.integration_result` | platform |
| Cổng áp kết quả tích hợp của một loại việc, module nghiệp vụ cài (ADR 0049) | `IntegrationResultHandler` | — | platform (`kernel`) |
| Cổng gọi nhà cung cấp hóa đơn điện tử ở gateway (ADR 0049) | `EInvoiceProvider` | — | integration-gateway |
| Việc hóa đơn điện tử ở database của gateway, nhật ký gửi/nhận (ADR 0049) | `EInvoiceJobStore`, `EInvoiceWorker` | `gw.einvoice_job`, `gw.exchange_log` | integration-gateway |
| Nhật ký thay đổi | `AuditLog` | `plt.audit_log` | platform |
| Tham số pháp lý có ngày hiệu lực (chỉ bên vận hành thêm dòng, ADR 0027) | `LegalParamValue` (kết quả tra), `LegalParamService` | `plt.legal_param` | platform |
| Tra tham số pháp lý theo ngày nghiệp vụ | `PlatformApi.legalParam` | — | platform |
| Yêu cầu tạo, khóa hoặc mở lại tài khoản người dùng của tenant (`CREATE_USER`, `DISABLE_USER`, `ENABLE_USER`; hàng đợi cho đội vận hành `mep-ops`, ADR 0024) | `AccountRequest`, `AccountRequestService`, `AccountRequestOperatorService` | `plt.account_request` | platform |
| Tạo hồ sơ người dùng cho tài khoản đã tạo xong ở Keycloak | `AccountProvisioningJob`, `AccountProvisioner` | `plt.app_user` | platform |
| Hàng đợi sự kiện | `OutboxEvent` | `plt.outbox_event` | platform |
| Ghi nhận handler đã xử lý một sự kiện (mỗi cặp sự kiện–handler đúng một dòng) | `OutboxHandled` | `plt.outbox_handled` | platform |
| Thay đổi cho giao diện (change feed: mỗi dòng một đối tượng đã đổi, phiên bản cấp lúc commit) | `ChangeFeedStore` (dòng `ChangeFeedRow`) | `plt.change_feed` | platform |
| Mốc dọn change feed theo tenant (phiên bản lớn nhất đã dọn của từng tenant có dòng bị dọn) | — | `plt.change_feed_horizon` | platform |
| Khóa chống gửi trùng (phản hồi đã lưu theo header Idempotency-Key) | `IdempotencyRecord` (cột `idempotency_key`) | `plt.idempotency_record` | platform |
| Lần chạy job (nhật ký mỗi lần job của worker chạy) | `JobRun` | `plt.job_run` | platform |
| Lô nhập dữ liệu (nhập danh mục hàng loạt, ADR 0030; trạng thái `STAGED`/`COMMITTED`/`CANCELLED`) | `ImportBatch` | `plt.import_batch` | platform |
| Lỗi từng dòng của tệp nhập (dòng, cột, giá trị trong tệp, câu giải thích) | `ImportIssue`, `ImportIssueView` | cột `plt.import_row.errors` | platform |
| Dòng của lô nhập đang ở vùng tạm (chỉ có khi lô còn `STAGED`) | — (ghi bằng JDBC) | `plt.import_row` | platform |
| Loại danh mục nhập hàng loạt (cổng cắm do module làm chủ cài: `CUSTOMER`, `SUPPLIER`, `ITEM`, `WAREHOUSE`) | `ImportTarget` | — | platform (`kernel`), cài ở masterdata |
| Đơn vị tổ chức (pháp nhân, chi nhánh, nhà máy, phân xưởng, phòng ban, trung tâm chi phí) | `OrgUnit` | `md.org_unit` | masterdata |
| Địa chỉ, điện thoại của pháp nhân, chi nhánh (in trên sổ, chứng từ, hóa đơn) | `OrgUnit.address`, `OrgUnit.phone`, `LegalEntityInfo` | cột `md.org_unit.address`, `phone` | masterdata |
| Khách hàng / nhà cung cấp | `Customer` / `Supplier` | `md.customer`, `md.supplier` | masterdata |
| Đề nghị tăng hạn mức công nợ chờ duyệt (ADR 0050) | `CustomerCreditLimitChange` | `md.customer_credit_limit_change` | masterdata |
| Đề nghị sửa tên, mã số thuế của đối tác đã duyệt (ADR 0069) | `PartnerIdentityChange`, `PartnerKind` | `md.partner_identity_change` | masterdata |
| Trạng thái đề nghị tăng hạn mức (`PENDING`, `APPROVED`, `REJECTED`, `CANCELLED`; ba trạng thái sau là cuối) | `CreditLimitChangeStatus` | cột `md.customer_credit_limit_change.status` | masterdata |
| Phần chung của khách hàng và nhà cung cấp (lớp nền `@MappedSuperclass`, **không phải bảng**: hai bảng vẫn riêng, ADR 0008) | `Partner` | — | masterdata |
| Trạng thái của khách hàng, nhà cung cấp (`DRAFT` chờ duyệt, `ACTIVE`, `INACTIVE` = ngừng dùng, `CANCELLED` = bản nháp đã hủy; khác `MasterStatus` vì có bước duyệt) | `PartnerStatus` | cột `status` của `md.customer`, `md.supplier` | masterdata |
| Liên kết bù trừ khách hàng – nhà cung cấp | `CustomerSupplierLink` | `md.customer_supplier_link` | masterdata |
| Mặt hàng | `Item` | `md.item` | masterdata |
| Loại mặt hàng (NVL, bán thành phẩm, sản phẩm, hàng hóa, CCDC, dịch vụ; không đổi sau khi tạo) | `ItemType` | cột `md.item.item_type` | masterdata |
| Nhóm hạch toán của mặt hàng (nhãn để `acc.posting_rule` chọn TK 152/153/155/156; mặc định theo loại, nhóm dịch vụ chỉ cho dịch vụ) | `AccountingGroup` | cột `md.item.accounting_group` | masterdata |
| Loại thuế GTGT của mặt hàng (`STANDARD`, `REDUCED`, `ZERO`, `EXEMPT` không chịu thuế, `NOT_DECLARED` không kê khai tính nộp; thuế suất tra `vat.rate.*` ở `plt.legal_param` theo ngày, `MasterDataApi.vatRate`; GĐ 2, D-19) | `VatCategory` | cột `md.item.vat_category` | masterdata |
| Cách theo dõi tồn kho của mặt hàng (không, theo lô, theo số seri) | `ItemTracking` | cột `md.item.tracking` | masterdata |
| Hạn dùng của mặt hàng (có hạn dùng, số ngày mặc định; cần theo dõi theo lô) | `Item.hasExpiry`, `Item.shelfLifeDays` | `md.item.has_expiry`, `shelf_life_days` | masterdata |
| Đơn vị tính (kg, cái, hộp…; mặt hàng và quy đổi trỏ tới đây, [ADR 0028](adr/0028-du-lieu-chu-md.md)) | `Uom` | `md.uom` | masterdata |
| Loại đơn vị tổ chức (`LEGAL_ENTITY`, `BRANCH`, `FACTORY`, `WORKSHOP`, `DEPARTMENT`, `COST_CENTER`; loại cha–con ở `allowedParents`) | `OrgUnitType` | cột `md.org_unit.unit_type` | masterdata |
| Loại kho (`STANDARD`, `CONSIGNMENT` hàng gửi bán, `WORK_IN_PROGRESS` dở dang tại xưởng, `DEFECTIVE` hàng lỗi) | `WarehouseType` | cột `md.warehouse.warehouse_type` | masterdata |
| Loại vị trí trong kho (`ZONE` khu, `RACK` kệ, `BIN` ô) | `LocationType` | cột `md.location.location_type` | masterdata |
| Trạng thái dữ liệu chủ (`ACTIVE`, `INACTIVE` = ngừng dùng, không xóa) | `MasterStatus` | cột `status` của bảng `md` | masterdata |
| Tra đơn vị tổ chức cho `platform` (đảo phụ thuộc) | `OrgUnitDirectory` | — | platform (`kernel`), cài ở masterdata |
| Báo bản ghi dữ liệu chủ đang được dùng (module khác cài, `masterdata` hỏi trước khi ngừng dùng hoặc đổi nhóm hạch toán; lý do thành `errors[]` của `MEP-MD-IN-USE`; GĐ 2, thiết kế mục 2.6, 2.7) | `MasterDataUsage` (`UsageCheck`), `MasterDataKind` | — | masterdata (API), cài ở inventory, sales, purchasing |
| Quy đổi đơn vị tính | `UomConversion` | `md.uom_conversion` | masterdata |
| Ngoại tệ (mã ISO 4217, số chữ số lẻ; VND là đồng tiền ghi sổ nên không có dòng, [ADR 0041](adr/0041-ngoai-te-ty-gia-va-danh-gia-lai-acc-fx.md)) | `Currency` | `md.currency` | masterdata |
| Tỷ giá (VND cho một đơn vị ngoại tệ, giá mua và giá bán, chỉ thêm) | `ExchangeRate` | `md.exchange_rate` | masterdata |
| Kho / vị trí (khu, kệ, ô) | `Warehouse` / `Location` | `md.warehouse`, `md.location` | masterdata |
| Bảng giá (chung hoặc riêng một khách hàng; giá gợi ý khi dòng chứng từ bán không có đơn giá) | `PriceList`, `PriceListLine`, `PriceLookup` | `sal.price_list`, `sal.price_list_line` | sales |
| Báo giá (số `BG-…`; một báo giá thành một đơn bán) | `Quotation`, `QuotationLine` | `sal.quotation`, `sal.quotation_line` | sales |
| Đơn bán hàng (số `DBH-…`; dòng nhớ số đang giữ, đã giao, đã lập hóa đơn) | `SalesOrder`, `SalesOrderLine` | `sal.sales_order`, `sal.sales_order_line` | sales |
| Lý do đơn bán đi luồng duyệt ngoại lệ `SALES_ORDER_EXCEPTION` (vượt hạn mức công nợ, vượt chiết khấu) | `ExceptionReason` | `sal.sales_order.exception_reason` | sales |
| Dòng giao hàng: một dòng phiếu xuất bán đã ghi sổ, nhớ giá vốn và số đã lập hóa đơn (không phải chứng từ; GĐ 2 lát 3) | `DeliveryLine` | `sal.delivery_line` | sales |
| Cài đặt bán hàng (chiết khấu tối đa không cần luồng ngoại lệ) | `SalesSetting` | `sal.sales_setting` | sales |
| Luồng duyệt mẫu khi khởi tạo tenant (đơn bán, đơn bán ngoại lệ, báo giá, kiểm kê) | `DefaultApprovalFlows` | `plt.approval_flow`, `plt.approval_flow_level` | platform |
| Hóa đơn bán (GTGT, điện tử; `SALES_INVOICE`, số `HDB`; GĐ 2 lát 4) | `SalesInvoice`, `SalesInvoiceLine` | `sal.invoice`, `sal.invoice_line` | sales |
| Cổng gọi ngân hàng ở gateway, chỉ lấy sao kê | `BankProvider` | — | integration-gateway |
| Bên nhận một loại việc ở gateway | `JobReceiver` | — | integration-gateway |
| Việc lấy sao kê ở database của gateway (không lưu giao dịch) | `BankStatementJobStore`, `BankStatementWorker` | `gw.bank_statement_job` | integration-gateway |
| Trạng thái hóa đơn điện tử: chờ phát hành, đã phát hành, lỗi (ADR 0049) | `EInvoiceStatus` (`PENDING_ISSUE`, `ISSUED`, `FAILED`) | `sal.invoice.einvoice_status` | sales |
| Vì sao hóa đơn điện tử phát hành lỗi: bị từ chối dứt khoát, hoặc chưa gửi tới nơi | `EInvoiceFailure` (`REJECTED`, `UNDELIVERED`) | — | sales |
| Hóa đơn thay thế cho hóa đơn đã phát hành có sai sót; hóa đơn bị từ chối thì hủy (ADR 0069) | `InvoiceReplacements`, `SalesInvoice.replacesId`, `cancelledAt` | `sal.invoice.replaces_id`, `cancelled_at` | sales |
| Hóa đơn thu nhập khác, dòng ghi tay vào 711 (ADR 0069) | `InvoiceKind.OTHER_INCOME`, `InvoiceIncomeLine`, `IncomeLines` | `sal.invoice.kind`, `sal.invoice_income_line` | sales |
| Hỏi hóa đơn đã thay thế được chưa (ADR 0069) | `SalesInvoiceReplacementCheck` | — | sales (khai), accounting (cài) |
| Chứng từ nào thay cho chứng từ nào, để tiền nêu hóa đơn cũ tìm tới hóa đơn mới (ADR 0069) | (`OpenItemBook`) | `acc.replaced_document` | accounting |
| Tệp XML hóa đơn điện tử đã phát hành (chỉ thêm) | — | `sal.einvoice_document` | sales |
| Hàng bán bị trả lại, giảm giá sau bán (`SALES_RETURN`, số `TL`; GĐ 2 lát 5) | `SalesReturn`, `SalesReturnLine` | `sal.sales_return`, `sal.sales_return_line` | sales |
| Hàng trả lại đã về kho | — | `sal.return_receipt_line` | sales |
| Biên bản kiểm kê kho (`STOCK_COUNT`, số `KK`; duyệt đủ hai cấp thì tự điều chỉnh tồn; GĐ 2 lát 5) | `StockCount`, `StockCountLine` | `inv.stock_count`, `inv.stock_count_line` | inventory |
| Chuyển ô trong cùng kho (một người làm, có hiệu lực ngay, không đổi giá trị; GĐ 5 lát 5) | `BinTransfer` | `inv.bin_transfer` | inventory |
| Cấu hình mặt hàng theo kho: ô cố định, tồn tối thiểu, số ngày báo trước hạn dùng | `ItemWarehouseSetting` | `inv.item_warehouse_setting` | inventory |
| Gợi ý lấy hàng (lô hết hạn trước, rồi lô nhập trước) / gợi ý ô cất hàng | `PickSuggestionService` / `PutAwayService` | (tính lúc xem) | inventory |
| Dòng xuất lấy lô khác lô phải lấy trước | `LotIssue` (`SKIPPED_EARLIER`, `EXPIRED`), `LotDeviation` | `inv.stock_move_line.lot_issue`, `skipped_lot_id` | inventory |
| Danh sách đi lấy hàng của nhiều phiếu chờ duyệt | `PickingList` | (tính lúc xem) | inventory |
| Cảnh báo dưới tồn tối thiểu / lô sắp hết hạn | `LowStockItem` / `ExpiringLot` (`StockAlertService`) | (tính lúc xem) | inventory |
| Tem QR của mặt hàng, lô, vị trí; tra mã vừa quét | `LabelCode`, `StockLabelService`, `ScanService` | (không có bảng) | inventory |
| Mã vạch của nhà sản xuất, theo đơn vị tính | `ItemBarcode`, `MasterDataApi.barcode` | `md.item_barcode` | masterdata |
| Thứ tự đi lấy hàng của vị trí | `Location.pickOrder`, `StorageLocation` | `md.location.pick_order` | masterdata |
| Đối chiếu tồn kho – sổ cái (giá trị tồn theo nhóm hàng so với số dư 152–157, tính lúc xem; GĐ 2 lát 6) | `InventoryReconciliation`, `InventoryApi.valuation` | (không có bảng) | accounting |
| Đơn bán, đơn mua đang dở đầu kỳ (phần chưa giao, chưa nhận của đơn ở sổ cũ, nhập từ tệp; GĐ 2 lát 6) | `openingRef`, `isOpening()` của `SalesOrder`, `PurchaseOrder` | cột `opening_ref` của `sal.sales_order`, `pur.purchase_order` | sales, purchasing |
| Lệnh sản xuất đang làm đầu kỳ (phần chưa nhập kho của lệnh ở sổ cũ, nhập từ tệp; GĐ 3 lát 6) | `openingRef`, `isOpening()` của `ProductionOrder` | cột `opening_ref` của `mfg.production_order` | manufacturing |
| Nơi chịu chi phí của dòng xuất dùng chung (tài khoản, đơn vị, lịch phân bổ khi qua 242) | `OverheadUse` | cột `expense_*`, `allocation_*` của `inv.stock_move_line` | inventory |
| Việc làm thêm cùng transaction với bút toán của một sự kiện (tạo thẻ) | `PostingFollowUp` (`OverheadIssueCards` cho thẻ 242, `PurchasedAssetCards` cho thẻ TSCĐ) | — | accounting |
| Cổng dư nợ phải thu để kiểm hạn mức công nợ, accounting cài (ADR 0047) | `ReceivableExposure` | — (đọc `acc.open_item`) | sales (khai), accounting (cài) |
| Đề nghị mua (số `DNM-…`) | `Requisition`, `RequisitionLine` | `pur.requisition`, `pur.requisition_line` | purchasing |
| Yêu cầu báo giá (không phải chứng từ, mã do người lập đặt; đóng thì chọn một nhà cung cấp và sinh đơn mua nháp; GĐ 2 lát 5) | `Rfq`, `RfqLine`, `RfqStatus` | `pur.rfq`, `pur.rfq_line` | purchasing |
| Nhà cung cấp được hỏi giá và đơn giá họ báo | `RfqSupplier`, `RfqQuoteLine` | `pur.rfq_supplier`, `pur.rfq_quote_line` | purchasing |
| Đơn mua (PO, số `DMH-…`; dòng nhớ số đã nhận và số không đạt) | `PurchaseOrder`, `PurchaseOrderLine` | `pur.purchase_order`, `pur.purchase_order_line` | purchasing |
| Dòng nhận hàng: một dòng phiếu nhập mua đã ghi sổ, nhớ số và giá tạm đã lập hóa đơn (không phải chứng từ; GĐ 2 lát 2) | `GoodsReceiptLine` | `pur.receipt_line` | purchasing |
| Cài đặt mua hàng (dung sai giá của hóa đơn mua) | `PurchasingSetting` | `pur.purchasing_setting` | purchasing |
| Hóa đơn mua vào (số `HDMV-…`; loại `GOODS`, `SERVICE`, `ASSET`; hóa đơn hàng hóa lệch giá quá dung sai thì thêm một cấp duyệt) | `SupplierInvoice`, `SupplierInvoiceLine`, `SupplierInvoiceKind` | `pur.supplier_invoice`, `pur.supplier_invoice_line` | purchasing |
| Dòng dịch vụ và dòng tài sản cố định của hóa đơn mua (không qua kho; mỗi dòng tài sản một thẻ) | `SupplierInvoiceServiceLine`, `SupplierInvoiceAssetLine` | `pur.supplier_invoice_service_line`, `pur.supplier_invoice_asset_line` | purchasing |
| Chi phí mua hàng (vận chuyển, bốc xếp) trên hóa đơn dịch vụ, chia cho các lần nhận theo giá trị hoặc số lượng (ADR 0068) | `ServiceLinePurpose.LANDED_COST`, `LandedCostBasis`, `LandedCostAllocation` | `pur.landed_cost_allocation` | purchasing |
| Hỏi hóa đơn mua đã đảo được chưa (ADR 0068) | `SupplierInvoiceReversalCheck` | — | purchasing (khai), accounting, maintenance (cài) |
| Dòng trả hàng: một dòng phiếu xuất trả nhà cung cấp đã ghi sổ (không phải chứng từ; ADR 0068) | `PurchaseReturnLine` | `pur.purchase_return_line` | purchasing |
| Chứng từ giảm công nợ nhà cung cấp theo hóa đơn điều chỉnh (số `GCN-…`; loại `RETURN` trả hàng, `ALLOWANCE` giảm giá; ADR 0068) | `SupplierCreditNote`, `SupplierCreditNoteLine`, `SupplierCreditNoteKind` | `pur.supplier_credit_note`, `pur.supplier_credit_note_line` | purchasing |
| Hỏi chứng từ giảm công nợ đã đảo được chưa | `SupplierCreditNoteReversalCheck` | — | purchasing (khai), accounting (cài) |
| Dòng nhận hàng còn chờ gì: hóa đơn, xuất trả hàng, chứng từ giảm công nợ | `ReceiptLineState` | — | purchasing |
| Giá tạm: giá trị nhập kho theo đơn giá đơn mua, ghi Có 3388 lúc nhận hàng, xóa khi có hóa đơn (ADR 0048) | `provisionalAmount` | `pur.receipt_line.amount`, `pur.supplier_invoice_line.provisional_amount` | purchasing |
| Điều chỉnh giá trị tồn theo hóa đơn mua: chênh lệch chia phần còn tồn và phần đã xuất (632) | `InventoryApi.adjustCost`, `CostAdjustment`, `CostAdjusted` | `inv.cost_adjustment` | inventory |
| Phiếu kho (nhập, xuất, chuyển, kiểm kê; thủ kho lập, ADR 0046) | `StockMove`, `StockMoveLine` | `inv.stock_move`, `inv.stock_move_line` | inventory |
| Phiếu nhập kho, phiếu xuất kho, phiếu chuyển kho (lớp con của `StockMove`, một bảng, cột `direction`; số `PNK-`, `PXK-`, `PCK-`) | `StockReceipt`, `StockIssue`, `StockTransfer` | `inv.stock_move` | inventory |
| Hướng của phiếu kho; loại nghiệp vụ của phiếu kho | `MoveDirection`, `MoveType` | `inv.stock_move.direction`, `move_type` | inventory |
| Tồn theo vị trí và lô | `StockLocationBalanceRow` | `inv.stock_location_balance` | inventory |
| Phương pháp giá xuất kho (bình quân di động, FIFO) | `CostingPolicy`, `CostingMethod` | `inv.costing_policy` | inventory |
| Sổ tồn (nơi duy nhất đổi tồn, giá trị, lớp giá, giữ hàng) | `StockLedger` | — | inventory |
| Cổng chứng từ nguồn của phiếu kho (đơn mua, đơn bán), module nguồn cài (ADR 0046) | `StockMoveSource` | — | inventory (khai), purchasing, sales (cài) |
| Việc của kho: chứng từ đang chờ nhập, chờ xuất | `StockWorkService`, `PendingSource` | — | inventory |
| Phần còn lại của chứng từ nguồn, để dựng phiếu kho | `MoveDraftService` | — | inventory |
| Đơn vị liên quan của phiếu kho (của chứng từ nguồn, hoặc của kho đến) | `relatedOrgUnitId` | `inv.stock_move.related_org_unit_id` | inventory |
| Đơn mua đã nhận hàng tới đâu | `ReceiptProgress` | — | purchasing |
| Đơn bán đã giao hàng tới đâu | `DeliveryProgress` | — | sales |
| Tài khoản hạch toán được | `PostableAccount` | — | accounting |
| Tồn kho | `StockBalance` | `inv.stock_balance` | inventory |
| Lô hàng | `Lot` | `inv.lot` | inventory |
| Giữ hàng | `Reservation` | `inv.reservation` | inventory |
| Lớp giá (tính giá xuất) | `CostLayer` | `inv.cost_layer` | inventory |
| Định mức (BOM) | `Bom`, `BomLine` | `mfg.bom`, `mfg.bom_line` | manufacturing |
| Quy trình công nghệ, công đoạn | `Routing`, `RoutingOp` | `mfg.routing`, `mfg.routing_op` | manufacturing |
| Trung tâm công việc / máy | `WorkCenter` | `mfg.work_center` | manufacturing |
| Năng lực của trung tâm công việc (số chỗ làm, hiệu suất, ca) | `WorkCenterCapacity` | `mfg.work_center_capacity` | manufacturing |
| Ngày riêng của trung tâm công việc | `WorkCenterDay` | `mfg.work_center_day` | manufacturing |
| Giờ kế hoạch đã chốt theo ngày | `CapacityDay` | `mfg.capacity_day` | manufacturing |
| Lần xếp lịch xưởng (`REQUESTED`, `DONE`, `FAILED`; sự kiện `mfg.ScheduleRequested`, không hạch toán) | `ScheduleRun`, `ScheduleRunStatus` | `mfg.schedule_run` | manufacturing |
| Lịch xưởng: công đoạn, lệnh, tải, vấn đề | `ScheduleQueries`, `ScheduleIssueKind` | `mfg.schedule_operation`, `schedule_order`, `schedule_load`, `schedule_issue` | manufacturing |
| Ưu tiên lệnh / ghim giờ công đoạn khi xếp lịch | `SchedulePriority` / `SchedulePin` | `mfg.schedule_priority` / `mfg.schedule_pin` | manufacturing |
| Chỗ làm (một máy, chạy một việc mỗi lúc) | `Lane`, trường `laneNo` | `mfg.schedule_operation.lane_no` | manufacturing |
| Giờ gốc / giờ chờ / điểm nghẽn của lịch xưởng | `baseAt` / `waitMinutes` / `bottleneck` | cột của `mfg.schedule_run`, `mfg.schedule_order` | manufacturing |
| Cổng hỏi máy dùng được khi xếp lịch | `MachineAvailability` | – | manufacturing (maintenance cài) |
| Trạm xưởng (`ACTIVE`, `INACTIVE`) | `Station`, `StationStatus` | `mfg.station` | manufacturing |
| Gom dòng việc thành phiếu báo; đối chiếu phiếu với trạm; giờ công và giờ máy của dòng việc | `StationReportService`; `station-check`; `StationHours` | – | manufacturing |
| Trạm báo máy dừng, chạy lại (cổng) | `MachineStops` | `mnt.downtime` | manufacturing khai, maintenance cài |
| Phiên của công nhân ở trạm | `StationSession` | `mfg.station_session` | manufacturing |
| Dòng việc ở trạm; việc đang chờ của trạm | `StationEntry`; `StationQueue` | `mfg.station_entry`; – | manufacturing |
| PIN của công nhân ở trạm; nhận diện công nhân | `EmployeePin`; `WorkerPins`, `WorkerIdentity` | `hr.employee_pin` | hr |
| Số còn phải làm ở công đoạn | `RemainingWork` | – | manufacturing |
| Phiên bản BOM, quy trình (nháp, đang dùng, đã ngừng) | `DefinitionVersion`, `VersionStatus` (`DRAFT`, `ACTIVE`, `INACTIVE`) | cột `version_no`, `effective_from`, `status` | manufacturing |
| Loại dòng BOM: vật tư, phế liệu thu hồi | `BomLineKind` (`MATERIAL`, `SCRAP`) | `mfg.bom_line.kind` | manufacturing |
| Thông số hoạch định của mặt hàng (tự làm hoặc mua, thời gian chờ, tồn an toàn, bội số lô) | `ItemPlanning`, `ProcurementType` (`MAKE`, `BUY`) | `mfg.item_planning` | manufacturing |
| Giá kế hoạch (giá tạm khi nhập kho sản phẩm) | `PlannedCost` | `mfg.planned_cost` | manufacturing |
| Dự báo nhu cầu theo mặt hàng và tháng | `DemandForecast` | `mfg.demand_forecast` | manufacturing |
| Dòng kế hoạch sản xuất tổng (MPS) | `PlanLine` | `mfg.plan_line` | manufacturing |
| Lần chạy MRP (`REQUESTED`, `DONE`, `FAILED`; sự kiện `mfg.MrpRequested`, không hạch toán) | `MrpRun`, `MrpRunStatus` | `mfg.mrp_run` | manufacturing |
| Vấn đề của lần chạy MRP | `MrpCalculator.Issue` | `mfg.mrp_issue` | manufacturing |
| Đề xuất của MRP: mua hoặc làm (`OPEN`, `CONVERTED`) | `MrpSuggestion`, `SuggestionStatus` | `mfg.mrp_suggestion` | manufacturing |
| Dòng đơn bán mà lệnh làm theo (MTO) | — | `mfg.production_order.sales_order_line_id` | manufacturing |
| Ngày nhận hàng dự kiến của dòng đơn mua | — | `pur.purchase_order_line.expected_date` | purchasing |
| Lệnh sản xuất (`PRODUCTION_ORDER`, số `LSX`) | `ProductionOrder` | `mfg.production_order` | manufacturing |
| Dòng định mức vật tư, phế liệu của lệnh | `ProductionOrderMaterial` | `mfg.production_order_material` | manufacturing |
| Công đoạn của lệnh | `ProductionOrderOperation` | `mfg.production_order_operation` | manufacturing |
| Dòng phiếu kho đã ghi sổ của lệnh (số và giá trị) | `OrderCounters` | `mfg.order_stock_line` | manufacturing |
| Cài đặt sản xuất (dung sai sản lượng, dung sai xuất vật tư) | `ProductionSetting` | `mfg.production_setting` | manufacturing |
| Phiếu kho của lệnh: xuất, trả nguyên vật liệu, nhập sản phẩm, nhập phế liệu | `MoveType` (`PRODUCTION_ISSUE`, `MATERIAL_RETURN`, `PRODUCTION_RECEIPT`, `PRODUCTION_SCRAP`) | `inv.stock_move.move_type` | inventory |
| Phiếu xuất vượt định mức (luồng duyệt `STOCK_ISSUE_OVER_NORM`) | `StockMove.isSourceException` | `inv.stock_move.source_exception` | inventory |
| Giá tạm tính của sản phẩm nhập kho | `ProvisionalCost` | — | manufacturing |
| Phiếu báo công đoạn (`OPERATION_REPORT`, số `PBCD`): phân xưởng, ngày, ca | `OperationReport` | `mfg.operation_report` | manufacturing |
| Dòng phiếu báo: công đoạn của lệnh, nhân viên, giờ, số đạt, số hỏng, tiền khoán | `OperationReportLine` | `mfg.operation_report_line` | manufacturing |
| Hoạt động của lệnh tới cuối tháng, cho giá thành | `ProductionActivity` | — | manufacturing |
| Tiêu chuẩn kiểm tra theo mặt hàng và khâu / chỉ tiêu | `InspectionPlan` / `InspectionPlanCriterion` | `qms.inspection_plan`, `qms.inspection_plan_criterion` | quality |
| Khâu kiểm tra: đầu vào, trong quá trình, thành phẩm | `InspectionStage` (`IQC`, `IPQC`, `FQC`) | `qms.inspection_plan.stage` | quality |
| Phiếu kiểm tra / kết quả chỉ tiêu | `Inspection` / `InspectionResult` | `qms.inspection`, `qms.inspection_result` | quality |
| Cổng hỏi kết quả kiểm tra khi nhập kho (`quality` cài) | `ReceiptInspection`, `InspectionGate` | — | inventory, quality |
| Phiếu xử lý hàng không phù hợp (`NCR`, số `NCR`) / cách xử lý | `Ncr` / `Disposition` | `qms.ncr` | quality |
| Nhân viên / hợp đồng / người phụ thuộc | `Employee` / `Contract` / `Dependent` | `hr.employee`, `hr.contract`, `hr.dependent` | hr |
| Dữ liệu cá nhân / tài khoản nhận lương của nhân viên (ADR 0056) | `EmployeePrivate` / `EmployeeBankAccount` | `hr.employee_private`, `hr.employee_bank_account` | hr |
| Nhóm chi phí tiền lương / cách trả lương / cách khấu trừ thuế | `CostGroup` / `WageType` / `TaxMethod` | cột của `hr.employee`, `hr.contract` | hr |
| Che giá trị ở nhật ký thay đổi | `@AuditRedacted` | — | platform |
| Thiết lập chấm công / ngày lễ / vùng lương tối thiểu / ca làm việc | `PayrollSetting` / `Holiday` / `WageRegion` / `Shift` | `hr.payroll_setting`, `hr.holiday`, `hr.wage_region`, `hr.shift` | hr |
| Cách suy ra công từ lượt quẹt / công suy ra của một ngày | `PunchSetting` / `PunchedDay` | `hr.punch_setting` | hr |
| Lượt quẹt máy tự gửi: thân gateway chuyển / số đếm trả về | `TimePunchBatch` / `TimePunchReceipt` | (`mep-contracts`) `hr.time_punch` | hr |
| Máy chấm công / thẻ chấm công / phân ca / lượt quẹt thẻ | `TimeClock` / `TimeCard` / `ShiftAssignment` / `TimePunch` | `hr.time_clock`, `hr.time_card`, `hr.shift_assignment`, `hr.time_punch` | hr |
| Thiết bị / chỉ số giờ máy | `Equipment` / `MeterReading` | `mnt.equipment`, `mnt.meter_reading` | maintenance |
| Kế hoạch bảo trì / phiếu bảo trì | `MaintenancePlan` / `MaintenanceOrder` | `mnt.maintenance_plan`, `mnt.maintenance_order` | maintenance |
| Phụ tùng dự kiến / phụ tùng cần / phụ tùng đã xuất | `PlanPart` / `OrderPart` / `OrderPartLedger` | `mnt.maintenance_plan_part`, `mnt.order_part`, `mnt.order_part_issue` | maintenance |
| Dịch vụ thuê ngoài của phiếu bảo trì | `OrderServiceLine` | `mnt.order_service` | maintenance |
| Giờ dừng máy (lần dừng) / lý do dừng | `Downtime` / `DowntimeReason` | `mnt.downtime` | maintenance |
| Báo cáo bảo trì theo thiết bị | `MaintenanceReport` | `bi.equipment_downtime`, `bi.maintenance_order`, `bi.maintenance_cost` | reporting |
| Việc theo lịch của module nghiệp vụ | `ScheduledTenantTask`, `TenantTaskRunner` | `plt.job_run` | platform |
| Lịch làm việc của một tháng / loại ngày | `WorkCalendar` / `DayType` | cột `day_type` của `hr.timesheet_line` | hr |
| Bảng chấm công (`TIMESHEET`, số `BCC`) / dòng công | `Timesheet` / `TimesheetLine` | `hr.timesheet`, `hr.timesheet_line` | hr |
| Đơn nghỉ (`LEAVE_REQUEST`, số `DNP`) / số ngày phép năm | `LeaveRequest` / `LeaveEntitlement` | `hr.leave_request`, `hr.leave_entitlement` | hr |
| Thu nhập, thuế, giờ làm thêm lũy kế đầu kỳ của một người trong năm | `TaxOpening` | `hr.tax_opening` | hr |
| Tổng hợp thuế TNCN cả năm | `IncomeTaxSummaries`, `AnnualIncomeTax` | (tính lúc xem) | hr |
| Khoản lương tự khai / phiên bản công thức / khoản do hệ thống tính (ADR 0057) | `PayComponent` / `PayComponentVersion` / `SystemPayComponent` | `hr.pay_component`, `hr.pay_component_version` | hr |
| Phụ cấp cố định của hợp đồng | `ContractComponent` | `hr.contract_component` | hr |
| Phép tính một phiếu lương (thuần Java) | `PayrollCalculator` | — | hr |
| Bảng lương tháng / phiếu lương (ADR 0058) | `Payroll` / `Payslip`, `PayslipLine` | `hr.payroll`, `hr.payslip`, `hr.payslip_line` | hr |
| Số nhập của tháng lương / đổi việc đóng bảo hiểm của một người / vấn đề của bảng lương | `PayrollInput` / `PayrollOverride` / — | `hr.payroll_input`, `hr.payroll_override`, `hr.payroll_issue` | hr |
| Chi phí của bảng lương để hạch toán | `PayrollCosts`, `PayrollCostLines` | `hr.payroll_cost_line` | hr |
| Tạm ứng lương (chứng từ `SALARY_ADVANCE`, số `TUL-…`; ADR 0059) | `SalaryAdvance` | `hr.salary_advance`, `hr.salary_advance_line` | hr |
| Đợt chi lương của một bảng lương (không phải chứng từ; ADR 0059) | `SalaryPayout` | `hr.salary_payout`, `hr.salary_payout_line` | hr |
| Khoản phải trả người lao động mà phiếu chi giữ và trả | `SalaryPayable`, `PayableKind` | (đợt chi, tạm ứng) | hr |
| Khoản lương ngân hàng trả lại, chờ phiếu thu (không có tên người; ADR 0067) | `SalaryReturn`, `SalaryReturns` | `hr.salary_payout_line` (`awaits_receipt`, `return_doc_id`) | hr |
| Hoàn lại phần nhân sự khi phiếu chi bị đảo (ADR 0067) | `PaymentReversals` | — | hr |
| Số bảo hiểm, KPCĐ, thuế TNCN đã nộp của một tháng lương | `ContributionAmounts` | `hr.contribution_payment` | hr |
| Yêu cầu tính bảng lương (sự kiện outbox) | `PayrollCalculationRequested` | — | hr |
| Tạm ứng lương / đợt chi lương (ADR 0059) | `SalaryAdvance` / `SalaryPayout` | `hr.salary_advance`, `hr.salary_payout` | hr |
| Cổng lấy tiền khoán từ xưởng (`manufacturing` cài) | `PieceworkSource` | — | hr, manufacturing |
| Tài khoản kế toán chi tiết của tenant (mở dưới một tài khoản cấp 1 của danh mục; ADR 0029) | `Account` | `acc.account` | accounting |
| Danh mục tài khoản TT99 (184 số hiệu của Phụ lục II: 71 tài khoản cấp 1 và cấp con; toàn cục, chỉ đọc) | `SystemAccount` | `acc.system_account` | accounting |
| Quy tắc hạch toán (theo tenant, mã sự kiện, ngày hiệu lực; dòng là cột có cấu trúc, không biểu thức; ADR 0033) | `PostingRule`, `PostingRuleLine` | `acc.posting_rule`, `acc.posting_rule_line` | accounting |
| Sự kiện trong hàng đợi của bộ hạch toán (`POSTED`, `ERROR`, `IGNORED`; kế toán hạch toán lại hoặc bỏ qua; ADR 0033) | `PostingEvent` | `acc.posting_event` | accounting |
| Bộ hạch toán (sự kiện → quy tắc → bút toán qua `GeneralLedger.post`; ADR 0033) | `PostingEngine` | — | accounting |
| Handler outbox của bộ hạch toán cho một loại sự kiện (tên `accounting-posting-<mã sự kiện>`) | `PostingEventHandler` | — | accounting |
| Bút toán trong sổ cái (chỉ thêm, mọi nguồn qua `GeneralLedger.post`; ADR 0032) | `JournalEntry`, `JournalLine` | `acc.journal_entry`, `acc.journal_line` | accounting |
| Phiếu kế toán (bút toán thủ công, chứng từ `JOURNAL_VOUCHER`, số `PKT-…`; duyệt đủ cấp thì ghi sổ; ADR 0032) | `JournalVoucher`, `JournalVoucherLine` | `acc.journal_voucher`, `acc.journal_voucher_line` | accounting |
| Nguồn bút toán (`MANUAL`, `EVENT`, `OPENING`, `CLOSING`) | `LedgerSource` | cột `acc.journal_entry.source_type` | accounting |
| Sổ cái (cửa ghi sổ duy nhất: kiểm cân, tài khoản, kỳ rồi ghi bút toán; ADR 0032) | `GeneralLedger` | `acc.journal_entry`, `acc.journal_line` | accounting |
| Loại đối tượng công nợ trên dòng bút toán (`CUSTOMER`, `SUPPLIER`) | `PartnerType` | cột `partner_type` của `acc.journal_line`, `acc.journal_voucher_line` | accounting |
| Chiều ngoại tệ của dòng bút toán (số ngoại tệ gốc và tỷ giá; Nợ/Có vẫn là VND; ADR 0041) | `ForeignAmount` | cột `currency`, `fx_amount`, `fx_rate` của `acc.journal_line`, `acc.journal_voucher_line` | accounting |
| Thẻ tài sản cố định (sinh khi duyệt chứng từ ghi tăng, hao mòn lũy kế đổi khi chứng từ khấu hao ghi sổ; hủy khi hóa đơn mua bị đảo, kết thúc khi ghi giảm; không phải chứng từ; ADR 0038, 0068, 0070) | `FixedAsset`, `FixedAssetStatus` | `acc.fixed_asset` | accounting |
| Chứng từ ghi tăng tài sản cố định (FA-ACQ của chính accounting, `ASSET_ACQUISITION`, số `TSCD-…`; duyệt đủ cấp thì tạo thẻ và ghi sổ; đảo được khi thẻ chưa dùng tới; ADR 0038, 0070) | `AssetAcquisition` | `acc.asset_acquisition` | accounting |
| Chứng từ ghi giảm tài sản cố định và chi phí chờ phân bổ (thanh lý, bán, mất, hỏng; `ASSET_DISPOSAL`, số `GGTS-…`; người lập chọn thẻ, hệ thống tính số; có phiếu đảo; ADR 0070) | `AssetDisposal`, `AssetDisposalLine`, `AssetDisposalKind` | `acc.asset_disposal`, `acc.asset_disposal_line` | accounting |
| Hóa đơn gắn vào chứng từ ghi giảm (hóa đơn bán có dòng 711, hóa đơn mua có dòng 811; để tính lãi, lỗ và trình bày B02, B03; gỡ là đánh dấu, không xóa; ADR 0070) | `AssetDisposalInvoice`, `DisposalInvoiceType` | `acc.asset_disposal_invoice` | accounting |
| Chứng từ chạy khấu hao tháng (ACC-DEP, `DEPRECIATION_RUN`, số `KH-…`; hệ thống tính dòng, duyệt đủ cấp thì cộng hao mòn và ghi sổ, có phiếu đảo; ADR 0038) | `DepreciationRun`, `DepreciationRunLine` | `acc.depreciation_run`, `acc.depreciation_run_line` | accounting |
| Thẻ chi phí chờ phân bổ (TK 242; sinh khi duyệt chứng từ ghi nhận, số đã phân bổ đổi khi chứng từ phân bổ ghi sổ; kết thúc sớm khi ghi giảm; không phải chứng từ; ADR 0039, 0070) | `DeferredExpense`, `DeferredExpenseStatus` | `acc.deferred_expense` | accounting |
| Chứng từ ghi nhận chi phí chờ phân bổ (`DEFERRED_EXPENSE_RECOGNITION`, số `CPCPB-…`; Nợ 242 / Có 331, duyệt đủ cấp thì tạo thẻ; đảo được khi thẻ chưa dùng tới; ADR 0039, 0070) | `DeferredExpenseRecognition` | `acc.deferred_expense_recognition` | accounting |
| Chứng từ chạy phân bổ tháng (ACC-ALLOC, `ALLOCATION_RUN`, số `PBCP-…`; hệ thống tính dòng, Nợ 627/641/642 / Có 242, có phiếu đảo; ADR 0039) | `AllocationRun`, `AllocationRunLine` | `acc.allocation_run`, `acc.allocation_run_line` | accounting |
| Chứng từ khấu trừ thuế GTGT tháng (ACC-VAT, `VAT_DEDUCTION_RUN`, số `KTVAT-…`; hệ thống tính dòng từ số dư sổ cái, Nợ 33311 / Có 133, có phiếu đảo; ADR 0040) | `VatDeductionRun`, `VatDeductionRunLine` | `acc.vat_deduction_run`, `acc.vat_deduction_run_line` | accounting |
| Chứng từ đánh giá lại số dư ngoại tệ tháng (ACC-FX, `FX_REVALUATION_RUN`, số `DGNT-…`; hệ thống tính dòng theo cặp tài khoản tiền tệ – ngoại tệ và tỷ giá cuối tháng, chênh lệch qua 413 rồi kết chuyển 515/635, có phiếu đảo; ADR 0041) | `FxRevaluationRun`, `FxRevaluationRunLine` | `acc.fx_revaluation_run`, `acc.fx_revaluation_run_line` | accounting |
| Chứng từ kết chuyển xác định kết quả kinh doanh tháng (ACC-CLOSE, `CLOSING_RUN`, số `KC-…`; hệ thống tính dòng từ số dư cuối tháng: 521 → doanh thu, doanh thu và chi phí → 911, 911 → 4212; bút toán nguồn `CLOSING`, một tháng nhiều chứng từ (bổ sung), có phiếu đảo; ADR 0042) | `ClosingRun`, `ClosingRunLine` | `acc.closing_run`, `acc.closing_run_line` | accounting |
| Báo cáo tài chính đã tính (B01-DN tình hình tài chính, B02-DN kết quả hoạt động kinh doanh, B03-DN lưu chuyển tiền tệ trực tiếp; tính từ sổ cái lúc xem, không lưu; ADR 0043) | `FinancialStatement`, `FinancialStatementForm`, `StatementTemplates`, `CashFlowClassifier` | — | accounting |
| Nhãn báo cáo của tài khoản chi tiết (`LONG_TERM` dài hạn, `CASH_EQUIVALENT` tương đương tiền, `INTEREST` lãi vay; ADR 0043) | `AccountReportTag` | cột `acc.account.report_tag` | accounting |
| Sổ kế toán theo mẫu Phụ lục III TT99 (S03a Nhật ký chung, S03b Sổ Cái, S06 cân đối số phát sinh, S07a quỹ tiền mặt, S08 tiền gửi, S31 thanh toán với người mua (người bán), S38 chi tiết tài khoản; lập từ sổ cái lúc xem, không lưu) | `LedgerBook`, `LedgerBookForm`, `LedgerBookLayout` | — | accounting |
| Cổng đọc báo cáo trên kết nối chỉ đọc, kèm mốc giờ của số liệu (`dataAsOf`; ADR 0060) | `ReportingQueries`, `Snapshot` | view của `bi` | platform (kernel) |
| Đường đọc chung của mọi báo cáo, giữ kết quả 15 giây (ADR 0060) | `ReportReader` | — | reporting |
| Phạm vi đơn vị và quyền xem giá vốn của một lần xem báo cáo (ADR 0060) | `ReportScope`, `ReportScopes` | — | reporting |
| Báo cáo doanh thu và lãi gộp, theo ngày hóa đơn | `SalesReport`, `SalesGrouping` | `bi.sales_line` | reporting |
| Đối chiếu báo cáo doanh thu với sổ cái: lệch thời điểm, chi phí vượt mức, hàng đã giao chưa lên hóa đơn | `SalesReconciliation` | `bi.cost_movement`, `bi.costing_excess`, `bi.delivery_invoicing`, `bi.ledger_movement` | reporting |
| Báo cáo vòng quay tồn kho, số ngày tồn | `InventoryTurnover`, `TurnoverGrouping` | `bi.stock_flow`, `bi.stock_on_hand` | reporting |
| Báo cáo hàng chậm luân chuyển | `SlowMovingStock` | `bi.stock_flow`, `bi.stock_on_hand` | reporting |
| Báo cáo tỷ lệ phế phẩm | `ScrapReport`, `ScrapGrouping` | `bi.operation_output` | reporting |
| Báo cáo chi phí nhân công trên một sản phẩm | `LaborCostReport` | `bi.labor_cost` | reporting |
| Báo cáo hiệu suất thiết bị và OEE theo trung tâm công việc | `EquipmentEfficiency` | `bi.operation_output`, `bi.equipment_downtime`, `bi.capacity_day` | reporting |
| Báo cáo dòng tiền theo sổ cái; chuyển nội bộ là phần chuyển giữa hai tài khoản tiền trong một bút toán | `CashFlowReport`, `CashFlowGrouping` | `bi.cash_line`, `bi.cash_account` | reporting |
| Dự kiến thu, chi từ công nợ đang mở | `CashForecast` | `bi.open_item` | reporting |
| Trang tổng quan | `ReportOverview` | nhiều view | reporting |
| Chứng từ số dư đầu kỳ (`OPENING_BALANCE`, số `SDDK-…`; năm phần: số dư tài khoản loại 1–4, công nợ theo hóa đơn còn mở, thẻ TSCĐ, thẻ chi phí chờ phân bổ, chi phí dở dang theo lệnh; nạp qua khung nhập, duyệt thì ghi bút toán nguồn `OPENING` ngày chuyển đổi; ADR 0045) | `OpeningBalance`, `OpeningAccountLine`, `OpeningOpenItemLine`, `OpeningAssetLine`, `OpeningDeferredLine`, `OpeningWipLine`, `OpeningReconciliation` | `acc.opening_balance`, `acc.opening_balance_account_line`, `acc.opening_balance_open_item_line`, `acc.opening_balance_asset_line`, `acc.opening_balance_deferred_line`, `acc.opening_balance_wip_line` | accounting |
| Lịch khấu hao đường thẳng theo tháng (công thức thuần, ADR 0038) | `DepreciationSchedule` | — | accounting |
| Việc dở chặn khóa kỳ (mỗi nguồn ghi sổ cài một bean; ADR 0032) | `PeriodCloseCheck` | — | accounting |
| Dòng công nợ mở (mỗi dòng sổ cái 131/331 có đối tượng; số còn mở giảm khi khớp; ADR 0034) | `OpenItem` | `acc.open_item` | accounting |
| Lần khớp công nợ (đích danh `REFERENCE`, khi đảo `REVERSAL`, bằng tay `MANUAL`, bù trừ `NETTING`; hủy bằng tay được trừ `NETTING`, lần `NETTING` chỉ hủy khi đảo chứng từ bù trừ) | `Clearing` | `acc.clearing` | accounting |
| Dòng của lần khớp (khoản mở và phần được khớp; chỉ thêm) | `ClearingLine` | `acc.clearing_line` | accounting |
| Chứng từ mà dòng sổ cái chỉ đích danh là đóng (thu tiền cho hóa đơn X) | `SettledDocument` | `acc.open_item.settles_doc_*`, `acc.posting_rule_line.settle_doc_*` | accounting |
| Công nợ gom theo đối tác, chia theo tuổi nợ (ADR 0034) | `PartnerDebtSummary` | (`acc.open_item`) | accounting |
| Sổ công nợ mở: nơi duy nhất ghi khoản mở và lần khớp (sinh khoản, khớp tự động, khớp tay, hủy, khớp bù trừ) | `OpenItemBook` | — | accounting |
| Chứng từ bù trừ công nợ ACC-NET (chứng từ `NETTING_VOUCHER`, số `BTCN-…`; cặp đã liên kết, mỗi dòng một khoản mở phải thu hoặc phải trả; duyệt đủ cấp thì ghi Nợ 331 / Có 131 và khớp `NETTING`; ADR 0034) | `NettingVoucher`, `NettingVoucherLine` | `acc.netting_voucher`, `acc.netting_voucher_line` | accounting |
| Bên nghe bút toán vừa ghi, chạy trong transaction của `GeneralLedger.post` | `PostedEntryListener` | — | accounting |
| Tài sản cố định | `FixedAsset` | `acc.fixed_asset` | accounting |
| Chứng từ giá thành của một tháng (`COSTING_RUN`, số `GT-…`; ngày cuối tháng, hệ thống tính, mỗi tháng một chứng từ còn hiệu lực; ADR 0052) | `CostingRun` | `acc.costing_run` | accounting |
| Bảng tính giá thành của một lệnh trong tháng | `CostSheet` | `acc.cost_sheet` | accounting |
| Phần vượt mức bình thường loại khỏi giá thành, vào 632 | `CostingExclusion` | `acc.costing_exclusion` | accounting |
| Dở dang cuối tháng nhập theo kiểm kê | `CostingWipOverride` | `acc.costing_wip_override` | accounting |
| Phần 622, 627 của một đơn vị chia cho một lệnh | `CostingAllocation` | `acc.costing_run_allocation` | accounting |
| Phần chênh lệch giá thực tế so với giá tạm, theo nơi hàng đang ở hoặc đã đi (`STOCK`, `ORDER`, `COGS`) | `CostingVariance` | `acc.costing_run_variance` | accounting |
| Phần chênh lệch giá thành của hàng đã rời kho sau cuối tháng, theo mặt hàng (`ORDER`, `COGS`; ghi cùng bút toán `COSTING_LATE`) | `CostingLateVariances` | `acc.costing_run_late_variance` | accounting |
| Tiêu thức chia chi phí của một đơn vị (`LABOR_HOURS`, `MACHINE_HOURS`, `PIECEWORK`, `MATERIAL_COST`) | `CostAllocationBasis`, `AllocationBasis` | `acc.cost_allocation_basis` | accounting |
| Cách tính dở dang (`MATERIAL` theo nguyên vật liệu, `EQUIVALENT_UNITS` theo sản lượng tương đương) | `WipMethod` | — | accounting |
| Tồn cuối tháng và nơi đi trong tháng của một mặt hàng, cho giá thành | `InventoryApi.ProductionFlow` | — | inventory |
| Ghi chênh lệch giá thành vào giá trị tồn, trả lại phần hàng đã rời kho sau cuối tháng | `InventoryApi.applyProductionVariance`, `ProductionVariance`, `VarianceMoved` | `inv.cost_adjustment` | inventory |
| Chốt ngày: tháng đã tính giá thành thì kho và xưởng không ghi sổ thêm | `StockDateGuard` (cổng), `CostingDateGuard` | — | platform (cổng), accounting (cài) |
| Kỳ kế toán (mỗi tháng dương lịch; năm tài chính = năm dương lịch; ADR 0032) | `FiscalPeriod` | `acc.fiscal_period` | accounting |
| Quỹ tiền mặt hoặc tài khoản ngân hàng của doanh nghiệp (mã, loại `CASH`/`BANK`, số hiệu tài khoản sổ cái 111/112; ADR 0035) | `CashAccount` | `fin.cash_account` | finance |
| Phiếu thu tiền khách hàng (chứng từ `RECEIPT`, số `PT-…`; dòng chỉ đích danh chứng từ công nợ được đóng, phần dư là tiền ứng trước; ADR 0035) | `Receipt` | `fin.receipt`, `fin.receipt_line` | finance |
| Số dư và sổ của một quỹ, lấy từ sổ cái (ADR 0035) | `CashLedger`, `CashLedgerService` | (`acc.journal_line`) | finance khai, accounting cài |
| Phiếu thu hoàn lương (cùng chứng từ, loại `SALARY_RETURN`; ADR 0067) | `ReceiptKind`, `ReceiptSalaryLine` | `fin.receipt_salary_line` | finance |
| Phiếu chi trả tiền nhà cung cấp, đề nghị chi là phiếu còn nháp (chứng từ `PAYMENT`, số `PC-…`; ADR 0036) | `Payment` | `fin.payment`, `fin.payment_line` | finance |
| Loại phiếu chi: nhà cung cấp, khách hàng, lương, tạm ứng, bảo hiểm, thuế thu nhập cá nhân, nộp thuế khác (ADR 0059, 0069, 0071) | `PaymentKind` | cột `kind` của `fin.payment` | finance |
| Đối chiếu số phải trả lương, bảo hiểm, thuế với sổ cái | `PayrollReconciliation` | (tính lúc xem) | accounting |
| Tài khoản ngân hàng của nhà cung cấp (nhạy cảm; mốc `details_changed_at`) hoặc khách hàng (ADR 0036) | `SupplierBankAccount`, `CustomerBankAccount` | `md.supplier_bank_account`, `md.customer_bank_account` | masterdata |
| Bản chụp tài khoản nhận tiền chép vào phiếu chi và kiểm lại lúc trình, duyệt (ADR 0036) | `PayeeAccount` | cột `payee_*` của `fin.payment` | finance |
| Khoản công nợ mở của một đối tác và số còn đóng được, sau khi trừ phần phiếu khác đang giữ (ADR 0036, 0069) | `PartnerBalances`, `PartnerDebts` | (`acc.open_item`) | finance (khai), accounting (cài) |
| Số thuế còn phải nộp tới cuối một kỳ, đọc từ sổ cái (ADR 0071) | `TaxBalances` | (`acc.journal_line`) | finance (khai), accounting (cài) |
| Dòng của phiếu chi nộp thuế: loại thuế, tài khoản 333, kỳ (`2026-06`, `2026-Q2`, `2026`; ADR 0071) | `PaymentTaxLine`, `TaxType`, `TaxPeriod` | `fin.payment_tax_line` | finance |
| Chuyển lợi nhuận đầu năm từ 4212 sang 4211 (chứng từ `PROFIT_TRANSFER`, số `CLN-…`, ngày 01/01; ADR 0071) | `ProfitTransfer`, `ProfitTransferLine` | `acc.profit_transfer`, `acc.profit_transfer_line` | accounting |
| Chứng từ thuế thu nhập doanh nghiệp theo quý hoặc năm (`INCOME_TAX_RUN`, số `TNDN-…`; thuế lũy kế từ đầu năm, ghi phần chênh; ADR 0071) | `IncomeTaxRun`, `IncomeTaxRunItem`, `IncomeTaxItemKind` | `acc.income_tax_run`, `acc.income_tax_run_item` | accounting |
| Bảng theo dõi thuế thu nhập doanh nghiệp một năm: đã ghi, đã nộp, mức 80%, lỗ còn được chuyển (ADR 0071) | `IncomeTaxSummary`, `TaxLosses` | (tính lúc xem) | accounting |
| Thuế thu nhập doanh nghiệp đã nộp bằng phiếu chi, cho kế toán đọc (ADR 0071) | `FinanceApi.corporateIncomeTaxPayments` | (`fin.payment_tax_line`) | finance |
| Số cấp duyệt thêm của một chứng từ ngoài luồng duyệt (phiếu chi tới tài khoản đổi trong 7 ngày; ADR 0036) | `extraApprovalLevels` | `fin.payment.extra_approval_levels` | platform (`kernel`), finance |
| Bước nạp dữ liệu mặc định của một module khi khởi tạo tenant (quy tắc hạch toán mặc định của accounting; ADR 0035) | `TenantInitializer` | — | platform (`kernel`) |
| Sao kê ngân hàng | `BankStatement` | `fin.bank_statement` | finance |
| Yêu cầu lấy sao kê từ ngân hàng qua cổng tích hợp (không phải chứng từ) | `BankStatementRequest` | `fin.bank_statement_request` | finance |
| Dòng sao kê ngân hàng | `BankStatementLine` | `fin.bank_statement_line` | finance |
| Mẫu tệp sao kê của một quỹ | `StatementLayout` | `fin.statement_layout` | finance |
| Tự khớp sao kê; lý do chưa khớp | `BankAutoMatchService`; `AutoMatchReason` | – | finance |
| Lệnh chuyển tiền: gom phiếu chi đã duyệt để xuất tệp cho ngân hàng (mã `LCT-…`, không phải chứng từ; ADR 0061) | `TransferOrder`, `TransferOrderLine` | `fin.transfer_order`, `fin.transfer_order_line` | finance |
| Một lần xuất tệp chuyển tiền (chỉ thêm) | `TransferOrderExport` | `fin.transfer_order_export` | finance |
| Mẫu tệp chuyển tiền của một quỹ | `TransferLayout`, `TransferFormat` | `fin.transfer_layout` | finance |
| Người nhận chuyển khoản lương, chỉ sống trong bộ nhớ | `SalaryPayee` | – | hr |
| Ngân sách / khoản vay | `Budget` / `Loan` | `fin.budget`, `fin.loan` | finance |

**Vòng đời chứng từ** ([mục 1](spec/01-tom-tat-gia-dinh.md), nguyên tắc 5): Nháp → Chờ duyệt → Đã duyệt → Đã ghi sổ = `DRAFT → PENDING_APPROVAL → APPROVED → POSTED` (dự kiến). Sửa chứng từ đã ghi sổ bằng chứng từ đảo, không có trạng thái "đã xóa".

## Mã sự kiện hạch toán

Chi tiết Nợ/Có ở [mục 6](spec/06-hach-toan.md). Module phát và tên record là dự kiến, chốt ở giai đoạn làm module đó; sự kiện của module nghiệp vụ nằm trong gói `vn.mep.<module>.events`.

| Mã | Nghiệp vụ | Module phát | Record (dự kiến) |
|---|---|---|---|
| SAL-DLV | Xuất kho giao hàng: Nợ 632 / Có tài khoản của nhóm hàng (kho thường) hoặc 157 (kho gửi bán) | sales | `GoodsDelivered` (loại `sal.GoodsDelivered`) |
| SAL-DLV-REV | Đảo phiếu xuất bán chưa có hóa đơn: Nợ tài khoản của nhóm hàng hoặc 157 / Có 632 | sales | `GoodsDelivered` (`reversal = true`, loại `sal.GoodsDeliveryReversed`) |
| SAL-INV | Hóa đơn bán hàng | sales | `SalesInvoiceIssued` |
| SAL-INV-REV | Đảo hóa đơn bán bị thay thế: ảnh đổi bên của bút toán gốc (ADR 0069) | sales | `SalesInvoiceReplaced` |
| SAL-OTH | Hóa đơn thu nhập khác đã phát hành (ADR 0069) | sales | `OtherIncomeInvoiced` |
| SAL-RET | Hàng bán bị trả lại, giảm giá (hóa đơn điều chỉnh đã phát hành) | sales | `SalesReturned` |
| SAL-RET-GR | Nhập kho hàng bán bị trả lại | sales | `SalesReturnReceived` |
| SAL-RET-REV | Đảo phiếu nhập kho hàng bán bị trả lại | sales | `SalesReturnReceived` (`sal.SalesReturnReceiptReversed`) |
| PUR-GR | Nhập kho hàng mua: Nợ tài khoản của nhóm hàng / Có 3388 theo giá tạm (ADR 0048) | purchasing | `GoodsReceived` |
| PUR-GR-REV | Đảo phiếu nhập mua chưa có hóa đơn: Nợ 3388 / Có tài khoản của nhóm hàng | purchasing | `GoodsReceived` (`reversal = true`) |
| PUR-INV | Hóa đơn mua vào: Nợ 3388 (giá tạm), 1331, chênh lệch vào nhóm hàng và 632 / Có 331 | purchasing | `SupplierInvoiceRecorded` |
| PUR-SVC | Hóa đơn dịch vụ mua ngoài: Nợ tài khoản chi phí theo dòng, Nợ 1331 / Có 331 | purchasing | `ServiceInvoiceRecorded` |
| FA-ACQ | Mua tài sản cố định (sự kiện của purchasing, GĐ 2; ghi tăng ở GĐ 1 là chứng từ `AssetAcquisition` của chính accounting, ADR 0038) | purchasing | `FixedAssetPurchased` |
| PUR-INV-REV, PUR-SVC-REV, FA-ACQ-REV | Đảo hóa đơn mua: ảnh đổi bên của bút toán gốc (ADR 0068) | purchasing | `SupplierInvoiceReversed` |
| PUR-REVAL | Chia lại chênh lệch giá giữa hàng tồn và 632 lúc đảo chứng từ mua (ADR 0068) | purchasing | `PurchaseRevalued` |
| PUR-RET, PUR-RET-REV | Xuất trả hàng nhà cung cấp và phiếu đảo (ADR 0068) | purchasing | `GoodsReturned`, `GoodsReturnReversed` |
| PUR-CN, PUR-CN-REV | Giảm công nợ nhà cung cấp và phiếu đảo (ADR 0068) | purchasing | `SupplierCreditNoteRecorded`, `SupplierCreditNoteReversed` |
| INV-OH | Xuất vật tư, CCDC dùng chung phân xưởng | inventory | `OverheadMaterialIssued` |
| INV-OH-REV | Đảo phiếu xuất dùng chung | inventory | `OverheadMaterialIssued` (`inv.OverheadMaterialIssueReversed`) |
| INV-ADJ | Kiểm kê thừa/thiếu | inventory | `StockCountAdjusted` |
| INV-TRF | Chuyển kho giữa hai đơn vị (thiết kế GĐ 2 mục 10, D-7) | inventory | `StockTransferred` (loại `inv.StockTransferred`) |
| INV-CSG-OUT | Chuyển hàng vào kho gửi bán (Nợ 157) | inventory | `StockTransferred` (loại `inv.ConsignmentGoodsSent`) |
| INV-CSG-IN | Nhận hàng gửi bán về kho thường (Có 157) | inventory | `StockTransferred` (loại `inv.ConsignmentGoodsReturned`) |
| MFG-ISS | Xuất NVL cho lệnh sản xuất (và đảo phiếu trả) | manufacturing | `ProductionStockMoved` (loại `mfg.MaterialIssued`) |
| MFG-RET | Trả NVL về kho (và đảo phiếu xuất) | manufacturing | `ProductionStockMoved` (loại `mfg.MaterialReturned`) |
| MFG-RCV | Nhập kho sản phẩm | manufacturing | `ProductionStockMoved` (loại `mfg.FinishedGoodsReceived`) |
| MFG-RCV-REV | Đảo phiếu nhập kho sản phẩm | manufacturing | `ProductionStockMoved` (loại `mfg.FinishedGoodsReceiptReversed`) |
| MFG-SCR | Nhập kho phế liệu thu hồi | manufacturing | `ProductionStockMoved` (loại `mfg.ScrapRecovered`) |
| MFG-SCR-REV | Đảo phiếu nhập phế liệu | manufacturing | `ProductionStockMoved` (loại `mfg.ScrapRecoveryReversed`) |
| HR-PAY, HR-INS | Lương phải trả; trích và khấu trừ bảo hiểm, KPCĐ, thuế TNCN | hr | `PayrollApproved`, `PayrollContributionsAccrued` |
| HR-PAY-REV, HR-INS-REV | Đảo bảng lương (ADR 0058) | hr | `PayrollApproved` (loại `hr.PayrollReversed`), `PayrollContributionsAccrued` (loại `hr.PayrollContributionsReversed`) |
| FIN-RCV | Thu tiền khách hàng | finance | `CustomerPaymentReceived` |
| FIN-RCV-REV | Đảo phiếu thu: ảnh đổi bên của bút toán gốc (ADR 0067) | finance | `ReceiptReversed` |
| FIN-PAY | Trả tiền nhà cung cấp (ADR 0036) | finance | `SupplierPaymentMade` |
| FIN-PAY-REV | Đảo phiếu chi, như trên | finance | `PaymentReversed` |
| FIN-SAL | Chi lương và tạm ứng lương, nộp bảo hiểm, thuế TNCN | finance | `SalaryPaid` |
| FIN-SAL-RET | Thu lại lương ngân hàng trả lại (ADR 0067) | finance | `SalaryReturned` |
| FIN-SUP-REF | Nhà cung cấp hoàn tiền: phiếu thu loại `SUPPLIER_REFUND` (ADR 0068) | finance | `SupplierRefunded` |
| FIN-CUS-REF | Trả tiền cho khách hàng: phiếu chi loại `CUSTOMER_REFUND` (ADR 0069) | finance | `CustomerRefunded` |
| FIN-TAX | Nộp thuế: phiếu chi loại `TAX` (ADR 0071) | finance | `TaxPaid` |
| MFG-CLOSE | Kết chuyển chi phí, giá thành (bút toán nguồn `COSTING` ngày cuối tháng, `COSTING_LATE` ngày duyệt) | accounting (chứng từ `COSTING_RUN`) | — (nội bộ) |
| ACC-NET | Bù trừ công nợ (chứng từ `NETTING_VOUCHER`, `accounting` tự ghi sổ khi duyệt, không qua outbox; ADR 0034) | accounting | — (nội bộ) |
| ACC-DEP, ACC-ALLOC, ACC-VAT, ACC-FX, ACC-CLOSE | Khấu hao, phân bổ, khấu trừ GTGT, đánh giá ngoại tệ, kết chuyển (chứng từ chạy kỳ do người dùng lập và duyệt, không job; ACC-DEP đã làm: `DepreciationRun`, ADR 0038; ACC-ALLOC đã làm: `AllocationRun`, ADR 0039; ACC-VAT đã làm: `VatDeductionRun`, ADR 0040; ACC-FX đã làm: `FxRevaluationRun`, ADR 0041; ACC-CLOSE đã làm: `ClosingRun`, ADR 0042) | accounting | — (nội bộ) |

Phiếu kho của SAL-DLV, PUR-GR, MFG-ISS, MFG-RCV vẫn do module inventory ghi (nguyên tắc 3: tồn chỉ đổi qua phiếu kho); module nghiệp vụ gọi `InventoryApi` rồi phát sự kiện của mình.

## Viết tắt

| Viết tắt | Nghĩa |
|---|---|
| NVL / BTP / CCDC | Nguyên vật liệu / bán thành phẩm / công cụ dụng cụ |
| TSCĐ | Tài sản cố định |
| GTGT / TNCN | Thuế giá trị gia tăng (VAT) / thuế thu nhập cá nhân (PIT) |
| BHXH / BHYT / BHTN / TNLĐ-BNN / KPCĐ | Bảo hiểm xã hội / y tế / thất nghiệp / tai nạn lao động – bệnh nghề nghiệp / kinh phí công đoàn |
| NLĐ / NPT | Người lao động / người phụ thuộc |
| BCTC | Báo cáo tài chính |
| MTS / MTO | Sản xuất để tồn kho / sản xuất theo đơn hàng |
| ATP | Số lượng có thể hứa giao (available-to-promise) |
| MPS / MRP | Kế hoạch sản xuất tổng / hoạch định nhu cầu vật tư |
| IQC / QC / NCR | Kiểm tra đầu vào / kiểm tra chất lượng / phiếu xử lý hàng không phù hợp |
| OEE | Hiệu suất thiết bị tổng thể |
| RLS / PITR | Row-Level Security / khôi phục theo thời điểm |
| GĐ | Giai đoạn trong lộ trình ([mục 13](spec/13-lo-trinh.md)) |
