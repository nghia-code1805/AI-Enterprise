# Giao diện nghiệp vụ · Bản yêu cầu

- **Trạng thái:** Đã duyệt (2026-12-28): người dùng chốt cả 22 điểm ở mục 8 theo cột "Đề xuất". Chưa có code.
- **Nguồn:** [danh sách việc tồn](../viec-ton.md) nhóm C; đặc tả [mục 4](../../spec/04-quy-trinh.md), [9.7](../../spec/09-kien-truc.md), [10](../../spec/10-phan-quyen.md); [ADR 0018](../../adr/0018-frontend-angular-mep-ui.md), [0014](../../adr/0014-quy-uoc-rest-api.md), [0023](../../adr/0023-bat-buoc-mfa-theo-quyen.md).
- **Thứ tự tài liệu:** yêu cầu (tài liệu này) → ADR → thiết kế từng đợt → code từng lát.
- **Cách đọc:** yêu cầu có mã `CH-…` (dùng chung) hoặc `LO-…` (phần lõi phải thêm). Điểm cần chốt có mã `Q-…`. **[CM]** là điểm cần người trong nghề đối chiếu.

## 1. Vì sao cần, và coi là xong khi nào

Lõi đã làm được việc của cả 12 phân hệ, nhưng chưa ai dùng được nếu không gọi API. Giao diện hiện chỉ có khung: đăng nhập, menu theo quyền, và 12 trang chủ trống.

**Xong khi** mỗi vai trò mẫu ở [mục 10.2](../../spec/10-phan-quyen.md) làm hết việc hằng ngày của mình trên màn hình, không phải gọi API và không phải nhìn mã nội bộ.

## 2. Đang có gì

| Phần | Hiện trạng ngày 2026-12-28 |
|---|---|
| Lõi | 617 đường API (853 thao tác), 34 loại chứng từ có trình, duyệt, trả về |
| Khung giao diện | Đăng nhập, menu theo quyền, xử lý lỗi, chống gửi trùng, tự làm mới 15 giây |
| Thành phần dùng chung | Bảng, ô tra cứu, nhãn trạng thái, lịch sử duyệt, nút của chứng từ, **hiển thị** tiền, số lượng, ngày |
| Chưa có | Ô **nhập** tiền, số lượng, ngày; bảng nhập dòng hàng; bộ lọc; hộp thoại xác nhận; tải tệp lên và tải xuống |

## 3. Lõi còn thiếu gì cho giao diện

Tôi đã soát `openapi.json` và code của lõi. Sáu chỗ dưới đây màn hình nào cũng gặp, nên phải làm trước.

| Mã | Đang thiếu | Hậu quả nếu để nguyên |
|---|---|---|
| LO-1 | **Không danh sách nào tìm được theo chữ.** Chứng từ chỉ lọc được theo ngày và trạng thái (một ít loại có thêm bộ lọc riêng) | Không tìm được mặt hàng theo tên, đơn bán theo số hay theo khách hàng |
| LO-2 | **Phần lớn danh sách và chứng từ chỉ trả mã nội bộ**, không trả tên khách hàng, mặt hàng, kho | Người dùng thấy chuỗi ký tự thay cho tên |
| LO-3 | **Lịch sử duyệt chỉ có mã người.** Xem tên người dùng cần quyền quản trị | Không biết ai đã duyệt, ai đã trả về |
| LO-4 | **Không có chỗ xem mọi chứng từ đang chờ mình duyệt** | Giám đốc phải mở từng loại trong 34 loại để tìm |
| LO-5 | **Chứng từ không cho biết ai lập, đang ở cấp duyệt nào, tôi có được duyệt không** | Nút "Duyệt" vẫn hiện cho người không được duyệt, bấm vào mới báo lỗi |
| LO-6 | **Xem chứng từ chưa lọc theo đơn vị.** Ghi phiếu kho thì đã kiểm đơn vị, còn xem thì chưa | Thủ kho A xem được phiếu của kho B |

**LO-6 là chỗ lệch với đặc tả**, không chỉ là thiếu cho giao diện. Đặc tả mục 10.1 và yêu cầu K-8 của [GĐ 2](../gd2/yeu-cau.md) đều nói thủ kho chỉ thấy kho được giao. Báo cáo quản trị đã lọc đúng; danh sách phiếu kho và bảng công thì chưa. Các chứng từ khác cũng không thấy dùng bộ lọc này, cần soát từng loại khi thiết kế.

Hai chỗ nhỏ hơn, làm cùng lúc:

| Mã | Đang thiếu |
|---|---|
| LO-7 | Trình duyệt không đọc được tên tệp khi tải báo cáo, sổ, phiếu lương |
| LO-8 | Giao diện không biết trước quyền nào cần đăng nhập hai lớp (Q-14) |

## 4. Yêu cầu dùng chung cho mọi màn hình

| Mã | Yêu cầu |
|---|---|
| CH-1 | **Danh sách:** tìm theo chữ, lọc, sắp xếp, phân trang. Bộ lọc nằm trên địa chỉ trang, nên bấm quay lại hoặc gửi liên kết cho người khác vẫn còn |
| CH-2 | **Chứng từ:** một trang cho cả xem và sửa. Đầu trang có số, trạng thái, các nút được phép. Cuối trang có lịch sử duyệt với tên người và ý kiến |
| CH-3 | **Duyệt:** trả về thì bắt buộc nhập ý kiến; trình và duyệt thì tùy chọn. Ngoại lệ của Giám đốc là một ô riêng, chỉ hiện khi được phép |
| CH-4 | **Dòng hàng:** nhập bằng bàn phím không cần chuột; tự điền giá, đơn vị tính, thuế suất; lỗi hiện đúng dòng, đúng ô |
| CH-5 | **Số tiền** hiển thị kiểu Việt Nam, không bao giờ đổi sang số thực. Số chốt luôn là số của lõi |
| CH-6 | **Hai người cùng sửa:** báo có người đã sửa và cho tải lại, không tự ghi đè |
| CH-7 | **Lỗi** bằng tiếng Việt, nói phải làm gì tiếp, kèm mã để báo hỗ trợ |
| CH-8 | **Không có quyền** thì không thấy menu, nút, cột. Giá vốn, giá mua, lương ghi rõ "Không có quyền xem", không để trống như số 0 |
| CH-9 | **Liên kết** từ chứng từ này sang chứng từ liên quan: đơn bán → phiếu xuất → hóa đơn → phiếu thu |
| CH-10 | Rời trang khi chưa lưu thì hỏi lại |
| CH-11 | Dùng được chỉ bằng bàn phím; chữ và nền đủ tương phản; trạng thái không chỉ phân biệt bằng màu |

## 5. Các đợt

Giữ sáu đợt C1–C6 của danh sách việc tồn. C1 thêm phần lõi ở mục 3.

| Đợt | Làm được gì khi xong | Vai trò dùng được |
|---|---|---|
| **C1. Nền và quản trị** | Tìm, xem tên, hàng chờ duyệt; người dùng, vai trò, luồng duyệt, cài đặt; danh mục; nhập tệp Excel | Quản trị doanh nghiệp |
| **C2. Mua, bán, kho** | Từ đề nghị mua tới hóa đơn mua; từ báo giá tới hóa đơn bán, hàng trả lại; phiếu kho, kiểm kê, mã vạch, tem | Bán hàng, mua hàng, thủ kho |
| **C3. Kế toán và tiền** | Thu, chi, sao kê, chuyển tiền; công nợ; việc cuối tháng, khóa kỳ; sổ, báo cáo tài chính, thuế | Kế toán, thủ quỹ |
| **C4. Sản xuất** | Định mức, lệnh, MRP, lịch xưởng, phiếu báo, giá thành; chất lượng; bảo trì; **trạm xưởng** | Quản đốc, chất lượng, bảo trì, công nhân |
| **C5. Nhân sự và lương** | Hồ sơ, hợp đồng, nghỉ phép, chấm công, bảng lương, chi lương | Nhân sự |
| **C6. Báo cáo** | Trang tổng quan, báo cáo quản trị có biểu đồ | Giám đốc, trưởng phòng |

Mỗi đợt chia thành lát. Riêng C1 dự kiến ba lát:

1. **Lát 1:** phần lõi LO-1…LO-8 và khung màn hình, thử trên **khách hàng** (danh mục có duyệt) và **đơn bán** (chứng từ có dòng hàng). Hai màn hình này gặp đủ các kiểu khó, nên khuôn đúng ở đây thì các màn hình sau chỉ lắp theo.
2. **Lát 2:** các danh mục còn lại và nhập tệp Excel.
3. **Lát 3:** người dùng, vai trò, luồng duyệt, cài đặt, yêu cầu tài khoản.

## 6. Bốn việc cuối tháng cần màn hình riêng

Các chứng từ chạy tháng phải theo đúng thứ tự, và khóa kỳ bị chặn vì nhiều lý do khác nhau. Để từng màn hình rời nhau thì kế toán phải tự nhớ thứ tự.

| Việc | Màn hình cần có |
|---|---|
| Khóa kỳ tháng | Danh sách việc của tháng theo thứ tự: khấu hao, phân bổ, lương, giá thành, đánh giá lại ngoại tệ, khấu trừ thuế, kết chuyển, khóa. Mỗi việc ghi đã xong hay còn vướng gì |
| Hạch toán lỗi | Danh sách sự kiện chưa vào sổ, lý do, nút chạy lại |
| Đối chiếu | Tồn kho với sổ cái, lương với sổ cái |
| Chi lương | Từ bảng lương tới đợt chi, phiếu chi, lệnh chuyển tiền trên một luồng |

## 7. Những gì không làm ở đây

- Ứng dụng di động cài từ kho ứng dụng.
- Dùng khi mất mạng.
- Màn hình cho đội vận hành MEP (đăng ký doanh nghiệp, tham số pháp lý, xử lý yêu cầu tài khoản): đội này dùng API bằng tài khoản dịch vụ.
- Người dùng tự thiết kế báo cáo, tự thêm cột vào chứng từ.
- Nhân viên tự xem phiếu lương trên mạng (nhóm B2).

## 8. Điểm cần chốt

"ADR" nghĩa là chốt xong sẽ ghi thành quyết định kiến trúc.

### 8.1 Phạm vi

| Mã | Điểm | Các hướng | Đề xuất |
|---|---|---|---|
| Q-1 | **Thứ tự các đợt** | (a) C1 → C6 như trên. (b) Đưa kế toán lên trước mua bán. (c) Đưa báo cáo lên sớm để giới thiệu | **(a)**: số liệu của kế toán và báo cáo đến từ mua, bán, kho |
| Q-2 | **Thiết bị** | (a) Chỉ máy tính. (b) Máy tính là chính; trang duyệt và tổng quan dùng được trên điện thoại; trạm xưởng trên máy tính bảng. (c) Mọi màn hình đều chạy trên điện thoại | **(b)**. (c) làm lâu hơn nhiều mà không ai nhập phiếu 50 dòng trên điện thoại |
| Q-3 | **Thủ kho quét mã bằng gì** | (a) Máy quét cắm vào máy tính, hoạt động như bàn phím. (b) Thêm quét bằng camera điện thoại | **(a)** trước. (b) làm khi khách hỏi |
| Q-4 | **Ngôn ngữ** | (a) Chỉ tiếng Việt. (b) Chuẩn bị sẵn cho tiếng Anh | **(a)**, theo quy ước dự án |

### 8.2 Bổ sung ở lõi

| Mã | Điểm | Các hướng | Đề xuất |
|---|---|---|---|
| Q-5 | **Tìm theo chữ** (LO-1) | (a) Mỗi danh sách có một ô tìm: danh mục tìm theo mã, tên, mã số thuế; chứng từ theo số và diễn giải, cộng bộ lọc theo đối tác. (b) Giao diện tải hết rồi tự lọc | **ADR. (a)**. (b) hỏng khi có vài nghìn mặt hàng, vì mỗi lần lõi chỉ trả tối đa 200 dòng |
| Q-6 | **Tìm không dấu** | (a) Gõ "thep" ra "Thép". (b) Phải gõ đúng dấu | **(a)**: người dùng gõ nhanh thường bỏ dấu |
| Q-7 | **Hiện tên thay cho mã** (LO-2, LO-3) | (a) Sửa mọi API để trả kèm tên. (b) Thêm một API tra tên dùng chung: gửi danh sách mã, nhận mã hàng và tên | **ADR. (b)**: sửa một chỗ thay vì hàng trăm chỗ, và giữ quy tắc không nối bảng giữa các phân hệ |
| Q-8 | **Ai xem được tên** | (a) Mọi người dùng của doanh nghiệp tra được mã và tên của mặt hàng, kho, đơn vị, khách hàng, nhà cung cấp, và tên người dùng. (b) Phải có quyền xem danh mục đó | **(a)**, riêng tên **nhân viên** thì cần quyền xem nhân viên. Hiện Giám đốc và Thủ quỹ không có quyền xem một số danh mục mà vẫn phải đọc chứng từ |
| Q-9 | **Chỉ thấy chứng từ của đơn vị mình** (LO-6) | (a) Làm ngay, theo từng đợt màn hình. (b) Để sau khi xong giao diện | **ADR. (a)**, vì đặc tả đã hứa. Người được giao quyền ở toàn doanh nghiệp vẫn thấy hết |
| Q-10 | **Hàng chờ duyệt** (LO-4, LO-5) | (a) Một danh sách chung cho mọi loại chứng từ: loại, số hoặc mô tả, ngày, số tiền, người trình, cấp duyệt. (b) Mỗi phân hệ một danh sách | **ADR. (a)**. Lõi tính luôn "tôi có được duyệt không và vì sao", để nút hiện đúng |
| Q-11 | **Báo có việc chờ duyệt** | (a) Con số trên màn hình, tự cập nhật 15 giây. (b) Thêm email | **(a)**. Email cần máy chủ thư và chọn nội dung gửi, để riêng |

### 8.3 Cách dùng

| Mã | Điểm | Các hướng | Đề xuất |
|---|---|---|---|
| Q-12 | **Trang chủ** | (a) Việc của tôi: chờ tôi duyệt, bị trả về, bản nháp dở. (b) Biểu đồ tổng quan | **(a)** cho mọi người; ai có quyền báo cáo thì thêm các số chính khi tới C6 |
| Q-13 | **Dán dòng hàng từ Excel** | (a) Có, dán vào bảng dòng hàng, dòng sai được đánh dấu. (b) Chỉ gõ tay, nhiều dòng thì nhập tệp | **(a)**, làm ở C2 sau khi bảng dòng hàng chạy ổn |
| Q-14 | **Đăng nhập hai lớp giữa chừng** (LO-8) | Xác thực phải rời trang, chữ đang gõ sẽ mất. (a) Hỏi xác thực **trước khi mở** màn hình sửa cần hai lớp. (b) Giữ tạm nội dung ở trình duyệt | **(a)**. Màn hình cần hai lớp thường là tài khoản ngân hàng, lương, nên không nên lưu tạm ở trình duyệt |
| Q-15 | **Màu và logo** | (a) Giao diện sáng, một màu chủ đạo xanh, chữ "MEP". (b) Theo bộ nhận diện riêng của bạn. (c) Thêm giao diện tối | **(a)**. Có logo hoặc màu riêng thì gửi tôi trước lát 1 |
| Q-16 | **Trạm xưởng** | (a) Cùng ứng dụng, một chế độ toàn màn hình, nút lớn. (b) Ứng dụng riêng | **(a)**: dùng lại đăng nhập, xử lý lỗi, chống gửi trùng |

### 8.4 In và tệp

| Mã | Điểm | Các hướng | Đề xuất |
|---|---|---|---|
| Q-17 | **In chứng từ** | Hiện chỉ in được sổ, báo cáo, phiếu lương, tem, danh sách lấy hàng. (a) Lõi tạo PDF. (b) In thẳng trang web | **(a)**, để in lần nào cũng giống nhau |
| Q-18 | **In những loại nào** **[CM]** | Phiếu thu, phiếu chi, phiếu nhập kho, phiếu xuất kho, báo giá, đơn mua, biên bản giao hàng, lệnh sản xuất | Cả tám, mỗi loại làm cùng đợt của nó. Kế toán đối chiếu bốn mẫu đầu với Thông tư 99 |
| Q-19 | **Địa chỉ, điện thoại doanh nghiệp** | Chứng từ in cần địa chỉ, mà hệ thống chưa có chỗ nhập (sổ kế toán hiện đang để trống) | Thêm địa chỉ, điện thoại vào pháp nhân và chi nhánh ở C1 |
| Q-20 | **Đính kèm tệp** (ảnh hóa đơn, hợp đồng ký) | (a) Làm cùng đợt này. (b) Để sau | **(b)**. Nơi lưu tệp dính với việc lưu XML hóa đơn chưa chốt. Người duyệt tạm xem bản giấy |

### 8.5 Kiểm tra và nghiệm thu

| Mã | Điểm | Các hướng | Đề xuất |
|---|---|---|---|
| Q-21 | **Kiểm mỗi đợt thế nào** | (a) Test từng màn hình, cộng một luồng thật chạy tự động trên trình duyệt. (b) Chỉ test từng màn hình | **(a)**. Sau mỗi đợt, bạn bấm thử theo một danh sách ngắn tôi soạn |
| Q-22 | **Hướng dẫn sử dụng** | (a) Chú thích ngay trên màn hình. (b) Thêm tài liệu cho từng vai trò | **(a)** ở mỗi đợt. (b) viết một lần sau C6, khi màn hình đã ổn định |

## 9. Cổng kiểm tra

Mỗi đợt qua khi luồng của nó chạy tự động từ đầu tới cuối trên lõi và Keycloak thật, bằng tài khoản mang đúng vai trò mẫu:

| Đợt | Luồng |
|---|---|
| C1 | Quản trị tạo vai trò và luồng duyệt; nhân viên tạo khách hàng, đơn bán; trưởng phòng thấy ở hàng chờ duyệt, trả về kèm ý kiến, rồi duyệt; người của đơn vị khác không thấy đơn đó |
| C2 | Đề nghị mua → đơn mua → nhập kho → hóa đơn mua; báo giá → đơn bán → giao hàng → hóa đơn đã phát hành |
| C3 | Thu, chi, đối chiếu sao kê, chạy đủ việc cuối tháng, khóa kỳ, xem báo cáo tài chính khớp số tính tay của GĐ 1 |
| C4 | Lệnh sản xuất → xuất vật tư → công nhân bấm ở trạm → phiếu báo → nhập kho → giá thành |
| C5 | Hợp đồng → bảng công → bảng lương → chi lương |
| C6 | Báo cáo trên màn hình bằng số của tệp Excel và của sổ cái |

Mọi đợt phải qua `npm run verify` và toàn bộ test của lõi.

## 10. Dự kiến ADR

| Số | Nội dung | Từ điểm |
|---|---|---|
| 0072 | Tìm theo chữ và tra tên dùng chung | Q-5…Q-8 |
| 0073 | Hàng chờ duyệt và trạng thái duyệt của chứng từ | Q-10 |
| 0074 | Lọc chứng từ theo phạm vi đơn vị khi xem | Q-9 |

## 11. Cần từ bên ngoài

- **Giấy phép PrimeUI:** bộ thành phần đang dùng cần khóa cho môi trường thật. Điều kiện dùng miễn phí nằm ở [ADR 0018](../../adr/0018-frontend-angular-mep-ui.md). Nên xác nhận trước C2, vì càng nhiều màn hình thì đổi sang bộ khác càng tốn công.
- **Các điểm [CM] của những đợt trước** vẫn mở. Kế toán trả lời trước C3, nhân sự trước C5 thì đỡ sửa màn hình hai lần.
