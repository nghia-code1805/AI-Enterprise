# Giao diện · Bản thiết kế C1 lát 1: nền, khách hàng, đơn bán

- **Trạng thái:** Đã duyệt (2026-12-28): người dùng duyệt cả 18 quyết định `TK-206`…`TK-223` ở mục 9.
- **Đầu vào:** [bản yêu cầu](yeu-cau.md) (LO-1…LO-8, CH-1…CH-11), [ADR 0072](../../adr/0072-tim-theo-chu-va-tra-ten-dung-chung.md), [0073](../../adr/0073-muc-luc-chung-tu-va-hang-cho-duyet.md), [0074](../../adr/0074-pham-vi-don-vi-khi-xem-va-ghi-chung-tu.md).

## 1. Phạm vi

| Có | Không (làm ở lát khác) |
|---|---|
| Lõi: tìm theo chữ, tra tên, mục lục chứng từ, hàng chờ duyệt, phạm vi đơn vị | Phạm vi đơn vị của các loại chứng từ khác báo giá, đơn bán |
| Khung màn hình: danh sách, chứng từ, bảng dòng hàng, hộp thoại, tải tệp xuống | Dán từ Excel (C2), nhập tệp (C1 lát 2) |
| Màn hình khách hàng, đơn bán, hàng chờ duyệt, trang chủ | In chứng từ (C2) |
| Một luồng chạy tự động trên trình duyệt | Danh mục còn lại (lát 2), quản trị (lát 3) |

## 2. Các phần

| Phần | Nội dung | Xong khi |
|---|---|---|
| **1a** | Lõi: `plt.fold`, `q`, `/api/labels`, quyền cần hai lớp trong `/api/me`, tên tệp tải xuống | Test lõi qua |
| **1b** | Lõi: `plt.document_index`, hàng chờ, chứng từ của tôi, trạng thái duyệt | Hàng chờ đúng với cả 36 loại chứng từ và 5 loại của dữ liệu chủ |
| **1c** | Lõi: `DataScopes`; áp cho báo giá, đơn bán, luồng duyệt | Hai người ở hai chi nhánh không thấy đơn của nhau |
| **1d** | Giao diện: khung và màn hình khách hàng | `npm run verify` qua |
| **1e** | Giao diện: đơn bán, hàng chờ duyệt, trang chủ, luồng tự động | Mục 8 qua |

Mỗi phần một commit.

## 3. Tìm và tra tên (phần 1a)

### 3.1 Danh sách nhận `q` ở lát này

| Danh sách | Tìm trong | Thêm bộ lọc |
|---|---|---|
| `/api/customers`, `/api/suppliers` | Mã, tên, mã số thuế | |
| `/api/items` | Mã, tên | Loại mặt hàng |
| `/api/warehouses`, `/api/org-units`, `/api/uoms`, `/api/locations` | Mã, tên | Trạng thái |
| `/api/sales-orders`, `/api/quotations` | Số, diễn giải, số đơn sổ cũ | Khách hàng, đơn vị |

Các danh sách khác thêm cùng đợt màn hình của chúng.

- Ký tự `%`, `_`, `\` trong chữ tìm là chữ thường, không phải ký tự thay thế.
- Quá 100 ký tự hoặc quá 5 từ thì trả `400 MEP-API-INVALID-PARAMETER`.
- Ở ô tra cứu, dòng có mã bắt đầu bằng đúng chữ đã gõ đứng trước.

### 3.2 Tra tên

`GET /api/labels/{loại}?ids=a,b,c` → `[{ id, code, name, inactive }]`

| Loại ở lát này | Phân hệ cài |
|---|---|
| `USER` (chỉ có tên) | `platform` |
| `DOCUMENT` (mã là số chứng từ, tên là loại và diễn giải) | `platform`, từ mục lục |
| `ORG_UNIT`, `UOM`, `WAREHOUSE`, `LOCATION`, `ITEM`, `CUSTOMER`, `SUPPLIER` | `masterdata` |
| `EMPLOYEE` (cần `hr.employee:read`) | `hr` |

Riêng `DOCUMENT`: người không có quyền xem loại chứng từ đó, hoặc chứng từ nằm ngoài phạm vi, chỉ nhận được số, không có diễn giải.

### 3.3 Hai việc nhỏ

- `/api/me` thêm `mfa`: danh sách quyền của người này cần hai lớp, và thời điểm lần xác thực hiện tại hết hiệu lực.
- Trình duyệt đọc được `Content-Disposition` để lấy tên tệp.

## 4. Mục lục và hàng chờ duyệt (phần 1b)

### 4.1 Hàng chờ của tôi

`GET /api/approvals/inbox` trả các việc mà **ngay lúc này** người đang đăng nhập duyệt được. Xét theo thứ tự:

1. Chứng từ đang chờ duyệt.
2. Người này giữ quyền duyệt của loại đó, ở đơn vị của chứng từ.
3. Người này giữ vai trò của cấp đang chờ, theo luồng đang cấu hình.
4. Không vướng tách nhiệm: không phải người lập, không phải người đã sửa, trình hay duyệt cấp khác.

Mỗi dòng có: loại, diễn giải, đối tác, đơn vị, ngày, số tiền, người trình, giờ trình, cấp đang chờ trên tổng số cấp. Cũ nhất đứng trước. Mỗi lần xét tối đa 1.000 chứng từ đang chờ; nhiều hơn thì trả kèm dấu "còn nữa".

`GET /api/approvals/inbox/count` cho con số trên menu.

### 4.2 Trạng thái duyệt của một chứng từ

`GET /api/documents/{loại}/{id}/approval`:

| Trường | Ý nghĩa |
|---|---|
| `createdBy`, `submittedBy`, `submittedAt` | Người lập, người trình, giờ trình |
| `currentLevel`, `totalLevels`, `levelRoleName` | Đang chờ cấp mấy, vai trò nào duyệt |
| `canApprove`, `canReturn` | Nút có bật không |
| `blockedReason` | Vì sao không duyệt được: `SELF`, `EDITED`, `SUBMITTED`, `RETURNED`, `OTHER_LEVEL`, `ROLE`, `SCOPE`, `PERMISSION`, `FLOW_MISSING` |
| `exceptionAllowed` | Giám đốc được duyệt bằng ngoại lệ |
| `mfaRequired` | Bấm duyệt sẽ đòi hai lớp |

Lúc bấm duyệt, lõi vẫn kiểm lại từ đầu bằng cùng một lớp luật.

`SCOPE` báo trước theo ADR 0074: loại chứng từ chưa tới đợt áp phạm vi thì lõi chưa từ chối, nhưng nút đã ẩn.

### 4.3 Chứng từ của tôi

`GET /api/documents/mine?state=` với `DRAFT` (nháp dở), `RETURNED` (bị trả về, kèm ý kiến), `PENDING` (đang chờ người khác).

### 4.4 Mục lục

- Khóa chính là id của chứng từ (quy ước mỗi bảng một cột `id uuid`; id không trùng giữa các loại). Có RLS như mọi bảng nghiệp vụ. `mep_readonly` không đọc được.
- Ghi khi lưu, trình, trả về, duyệt, ghi sổ, xóa nháp; cùng transaction, hoàn tác thì mất theo.
- Chứng từ khai thêm: `permissionBase()` (bắt buộc), diễn giải ngắn, đối tác (tùy chọn).
- Việc theo lịch `document-index-check` so theo từng loại, từng lô 200 dòng.

## 5. Phạm vi đơn vị (phần 1c)

- Áp cho **báo giá và đơn bán**: danh sách, mở, sửa, trình, duyệt, trả về, đóng, xóa, lịch sử.
- Hàng chờ và mục lục lọc theo phạm vi cho **mọi** loại ngay từ lát này.
- Mở thì 404, ghi thì 403. Sửa thì xét cả đơn vị đang có lẫn đơn vị mới. Lập đơn từ báo giá cần quyền lập đơn ở đơn vị của báo giá. Mẫu nhập đơn đang dở đầu kỳ báo lỗi ở từng dòng ngoài phạm vi.
- `GET /api/documents/{loại}/{id}/approval` trả 404 khi chứng từ nằm ngoài cả phạm vi xem lẫn phạm vi duyệt; xem được mà không duyệt được thì trả lý do `SCOPE`.
- Test `DocumentScopeCoverageTest` giữ danh sách loại chưa áp. Bỏ một loại khỏi danh sách mà chưa có test hai chi nhánh thì build đỏ.

| Đợt | Loại được áp |
|---|---|
| C1 lát 1 | Báo giá, đơn bán |
| C2 | Hóa đơn bán, hàng trả lại, bốn loại của mua hàng, phiếu kho (ba loại), kiểm kê |
| C3 | Phiếu thu, phiếu chi, 14 loại của kế toán |
| C4 | Lệnh, phiếu báo, NCR |
| C5 | Năm loại của nhân sự |

## 6. Khung màn hình (phần 1d)

### 6.1 Danh sách

```text
Khách hàng                                              [+ Thêm khách hàng]
┌ Tìm mã, tên, mã số thuế ┐ [Trạng thái ▾]                 [Bỏ lọc]
Mã        Tên                   Mã số thuế     Hạn mức       Trạng thái
KH-001    Công ty Cơ khí A      0101234567     500.000.000   Đang dùng
KH-002    Cửa hàng B            —                        0   Chờ duyệt
                                             1–20 trong 134   ‹ 1 2 3 ›
```

- Bộ lọc, trang, thứ tự nằm trên địa chỉ trang. Bấm vào dòng mở trang chi tiết; bấm giữa chuột mở tab mới.
- Ba trạng thái phải khác nhau: chưa có dữ liệu, không có kết quả với bộ lọc này, lỗi tải.
- Màn hình hẹp hơn 768 điểm thì mỗi dòng thành một thẻ. Lát này chỉ làm cho hàng chờ duyệt và trang chủ.

### 6.2 Chứng từ

```text
‹ Đơn bán    DBH-2026-000123   [Chờ duyệt · cấp 1/2]
Người lập: Lan · Trình 28/12/2026 09:14    [Trả về]  [Duyệt]
────────────────────────────────────────────────────────────
Khách hàng  Công ty Cơ khí A        Ngày đơn    28/12/2026
Kho         Kho thành phẩm          Ngày giao   05/01/2027
  ⚠ Vượt hạn mức công nợ: đang dùng 480 triệu trên 500 triệu
────────────────────────────────────────────────────────────
#  Mặt hàng            ĐVT   Số lượng   Đơn giá    CK %   Thành tiền
1  HH-01 Bu lông M8    Cái      1.000     2.500       0    2.500.000
────────────────────────────────────────────────────────────
                         Tiền hàng 2.500.000 · Thuế 250.000 · Cộng 2.750.000
Lịch sử: Lan trình 28/12 09:14 "Khách cần gấp"
```

- Một trang cho cả xem và sửa. Nháp thì có nút **Sửa**; các trạng thái khác chỉ xem.
- Không duyệt được thì nút **Duyệt** không hiện, thay bằng một câu nói rõ lý do.
- Trả về mở hộp thoại, ý kiến là bắt buộc.

### 6.3 Bảng dòng hàng

| Phím | Tác dụng |
|---|---|
| `Tab`, `Shift+Tab` | Sang ô kế, về ô trước |
| `Enter` | Xuống ô cùng cột ở dòng dưới; ở dòng cuối thì thêm dòng mới |
| `Ctrl+Delete` | Xóa dòng đang đứng |
| `Esc` | Trả ô về giá trị trước khi sửa |

Số gõ theo kiểu Việt Nam: `1.250,5`. Chọn mặt hàng xong thì tự điền đơn vị tính cơ sở và giá gợi ý; giá người dùng đã sửa tay thì không bị điền đè. Lỗi của lõi (`lines[2].quantity`) hiện đúng ô.

### 6.4 Thành phần mới của `mep-ui`

Ô nhập tiền, số lượng, ngày, chữ, danh sách chọn; thanh bộ lọc; bảng dòng hàng; hộp thoại xác nhận và hộp thoại có ý kiến; đầu trang; nhãn tên từ id; nút tải tệp.

Kho dữ liệu dùng chung sửa hai chỗ: `withPagedList` đọc ghi bộ lọc với địa chỉ trang; `withDocument` nhận ý kiến, lý do ngoại lệ, thêm lập mới và xóa.

### 6.5 Rời trang và đăng nhập hai lớp

- Có thay đổi chưa lưu thì hỏi trước khi rời trang, kể cả đóng tab.
- Màn hình sửa cần hai lớp thì kiểm **trước khi mở**: xác thực còn dưới 5 phút thì mời xác thực lại rồi mới vào.
- Duyệt cần hai lớp: xác thực xong quay lại đúng chứng từ, người dùng bấm duyệt lần nữa. Không tự gửi lại.

## 7. Các màn hình (phần 1d, 1e)

| Đường dẫn | Màn hình | Quyền |
|---|---|---|
| `/` | Trang chủ: chờ tôi duyệt, bị trả về, nháp dở, đang chờ người khác | Đăng nhập |
| `/approvals` | Hàng chờ duyệt, lọc theo loại | Đăng nhập |
| `/masterdata/customers`, `…/new`, `…/:id` | Khách hàng: tạo, sửa, duyệt, hủy, ngừng dùng, dùng lại | `masterdata.customer:*` |
| `/masterdata/customers/:id` thẻ **Hạn mức** | Giảm ngay; tăng thì thành đề nghị chờ duyệt | `masterdata.customer-credit-limit:*` |
| Cùng trang, thẻ **Tài khoản ngân hàng** | Xem, thêm, sửa (cần hai lớp) | `masterdata.customer-bank-account:*` |
| Cùng trang, thẻ **Đổi tên, mã số thuế** | Lập và duyệt đề nghị | `masterdata.customer:*` |
| `/sales/orders`, `…/new`, `…/:id` | Đơn bán: lập, sửa, xóa nháp, trình, duyệt, trả về, đóng | `sales.order:*` |

Đơn lập từ báo giá để tới C2, khi có màn hình báo giá.

Lập đơn bán đòi ngày. Danh sách mở ra là từ đầu tháng trước tới cuối tháng này; khi tìm không thấy, có nút "Tìm trong 12 tháng gần đây".

## 8. Kiểm tra

**Lõi**

| Test | Kiểm gì |
|---|---|
| Tìm | Có dấu, không dấu, chữ hoa, dấu gõ rời, nhiều từ, ký tự `%`; 20.000 mặt hàng dưới 200 ms |
| Tra tên | Không lộ sang doanh nghiệp khác; nhân viên cần quyền |
| Mục lục | Cả 36 loại có `permissionBase()` khớp service; hoàn tác thì mất theo; việc ban đêm sửa được chỗ lệch |
| Hàng chờ | Với mỗi trường hợp, "có trong hàng chờ" luôn trùng với "bấm duyệt được" |
| Phạm vi | Hai chi nhánh: danh sách, mở, sửa, duyệt; người ở pháp nhân thấy cả hai |

**Giao diện:** test từng thành phần và màn hình; kiểm bàn phím và nhãn cho trình đọc màn hình.

**Luồng tự động trên trình duyệt**, lõi và Keycloak thật, vai trò mẫu thật thay cho quyền cấu hình sẵn của bản dev:

1. Quản trị giao vai trò "Nhân viên bán hàng" ở chi nhánh A cho một người, "Trưởng phòng kinh doanh" ở pháp nhân cho người khác.
2. Nhân viên tạo khách hàng; trưởng phòng duyệt.
3. Nhân viên lập đơn bán hai dòng chỉ bằng bàn phím, trình.
4. Trưởng phòng thấy đơn ở trang chủ, trả về kèm ý kiến.
5. Nhân viên thấy đơn ở mục bị trả về, sửa, trình lại; một trưởng phòng **khác** duyệt, đơn có số (người đã trả về không duyệt được lượt sau, ADR 0022).
6. Người của chi nhánh B không thấy đơn trong danh sách; mở thẳng đường dẫn thì báo không tìm thấy.
7. Hai người cùng sửa một đơn nháp: người lưu sau được báo.

## 9. Quyết định đã duyệt

| Mã | Quyết định | Vì sao |
|---|---|---|
| TK-206 | Tìm khớp khi có **đủ mọi từ**, không cần đúng thứ tự | "bu lông 8" tìm ra "Bu lông M8" |
| TK-207 | Chữ tìm của chứng từ áp **trong khoảng ngày đang lọc**, kèm nút mở rộng 12 tháng | Giữ tìm nhanh khi có nhiều năm dữ liệu |
| TK-208 | Tên khách hàng không nằm trong ô tìm của đơn bán, mà là một bộ lọc riêng | Tên thuộc phân hệ danh mục, không nối bảng chéo |
| TK-209 | Mọi người dùng tra được tên người dùng khác trong doanh nghiệp | Lịch sử duyệt phải đọc được |
| TK-210 | Hàng chờ chỉ hiện việc **duyệt được ngay**. Việc chờ cấp trước chưa hiện | Danh sách nào cũng bấm được, không gây nhầm |
| TK-211 | Hàng chờ gồm cả khách hàng, nhà cung cấp và ba loại đề nghị của danh mục | Nếu không, người duyệt vẫn phải đi tìm |
| TK-212 | Không duyệt nhiều chứng từ một lần từ hàng chờ | Người duyệt phải mở xem. Hợp đồng lao động đã có đường duyệt nhiều bản riêng |
| TK-213 | Số tiền bảng lương, tạm ứng **không hiện** ở hàng chờ | Tránh lộ lương qua màn hình chung |
| TK-214 | Người giữ vai trò ở **đơn vị cấp trên** duyệt được chứng từ của cấp dưới | Thống nhất với lúc ghi. **Nhiều người duyệt được hơn hiện nay** |
| TK-215 | Kiểm đơn vị cả khi **ghi** ở bán hàng, mua hàng, tài chính, kế toán, chất lượng | Hiện năm phân hệ này chưa kiểm; làm cùng lúc với xem |
| TK-216 | Mở chứng từ ngoài phạm vi thì báo "không tìm thấy" | Không để lộ là chứng từ có tồn tại |
| TK-217 | Khách hàng dùng chung cả doanh nghiệp, không chia theo chi nhánh | Như ADR 0028; hạn mức công nợ cũng tính chung |
| TK-218 | Trước khi lưu, đơn bán chỉ hiện tiền hàng chưa thuế. Thuế và tổng cộng hiện sau khi lưu | Thuế suất do lõi tra theo ngày, giao diện không tự tính |
| TK-219 | `Enter` xuống dòng dưới, `Tab` sang ô kế | Giống Excel |
| TK-220 | Nút Duyệt ẩn khi không duyệt được, thay bằng câu nói lý do | Đỡ bấm rồi mới biết |
| TK-221 | Sau khi xác thực hai lớp, người dùng tự bấm duyệt lại | Không tự gửi một việc không đảo ngược được |
| TK-222 | Không lưu nháp tự động | Lưu tự động làm người khác thấy đơn chưa xong; đã có câu hỏi khi rời trang |
| TK-223 | Luồng tự động dùng vai trò mẫu thật, chạy cả phần worker | Bắt được lỗi thiếu quyền của vai trò mẫu. Cần thêm bộ nhớ khi chạy |

## 10. Ảnh hưởng khi nâng cấp

- **Phạm vi thu hẹp:** người giữ vai trò theo đơn vị sẽ không còn thấy báo giá, đơn bán của đơn vị khác.
- **Mục lục trống** cho tới lần chạy đầu của `document-index-check`. Việc này tự chạy khoảng 20 giây sau khi core-worker mới khởi động lần đầu; chờ nó xong rồi mới mở lại cho người dùng.
- Không có quyền mới, không có loại sự kiện mới.
- `docs/ops/trien-khai.md`, `docs/db/quy-uoc.md`, `docs/thuat-ngu.md` sửa cùng code.
