# GĐ 5 · Bản thiết kế: Kho nâng cao (lát 5)

- **Trạng thái:** Đã duyệt (2026-12-26): người dùng duyệt cả 16 quyết định `TK-64`…`TK-79` ở mục 11.
- **Đầu vào:** [bản yêu cầu](yeu-cau.md) (KN-1…KN-6, Q-19, Q-20), [ADR 0046](../../adr/0046-phieu-kho-va-gia-xuat-kho.md) mục "Cập nhật 2026-12-26". Số liệu tính tay ở [data/README.md](data/README.md) mục 11.
- **[CM]** là điểm cần người phụ trách kho hoặc kế toán đối chiếu.

## 1. Phạm vi

| Có | Không |
|---|---|
| Chuyển ô trong cùng kho, kể cả cất hàng chưa có ô | Chuyển ô giữa hai kho (đã có phiếu chuyển kho) |
| Gợi ý lô, ô khi xuất; ghi nhận khi lấy lô khác | Bắt buộc theo gợi ý; giữ hàng theo lô |
| Gợi ý ô khi cất hàng | Sức chứa, kích thước, tải trọng của ô |
| Danh sách lấy hàng cho nhiều phiếu | Giao việc cho từng người, theo dõi tiến độ lấy |
| Tra mã vạch, in tem QR | Đọc mã GS1-128 nhiều trường; điều khiển máy in |
| Cảnh báo dưới tồn tối thiểu, lô sắp hết hạn | Tự lập đề nghị mua (MRP đã làm); gửi email |

Tồn của kho vẫn chỉ đổi qua phiếu kho và kiểm kê. Giá xuất kho không đổi cách tính. Không bút toán, không sự kiện, không việc theo lịch mới. Phần lớn thay đổi nằm ở `inventory` và `masterdata`; các chứng từ nguồn thêm một trường (mục 4.3), `accounting` chuyển phần chữ PDF về chỗ dùng chung (mục 7.4).

## 2. Dữ liệu

| Bảng | Nội dung |
|---|---|
| `inv.bin_transfer` | Mỗi dòng một lần chuyển ô: kho, mặt hàng, lô, ô đi, ô đến, số lượng cơ sở, lần gửi, ghi chú, người, giờ. Chỉ thêm |
| `inv.item_warehouse_setting` | Mỗi (mặt hàng, kho) một dòng: ô cố định, tồn tối thiểu, số ngày báo trước hạn dùng |
| `md.item_barcode` | Mã vạch của mặt hàng: mã, đơn vị tính, trạng thái |

Cột thêm vào bảng có sẵn:

- `md.location.pick_order`: thứ tự đi lấy hàng, không bắt buộc.
- `inv.stock_move_line.lot_issue` và `skipped_lot_id`: dòng xuất đã bỏ qua lô nào (mục 4.4). Hệ thống ghi lúc ghi sổ; không nằm trong mã băm của phiếu.

## 3. Chuyển ô (KN-5, Q-20)

`POST /api/bin-transfers`: kho, ghi chú, tối đa 200 dòng (mặt hàng, lô, ô đi, ô đến, số lượng, đơn vị tính). Một người làm, có hiệu lực ngay, mọi dòng cùng thành công hoặc cùng bị từ chối.

- **"Chưa xếp ô" là một chỗ hợp lệ** ở cả hai đầu. Phiếu nhập thường ghi sổ khi hàng còn ở cửa kho; cất hàng là chuyển từ "chưa xếp ô" vào ô.
- Số lượng không vượt tồn ở (ô, lô) đi. Ô đến phải đang dùng và cùng kho. Hai đầu phải khác nhau.
- **Phần hàng mà phiếu chờ duyệt đã chọn ở ô đó thì không chuyển được**; câu lỗi nêu phiếu nào. Nếu cho chuyển, phiếu ấy sẽ hỏng lúc duyệt.
- Giữ hàng của đơn bán không cản việc chuyển, vì hàng giữ theo kho chứ không theo ô.
- Ghi sai thì chuyển ngược lại. Không sửa, không xóa.
- Người chuyển phải có quyền ở đơn vị của kho đó, như phiếu kho.

Bên trong: khóa dòng tồn (mặt hàng, kho) như mọi biến động khác, rồi trừ ô đi, cộng ô đến qua `StockLedger`. Tổng tồn, giá trị, lớp giá không đổi. Không kiểm chốt ngày của giá thành, vì không có số nào của tháng cũ thay đổi.

Hai hệ quả:

- Đảo một phiếu nhập cần hàng nằm đúng ô lúc nhập. Đã cất vào ô khác thì chuyển về trước, kể cả về "chưa xếp ô".
- Chuyển ô trong lúc kiểm kê làm số hệ thống lệch, biên bản báo `MEP-INV-STOCK-COUNT-STALE` như hiện nay; tính lại rồi trình.

## 4. Gợi ý lô và ô khi xuất (KN-1, Q-19)

### 4.1 Thứ tự

| Mặt hàng | Lấy lô nào trước | Trong một lô |
|---|---|---|
| Theo lô, có hạn dùng | Hạn gần nhất; cùng hạn thì lô nhập trước | Theo thứ tự ô (mục 6) |
| Theo lô, không hạn dùng | Lô nhập trước | Theo thứ tự ô |
| Theo serial | Serial nhập trước | |
| Không theo dõi | | Theo thứ tự ô |

- "Nhập trước" tính theo ngày phiếu nhập đầu tiên đã ghi sổ của lô, ở bất kỳ kho nào. Chuyển kho không làm lô trẻ lại.
- Hàng chưa xếp ô lấy sau cùng trong cùng một lô.
- **Lô đã hết hạn không được gợi ý** nhưng vẫn xuất được, vì phải có đường xuất hủy **[CM]**. Hàng còn dùng được tới hết ngày hạn dùng.
- Số gợi ý trừ phần mà các phiếu **chờ duyệt** khác đã chọn ở đúng (ô, lô) đó. Phiếu nháp không trừ, vì nháp bỏ quên sẽ giấu hàng mãi.

### 4.2 API

`GET /api/pick-suggestions` nhận một trong hai kiểu:

- `warehouseId`, `itemId`, `quantity`: gợi ý cho một mặt hàng.
- `sourceDocType`, `sourceDocId`, `moveType`: gợi ý cho cả chứng từ nguồn. Kết quả là các dòng gửi thẳng được vào `POST /api/stock-moves/from-source`. Hiện nay mặt hàng theo lô phải gõ từng số lô mới lập được phiếu từ đơn.

Thiếu hàng thì trả phần có, kèm số thiếu và số nằm ở lô hết hạn. Gợi ý không ghi gì, không giữ gì.

### 4.3 Đơn vị tính

Phiếu xuất lập từ đơn hiện bắt dùng đơn vị của đơn. Đơn bán theo thùng 24 hộp mà lô còn 50 hộp thì 50 / 24 = 2,08333…, không ghi được bằng bốn chữ số lẻ, nên không lấy trọn được lô đó.

Vì vậy gợi ý luôn theo **đơn vị cơ sở**, và dòng phiếu **xuất** lập từ nguồn được dùng đơn vị cơ sở thay cho đơn vị của đơn. Mọi chứng từ nguồn hiện nay đã so và cộng số lượng theo đơn vị cơ sở nên không phải sửa cách kiểm. Dòng gợi ý của chứng từ nguồn (`SourceDraft.Line`) mang thêm số còn lại theo đơn vị cơ sở, để không mất phần lẻ. Phiếu nhập giữ như cũ vì đơn giá đi theo đơn vị của đơn.

### 4.4 Ghi nhận khi lấy lô khác

Lúc ghi sổ phiếu xuất (không tính phiếu chuyển, phiếu đảo và serial), mỗi dòng theo lô được xét **sau khi cả phiếu đã trừ tồn**:

| `lot_issue` | Khi nào |
|---|---|
| `EXPIRED` | Lô của dòng đã hết hạn ở ngày phiếu |
| `SKIPPED_EARLIER` | Kho vẫn còn lô chưa hết hạn đáng lẽ phải lấy trước, sau khi trừ phần phiếu chờ duyệt khác đã chọn; `skipped_lot_id` là lô đó |

- Người duyệt xem trước ở `GET /api/stock-moves/{id}/lot-checks`. Chỉ cảnh báo, không chặn.
- `GET /api/lot-deviations?from=&to=&warehouseId=` liệt kê các dòng đã ghi nhận.
- Chỉ xét lô, không xét ô.

## 5. Gợi ý ô khi cất hàng (KN-2)

`GET /api/put-away-suggestions?warehouseId=&itemId=&lotNo=` trả tối đa 10 ô, kèm lý do, theo thứ tự:

1. `FIXED`: ô cố định của mặt hàng ở kho đó.
2. `SAME_LOT`: ô đang có đúng lô này.
3. `SAME_ITEM`: ô đang có cùng mặt hàng.
4. `EMPTY`: ô trống.

- Trong mỗi nhóm xếp theo thứ tự ô.
- "Ô" là vị trí đang dùng và không có vị trí con đang dùng. Kho chỉ khai tới kệ thì kệ được coi là ô.
- Ô trống là ô không có tồn, không phải ô cố định của mặt hàng khác, và chưa có phiếu nhập hay chuyển kho chưa ghi sổ nào nhắm tới.
- Hệ thống không biết sức chứa, nên vẫn gợi ý ô cố định dù ô đã đầy. Người cất chọn ô kế tiếp.

## 6. Thứ tự ô và danh sách lấy hàng (KN-3)

**Thứ tự ô:** `pick_order` nhỏ trước; ô không khai thì đứng sau, theo mã khu, kệ, ô. Đường đi trong kho ít khi trùng thứ tự mã, nên cần cột riêng.

`GET /api/picking-list?moveIds=…` nhận tối đa 50 phiếu xuất hoặc chuyển **đang chờ duyệt** của cùng một kho. Lúc này số lượng đã chốt mà tồn chưa trừ: thủ kho đi lấy hàng, đủ thì duyệt.

- Các phiếu lấy cùng (ô, mặt hàng, lô) gộp thành một dòng, kèm số của từng phiếu để chia lại.
- Tính lúc xem, không lưu.
- `GET /api/picking-list/export?…&format=PDF|XLSX` để in.

## 7. Mã vạch và tem (KN-4)

### 7.1 Mã trên tem của MEP

| Tem | Nội dung mã QR |
|---|---|
| Mặt hàng | `I\|<mã hàng>` |
| Lô, serial | `L\|<mã hàng>\|<số lô>` |
| Vị trí | `V\|<mã kho>\|<mã vị trí>` |

Tem không mang mã doanh nghiệp. Mã các loại không đổi sau khi tạo nên tem không hết hiệu lực. Số lô đứng cuối vì số lô là chữ tự do.

### 7.2 Mã của nhà sản xuất

`/api/items/{id}/barcodes`: mỗi mã gắn một mặt hàng và một đơn vị tính (mã trên thùng khác mã trên hộp). Một mã đang dùng chỉ thuộc một mặt hàng. Không xóa, chỉ ngừng dùng.

### 7.3 Tra mã

`GET /api/scan?code=` trả **danh sách** chỗ khớp: loại, mặt hàng, đơn vị tính, lô, kho, vị trí. Mã dạng tem MEP thì có nhiều nhất một kết quả. Mã khác thì tìm trong mã vạch của mặt hàng, mã hàng và số lô; hai mặt hàng trùng số lô thì trả cả hai để người quét chọn. Không khớp thì trả danh sách trống, không phải lỗi.

### 7.4 In tem

`GET /api/stock-labels` trả PDF:

- Mặt hàng (`itemIds`), lô (`lotIds`, hoặc `stockMoveId` để in mọi lô của một phiếu nhập), vị trí (`locationIds`, hoặc `warehouseId` để in cả kho, kèm `underLocationId` để chỉ in một khu hay một kệ).
- Khổ `ROLL_50X30` (mỗi trang một tem 50 × 30 mm) hoặc `A4_24` (24 tem 70 × 37 mm).
- Số bản mỗi tem 1–100; tối đa 500 tem mỗi lần.
- Trên tem có mã QR, mã, tên rút gọn; tem lô có thêm hạn dùng.

Dùng thư viện ZXing `core` (Apache 2.0) để tạo mã QR, chỉ phần lõi, không kéo thêm thư viện nào. Mã QR giữ được số lô có dấu tiếng Việt; mã một chiều Code 128 thì không. Đầu đọc một chiều đời cũ không đọc được tem này. Phần chữ PDF của `accounting` chuyển về chỗ dùng chung.

## 8. Cảnh báo (KN-6) **[CM]**

| Đường | Nêu gì |
|---|---|
| `GET /api/low-stock-items?warehouseId=` | Mặt hàng có tồn khả dụng (tồn − đang giữ) **nhỏ hơn** tồn tối thiểu của kho, kèm số thiếu; mặt hàng chưa từng có tồn cũng được xét |
| `GET /api/expiring-lots?warehouseId=` | Lô còn tồn đã hết hạn, hoặc hết hạn trong số ngày báo trước (mặc định 30) |

- Tồn khả dụng gồm cả lô đã hết hạn; dòng cảnh báo ghi riêng số này.
- **Tồn tối thiểu theo kho khác tồn an toàn của kế hoạch sản xuất.** Tồn an toàn tính cho cả doanh nghiệp và MRP dùng để đề xuất mua; tồn tối thiểu nhắc thủ kho của từng kho. Kho không phụ thuộc sản xuất nên không đọc được số kia.
- Tính lúc xem. Giao diện hỏi lại khi `GET /api/updates` báo có thay đổi, trong hạn 15 giây của [đặc tả mục 9.7](../../spec/09-kien-truc.md). Chuyển ô và sửa cấu hình cũng báo.

Cấu hình ở `GET /api/item-warehouse-settings` và `PUT /api/item-warehouse-settings/{warehouseId}/{itemId}` (lần khai đầu gửi `If-Match: "0"`).

## 9. Quyền, mã lỗi, mẫu nhập

| Quyền mới | Vai trò mẫu nhận |
|---|---|
| `inventory.bin-transfer:read`, `:create` | Thủ kho |
| `inventory.item-setting:read`, `:update` | Thủ kho |

- Gợi ý, tra mã, in tem, cảnh báo dùng `inventory.stock-balance:read`. Danh sách lấy hàng và phần lô khác gợi ý dùng `inventory.stock-move:read`. Mã vạch của mặt hàng dùng `masterdata.item:read`, `:update`.
- Không quyền nào nhạy cảm hay cần đăng nhập hai lớp. Không API nào ở đây hiện giá vốn.
- Mã lỗi mới: `MEP-INV-BIN-TRANSFER-INVALID`, `MEP-INV-BIN-TRANSFER-CONFLICT`, `MEP-INV-ITEM-SETTING-INVALID`, `MEP-MD-BARCODE-TAKEN`.
- Mẫu nhập `LOCATION`, `ITEM_BARCODE`, `ITEM_WAREHOUSE_SETTING`. Kho vài trăm ô không thể tạo tay từng ô.
- Vị trí đang là ô cố định của một mặt hàng thì không ngừng dùng được.
- Doanh nghiệp đã có phải giao tay bốn quyền.

## 10. Chia lát, test, triển khai

| Lát | Nội dung | Xong khi |
|---|---|---|
| **5a** | Chuyển ô, cấu hình theo kho, thứ tự ô, gợi ý lô và ô, đơn vị cơ sở trên phiếu xuất, ghi nhận lô khác gợi ý; mẫu nhập `LOCATION`, `ITEM_WAREHOUSE_SETTING`; sửa đặc tả mục 5 | Gợi ý đúng số tính tay; tổng theo ô bằng tồn kho |
| **5b** | Danh sách lấy hàng, mã vạch, tem, cảnh báo; mẫu nhập `ITEM_BARCODE` | Danh sách ba phiếu mẫu đúng thứ tự; tem in ra được máy đọc lại đúng nội dung |

Test bắt buộc ngoài đường thuận:

- Sau một chuỗi nhập, xuất, chuyển ô, chuyển kho, đảo, kiểm kê: tổng tồn theo ô bằng tồn của kho ở mọi mặt hàng, với cả bình quân và FIFO.
- Hai người cùng chuyển hết một ô, và chuyển ô đúng lúc phiếu xuất ghi sổ: không ô nào âm, một bên nhận lỗi rõ ràng.
- Chuyển ô không đổi giá trị tồn, lớp giá, đối chiếu tồn – sổ cái.
- Phiếu lấy đúng gợi ý thì không bị ghi nhận, dù các dòng xếp thứ tự nào và dù phiếu khác duyệt trước.
- Lập phiếu từ đơn bán theo thùng bằng gợi ý, giao đủ: phần còn lại của đơn đúng bằng 0, giữ hàng nhả hết.
- Đơn vị cơ sở trên dòng nguồn bị từ chối ở phiếu nhập.
- Chuyển hàng về "chưa xếp ô" rồi đảo được phiếu nhập.
- Số lô có dấu `|` và có dấu tiếng Việt: tem đọc lại và tra đúng.
- Doanh nghiệp khác quét cùng tem: không thấy gì.
- Người chỉ có quyền ở kho A không chuyển ô ở kho B.
- Migration chạy trên database đã có phiếu kho ghi sổ.

Triển khai: core-api lên trước để tạo schema, core-worker sau. Không có loại sự kiện mới.

## 11. Quyết định đã duyệt

| Mã | Quyết định | Vì sao | Mục |
|---|---|---|---|
| TK-64 | Chuyển ô là dòng chỉ thêm, không phải chứng từ, không số, không ngày lùi | Đúng Q-20; không có gì để duyệt hay hạch toán | 3 |
| TK-65 | "Chưa xếp ô" là nơi đi và nơi đến hợp lệ | Cất hàng dùng chung một đường; còn đường về để đảo phiếu nhập | 3 |
| TK-66 | Không chuyển phần hàng mà phiếu chờ duyệt đã chọn | Lỗi hiện ngay với người chuyển, không để tới lúc duyệt phiếu | 3 |
| TK-67 | Lô hết hạn không gợi ý, vẫn xuất được, có ghi nhận **[CM]** | Cần đường xuất hủy; chặn hẳn là quyết định của doanh nghiệp | 4.1 |
| TK-68 | Tuổi của lô tính theo lần nhập đầu tiên ở bất kỳ kho nào | Chuyển kho không làm hàng mới lại | 4.1 |
| TK-69 | Gợi ý trừ phiếu chờ duyệt, không trừ phiếu nháp | Hai phiếu không cùng nhắm một chỗ; nháp bỏ quên không giấu hàng | 4.1 |
| TK-70 | Dòng xuất từ nguồn được dùng đơn vị cơ sở | Không thì không lấy trọn được lô lẻ thùng | 4.3 |
| TK-71 | Ghi nhận lô khác gợi ý, chỉ cảnh báo, xét sau khi cả phiếu đã trừ tồn | Đúng Q-19; thứ tự dòng không gây báo nhầm | 4.4 |
| TK-72 | Cất hàng: cùng lô đứng trước cùng mặt hàng | Bớt trộn lô trong ô; ba bậc của KN-2 giữ nguyên | 5 |
| TK-73 | Thứ tự đi lấy là cột riêng của vị trí | Đường đi trong kho không theo mã | 6 |
| TK-74 | Danh sách lấy hàng lập từ phiếu chờ duyệt, tính lúc xem | Số đã chốt mà tồn chưa trừ; không thêm thứ phải theo dõi | 6 |
| TK-75 | Tem dùng mã QR, thêm thư viện ZXing `core` | Giữ được chữ có dấu, đọc bằng điện thoại; tự viết thì dễ sai | 7 |
| TK-76 | Tra mã trả mọi chỗ khớp, không tự chọn | Hai nhà cung cấp trùng số lô là chuyện thường | 7.3 |
| TK-77 | Tồn tối thiểu đặt theo kho, tách khỏi tồn an toàn của MRP; so với tồn trừ đang giữ **[CM]** | Hai việc khác nhau; hàng đã giữ coi như đã đi | 8 |
| TK-78 | Cảnh báo tính lúc xem, không gửi, không lưu | Đủ hạn 15 giây; không cần việc theo lịch | 8 |
| TK-79 | Thủ kho tự khai ô cố định và tồn tối thiểu, tự chuyển ô | Không số nào ở đây đổi giá trị hay sổ sách | 9 |
