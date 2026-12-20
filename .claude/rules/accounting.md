---
paths:
  - "mep-core/src/main/java/vn/mep/accounting/**"
  - "mep-core/src/main/java/vn/mep/*/events/**"
  - "mep-core/src/main/resources/db/migration/acc/**"
  - "mep-core/src/test/java/vn/mep/accounting/**"
---

# Kế toán và sự kiện hạch toán (TT99)

Nguồn: mục 6 (ma trận hạch toán), mục 7 (giá thành), mục 12 (lưu trữ), ADR 0002, ADR 0003, bảng mã sự kiện trong `docs/thuat-ngu.md`. Quy trình thêm một sự kiện: skill `mep-posting`. Cần ý kiến chuyên môn kế toán: agent `mep-accounting-expert`.

## Bộ hạch toán

- Chỉ `accounting` ghi `acc.journal_entry/journal_line`. Đầu vào là sự kiện trong `plt.outbox_event`; ánh xạ sự kiện → bút toán lấy từ `acc.posting_rule` của tenant, không viết cứng số tài khoản trong code.
- Trước khi ghi: tổng Nợ = tổng Có (so sánh `compareTo`, scale 0 với VND) và kỳ của **ngày chứng từ** còn mở.
- Ghi bút toán và đánh dấu sự kiện đã xử lý trong cùng transaction. Một sự kiện một bút toán: chỉ mục duy nhất `source_event_id` của `acc.journal_entry` và `(tenant_id, event_id)` của `acc.posting_event` ([ADR 0033](../../docs/adr/0033-bo-hach-toan-theo-su-kien.md)).
- Thêm một loại sự kiện mang bút toán: một bean `PostingEventHandler` ở `accounting` (`vn.mep.accounting.internal.posting`, không gắn profile) và, nếu chứng từ nguồn phải sang `POSTED`, một bean `DocumentPostingTarget` (`platform.kernel`) ở module nguồn (khóa chứng từ `FOR UPDATE`, gọi `DocumentLifecycle.markPosted`, đã `POSTED` thì bỏ qua, không `@PreAuthorize`). Sự kiện mang các trường của `PostableEvent` cộng số tiền đã tính sẵn (quy tắc không có phép tính). Nạp quy tắc mặc định theo TT99 của mã sự kiện vào `DefaultPostingRules` (`accounting.internal.posting`, cài `platform.kernel.TenantInitializer`, chạy lại không hại; khởi tạo tenant gọi nó, tenant đã khởi tạo từ trước phải thêm quy tắc tay, ADR 0035; hiện có FIN-RCV và FIN-PAY, ADR 0036). Sự kiện chỉ định chứng từ công nợ được đóng thì mang một danh sách riêng cho từng loại chứng từ (dòng quy tắc có `settle_doc_type` cố định). Handler mới cho loại sự kiện **đã phát hành** thì ghi chú phát hành phải yêu cầu dừng worker cũ trước (`STOP_WORKERS_FIRST=1`).
- Thiếu quy tắc, kỳ đã khóa, Nợ ≠ Có, trường sai → dòng `ERROR` của `acc.posting_event` cho kế toán hạch toán lại hoặc bỏ qua; handler vẫn kết thúc thành công, không ném lỗi ngược về module nghiệp vụ, không chặn kho hay bán hàng. Phần kiểm trước khi ghi dùng `GeneralLedger.problemsOf` (trả lỗi, không ném): `BusinessException` ném qua proxy `@Transactional` làm cả transaction rollback, và không có savepoint (`PROPAGATION_NESTED` không dùng được).
- Chỉ khóa kỳ khi không còn sự kiện hạch toán `ERROR` thuộc kỳ đó và outbox không còn sự kiện chờ của loại mà bộ hạch toán nghe (`PostingEventCloseCheck`).

## Sổ sách

- Bút toán đã ghi không sửa, không xóa — chỉ bút toán đảo có tham chiếu bút toán gốc (`reversal_of_id`, duy nhất). Mọi nguồn (phiếu kế toán, bộ hạch toán, số dư đầu kỳ, kết chuyển) ghi qua `GeneralLedger.post` trong transaction của người gọi; không `insert` thẳng vào `acc.journal_entry` ở chỗ khác (ADR 0032). Bộ hạch toán ghi `source_type = EVENT` kèm `source_event_id` (chỉ mục duy nhất chặn ghi trùng) và cài thêm một bean `PeriodCloseCheck` để khóa kỳ chờ sự kiện chờ/lỗi của kỳ.
- Công nợ mở (`acc.open_item`, [ADR 0034](../../docs/adr/0034-cong-no-mo-va-bu-tru.md)): mỗi dòng sổ cái 131/331 có đối tượng là một khoản, do `OpenItemBook` sinh trong transaction của `GeneralLedger.post` (listener `PostedEntryListener`); dòng 131 phải có khách hàng, 331 phải có nhà cung cấp. Thu/trả tiền đóng khoản mở bằng chỉ đích danh: `LedgerLine.settles` hoặc cột `settle_doc_type` + `settle_doc_field` của dòng quy tắc (sự kiện FIN-RCV, FIN-PAY mang id hóa đơn được đóng); không chỉ đích danh thì kế toán khớp tay. Không ghi `acc.open_item`/`acc.clearing` ở chỗ khác. Bù trừ ACC-NET chỉ cho cặp đã liên kết trong `md.customer_supplier_link` (ADR 0008), bằng chứng từ `acc.netting_voucher` do `accounting` tự ghi sổ khi duyệt (không qua outbox): bút toán trước, rồi `OpenItemBook.applyNetting` khớp `NETTING` trong cùng transaction; lần khớp `NETTING` chỉ được hủy bởi bút toán đảo của chính nó (`OpenItemBook.posted`), không bằng tay.
- Tài sản cố định ([ADR 0038](../../docs/adr/0038-tai-san-co-dinh-va-khau-hao.md)): thẻ `acc.fixed_asset` không phải chứng từ và chỉ đổi qua chứng từ ghi tăng `ASSET_ACQUISITION` (tạo thẻ khi duyệt đủ cấp) và chứng từ chạy khấu hao `DEPRECIATION_RUN` (cộng hao mòn khi ghi sổ, trừ khi đảo); cả hai ghi bút toán `MANUAL` qua `GeneralLedger.post` trong transaction duyệt, không qua `posting_rule` và không qua outbox. Dòng khấu hao do hệ thống tính (`DepreciationSchedule`), mỗi dòng giữ `accumulated_before` để chặn cộng hao mòn hai lần (`DEPRECIATION_STALE`); không viết thêm đường nào đổi `accumulated_depreciation` ngoài `FixedAsset.addDepreciation`/`removeDepreciation`.
- Chi phí chờ phân bổ TK 242 ([ADR 0039](../../docs/adr/0039-chi-phi-cho-phan-bo-242.md)): cùng khuôn với TSCĐ. Thẻ `acc.deferred_expense` không phải chứng từ và chỉ đổi qua chứng từ ghi nhận `DEFERRED_EXPENSE_RECOGNITION` (tạo thẻ khi duyệt đủ cấp) và chứng từ chạy phân bổ `ALLOCATION_RUN` (cộng số đã phân bổ khi ghi sổ, trừ khi đảo); cả hai ghi bút toán `MANUAL` qua `GeneralLedger.post` trong transaction duyệt, không qua `posting_rule` và không qua outbox. Dòng phân bổ do hệ thống tính, mỗi dòng giữ `allocated_before` để chặn phân bổ hai lần (`ALLOCATION_STALE`); không viết thêm đường nào đổi `allocated_amount` ngoài `DeferredExpense.addAllocation`/`removeAllocation`.
- Khấu trừ thuế GTGT ([ADR 0040](../../docs/adr/0040-khau-tru-thue-gtgt.md)): không có thẻ; chứng từ chạy tháng `VAT_DEDUCTION_RUN` tính số khấu trừ từ số dư sổ cái (`VatDeduction`: số nhỏ hơn giữa dư Nợ 133… và dư Có 33311…) và ghi Nợ 33311 / Có 133 qua `GeneralLedger.post` trong transaction duyệt, không qua `posting_rule` và outbox. Số dư lũy kế nên chứng từ một tháng không được lập, duyệt hay đảo khi tháng sau đã có chứng từ còn hiệu lực; lúc trình và duyệt số tính lại phải trùng chứng từ (`VAT_DEDUCTION_STALE`). Phiếu đảo ghi đúng ngày chứng từ gốc (không chọn ngày khác); duyệt cấp cuối lấy khóa độc quyền `ACCOUNT_TREE`. Đừng đọc số dư 133, 33311 ở chỗ khác để tự khấu trừ.
- Không dùng TK 611, 631 (TT99 đã bỏ); chỉ kê khai thường xuyên. TK 242 theo TT99 là "Chi phí chờ phân bổ".
- Hệ thống tài khoản: danh mục TT99 (`acc.system_account`, Phụ lục II: 71 tài khoản cấp 1 và các cấp con) + tài khoản chi tiết của tenant mở dưới tài khoản **lá** của danh mục (ADR 0029). Posting rule và bút toán trỏ số hiệu ở cấp 2–4 của danh mục hoặc tài khoản chi tiết; công nợ theo khách hàng, nhà cung cấp, lệnh sản xuất, thẻ TSCĐ, mặt hàng theo dõi theo đối tượng, không mở tài khoản.
- Thứ tự chạy cuối kỳ và công thức giá thành theo mục 7; MFG-CLOSE, ACC-DEP, ACC-ALLOC, ACC-VAT, ACC-FX, ACC-CLOSE do chính accounting sinh.
- Sổ, chứng từ ghi sổ, báo cáo tài chính: nhãn lưu trữ `R10` (mục 12.1).

## Record sự kiện (`vn.mep.<module>.events`)

- Record bất biến, tên theo cột "Record (dự kiến)" của `docs/thuat-ngu.md`; Javadoc ghi mã sự kiện (ví dụ `SAL-INV`) và dẫn mục 6.
- Mang đủ dữ liệu để posting rule tham chiếu: `tenantId`, id và số chứng từ, ngày chứng từ, id đối tượng (khách hàng, mặt hàng, trung tâm chi phí, lệnh sản xuất…), số tiền `BigDecimal`. Chỉ id, không mang entity.
- Thêm/đổi mã sự kiện: cập nhật bảng trong `docs/thuat-ngu.md` và Javadoc `package-info.java` của gói events.
