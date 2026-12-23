# GĐ 2 · Mua – Bán – Kho (MVP)

- **Trạng thái:** Đang làm: tài liệu trước khi code (GĐ 1 đã qua cổng)
- **Đặc tả:** [mục 13](../../spec/13-lo-trinh.md), [mục 4.1, 4.2](../../spec/04-quy-trinh.md), [mục 6](../../spec/06-hach-toan.md), [mục 9.7](../../spec/09-kien-truc.md)
- **Tài liệu trước khi code:** [bản yêu cầu](yeu-cau.md) (đã duyệt 2026-12-22) và [ADR 0046](../../adr/0046-phieu-kho-va-gia-xuat-kho.md)–[0050](../../adr/0050-tang-han-muc-cong-no-can-duyet.md); [bản thiết kế](thiet-ke.md) (đã duyệt 2026-12-22); [bộ số liệu cổng](data/README.md)
- **Module chạm tới:** purchasing (`pur`), sales (`sal`), inventory (`inv`), integration-gateway (hóa đơn điện tử)

## Phạm vi (theo lộ trình)

Đơn mua, nhập kho, hóa đơn mua vào; đơn bán, xuất kho, hóa đơn điện tử, hàng trả lại. Tồn theo lô và vị trí, tính giá xuất kho, hạch toán tự động.

## Việc chính

- [ ] Kho: `inv.stock_move` là đường duy nhất làm đổi tồn; tồn theo lô, serial, vị trí; giữ hàng bằng khóa dòng; giá xuất (bình quân cuối kỳ, bình quân di động, FIFO)
- [ ] Mua: đề nghị mua, RFQ, đơn mua duyệt theo hạn mức, nhận hàng + IQC, hóa đơn mua vào, đối chiếu 3 chiều; sự kiện PUR-GR, PUR-INV, PUR-SVC, FA-ACQ
- [x] Bán: bảng giá, báo giá, đơn bán (hạn mức công nợ + ATP), giao hàng, hóa đơn điện tử qua gateway (trạng thái "chờ phát hành" khi lỗi), hàng trả lại; sự kiện SAL-DLV, SAL-INV, SAL-RET
- [ ] Kiểm kê: INV-ADJ (duyệt bởi kế toán trưởng và giám đốc), INV-OH
- [x] **Quyết định cần chốt:** sales đọc dư nợ phải thu để kiểm tra hạn mức mà không tạo vòng phụ thuộc với accounting — viết ADR mới (xem hệ quả của [ADR 0003](../../adr/0003-hach-toan-qua-su-kien-va-posting-rule.md)). Chốt ở [ADR 0047](../../adr/0047-han-muc-cong-no-dao-phu-thuoc.md): đảo phụ thuộc, `sales` khai `ReceivableExposure`, `accounting` cài
- [x] **Quyết định cần chốt:** sửa hạn mức công nợ (và tên, mã số thuế) của khách hàng đã `ACTIVE` có cần duyệt lại hoặc quyền riêng không; thủ kho có ghi được vị trí của kho khác không ([ADR 0028](../../adr/0028-du-lieu-chu-md.md)). Chốt ở [ADR 0050](../../adr/0050-tang-han-muc-cong-no-can-duyet.md): tăng hạn mức cần người khác duyệt, giảm có hiệu lực ngay; tên và mã số thuế giữ khóa sau duyệt; ghi vị trí lọc theo đơn vị của kho (ADR 0028, đã cài)
- [ ] `GET /api/updates?since=` cho thông báo chờ duyệt, trạng thái hóa đơn điện tử ([ADR 0007](../../adr/0007-polling-15-giay.md))
- [ ] Nhập tồn kho đầu kỳ và đơn hàng đang dở ([mục 11.1](../../spec/11-so-du-dau-ky.md))

## Cổng kiểm tra (Cổng MVP — có thể bán sau cổng này)

- [ ] Chạy hết vòng bán và vòng mua
- [ ] Tồn trên sổ kho bằng số dư TK 152, 155, 156 (mở rộng thêm 153, 157 theo Q-14 của [bản yêu cầu](yeu-cau.md))

## Bộ số liệu mẫu để qua cổng

[`data/README.md`](data/README.md): 26 nghiệp vụ quý 1/2027 (vòng mua, vòng bán, gửi đại lý, trả lại, xuất dùng chung, kiểm kê), bút toán, tồn, công nợ và đối chiếu tồn – sổ cái mong đợi, tính tay cho bình quân di động và FIFO. Test cổng `Gd2GateIT` (lát 6).

## Nhật ký

| Ngày | Việc đã làm | Ghi chú |
|---|---|---|
| 2026-12-22 | Bản yêu cầu [`yeu-cau.md`](yeu-cau.md) (mã yêu cầu K/M/B/C, 20 điểm cần chốt Q-1…Q-20); người dùng chốt cả 20 phương án đề xuất; ghi năm ADR 0046–0050 | Chưa có code |
| 2026-12-22 | Bản thiết kế [`thiet-ke.md`](thiet-ke.md): module và phụ thuộc, bảng, vòng đời, khóa, giá xuất, quy tắc hạch toán mặc định, quyền, bảy lát (0–6) và 19 quyết định thiết kế D-1…D-19; chỉnh ADR 0046, 0048, 0049 (chưa commit) theo D-1, D-3, D-4, D-10 | Người dùng duyệt (cả D-1…D-19). Chưa có code |
| 2026-12-22 | Bộ số liệu cổng [`data/README.md`](data/README.md): 26 nghiệp vụ, số tính tay kiểm lại bằng `Decimal` (bình quân di động: tồn 38.500.000, 632 80.400.000; FIFO: tồn 38.800.000, 632 80.100.000) | Tài liệu 4/4 xong. Kế tiếp: lát 0 |
| 2026-12-22 | Lát 0 (nền), code và test: `DocumentEntity.approvalFlowType()`/`requiresConfiguredFlow()` và `MEP-PLT-APPROVAL-FLOW-MISSING` (D-9); `md.item.vat_category`, `VatCategory`, `MasterDataApi.vatRate` từ `vat.rate.*` (D-19, dev nạp bằng `DevVatRateSeeder`); cổng `MasterDataUsage` chặn ngừng dùng khách hàng, nhà cung cấp, mặt hàng, kho, vị trí và đổi nhóm hạch toán (`409 MEP-MD-IN-USE`); đề nghị tăng hạn mức `md.customer_credit_limit_change` và quyền `masterdata.customer-credit-limit:approve` (ADR 0050) | Xong lát 0: `verify` toàn bộ xanh (mep-core 937 unit + 949 IT, mep-integration 52, không test nào bị bỏ qua), `openapi.json` và `npm run gen:api` cập nhật, `npm run verify` của giao diện xanh. Kế tiếp: lát 1. Lệch thiết kế đã ghi ở `thiet-ke.md` mục 2.6, 2.7 (`UsageCheck`, 409 thay 422) |
| 2026-12-22 | Lát 1 (kho lõi, ADR 0046), code và test: `inv.*` (phiếu kho một bảng ba loại `PNK`/`PXK`/`PCK`, tồn theo kho, vị trí, lô và serial, lớp giá FIFO, giữ hàng, phương pháp giá), cổng `StockMoveSource`, bình quân di động và FIFO, `InventoryApi` (`atp`, `reserve`, `releaseReservation`), chuyển kho và hàng gửi bán với ba sự kiện INV-TRF, INV-CSG-OUT, INV-CSG-IN và ba quy tắc mặc định (mã sự kiện ba phần, migration `V202612241120`), `inventory` cài `MasterDataUsage`; `StockMoveIT` 12 ca theo bảng test của thiết kế mục 12 | `verify` toàn bộ xanh (mep-core 937 unit + 961 IT, mep-integration 52, không test nào bị bỏ qua), `openapi.json` và `npm run gen:api` cập nhật, `npm run verify` của giao diện xanh. Việc "Kho" ở checklist chưa đánh dấu: còn kiểm kê, xuất dùng chung (lát 5) và điều chỉnh giá (lát 2). Lệch thiết kế ghi ở `thiet-ke.md` mục 15. Kế tiếp: lát 2 |
| 2026-12-23 | Lát 2 (mua, [thiết kế mục 16](thiet-ke.md)): đề nghị mua, đơn mua duyệt theo luồng, nhận hàng PUR-GR/PUR-GR-REV qua phiếu nhập kho có số không đạt, hóa đơn mua hàng hóa PUR-INV qua 3388 với `adjustCost` và cấp duyệt thêm khi lệch giá, FIN-PAY đóng hóa đơn mua; 12 quyền `purchasing.*`, 11 mã `MEP-PUR-*`, `PurchasingIT` | `./mvnw -B verify` xanh (937 unit + 969 IT của lõi, 52 của gateway), `npm run verify` xanh. Việc "Mua" chưa đánh dấu: còn RFQ, PUR-SVC, FA-ACQ (lát sau). Quy tắc dừng worker cũ sửa: loại sự kiện mới cũng cần `STOP_WORKERS_FIRST=1` |
| 2026-12-23 | Lát 3 (bán, [thiết kế mục 17](thiet-ke.md)): bảng giá (giá gợi ý: bảng của khách hàng trước, rồi bảng chung), báo giá thành đúng một đơn bán, đơn bán kiểm hạn mức công nợ dưới khóa theo khách hàng lúc trình và lúc duyệt cấp cuối qua cổng `ReceivableExposure` (accounting cài, ADR 0047) và chiết khấu tối đa, luồng ngoại lệ `SALES_ORDER_EXCEPTION` hai cấp, luồng mẫu `DefaultApprovalFlows`, thiếu hàng chỉ cảnh báo, giữ hàng phần có lúc duyệt, đóng đơn nhả giữ hàng, giao hàng SAL-DLV/SAL-DLV-REV qua phiếu xuất kho (Có 157 khi xuất từ kho gửi bán); 8 bảng `sal.*`, quyền `sales.*` mới, 10 mã `MEP-SAL-*`, `SalesIT` 7 ca | `./mvnw -B verify` xanh (937 unit + 976 IT của lõi, 52 của gateway, không test nào bị bỏ qua), `openapi.json` và `npm run gen:api` cập nhật, `npm run verify` của giao diện xanh. Việc "Bán" chưa đánh dấu: còn hóa đơn bán SAL-INV và hóa đơn điện tử (lát 4), hàng trả lại SAL-RET. Tenant đã có làm tay quyền, ba luồng và hai quy tắc (`docs/ops/trien-khai.md`); hai loại sự kiện mới nên `STOP_WORKERS_FIRST=1`. Kế tiếp: lát 4 |
| 2026-12-23 | Lát 4 (hóa đơn điện tử, [thiết kế mục 18](thiet-ke.md), ADR 0049): hóa đơn bán `sal.invoice` từ dòng giao hàng, duyệt thì tạo việc `plt.integration_job` cùng transaction; hai job `integration-dispatch`, `integration-results`; đường kết quả qua hàm `SECURITY DEFINER`; gateway có database `mep_gateway`, nhận việc bằng token `mep-core-worker`, cổng `EInvoiceProvider` với bản giả lập; SAL-INV khi đã phát hành; FIN-RCV đóng `SALES_INVOICE`; 4 quyền, 3 mã `MEP-SAL-*`; `SalesInvoiceIT` 6 ca, `EInvoiceGatewayIT` 5 ca, kịch bản `infra/docker/sales-einvoice-e2e.mjs` | `./mvnw -B verify` xanh (938 unit + 983 IT của lõi, 54 + 5 của gateway, không test nào bị bỏ qua), `npm run verify` xanh, `smoke.sh` xanh với vòng bán đầu–cuối trên bốn tiến trình thật. Việc "Bán" chưa đánh dấu: còn hàng trả lại SAL-RET (lát 5). Gateway chưa chạy được ở production cho tới khi có nhà cung cấp hóa đơn thật. Tenant đã có làm tay quyền, quy tắc SAL-INV và dòng của FIN-RCV; `STOP_WORKERS_FIRST=1`. Kế tiếp: lát 5 |
| 2026-12-23 | Lát 5a (hàng bán bị trả lại và giảm giá, [thiết kế mục 19](thiet-ke.md)): `sal.sales_return` của một hóa đơn đã phát hành, số tiền tính từ phần còn lại của dòng hóa đơn, hóa đơn điều chỉnh `EINVOICE_ADJUST` qua gateway, SAL-RET đóng hóa đơn gốc, hàng về kho theo giá vốn lần giao gốc SAL-RET-GR (đảo SAL-RET-REV); 3 quyền, 5 mã `MEP-SAL-RETURN-*`, `SalesReturnIT` 4 ca | `./mvnw -B verify` xanh (938 unit + 987 IT của lõi, 54 + 6 của gateway, không test nào bị bỏ qua), `npm run verify` xanh. Việc "Bán" đánh dấu xong (hóa đơn điện tử còn bản giả lập). Tenant đã có làm tay quyền và ba quy tắc; `STOP_WORKERS_FIRST=1`. Kế tiếp: lát 5b (kiểm kê, xuất dùng chung) |
