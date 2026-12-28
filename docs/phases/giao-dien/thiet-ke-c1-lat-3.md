# Giao diện · Bản thiết kế C1 lát 3: người dùng, vai trò, luồng duyệt, cài đặt

- **Trạng thái:** Đã duyệt (2026-12-28): người dùng duyệt cả 18 quyết định `TK-240`…`TK-257` ở mục 8.
- **Đầu vào:** [bản yêu cầu](yeu-cau.md) (mục 5), [thiết kế lát 1](thiet-ke-c1-lat-1.md), [lát 2](thiet-ke-c1-lat-2.md), đặc tả [mục 10](../../spec/10-phan-quyen.md), [ADR 0020](../../adr/0020-nguoi-dung-vai-tro-quyen-va-pham-vi-du-lieu.md) (vai trò), [ADR 0022](../../adr/0022-tach-nhiem-nguoi-duyet-da-sua-hoac-trinh.md) (luồng duyệt), [ADR 0023](../../adr/0023-bat-buoc-mfa-theo-quyen.md) (hai lớp), [ADR 0024](../../adr/0024-tai-khoan-nguoi-dung-hang-doi-yeu-cau.md) (tài khoản).

## 1. Phạm vi

| Có | Không (làm ở lát hay đợt khác) |
|---|---|
| Người dùng, giao và thu hồi vai trò theo đơn vị | Nhật ký thay đổi (giá trị cũ, mới) và báo cáo rà soát quyền hằng quý: lõi chưa có đường đọc, đưa vào danh sách việc tồn |
| Yêu cầu tạo, khóa, mở lại tài khoản | Màn hình của đội vận hành MEP |
| Vai trò và quyền của vai trò | Tham số pháp lý chỉ đọc (C5) |
| Luồng duyệt, kèm cảnh báo cấu hình làm chứng từ bị kẹt | Duyệt thay khi vắng: chưa có ở lõi |
| Cài đặt duyệt, bán hàng, mua hàng | Cài đặt sản xuất (C4), lương và chấm công (C5), phương pháp tính giá kho (C2) |
| Hai danh sách ngoại lệ để hậu kiểm | Việc gửi hệ thống ngoài (C2), toàn vẹn chứng từ (C3) |

## 2. Chỗ lõi chưa đủ

Khảo sát API và code của lõi trước khi vẽ màn hình. Ba chỗ đầu là **lỗ hổng**, không chỉ là thiếu cho giao diện.

| Mã | Hiện trạng | Hậu quả |
|---|---|---|
| **LO-14** | Quyền quản trị giao ở **một chi nhánh** vẫn dùng được cho cả doanh nghiệp: lõi không xét đơn vị khi giao vai trò, sửa vai trò, sửa luồng duyệt, khóa người dùng | Quản trị của chi nhánh B giao được vai trò Giám đốc toàn doanh nghiệp cho bất kỳ ai |
| **LO-15** | Quản trị tự giao cho mình vai trò Giám đốc, hoặc tự thêm quyền duyệt vào vai trò mình đang giữ. Lõi chỉ chặn khi việc đó tạo ra một cặp tách nhiệm | Trái cột "không được làm" của mục 10.2 |
| **LO-16** | Không gì ngăn việc thu hồi vai trò hay bỏ quyền của **người quản trị cuối cùng** | Doanh nghiệp không ai giao được vai trò nữa, phải sửa thẳng database |
| **LO-17** | Giám đốc là người xác nhận ngoại lệ tách nhiệm, nhưng vai trò mẫu không có quyền xem người dùng và vai trò | Không mở được màn hình để xác nhận |
| **LO-18** | Danh sách người dùng không tìm được theo tên, không cho biết ai giữ vai trò gì; vai trò không cho biết ai đang giữ | Phải mở từng người |
| **LO-19** | Đã khóa tài khoản thì không có đường mở lại. Kích hoạt hồ sơ ở lõi không mở tài khoản đăng nhập | Người nghỉ thai sản đi làm lại không đăng nhập được |
| **LO-20** | Luồng duyệt nhận cả loại chứng từ không có thật, và không cảnh báo khi cấu hình không dùng được (mục 4.3) | Gõ sai một chữ thì luồng không bao giờ chạy, mà không ai biết |
| **LO-21** | Ngoại lệ tách nhiệm được ghi nhưng không có đường đọc | Không hậu kiểm được |

## 3. Các phần

| Phần | Nội dung | Xong khi |
|---|---|---|
| **3a** | Lõi: LO-14…LO-21 | Test lõi qua |
| **3b** | Màn hình: người dùng, giao vai trò, yêu cầu tài khoản | `npm run verify` qua |
| **3c** | Màn hình: vai trò | `npm run verify` qua |
| **3d** | Màn hình: luồng duyệt, cài đặt, ngoại lệ; luồng tự động | Mục 7 qua |

Mỗi phần một commit.

## 4. Phần lõi (3a)

### 4.1 Ai được quản trị cái gì

- **Phạm vi (LO-14):** các thao tác ghi về người dùng, vai trò, giao vai trò, luồng duyệt, cài đặt chung và yêu cầu tài khoản đòi quyền được giao ở **toàn doanh nghiệp**. Người giữ quyền ở một đơn vị thì xem được, còn ghi bị từ chối `403 MEP-API-FORBIDDEN`.
- **Tự nâng quyền (LO-15):** không ai tự giao vai trò cho mình, và không ai thêm quyền vào vai trò mình đang giữ, khi doanh nghiệp còn **người khác** làm được việc đó. Mã lỗi mới `MEP-PLT-SELF-GRANT`. Doanh nghiệp chỉ có một quản trị thì vẫn tự làm được, vì nếu chặn thì người chủ không nhận nổi vai trò Giám đốc.
- **Người quản trị cuối cùng (LO-16):** thu hồi vai trò, đổi quyền của vai trò, hoặc khóa người dùng mà sau đó không còn ai đang hoạt động giữ đủ ba quyền xem người dùng, xem vai trò, giao vai trò ở toàn doanh nghiệp thì bị từ chối. Mã lỗi mới `MEP-PLT-LAST-ADMIN`.
- Ba thao tác trên xếp hàng theo doanh nghiệp, để hai quản trị thu hồi của nhau cùng lúc không lọt qua phép kiểm.
- **Giám đốc (LO-17):** vai trò mẫu thêm `platform.user:read`, `platform.user-role:read`, `platform.role:read`, `platform.tenant-setting:read`.

### 4.2 Người dùng, vai trò, tài khoản

- `GET /api/users` thêm ô tìm `q` (theo tên hiển thị), bộ lọc trạng thái, vai trò, "chưa có vai trò"; mỗi dòng kèm các vai trò đang giữ.
- Mỗi lần giao vai trò trả thêm người giao và thời điểm giao.
- `GET /api/roles` thêm `q` và số người đang giữ. `GET /api/roles/{id}` thêm các cặp tách nhiệm mà **chính vai trò đó** chạm cả hai phía. `GET /api/permissions` thêm cờ cần hai lớp.
- Tra tên theo mã có thêm loại `ROLE`.
- **Mở lại tài khoản (LO-19):** `POST /api/account-requests/enable` tạo loại yêu cầu mới `ENABLE_USER`. Hồ sơ hoạt động lại ngay ở lõi; người đó đăng nhập được khi đội vận hành mở tài khoản. Còn yêu cầu khóa đang chờ của cùng người thì phải đợi xử lý xong (`409 MEP-PLT-ACCOUNT-REQUEST-DUPLICATE`), để hai việc không làm ngược thứ tự.

### 4.3 Luồng duyệt (LO-20)

- `GET /api/approval-flows/types`: mọi loại lập được luồng, mỗi loại cho biết có **giá trị để chia ngưỡng** không, có **bắt buộc** phải có luồng không, và quyền duyệt tương ứng. Hai loại ngoại lệ (đơn bán vượt hạn mức, xuất vật tư vượt định mức) cũng nằm ở đây. Tạo luồng cho loại không có trong danh sách thì bị từ chối.
- Loại không có giá trị (phiếu chuyển kho, lệnh sản xuất, bảng công…) thì không nhận ngưỡng tiền. Hiện lõi nhận, và luồng đó không bao giờ khớp.
- `GET /api/approval-flows/coverage` trả cảnh báo của từng loại. Chỉ cảnh báo, không chặn:

| Cảnh báo | Ví dụ | Điều sẽ xảy ra |
|---|---|---|
| Có khoảng giá trị không luồng nào phủ | Luồng 0–50 triệu và từ 100 triệu | Đơn 70 triệu chỉ cần **một** người có quyền duyệt, không xét vai trò |
| Loại bắt buộc mà không có luồng đang dùng | Kiểm kê kho | Không trình được chứng từ |
| Vai trò của một cấp không có quyền duyệt loại đó | Cấp 2 là "Thủ quỹ" cho phiếu chi | Chứng từ kẹt ở cấp 2 |
| Không người nào đang hoạt động giữ vai trò của một cấp | Vừa khóa người duy nhất | Chứng từ kẹt |
| Một luồng không bao giờ được chọn | Bị luồng ưu tiên cao hơn phủ hết | Tưởng đã cấu hình mà không có tác dụng |

### 4.4 Ngoại lệ (LO-21)

`GET /api/duty-exceptions` liệt kê các lần xác nhận ngoại lệ lúc giao vai trò: ai, cặp việc nào, lý do, ai xác nhận, còn hiệu lực không. Dùng quyền `platform.separation-exception:read` sẵn có.

## 5. Màn hình (3b, 3c, 3d)

| Đường dẫn | Màn hình | Vai trò mẫu |
|---|---|---|
| `/platform/users`, `…/:id` | Người dùng; thẻ **Vai trò**, **Tài khoản** | Quản trị ghi; Giám đốc xem, xác nhận ngoại lệ |
| `/platform/account-requests`, `…/new` | Yêu cầu tài khoản: thêm một người, thêm nhiều người từ tệp | Quản trị |
| `/platform/roles`, `…/new`, `…/:id` | Vai trò; thẻ **Quyền**, **Người đang giữ** | Quản trị ghi; Giám đốc xem |
| `/platform/approval-flows`, `…/new`, `…/:id` | Luồng duyệt | Quản trị ghi; Giám đốc xem |
| `/platform/settings` | Cài đặt | Mỗi nhóm theo quyền của nhóm |
| `/platform/exceptions` | Ngoại lệ đã dùng: lúc duyệt chứng từ, lúc giao vai trò | Giám đốc |

Gần như mọi thao tác ghi ở đây cần đăng nhập hai lớp. Theo Q-14, màn hình hỏi **trước khi mở form**.

### 5.1 Người dùng

```text
Người dùng                                             [Thêm người dùng]
┌ Tìm tên ┐ [Trạng thái ▾] [Vai trò ▾]  ☐ Chưa có vai trò
Nguyễn Văn An      Trưởng phòng kinh doanh · Chi nhánh Hà Nội     Đang dùng
Lê Thị Bình        Thủ kho · Kho Đông Anh, Nhân viên mua hàng     Đang dùng
Trần Văn Cường     Chưa có vai trò                                Đang dùng
```

- Thêm người dùng là gửi **yêu cầu tài khoản**: đội vận hành MEP tạo tài khoản trong ngày. Màn hình nói rõ điều này ngay trên form, và nhắc nên đặt tên đăng nhập có tiền tố của doanh nghiệp vì tên phải duy nhất trên cả hệ thống.
- Tài khoản tạo xong thì người đó hiện trong danh sách với dòng "Chưa có vai trò", quản trị giao vai trò tiếp.
- Khóa thì hỏi lại và nói hậu quả: mất quyền trong khoảng một phút.
- Trang chủ của quản trị có thêm một dòng "Có 2 người chưa có vai trò".

### 5.2 Giao vai trò

- Chọn vai trò, rồi chọn **Toàn doanh nghiệp** hoặc một đơn vị trên cây. Không có mặc định: phải bấm chọn một trong hai.
- Lõi báo xung đột tách nhiệm thì màn hình nêu từng cặp bằng tiếng Việt.
  - Người đang thao tác **xác nhận được ngoại lệ** (Giám đốc): hiện ô lý do ngay đó.
  - Không xác nhận được (Quản trị): hiện nút "Sao chép liên kết cho Giám đốc". Mở liên kết là tới đúng người, đúng vai trò, đúng đơn vị đã chọn sẵn.
- Đổi quyền có hiệu lực trong khoảng một phút; màn hình ghi câu này sau khi lưu.

### 5.3 Vai trò

```text
Trưởng phòng kinh doanh                    3 người đang giữ    [Sao chép] [Sửa]
[Tìm quyền        ]  ☐ Chỉ quyền đang chọn   ☐ Chỉ quyền nhạy cảm
▾ Bán hàng                                                        12 / 24
   ☑ Xem đơn bán
   ☐ Lập, sửa, trình đơn bán; lập đơn bán từ báo giá
   ☑ Duyệt đơn bán (cả luồng vượt hạn mức công nợ hoặc chiết khấu)
▸ Kho                                                              1 / 14
```

- Danh mục có hơn 300 quyền, nên xếp theo phân hệ, thu gọn được, tìm không dấu theo mô tả. Mỗi quyền hiện bằng câu mô tả có sẵn ở lõi; mã quyền chỉ hiện khi rê chuột.
- Quyền nhạy cảm và quyền cần hai lớp có nhãn chữ, không chỉ màu.
- Chọn một quyền lập, sửa, duyệt thì tự chọn luôn quyền xem của chức năng đó; bỏ quyền xem thì hỏi trước khi bỏ các quyền kia.
- Trước khi lưu hiện tóm tắt: "Thêm 2 quyền, bỏ 1 quyền, áp dụng cho 3 người".
- Vai trò tự nó đã chạm cả hai phía của một cặp tách nhiệm thì cảnh báo ngay trên trang, dù chưa giao cho ai.
- Xóa chỉ hiện khi chưa ai giữ và không luồng duyệt nào dùng.

### 5.4 Luồng duyệt

- Danh sách gom theo loại chứng từ, gọi bằng tên tiếng Việt. Loại có cảnh báo ở mục 4.3 đứng trước, kèm câu nói hậu quả.
- Sửa: tên, khoảng giá trị (ẩn với loại không có giá trị), độ ưu tiên (chỉ hiện khi loại đó có từ hai luồng), các cấp là danh sách vai trò sắp được bằng nút lên, xuống.
- Khoảng giá trị viết thành câu: "Từ 50.000.000 đ đến dưới 200.000.000 đ".
- Lưu hoặc ngừng dùng thì nhắc: thay đổi áp dụng cho **cả chứng từ đang chờ duyệt**, từ lần duyệt kế tiếp.

### 5.5 Cài đặt

Một trang, mỗi nhóm một khối. Không có quyền xem nhóm nào thì không thấy nhóm đó; có quyền xem mà không có quyền sửa thì thấy giá trị và không có nút sửa.

| Nhóm | Cài đặt | Vai trò mẫu sửa được |
|---|---|---|
| Duyệt chứng từ | Cho phép Giám đốc duyệt bằng ngoại lệ | Quản trị |
| Bán hàng | Chiết khấu tối đa không cần duyệt ngoại lệ | Giám đốc |
| Mua hàng | Dung sai lệch giá giữa đơn mua và hóa đơn | Kế toán trưởng |

### 5.6 Ngoại lệ

Hai thẻ: ngoại lệ lúc duyệt chứng từ (kèm liên kết tới chứng từ khi loại đó đã có màn hình) và ngoại lệ lúc giao vai trò. Chỉ xem, lọc theo khoảng ngày và người.

## 6. Dùng lại, không làm mới

Khung danh sách, trang bản ghi, hỏi hai lớp, thay đổi chưa lưu, ô kéo thả tệp lấy từ lát 1 và 2. Tên loại chứng từ lấy từ danh mục đã có; hai loại ngoại lệ thêm vào danh mục đó.

Tệp thêm nhiều người dùng đi đường riêng của ADR 0024 (CSV, tối đa 500 dòng), không qua trang "Nhập từ tệp". Khác với trang đó, dòng đúng được nhận ngay còn dòng sai được liệt kê: mỗi người là một yêu cầu độc lập.

## 7. Kiểm tra

**Lõi:** quản trị giao ở một chi nhánh bị từ chối ở mọi thao tác ghi quản trị; tự giao, tự thêm quyền bị chặn khi có người khác và cho qua khi chỉ có một mình; hai quản trị thu hồi của nhau cùng lúc thì luôn còn ít nhất một người; mỗi cảnh báo luồng duyệt được so với kết quả trình, duyệt thật; mở lại tài khoản đi hết vòng yêu cầu.

**Luồng tự động trên trình duyệt**, vai trò mẫu thật:

1. Quản trị gửi yêu cầu cho một người và một tệp ba người có một dòng sai. Bộ kiểm đóng vai đội vận hành tạo tài khoản; người mới hiện với dòng "Chưa có vai trò".
2. Quản trị sao chép vai trò "Nhân viên bán hàng", bỏ một quyền, giao cho người mới ở một chi nhánh. Người mới đăng nhập, chỉ thấy đúng phần việc của mình.
3. Quản trị giao thêm một vai trò gây xung đột và bị chặn; Giám đốc mở liên kết, xác nhận kèm lý do; ngoại lệ hiện ở trang ngoại lệ.
4. Quản trị thêm ngưỡng cho luồng đơn bán làm hở một khoảng giá trị, thấy cảnh báo, sửa lại cho hết. Một đơn bán đi đúng hai cấp.
5. Quản trị thử tự thu hồi vai trò của mình khi là người cuối cùng và bị từ chối.
6. Khóa một người; người đó mất quyền; mở lại.

Bước 1 tới 4 cùng với luồng của lát 1 hoàn thành cổng C1 ở mục 9 của [bản yêu cầu](yeu-cau.md).

## 8. Quyết định đã duyệt

| Mã | Quyết định | Vì sao |
|---|---|---|
| TK-240 | Thao tác quản trị chỉ có hiệu lực khi quyền được giao ở toàn doanh nghiệp | Người dùng, vai trò, luồng duyệt là của chung, không thuộc chi nhánh nào. Hiện quản trị một chi nhánh giao được quyền ở mọi nơi |
| TK-241 | Chặn tự giao vai trò và tự thêm quyền cho mình khi có người khác làm được | Giữ ý "quản trị không duyệt chứng từ". Không chặn thì một tài khoản quản trị bị lộ đủ để duyệt chi |
| TK-242 | Doanh nghiệp chỉ có một quản trị thì được tự giao | Chủ doanh nghiệp nhỏ thường vừa quản trị vừa là Giám đốc |
| TK-243 | Luôn phải còn ít nhất một quản trị | Hết quản trị thì chỉ còn cách sửa thẳng database |
| TK-244 | Giám đốc xem được người dùng, vai trò, cài đặt | Không xem được thì không xác nhận được ngoại lệ |
| TK-245 | Ngoại lệ chuyển cho Giám đốc bằng liên kết, không tạo hàng chờ mới | Việc hiếm. Thêm hàng chờ là thêm bảng, thêm trạng thái |
| TK-246 | Thêm loại yêu cầu mở lại tài khoản | Hiện khóa rồi là không mở được từ phía doanh nghiệp |
| TK-247 | Quên mật khẩu, mất điện thoại nhận mã: **gọi đội vận hành**, không có nút trên màn hình | Người chiếm được tài khoản quản trị sẽ dùng nút đó để chiếm tài khoản Giám đốc |
| TK-248 | Không cho chọn vai trò ngay lúc xin tài khoản | Tài khoản có thể bị từ chối; vai trò giao sau, qua đủ các phép kiểm |
| TK-249 | Khi giao vai trò phải tự chọn "Toàn doanh nghiệp" hay một đơn vị | Để mặc định "toàn doanh nghiệp" thì dễ giao thừa quyền |
| TK-250 | Quyền hiện bằng câu mô tả, xếp theo phân hệ | Người quản trị không đọc được mã quyền |
| TK-251 | Chọn quyền ghi thì tự chọn quyền xem | Có quyền duyệt mà không mở được chứng từ là lỗi cấu hình hay gặp nhất |
| TK-252 | Vai trò mẫu sửa được như vai trò thường | Đặc tả nói doanh nghiệp tự sửa. Muốn giữ bản gốc thì sao chép rồi sửa |
| TK-253 | Cảnh báo cấu hình luồng duyệt, không chặn lưu | Sửa nhiều luồng thì có lúc giữa chừng chưa đủ. Chặn sẽ buộc phải sửa đúng thứ tự |
| TK-254 | Từ chối ngưỡng tiền ở loại chứng từ không có giá trị, và loại chứng từ không có thật | Hai trường hợp này chắc chắn sai, luồng không bao giờ chạy |
| TK-255 | Khoảng giá trị bị hở vẫn duyệt một cấp như hiện nay, chỉ thêm cảnh báo | Đổi thành chặn thì chứng từ đang chạy ở doanh nghiệp đã có sẽ dừng lại |
| TK-256 | Trang cài đặt chỉ gồm ba nhóm; các nhóm khác tới cùng đợt của nó | Cài đặt lương hay giá kho cần đặt cạnh màn hình nghiệp vụ mới hiểu được |
| TK-257 | Nhật ký thay đổi và báo cáo rà soát quyền để việc riêng | Cần quyết định ai xem được dữ liệu cá nhân trong nhật ký; không chặn đợt C2 |

## 9. Ảnh hưởng khi nâng cấp

- Một migration thêm loại yêu cầu `ENABLE_USER`. Công cụ `mep-ops` phải nhận loại này **trước** khi nâng cấp lõi, nếu không yêu cầu mở lại nằm yên trong hàng đợi.
- Doanh nghiệp đang giao vai trò quản trị ở một chi nhánh thì người đó **mất khả năng ghi**; phải giao lại ở toàn doanh nghiệp trước khi nâng cấp.
- Doanh nghiệp đã có phải giao tay bốn quyền xem của TK-244 cho Giám đốc.
- Luồng đang có ngưỡng ở loại không có giá trị vẫn giữ nguyên và hiện cảnh báo; lần sửa sau mới buộc bỏ ngưỡng.
- Không có loại sự kiện mới.
- `docs/ops/trien-khai.md`, `docs/thuat-ngu.md`, `docs/api/ma-loi.md`, ADR 0020, 0022, 0024 (mục "Cập nhật") và đặc tả mục 10.1 (Markdown và docx: phạm vi của quyền quản trị) sửa cùng code.
