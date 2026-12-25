# GĐ 5 · Bản thiết kế: Bảo trì thiết bị và việc theo lịch (lát 4)

- **Trạng thái:** Đã duyệt (2026-12-25): người dùng duyệt cả 17 quyết định `TK-47`…`TK-63` ở mục 10.
- **Đầu vào:** [bản yêu cầu](yeu-cau.md) (BT-1…BT-6, Q-7, Q-15…Q-18), [ADR 0063](../../adr/0063-module-bao-tri-thiet-bi.md), [ADR 0064](../../adr/0064-viec-theo-lich-cua-module-nghiep-vu.md), [ADR 0062](../../adr/0062-cham-cong-tu-luot-quet-the.md) mục 10. Số liệu tính tay ở [data/README.md](data/README.md) mục 10.
- **[CM]** là điểm cần kế toán hoặc người phụ trách xưởng đối chiếu.

## 1. Phạm vi

| Có | Không |
|---|---|
| Thiết bị, chỉ số giờ máy, kế hoạch bảo trì | Cây bộ phận của máy, hồ sơ kỹ thuật, ảnh |
| Phiếu định kỳ tự lập khi tới hạn, phiếu sửa chữa | Phân công thợ, lịch làm việc của thợ |
| Phụ tùng xuất kho, dịch vụ thuê ngoài, chi phí theo thiết bị | Tự ghi bút toán, tự xử lý sửa chữa lớn |
| Giờ dừng máy và lý do, phần khả dụng của OEE | OEE tổng (lát 6, khi có lịch của trung tâm công việc) |
| Cổng việc theo lịch; xóa lượt quẹt quá 24 tháng | Đọc giờ máy từ cảm biến, PLC |

## 2. Dữ liệu (schema `mnt`)

| Bảng | Nội dung |
|---|---|
| `mnt.equipment` | Mã, tên, đơn vị, trung tâm công việc, thẻ TSCĐ, số máy của hãng, ngày đưa vào dùng, trạng thái |
| `mnt.meter_reading` | Chỉ số đồng hồ giờ máy: ngày, chỉ số, giờ cộng dồn; dòng thay đồng hồ. Chỉ thêm |
| `mnt.maintenance_plan` | Kế hoạch: thiết bị, việc phải làm, số ngày, số giờ, nguồn giờ, báo trước mấy ngày, lần làm gần nhất, ngày tới hạn, trạng thái |
| `mnt.maintenance_plan_part` | Phụ tùng dự kiến của kế hoạch |
| `mnt.maintenance_order` | Phiếu bảo trì: mã, loại, thiết bị, kế hoạch, ngày tới hạn, ngày dự kiến làm, số giờ dự kiến, kho lấy phụ tùng, kết quả, trạng thái |
| `mnt.order_part` | Phụ tùng cần: mặt hàng, số lượng, tài khoản chi phí, số đã xuất |
| `mnt.order_part_issue` | Mỗi dòng phiếu xuất đã ghi sổ một dòng, kèm giá trị; phiếu đảo mang số âm. Chỉ thêm |
| `mnt.order_service` | Dòng hóa đơn dịch vụ gắn vào phiếu |
| `mnt.downtime` | Lần dừng máy: thiết bị, từ lúc, tới lúc, giờ mất, lý do, phiếu bảo trì |

Mã thiết bị và mã kế hoạch không đổi sau khi tạo. Không bảng nào xóa cứng. Thiết bị, kế hoạch, phiếu và lần dừng máy có nhật ký thay đổi.

## 3. Thiết bị

- Thiết bị thuộc một đơn vị. Trung tâm công việc không bắt buộc, vì xe tải hay điều hòa cũng cần bảo trì; đã có thì đơn vị phải là phân xưởng của trung tâm đó.
- Thẻ TSCĐ không bắt buộc; một thẻ gắn được cho nhiều thiết bị (một dây chuyền ghi một thẻ).
- Ngừng dùng thiết bị thì phải hết phiếu đang mở và lần dừng máy đang mở; kế hoạch của nó ngừng theo.
- Ghi dữ liệu kiểm phạm vi theo đơn vị của thiết bị.

`AccountingApi` có hàm đầu tiên: `fixedAsset(id)` trả mã, tên thẻ.

## 4. Kế hoạch bảo trì (BT-2)

Mỗi kế hoạch khai **số ngày**, **số giờ máy**, hoặc cả hai; cái nào tới trước thì tới hạn.

**Tính theo ngày:** ngày tới hạn = ngày làm gần nhất + số ngày. Phiếu được lập trước ngày tới hạn theo số ngày báo trước (0–60).

**Tính theo giờ máy**, chọn một trong hai nguồn:

| Nguồn | Lấy từ đâu | Dùng khi |
|---|---|---|
| `METER` | Chỉ số đồng hồ do người nhập | Máy có đồng hồ giờ |
| `WORK_CENTER` | Giờ máy trên phiếu báo công đoạn đã ghi sổ của trung tâm công việc | Trung tâm chỉ có đúng một thiết bị đang dùng |

Trung tâm có nhiều máy thì phiếu báo không cho biết máy nào chạy bao nhiêu giờ, nên không cho chọn `WORK_CENTER`, và cũng không cho thêm máy thứ hai vào trung tâm đang có kế hoạch loại này.

- Giờ tính từ **ngày sau** lần làm gần nhất. Phiếu báo nhập muộn cho ngày trước đó không tính.
- Chỉ số đồng hồ không được giảm. Thay đồng hồ thì ghi một dòng gồm chỉ số cuối của đồng hồ cũ và chỉ số đầu của đồng hồ mới; giờ cộng dồn không mất.
- Lần làm tính từ **ngày làm xong thật**, không từ ngày tới hạn. Làm sớm hay muộn thì kỳ sau dời theo.
- Báo trước phải ngắn hơn chu kỳ, nếu không phiếu của kỳ sau hiện ra ngay đêm phiếu này đóng.
- Kế hoạch theo đồng hồ cần thiết bị đã có chỉ số ở ngày làm gần nhất hoặc trước đó.
- Chỉ số ghi bổ sung vào giữa được, miễn nằm giữa hai dòng kề. Gõ sai thì loại dòng sau cùng kèm lý do; dòng đang là mốc của một lần bảo trì thì không loại được.
- Kiểm định an toàn theo luật có hạn cố định thì sửa tay ngày tới hạn của kế hoạch sau mỗi lần làm **[CM]**.

## 5. Phiếu bảo trì (BT-3)

| Loại | Ai lập | Khi nào |
|---|---|---|
| `PERIODIC` | Hệ thống, mỗi đêm; hoặc người dùng lập sớm từ kế hoạch | Kế hoạch tới hạn |
| `REPAIR` | Người dùng | Máy hỏng; nêu được luôn giờ bắt đầu dừng máy |

Trạng thái: `OPEN` → `DONE` hoặc `CANCELLED`. Hai trạng thái cuối không mở lại.

**Đúng một phiếu cho mỗi kỳ.** Mỗi kế hoạch tối đa một phiếu định kỳ đang mở, chặn bằng chỉ mục duy nhất ở database. Phiếu còn mở thì kế hoạch không sinh thêm, dù quá hạn bao lâu. Ngày tới hạn chỉ dời khi phiếu đóng.

- **Hoàn thành** (`POST …/{id}/complete`): ngày làm xong, việc đã làm, số giờ công của thợ (chỉ để xem, không quy tiền). Kế hoạch dùng đồng hồ thì phải nhập chỉ số lúc đó. Từ chối khi còn phiếu xuất phụ tùng chưa ghi sổ hoặc lần dừng máy của phiếu chưa đóng.
- **Hủy** (`…/cancel`): lý do 10–500 ký tự, chưa có phụ tùng nào còn xuất. Phiếu định kỳ bị hủy là **bỏ qua kỳ này**: kỳ sau tính từ ngày hủy. Nếu không, đêm sau phiếu lại hiện ra.
- Danh sách lọc được phiếu quá hạn.
- Phiếu tới hạn theo giờ máy ghi hạn là ngày lập. Phiếu báo công đoạn bị đảo sau đó không rút phiếu đã lập; không cần làm nữa thì hủy.

Việc theo lịch `maintenance-due-orders` chạy 00:15 mỗi ngày (ADR 0064), chép việc phải làm và phụ tùng dự kiến từ kế hoạch sang phiếu.

## 6. Phụ tùng và chi phí (BT-5, BT-6) **[CM]**

### 6.1 Phụ tùng

1. Người bảo trì ghi phụ tùng cần vào phiếu bảo trì, chọn kho.
2. Thủ kho lập phiếu xuất từ phiếu bảo trì bằng đường có sẵn `POST /api/stock-moves/from-source`, loại `OVERHEAD`.
3. Phiếu xuất duyệt như mọi phiếu kho. Ghi sổ phát INV-OH có sẵn, và cộng giá trị vào phiếu bảo trì.

- Chỉ xuất mặt hàng có trong danh sách, không vượt số còn lại. Cần thêm thì người bảo trì sửa danh sách. Như vậy người yêu cầu và người xuất kho là hai việc riêng.
- Tài khoản gợi ý khi đơn vị là phân xưởng: nguyên vật liệu vào `6272`, công cụ vào `6273`. Đơn vị khác thì người lập tự chọn. Chọn được 627, 641, 642 hoặc 242 như phiếu xuất dùng chung hiện nay.
- Dùng không hết thì đảo phiếu xuất rồi lập lại; chưa có phiếu trả riêng một phần.
- Phiếu đã hoàn thành thì không xuất thêm, nhưng vẫn đảo được phiếu xuất cũ.
- Danh sách nằm ở `PUT …/{id}/parts`, mỗi mặt hàng một dòng, số lượng theo đơn vị cơ sở. Bỏ một dòng là đặt số lượng 0, không xóa. Không giảm được xuống dưới số đã xuất.
- Một phiếu lấy phụ tùng ở một kho. Cần kho khác thì xuất xong kho này rồi đổi kho.
- Tài khoản trên danh sách chỉ nhận 627, 641, 642. Phân bổ qua 242 cần số tháng nên thủ kho chọn lúc lập phiếu xuất.
- Phiếu xuất nêu tài khoản mà thiếu đơn vị chịu chi phí thì bị từ chối, không âm thầm dùng tài khoản gợi ý.

Cổng `StockMoveSource` đổi một chỗ: dòng gợi ý mang thêm tài khoản và đơn vị chịu chi phí, để thủ kho không phải gõ. Không thêm loại phiếu, mã sự kiện hay quy tắc hạch toán.

### 6.2 Dịch vụ thuê ngoài

Hóa đơn dịch vụ lập như hiện nay. Sau khi hóa đơn ghi sổ, người bảo trì gắn **dòng** hóa đơn vào phiếu, kể cả phiếu đã hoàn thành vì hóa đơn thường về sau. Mỗi dòng gắn cho một phiếu. Gắn nhầm thì gỡ kèm lý do. Số tiền là số trước thuế.

`PurchasingApi` thêm hàm đọc một dòng hóa đơn dịch vụ theo **số chứng từ và số dòng**: người bảo trì không có quyền xem hóa đơn mua, nên kế toán cho họ số này.

Còn dịch vụ đang gắn thì không hủy được phiếu; gỡ ra trước.

### 6.3 Sửa chữa lớn

Phiếu có ô ghi số chứng từ 242 hoặc ghi tăng tài sản do kế toán lập. Ô này chỉ để tra cứu, không cộng vào chi phí. Ghi được cả khi phiếu đã hoàn thành (`PUT …/{id}/capital-document`).

### 6.4 Chi phí của thiết bị

Bằng giá trị phụ tùng đã xuất cộng dịch vụ đã gắn. Phụ tùng qua 242 tính đủ ngay lúc xuất, dù sổ cái phân bổ dần. Tiền công thợ trong doanh nghiệp không gồm. Xem số tiền cần quyền `inventory.cost:read`; thiếu quyền thì ô tiền trống. Chi phí của một phiếu ở `GET /api/maintenance-orders/{id}`; tổng theo máy và theo tháng làm ở báo cáo của lát 4c.

## 7. Giờ dừng máy và OEE (BT-4, Q-7) **[CM]**

Mỗi lần dừng có giờ bắt đầu, giờ kết thúc và **giờ mất sản xuất** do người ghi nhập. Máy hỏng từ chiều thứ Bảy tới sáng thứ Hai là 40 giờ đồng hồ, nhưng xưởng chỉ mất một buổi. Hệ thống chưa có lịch của từng trung tâm công việc nên không tự trừ được; lát 6 có lịch thì tính và gợi ý.

| Lý do | Tính vào khả dụng |
|---|---|
| `BREAKDOWN` hỏng, `SETUP` đổi khuôn và chỉnh máy, `NO_MATERIAL` thiếu vật tư, `NO_OPERATOR` thiếu người, `OTHER` (bắt buộc ghi chú) | Có |
| `MAINTENANCE` bảo trì có kế hoạch | Không; hiện ở cột riêng |

- Một thiết bị không có hai lần dừng chồng giờ nhau, và tối đa một lần đang dừng.
- Giờ mất không quá số giờ đồng hồ của lần dừng.
- Lần dừng vắt qua hai kỳ báo cáo thì giờ mất chia theo tỷ lệ thời gian.
- Ghi sai thì sửa (`If-Match`) hoặc hủy kèm lý do. Máy chạy lại thì sửa lần đang dừng, thêm giờ kết thúc và giờ mất.
- Lần dừng chép đơn vị và trung tâm công việc của máy **lúc ghi**. Máy chuyển chỗ sau này thì giờ mất cũ vẫn thuộc nơi cũ.
- Thiết bị còn đang dừng thì không ngừng dùng được; ghi giờ kết thúc trước.

Báo cáo hiệu suất thiết bị có thêm:

> Khả dụng = giờ máy đã báo / (giờ máy đã báo + giờ mất tính vào khả dụng)

Đây là số gần đúng: coi thời gian máy phải chạy bằng thời gian đã chạy cộng thời gian mất. Giờ không ai báo thì không thấy. Vì vậy vẫn **chưa hiện OEE tổng** tới lát 6 (TK-11). Lần dừng chưa kết thúc không tính, báo cáo ghi rõ có mấy lần như vậy. Trung tâm có giờ dừng mà không ai báo giờ máy vẫn hiện, khả dụng bằng 0.

Báo cáo mới `GET /api/reports/maintenance?from=&to=` theo thiết bị: số lần hỏng, giờ mất, giờ mất trung bình mỗi lần hỏng, số phiếu làm đúng hạn và quá hạn, chi phí phụ tùng, chi phí dịch vụ; có `/export`. Dùng quyền `reporting.production:read|export` có sẵn. Bốn view mới: `bi.equipment`, `bi.equipment_downtime`, `bi.maintenance_order`, `bi.maintenance_cost`.

- Số lần hỏng đếm theo ngày bắt đầu, nên một lần hỏng vắt qua hai tháng chỉ đếm ở tháng đầu. Giờ mất trung bình lấy trọn giờ mất của các lần đó, không bị cắt theo kỳ.
- Đúng hạn, quá hạn xét phiếu định kỳ có hạn trong kỳ: xong sau hạn, hoặc quá hạn mà còn mở, là quá hạn. Phiếu còn mở chưa tới hạn và phiếu đã hủy không đếm.
- Chi phí theo ngày chứng từ, cùng ngày với bút toán. Ba số tiền trống khi thiếu `inventory.cost:read`.
- Đơn vị của báo cáo này là đơn vị hiện tại của thiết bị.

## 8. API, quyền

| Đường | Việc |
|---|---|
| `/api/equipment` | Danh sách, tạo, sửa; `GET|POST …/{id}/meter-readings` |
| `/api/maintenance-plans` | Danh sách, tạo, sửa, ngừng dùng, `/parts` |
| `/api/maintenance-orders` | Danh sách, lập, sửa phiếu mở, `/complete`, `/cancel`, `/parts`, `/services`, `/services/{id}/remove`, `/capital-document` |
| `/api/downtimes` | Ghi, sửa, `/cancel` |

| Quyền mới | Vai trò mẫu nhận |
|---|---|
| `maintenance.equipment:read`, `:create`, `:update` | Nhân viên bảo trì; quản đốc chỉ xem |
| `maintenance.plan:read`, `:create`, `:update` | Nhân viên bảo trì; quản đốc chỉ xem |
| `maintenance.order:read`, `:create`, `:update`, `:cancel` | Nhân viên bảo trì; quản đốc xem và lập phiếu sửa chữa; thủ kho xem |
| `maintenance.downtime:read`, `:create`, `:update` | Nhân viên bảo trì, quản đốc |

- Vai trò mẫu mới **"Nhân viên bảo trì"**, không được xuất kho.
- Không quyền nào nhạy cảm hay cần đăng nhập hai lớp, vì module không đụng tới tiền.
- Mẫu nhập `EQUIPMENT` và `MAINTENANCE_PLAN` (kèm ngày làm gần nhất) cho dữ liệu ban đầu.
- `maintenance` cài `MasterDataUsage`: mặt hàng, kho còn trên phiếu mở hoặc kế hoạch đang dùng thì không ngừng dùng được.
- Mã lỗi nhóm `MEP-MNT-*`.
- Doanh nghiệp đã có phải tạo tay vai trò và giao tay quyền.

## 9. Chia lát, test, triển khai

| Lát | Nội dung | Xong khi |
|---|---|---|
| **4a** | Cổng việc theo lịch, xóa lượt quẹt; module `maintenance`: thiết bị, chỉ số, kế hoạch, phiếu; sửa đặc tả mục 5, 9, 10.2 | Ba kế hoạch mẫu sinh phiếu đúng ngày; chạy lại không thêm phiếu |
| **4b** | Phụ tùng, dịch vụ, chi phí của phiếu | Chi phí máy `M1` khớp sổ cái 627 |
| **4c** | Giờ dừng máy, khả dụng, báo cáo bảo trì | Khả dụng của hai trung tâm ra đúng số tính tay |

Test bắt buộc ngoài đường thuận:

- Hai worker cùng chạy, và chạy lại sau khi hỏng giữa chừng: mỗi kế hoạch vẫn một phiếu.
- Worker tắt vài đêm: đêm sau làm bù, một phiếu chứ không phải nhiều phiếu.
- Một doanh nghiệp lỗi: doanh nghiệp khác vẫn có phiếu, lần chạy ghi `FAILED`.
- Người dùng lập phiếu sớm đúng lúc việc theo lịch chạy: chỉ một phiếu.
- Phiếu báo công đoạn bị đảo sau khi phiếu bảo trì đã lập: phiếu bảo trì giữ nguyên.
- Đảo phiếu xuất phụ tùng, kể cả khi phiếu bảo trì đã hoàn thành: chi phí giảm đúng số, khớp sổ cái.
- Xuất vượt danh sách, xuất cho phiếu đã hủy: bị từ chối ở cả lúc trình và lúc duyệt.
- Hàm xóa lượt quẹt: mốc 23 tháng bị từ chối; doanh nghiệp khác không mất dòng nào; ứng dụng vẫn không tự `DELETE` được.
- Migration chạy trên database đã có dữ liệu, không chỉ database trống.

Triển khai: không có loại sự kiện mới. Core-api lên trước để tạo schema, core-worker sau.

## 10. Quyết định đã duyệt

| Mã | Quyết định | Vì sao | Mục |
|---|---|---|---|
| TK-47 | Không module nào phụ thuộc `maintenance`; lịch xưởng hỏi qua cổng | Tránh vòng phụ thuộc với sản xuất và kế toán | ADR 0063 |
| TK-48 | Trung tâm công việc và thẻ TSCĐ không bắt buộc | Xe tải, điều hòa cũng cần bảo trì | 3 |
| TK-49 | Kế hoạch theo ngày, giờ, hoặc cả hai; cái nào tới trước | Đúng cách các hãng máy khuyến cáo | 4 |
| TK-50 | Giờ máy lấy từ đồng hồ, hoặc từ phiếu báo khi trung tâm chỉ có một máy | Nhiều máy thì không chia được giờ mà vẫn đúng | 4 |
| TK-51 | Kỳ sau tính từ ngày làm xong thật **[CM]** | Tránh hai lần bảo trì sát nhau sau một lần làm muộn | 4 |
| TK-52 | Mỗi kế hoạch tối đa một phiếu đang mở | Bảo đảm "đúng một lần" bằng ràng buộc ở database | 5 |
| TK-53 | Hủy phiếu định kỳ là bỏ qua kỳ đó | Không thì đêm nào phiếu cũng hiện lại | 5 |
| TK-54 | Phụ tùng dùng phiếu xuất dùng chung và INV-OH có sẵn | Bút toán giống hệt; doanh nghiệp đã có không phải thêm quy tắc | 6.1 |
| TK-55 | Thủ kho chỉ xuất đúng danh sách của người bảo trì | Hai người khác nhau; phiếu bảo trì không có duyệt nên cần chặn ở đây | 6.1 |
| TK-56 | Gợi ý vật liệu vào 6272, công cụ vào 6273; người lập sửa được **[CM]** | Theo tên tài khoản của TT99 | 6.1 |
| TK-57 | Dịch vụ gắn sau, theo dòng hóa đơn đã ghi sổ | Không phải sửa phân hệ mua hàng; hóa đơn thường về sau | 6.2 |
| TK-58 | Tiền công thợ trong doanh nghiệp chỉ ghi giờ | Tiền đã nằm trong bảng lương, quy lại là đếm hai lần | 6.4 |
| TK-59 | Giờ mất sản xuất do người nhập | Chưa có lịch của trung tâm công việc để tự trừ giờ nghỉ | 7 |
| TK-60 | Bảo trì có kế hoạch không trừ vào khả dụng **[CM]** | Cách tính OEE thông thường; vẫn hiện cột riêng | 7 |
| TK-61 | Vẫn chưa hiện OEE tổng | Khả dụng mới là số gần đúng | 7 |
| TK-62 | Lượt quẹt xóa qua hàm database tự chặn mốc dưới 24 tháng | Lập trình sai cũng không mất dữ liệu gần đây | ADR 0064 |
| TK-63 | Thêm vai trò mẫu "Nhân viên bảo trì", **thêm vào đặc tả mục 10.2** | Không vai trò nào hiện nay hợp; giao cho thủ kho thì mất tách nhiệm | 8 |
