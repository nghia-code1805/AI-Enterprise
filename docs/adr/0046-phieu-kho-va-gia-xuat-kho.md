# ADR 0046: Phiếu kho do thủ kho xác nhận, cổng nguồn phiếu kho, giá xuất kho biết ngay lúc xuất

- **Trạng thái:** Đã chấp nhận
- **Ngày:** 2026-12-22
- **Liên quan:** mục 1 (nguyên tắc 3), mục 4.1, 4.2, mục 5 (kho), mục 6, mục 7 (thứ tự cuối kỳ), mục 9.7, mục 10.3; ADR 0003, ADR 0017 (khung chứng từ), ADR 0033 (`DocumentPostingTarget`); bản yêu cầu GĐ 2 ([`docs/phases/gd2/yeu-cau.md`](../phases/gd2/yeu-cau.md)) Q-1, Q-13, Q-15, Q-16

## Bối cảnh

Tồn chỉ đổi qua phiếu kho, và mọi biến động dùng chung một loại chứng từ (nguyên tắc 3; mục 5: `inv.stock_move` cho mọi biến động). Phiếu nhập mua và xuất bán đi kèm đơn mua, đơn bán. Sự kiện PUR-GR và SAL-DLV do `purchasing` và `sales` phát (`docs/thuat-ngu.md`).

Có ba ràng buộc:

- `purchasing` và `sales` gọi `InventoryApi`, nên `inventory` không được gọi ngược hai module đó (vòng phụ thuộc).
- Cặp tách nhiệm "lập đơn mua và xác nhận nhập kho của chính đơn đó" (mục 10.3) cần biết người lập đơn mua lúc nhập kho.
- Giá vốn ghi ở SAL-DLV lúc xuất (mục 6), trong khi checklist đòi ba phương pháp giá xuất kho. Bình quân cuối kỳ chỉ biết giá khi hết tháng.

Người dùng chọn các phương án đề xuất của Q-1, Q-13, Q-15, Q-16 ngày 2026-12-22.

## Quyết định

1. **Phiếu kho là chứng từ của `inventory`, do thủ kho xác nhận.** Đầu `inv.stock_move` và dòng `inv.stock_move_line`, theo khung chứng từ (ADR 0017), nhãn `R10`, tách nhiệm `FULL`.
   - Người lập là người giữ `inventory.stock-move:create` ở kho đó: bộ phận đề nghị (mua hàng, bán hàng, phân xưởng) hoặc chính thủ kho. **Thủ kho xác nhận bằng cách duyệt** (`inventory.stock-move:approve`, mã của cặp `SOD-PURCHASE-RECEIPT`), người duyệt khác người lập.
   - Cột `move_type` phân loại: nhập mua, nhập hàng bán trả lại, nhập thành phẩm (GĐ 3), nhập tồn đầu kỳ, xuất bán, xuất NVL cho lệnh (GĐ 3), xuất dùng chung (INV-OH), chuyển kho.
   - Mỗi hướng một loại chứng từ để dãy số liên tục theo mã: `STOCK_RECEIPT` số `PNK-…`, `STOCK_ISSUE` số `PXK-…`, `STOCK_TRANSFER` số `PCK-…`. Biên bản kiểm kê là chứng từ kho riêng (`STOCK_COUNT`).
   - Phiếu nhập mua và xuất bán mang tham chiếu chứng từ nguồn: loại, id đầu, id dòng (đơn mua, đơn bán). `inventory` không đọc bảng của nguồn.
2. **Cổng nguồn phiếu kho.** `InventoryApi` khai interface `StockMoveSource`, mỗi loại nguồn một bean ở module nguồn (`purchasing` cho đơn mua, `sales` cho đơn bán):
   - `check(dòng nháp)`: lúc trình và duyệt, nguồn kiểm số còn lại, mặt hàng, kho, và tách nhiệm. Ví dụ `purchasing` từ chối khi người duyệt phiếu nhập là người lập đơn mua.
   - `posted(phiếu, giá trị từng dòng)`: lúc phiếu ghi sổ, trong cùng transaction. Nguồn khóa đơn `FOR UPDATE`, cộng số đã nhận hoặc đã giao, rồi phát sự kiện của mình (PUR-GR, SAL-DLV) với giá trị do kho tính.
   - Một loại nguồn đúng một bean; thiếu hoặc trùng thì lõi không khởi động, như `DocumentPostingTarget` (ADR 0033).
   - Phiếu không có nguồn (chuyển kho, INV-OH, kiểm kê) thì `inventory` phát sự kiện của chính nó.
3. **Duyệt đủ cấp là ghi sổ.** Duyệt cấp cuối thì cùng transaction:
   - khóa các dòng tồn liên quan `FOR UPDATE`, theo thứ tự (mặt hàng, kho, vị trí, lô);
   - kiểm không xuất quá tồn;
   - tính giá trị;
   - cập nhật `inv.stock_balance` và `inv.cost_layer`;
   - gọi `StockMoveSource.posted`;
   - rồi `markPosted`.

   Sai thì lập phiếu đảo.
4. **Không cho tồn âm** (Q-13): xuất quá tồn ở bất kỳ (mặt hàng, kho, vị trí, lô) nào là lỗi `422`, kiểm dưới khóa dòng tồn.
5. **Giá xuất kho biết ngay lúc xuất** (Q-1):
   - Mỗi tenant một phương pháp, đặt ở bảng `inv.costing_policy` của `inventory` (cài đặt nghiệp vụ của kho; khóa `plt.tenant_setting` nằm ở `platform.internal` nên module khác không đọc được) trước phiếu kho đầu tiên: `MOVING_AVERAGE` (bình quân di động, mặc định) hoặc `FIFO`. Chỉ đổi được khi năm tài chính hiện tại chưa có phiếu kho ghi sổ.
   - Giá tính theo **mặt hàng × kho**: lô và vị trí không tách giá.
   - Bình quân di động giữ số lượng và giá trị trên `inv.stock_balance` cấp (mặt hàng, kho). FIFO giữ lớp giá ở `inv.cost_layer`, xuất lấy lớp cũ nhất.
   - Chuyển kho mang giá xuất của kho đi sang kho đến.
   - Giá trị dòng xuất làm tròn VND qua `Amounts`. Xuất hết số lượng thì nhận đúng phần giá trị còn lại, nên tồn về 0 thì giá trị về 0.
   - **Bình quân cuối kỳ không làm ở MVP.** Khi cần, nó là một chứng từ chạy kỳ như GĐ 1 (giá tạm lúc xuất, điều chỉnh 632 lúc chạy), không phải job.
6. **Lô và serial** (Q-15):
   - Mặt hàng `LOT`: mọi dòng phải có lô (`inv.lot`, mã duy nhất theo mặt hàng, hạn dùng nếu có).
   - Mặt hàng `SERIAL`: mỗi đơn vị một serial, tồn mỗi serial là 0 hoặc 1. Không có lịch sử bảo hành.
7. **Giữ hàng** (`inv.reservation`):
   - Đơn bán đã duyệt giữ số lượng theo (mặt hàng, kho).
   - ATP = tồn − đã giữ (Q-11), kiểm dưới khóa dòng tồn cấp (mặt hàng, kho).
   - Phiếu xuất bán nhả phần giữ tương ứng trong transaction ghi sổ.

Phương án đã loại:

- **Nhận hàng và giao hàng là chứng từ của `purchasing`/`sales` gọi `InventoryApi` để ghi phiếu.** Hai loại chứng từ cho cùng một biến động; thủ kho phải làm việc trong phân hệ mua, bán.
- **Phát sự kiện từ kho rồi để nguồn nghe bất đồng bộ.** Số đã nhận cập nhật trễ, nên hai phiếu cùng lúc có thể nhận quá đơn.
- **Cả ba phương pháp ngay ở MVP.** Bình quân cuối kỳ cần giá tạm và chứng từ điều chỉnh, không cần để qua cổng.

## Hệ quả

- Tồn và giá trị tồn đổi đúng một chỗ: lần ghi sổ phiếu kho. Đối chiếu tồn – sổ cái (cổng GĐ 2) so `inv.stock_balance` với số dư 152, 153, 155, 156, 157.
- `purchasing` và `sales` phụ thuộc `inventory` (đã đúng chiều). `inventory` chỉ phụ thuộc `platform`, `masterdata`. Thêm nguồn mới (lệnh sản xuất ở GĐ 3) là thêm một bean `StockMoveSource`.
- Giá trị SAL-DLV, INV-OH, chuyển kho biết ngay lúc ghi sổ, nên sự kiện mang số đã tính (quy tắc không có phép tính).
- Chênh lệch giá hóa đơn mua so với giá tạm (ADR 0048) chỉ đổi **giá trị**, không đổi số lượng: ghi bằng bản ghi chỉ thêm `inv.cost_adjustment` qua `InventoryApi` trong transaction duyệt hóa đơn, không phải phiếu kho (không ai duyệt riêng một phiếu do hệ thống sinh).
- Thủ kho cần quyền phiếu kho của kho được giao (phạm vi theo đơn vị, ADR 0028); `DutyPairs` dùng mã `inventory.stock-move:*`.
- Mọi phiếu xuất của một (mặt hàng, kho) xếp hàng ở khóa dòng tồn. Chấp nhận ở quy mô mục 1.
- Giới hạn:
  - không có giá đích danh theo lô;
  - không đổi phương pháp giữa năm;
  - bình quân cuối kỳ để sau.
- **[CM]** Kế toán cần đối chiếu: phương pháp được phép theo TT99 và VAS 02; giá theo kho hay toàn doanh nghiệp.
- Xem lại khi: có khách cần bình quân cuối kỳ hoặc giá đích danh, hoặc khóa dòng tồn thành nút thắt.

## Cập nhật 2026-12-26: chuyển ô trong cùng kho và gợi ý lô (GĐ 5 lát 5)

Chi tiết ở [bản thiết kế lát 5](../phases/gd5/thiet-ke-lat-5.md); người dùng duyệt cùng bản thiết kế đó.

1. **Chuyển ô không phải phiếu kho.** Đổi vị trí của hàng trong cùng một kho ghi vào bảng chỉ thêm `inv.bin_transfer`, có hiệu lực ngay, một người làm, không duyệt, không số chứng từ. Nguyên tắc "tồn chỉ đổi qua phiếu kho" giữ nguyên với (mặt hàng, kho): số lượng, giá trị và lớp giá không đổi. Chỉ số theo (vị trí, lô) đổi.
2. **Vẫn một nơi ghi tồn, một khóa.** Chuyển ô đi qua `StockLedger` và khóa cùng dòng tồn (mặt hàng, kho) như phiếu kho, nên không xen giữa một phiếu đang ghi sổ.
3. **Gợi ý lô tách khỏi giá.** Hàng lấy ra theo hạn dùng; giá vẫn theo phương pháp của doanh nghiệp. Lấy lô khác gợi ý thì dòng phiếu ghi nhận, không chặn.
4. **Dòng xuất lập từ chứng từ nguồn được dùng đơn vị cơ sở** thay cho đơn vị của nguồn. Nguồn vốn đã so và cộng số lượng theo đơn vị cơ sở.

Phương án đã loại: dùng phiếu chuyển kho với kho đi trùng kho đến. Phiếu đó cần hai người và đòi hai kho khác nhau; cất hàng mỗi ngày hàng chục lần thì không ai làm.

## Cập nhật 2026-12-30: phạm vi đơn vị và việc của kho (giao diện C2, TK-259 đến TK-263)

1. **Phiếu kho thuộc đơn vị của kho đi, và có thêm đơn vị liên quan** `inv.stock_move.related_org_unit_id`: đơn vị của chứng từ nguồn, hoặc của kho đến với phiếu chuyển. Người có quyền ở một trong hai đơn vị xem được phiếu.
2. **Phiếu lập từ chứng từ nguồn:** người của đơn vị giữ kho hoặc của đơn vị có chứng từ nguồn đều lập, sửa, trình, xóa, đảo được. **Xác nhận và trả về chỉ thuộc đơn vị giữ kho.** Phiếu lập tay (nhập tồn, xuất dùng chung, chuyển kho) chỉ đơn vị của kho đi làm được. Nguồn nêu số và đơn vị của mình ở `SourceDraft.Origin`.
3. **Ghi chú để trống** của phiếu lập từ nguồn được điền sẵn, ví dụ "Nhập mua theo DMH-2026-000012", để người xác nhận biết phiếu nào ở hàng chờ duyệt.
4. **Việc của kho** `GET /api/stock-work`: mỗi nguồn tự khai chứng từ đang chờ ở cổng `StockMoveSource.pending`. Chỉ gồm kho mà người xem lập được phiếu, không có giá, không đòi quyền xem chứng từ nguồn.
5. **Số lượng tồn xem được ở mọi kho**, để người bán biết kho tổng còn hàng không. Giá trị tồn vẫn cần `inventory.cost:read`.
6. **Kiểm kê:** người giữ `inventory.stock-count:create` thấy đơn giá do phiếu kiểm kê tự nhập cho hàng thừa. Trước đây ô này bị ẩn nên lần lưu sau xóa mất nó. Giá trị chênh lệch vẫn ẩn.
7. **Phiếu cũ** được migration điền đơn vị liên quan một lần, cho mọi doanh nghiệp. Migration tạm tắt RLS bắt buộc và trigger khóa phiếu đã ghi sổ trong chính transaction của nó. Cột mới không nằm trong mã băm nên việc kiểm toàn vẹn chứng từ không bị ảnh hưởng.

## Cập nhật 2026-12-30: phần lõi cho màn hình phiếu kho (giao diện C2, LO-37)

1. **`GET /api/stock-moves/source-draft`** (`inventory.stock-move:create`) trả phần còn lại của một chứng từ nguồn để dựng phiếu, kèm ô nên cất và các phiếu đang làm dở của chứng từ đó. Đường này không ghi gì, không khóa dòng và không có giá. Lúc trình và lúc xác nhận, lõi vẫn kiểm lại như cũ.
2. **Hạn dùng và ngày sản xuất của lô** sửa được khi lô mới chỉ nằm trên chính bản nháp đang lưu. Lô đã có ở phiếu khác thì hai ngày này không đổi.
3. **Tồn kho** trả thêm đơn vị cơ sở; tồn theo ô trả thêm số lô và hạn dùng. Dòng phiếu trả hai ngày của lô, phiếu gốc trả id của phiếu đảo.
