# Giao diện · Bản thiết kế C1 lát 2: danh mục và nhập tệp

- **Trạng thái:** Đã duyệt (2026-12-28): người dùng duyệt cả 16 quyết định `TK-224`…`TK-239` ở mục 8.
- **Đầu vào:** [bản yêu cầu](yeu-cau.md) (mục 5, Q-19), [thiết kế lát 1](thiet-ke-c1-lat-1.md), [ADR 0028](../../adr/0028-du-lieu-chu-md.md) (dữ liệu chủ), [ADR 0030](../../adr/0030-nhap-danh-muc-hang-loat.md) (nhập hàng loạt).

## 1. Phạm vi

| Có | Không (làm ở lát hay đợt khác) |
|---|---|
| Đơn vị tổ chức, đơn vị tính, kho và vị trí, mặt hàng, ngoại tệ và tỷ giá | Người dùng, vai trò, luồng duyệt, cài đặt (lát 3) |
| Nhà cung cấp, liên kết bù trừ khách hàng – nhà cung cấp | Tồn tối thiểu, ô cố định, tem (C2) |
| Nhập tệp Excel cho **mọi** loại lõi đã nhận | Màn hình xem kết quả của các loại chưa tới đợt |
| Địa chỉ, điện thoại của doanh nghiệp và chi nhánh | In chứng từ (C2) |

## 2. Chỗ lõi chưa đủ

Khảo sát API trước khi vẽ màn hình, tìm ra năm chỗ.

| Mã | Hiện trạng | Hậu quả |
|---|---|---|
| **LO-9** | Trong vai trò mẫu, quyền nhập tệp chỉ có ở "Quản trị doanh nghiệp". Vai trò đó lại không có quyền tạo khách hàng, nhà cung cấp, nhân viên, số dư đầu kỳ | Với vai trò mẫu, chỉ nhập được mặt hàng, mã vạch, kho, vị trí. **Không ai nhập được khách hàng, nhà cung cấp hay số dư đầu kỳ** |
| **LO-10** | Lõi trả đủ mọi loại tệp, không nói người xem nhập được loại nào | Người bán hàng thấy cả "Số dư đầu kỳ", chọn rồi mới bị từ chối |
| **LO-11** | Danh sách lần nhập không có tên người tải, và hiện mọi lần nhập của doanh nghiệp | Chỉ người tải tệp mới ghi được, nhưng màn hình không biết đó là ai. Người bán hàng thấy cả tên tệp lương |
| **LO-12** | Lỗi từng dòng chỉ có dưới dạng tệp CSV | Phải tải tệp về mới biết sai ở đâu |
| **LO-13** | Chưa có chỗ nhập địa chỉ, điện thoại doanh nghiệp | Sổ kế toán để trống dòng địa chỉ; hóa đơn điện tử gửi đi không có địa chỉ người bán |

## 3. Các phần

| Phần | Nội dung | Xong khi |
|---|---|---|
| **2a** | Lõi: LO-9…LO-13 | Test lõi qua |
| **2b** | Màn hình: đơn vị tổ chức, đơn vị tính, kho và vị trí, mặt hàng, ngoại tệ và tỷ giá | `npm run verify` qua |
| **2c** | Màn hình: nhà cung cấp, liên kết bù trừ | `npm run verify` qua |
| **2d** | Màn hình nhập tệp và luồng tự động | Mục 7 qua |

Mỗi phần một commit.

## 4. Phần lõi (2a)

### 4.1 Nhập tệp

- **Quyền (LO-9):** vai trò mẫu nào có quyền tạo của ít nhất một loại tệp thì có thêm bốn quyền `platform.import-batch:read|create|post|cancel`. Bốn quyền này không mở thêm gì: từng loại vẫn đòi quyền tạo của chính nó như trước.
- **Loại nhập được (LO-10):** `GET /api/import-kinds` chỉ trả các loại mà người xem có quyền tạo, kèm số dòng tối đa của loại.
- **Lần nhập (LO-11):** thêm `createdBy`. Danh sách, chi tiết và việc hủy chỉ mở cho lần nhập thuộc loại mà người xem có quyền tạo; loại khác thì báo không tìm thấy. Thêm bộ lọc theo loại và trạng thái.
- **Lỗi (LO-12):** `GET /api/import-batches/{id}/issues` trả từng lỗi: dòng, cột, giá trị đã ghi trong tệp, câu giải thích. Có phân trang. Tệp CSV vẫn giữ.

### 4.2 Địa chỉ, điện thoại (LO-13)

- `md.org_unit` thêm `address` (tối đa 500 ký tự) và `phone` (tối đa 50 ký tự), chỉ nhận ở **pháp nhân và chi nhánh**, không bắt buộc.
- `MasterDataApi.legalEntityOf` trả thêm hai trường này.
- Sổ kế toán in địa chỉ của pháp nhân thay cho dòng chấm. Sổ lập cho cả doanh nghiệp, nên có nhiều pháp nhân đang hoạt động hoặc chưa khai địa chỉ thì vẫn để dòng chấm.
- Hóa đơn điện tử mới gửi kèm địa chỉ người bán khi có. Hóa đơn đã phát hành không đổi.

## 5. Màn hình (2b, 2c)

| Đường dẫn | Màn hình | Vai trò mẫu ghi được |
|---|---|---|
| `/masterdata/org-units` | Cây tổ chức: thêm, sửa, chuyển cấp trên, ngừng dùng | Quản trị doanh nghiệp |
| `/masterdata/uoms` | Đơn vị tính | Quản trị doanh nghiệp |
| `/masterdata/items`, `…/new`, `…/:id` | Mặt hàng; thẻ **Đơn vị quy đổi**, **Mã vạch** | Quản trị doanh nghiệp |
| `/masterdata/warehouses`, `…/new`, `…/:id` | Kho; thẻ **Vị trí** | Kho: quản trị. Vị trí: thêm thủ kho |
| `/masterdata/suppliers`, `…/new`, `…/:id` | Nhà cung cấp, cùng khuôn với khách hàng: duyệt, tài khoản ngân hàng, đổi tên và mã số thuế; không có hạn mức | Mua hàng lập, kế toán trưởng hoặc Giám đốc duyệt |
| `/masterdata/partner-links` | Liên kết bù trừ: cặp được gợi ý, đề nghị, duyệt, ngừng | Kế toán viên lập, kế toán trưởng duyệt |
| `/masterdata/currencies` | Ngoại tệ; tỷ giá theo ngày | Tỷ giá: thêm kế toán viên |

Mọi danh mục đều có trang riêng để thêm mới (`…/new`) và để xem, sửa (`…/:id`), kể cả đơn vị tổ chức, đơn vị tính và ngoại tệ. Vị trí nằm dưới kho: `/masterdata/warehouses/:warehouseId/locations/…`.

### 5.1 Cây tổ chức

```text
Cơ cấu tổ chức                                    [+ Thêm pháp nhân]
┌ Tìm mã, tên ┐ [Trạng thái ▾]
PN-01  Công ty Nội thất Hòa Bình    Pháp nhân    Đang dùng   [+ Thêm cấp dưới]
  CN-HN  Chi nhánh Hà Nội           Chi nhánh    Đang dùng   [+ Thêm cấp dưới]
    NM-01  Nhà máy Đông Anh         Nhà máy      Đang dùng   [+ Thêm cấp dưới]
      PX-01  Xưởng mộc              Phân xưởng   Đang dùng   [+ Thêm cấp dưới]
```

- "Thêm cấp dưới" chỉ cho chọn loại đơn vị hợp lệ dưới đơn vị đó.
- Đang tìm thì hiện danh sách phẳng kèm đường dẫn (`PN-01 › CN-HN › NM-01`), vì cây bị lọc dở khó đọc.
- Ngừng dùng một đơn vị còn cấp dưới, còn kho hay đang được dùng: hiện đúng lý do lõi trả về.

### 5.2 Mặt hàng

- Những gì **không đổi được sau khi tạo** (mã, loại, đơn vị cơ sở, cách theo dõi, hạn dùng) được ghi rõ ngay trên form lập mới, và hỏi lại một lần trước khi lưu.
- Chọn loại mặt hàng thì nhóm hạch toán tự điền theo loại; vẫn sửa được.
- Quy đổi ghi thành câu: "1 Thùng = 24 Cái". Đổi hệ số là ngừng dòng cũ rồi thêm dòng mới, màn hình làm hai bước đó giúp và nói rõ.
- Mã vạch: ô nhập nhận máy quét (máy quét gõ như bàn phím và bấm Enter).

### 5.3 Kho và vị trí

- Vị trí hiện theo cây khu › kệ › ô, sắp theo thứ tự lấy hàng.
- Thủ kho chỉ ghi được vị trí của kho thuộc đơn vị mình. Kho ngoài phạm vi: lõi từ chối và màn hình hiện lý do.

### 5.4 Nhà cung cấp

- Dùng lại các thẻ của khách hàng, không chép thành bản thứ hai.
- Thêm hay sửa tài khoản ngân hàng thì báo trước: phiếu chi trình trong 7 ngày sau đó cần thêm một cấp duyệt (ADR 0036). Khách hàng cũng vậy (ADR 0069).

### 5.5 Liên kết bù trừ

- Mở ra là danh sách cặp **cùng mã số thuế** mà lõi gợi ý, mỗi cặp một nút "Đề nghị liên kết".
- Dưới phần gợi ý là danh sách các liên kết đã lập. Bấm một dòng thì mở trang riêng `/masterdata/partner-links/:id` có nút duyệt, hủy, ngừng.
- Phần gợi ý chỉ hiện với người lập được đề nghị.
- Việc "Liên kết bù trừ" ở hàng chờ duyệt mở thẳng tới trang riêng đó.

### 5.6 Ngoại tệ và tỷ giá

- Tỷ giá chỉ thêm, không sửa. Nhập sai thì thêm dòng mới cùng ngày; dòng cũ vẫn hiện, gạch mờ và ghi "đã thay".

## 6. Nhập tệp (2d)

`/imports`, cho ai giữ quyền nhập tệp. Các danh sách khách hàng, nhà cung cấp, mặt hàng, kho có nút **Nhập từ tệp** mở sẵn đúng loại.

```text
Nhập từ tệp › Mặt hàng
1. Tải mẫu    [Excel]  [CSV]        Xem các cột của mẫu ▾
2. Chọn tệp   [ Kéo tệp vào đây hoặc bấm để chọn ]    Tối đa 2.000 dòng, 10 MB
3. Kiểm tra   mat-hang.xlsx · 350 dòng · 2 dòng lỗi     [Tải tệp lỗi]
              Dòng 14  don_vi    "Thungg"   Không có đơn vị tính này
              Dòng 92  ma        "GHE-01"   Trùng với dòng 15
              Sửa trong tệp rồi nạp lại.                [Nạp tệp khác]
4. Ghi        (chỉ hiện khi không còn dòng lỗi)         [Ghi 350 dòng]
```

- **Tệp còn dòng lỗi thì không ghi dòng nào.** "Nạp tệp khác" hủy lần cũ rồi nạp lần mới.
- Khách hàng, nhà cung cấp nhập xong ở trạng thái chờ duyệt, và **người nhập không tự duyệt được**. Màn hình nói trước điều này.
- Người khác mở lần nhập chưa ghi thì thấy tên người tải và dòng "Chỉ người tải tệp mới ghi được".
- Lịch sử nhập: loại, tên tệp, người tải, số dòng, trạng thái, thời điểm.
- Tệp gửi lên không kèm khóa chống trùng, vì lõi chống trùng bằng nội dung tệp. Mất mạng giữa chừng thì tải lại cùng tệp; lõi báo đã nạp và màn hình mở đúng lần nhập đó.
- Bước 1 và 2 ở `/imports/new/<loại>`; tệp nạp xong thì sang trang riêng của lần nhập `/imports/<id>`, nơi xem lỗi, ghi hoặc hủy.
- Loại cần xác thực hai lớp thì hỏi ngay khi mở trang, vì xác thực làm mất tệp đã chọn.
- Dữ liệu đổi từ lúc nạp tới lúc ghi thì lõi từ chối cả tệp; trang nêu từng dòng và cột.
- Danh mục loại tệp ở giao diện (nhóm, đường dẫn xem kết quả) có test đối chiếu với lõi, như danh mục loại chứng từ.

Vì khung này chung, nhân viên kế toán, nhân sự, kho dùng được ngay các mẫu số dư đầu kỳ, nhân viên, tồn kho. Màn hình xem kết quả của các loại đó tới cùng đợt C2–C5.

## 7. Kiểm tra

**Lõi:** mỗi vai trò mẫu nhập được đúng các loại của nó và không loại nào khác; không xem được lần nhập của loại khác; lỗi từng dòng khớp với tệp CSV; địa chỉ chỉ nhận ở pháp nhân, chi nhánh; sổ kế toán và hóa đơn điện tử có địa chỉ.

**Luồng tự động trên trình duyệt**, vai trò mẫu thật:

1. Quản trị lập pháp nhân có địa chỉ, chi nhánh, kho, vị trí, đơn vị tính.
2. Quản trị nhập tệp mặt hàng có hai dòng lỗi: thấy đúng dòng, đúng cột; nạp tệp đã sửa; ghi; tìm thấy mặt hàng không cần gõ dấu.
3. Quản trị thêm quy đổi "1 Thùng = 24 Cái" và một mã vạch.
4. Nhân viên mua hàng nhập tệp nhà cung cấp; kế toán trưởng duyệt từ hàng chờ.
5. Kế toán viên đề nghị liên kết một cặp được gợi ý; kế toán trưởng duyệt.
6. Nhân viên bán hàng mở trang nhập tệp: chỉ thấy các loại mình tạo được.

## 8. Quyết định đã duyệt

| Mã | Quyết định | Vì sao |
|---|---|---|
| TK-224 | Mở quyền nhập tệp cho mọi vai trò mẫu có quyền tạo tương ứng | Hiện không ai nhập được khách hàng, nhà cung cấp, số dư đầu kỳ. Từng loại vẫn đòi quyền tạo riêng |
| TK-225 | Người xem chỉ thấy loại tệp và lần nhập mà mình có quyền tạo | Tên tệp lương, nhân sự không lộ sang bộ phận khác |
| TK-226 | Chỉ người tải tệp mới ghi được (giữ như ADR 0030) | Nếu không, người soạn tệp tự duyệt được khách hàng mình soạn |
| TK-227 | Người khác cùng quyền **hủy** được lần nhập bỏ dở | Người tải nghỉ việc thì lần nhập không kẹt lại |
| TK-228 | Tệp còn lỗi thì không ghi phần đúng | Ghi một phần thì không ai biết dòng nào đã vào. Sửa rồi nạp lại rõ ràng hơn |
| TK-229 | Nhập tệp chỉ **thêm mới**, không cập nhật dòng đã có | Cập nhật hàng loạt dễ ghi đè nhầm và bỏ qua bước duyệt |
| TK-230 | Không sửa dữ liệu lỗi ngay trên màn hình, phải sửa trong tệp | Tệp gốc luôn khớp dữ liệu đã vào |
| TK-231 | Địa chỉ, điện thoại ở pháp nhân và chi nhánh, không bắt buộc | Theo Q-19. Bắt buộc thì doanh nghiệp đang dùng không sửa được đơn vị cho tới khi nhập đủ |
| TK-232 **[CM]** | Hóa đơn điện tử gửi địa chỉ của **pháp nhân**, không phải của chi nhánh lập hóa đơn | Mã số thuế gửi đi là của pháp nhân. Kế toán đối chiếu khi chi nhánh có mã số thuế riêng |
| TK-233 | Cây tổ chức hiện dạng bảng thụt dòng, không kéo thả để chuyển cấp | Kéo nhầm một chi nhánh làm đổi phạm vi xem của nhiều người |
| TK-234 | Chuyển đơn vị sang cấp trên khác thì hỏi lại, nêu hậu quả | Quyền giao ở cấp trên có hiệu lực ở mọi cấp dưới (ADR 0074) |
| TK-235 | Hỏi lại trước khi tạo mặt hàng về những gì không đổi được | Sai đơn vị cơ sở thì phải tạo mặt hàng khác |
| TK-236 | Màn hình tự làm hai bước khi đổi hệ số quy đổi | Lõi không cho sửa hệ số; người dùng không cần biết chi tiết đó |
| TK-237 | Liên kết bù trừ bắt đầu từ danh sách gợi ý | Lõi chỉ nhận cặp cùng mã số thuế, nên chọn tay phần lớn sẽ sai |
| TK-238 | Làm chung trang nhập tệp cho cả 31 loại ngay lát này | Khung chung, không tốn thêm. Kế toán nhập được số dư đầu kỳ sớm |
| TK-239 | Trang nhập tệp chỉ thiết kế cho máy tính | Theo Q-2: điện thoại chỉ dành cho duyệt và tổng quan |

## 9. Ảnh hưởng khi nâng cấp

- Một migration thêm hai cột vào `md.org_unit`.
- Doanh nghiệp đã có phải **giao tay** quyền `platform.import-batch:*` cho các vai trò ở TK-224.
- Người đang giữ quyền xem lần nhập sẽ không còn thấy lần nhập của loại ngoài quyền mình.
- Không có loại sự kiện mới.
- `docs/ops/trien-khai.md`, `docs/thuat-ngu.md`, ADR 0028 và 0030 (mục "Cập nhật") sửa cùng code. Đặc tả không phải sửa: mục 3 và 5 không nêu tới mức cột.
