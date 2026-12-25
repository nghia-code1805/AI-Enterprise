# GĐ 5 · Bản yêu cầu: Mở rộng

- **Trạng thái:** Đã duyệt (2026-12-25): người dùng chốt cả 26 điểm ở mục 10 theo cột "Đề xuất". Chưa có code.
- **Thứ tự tài liệu:** yêu cầu (tài liệu này) → ADR cho các điểm cần chốt → thiết kế từng phần → số liệu tính tay → code.
- **Nguồn:** đặc tả [mục 5](../../spec/05-phan-he.md), [9](../../spec/09-kien-truc.md), [10](../../spec/10-phan-quyen.md), [12](../../spec/12-luu-tru.md), [13](../../spec/13-lo-trinh.md); checklist [`README.md`](README.md); ADR dẫn ở từng mục.
- **Cách đọc:** yêu cầu có mã (`BC-…` báo cáo, `NH-…` ngân hàng, `CG-…` chấm công, `BT-…` bảo trì, `KN-…` kho nâng cao, `LX-…` lịch xưởng, `XU-…` ứng dụng xưởng). Điểm cần chốt có mã `Q-…`. **[CM]** là điểm chuyên môn cần người có nghiệp vụ đối chiếu.

## 1. Đặc tả nói gì, chưa nói gì

GĐ 5 khác các giai đoạn trước ở hai điểm:

- **Đặc tả rất mỏng.** Báo cáo chỉ có một dòng tên chỉ số (mục 5) và yêu cầu độ trễ (mục 9.7). Bảo trì, lập lịch, kho nâng cao và quản lý vòng đời sản phẩm chỉ được nhắc tên. Phần lớn yêu cầu dưới đây vì vậy là **đề xuất**, không phải trích đặc tả.
- **Không có cổng chung.** Mỗi phần phải tự định nghĩa tiêu chí nghiệm thu. Mục 11 đề xuất cổng cho từng phần.

Bảy phần độc lập với nhau nhiều hơn các lát của giai đoạn trước, nên có thể dừng sau bất kỳ phần nào.

## 2. Đã có gì

| Phần | Đã có | Còn thiếu |
|---|---|---|
| Báo cáo | Kết nối chỉ đọc riêng (`mep_readonly`, trỏ được sang bản sao), schema `bi` trống, báo cáo tài chính B01–B03 và đối chiếu tồn, lương ở `accounting` | Mọi báo cáo quản trị; bản sao không với tới thì hệ thống không khởi động được |
| Ngân hàng | Sao kê nhập bằng API và đối chiếu tay có gợi ý ([ADR 0037](../../adr/0037-sao-ke-ngan-hang-va-doi-chieu.md)); phiếu chi; danh sách chi lương Excel | Đọc tệp sao kê; tệp ủy nhiệm chi; kết nối trực tiếp |
| Chấm công | Bảng công mỗi người mỗi ngày một dòng, ca, lịch, mẫu nhập `TIMESHEET` | Giờ vào ra từng lượt và phép suy ra công |
| Bảo trì | Trung tâm công việc, thẻ tài sản cố định, phiếu xuất dùng chung | Thiết bị, lịch bảo trì, giờ dừng máy |
| Kho nâng cao | Vị trí ba cấp (khu, kệ, ô), lô có hạn dùng, tồn theo vị trí, giữ hàng | Gợi ý cất hàng, gợi ý lấy hàng, danh sách lấy hàng, mã vạch |
| Lịch xưởng | Quy trình có giờ máy, giờ công chuẩn; MRP lùi ngày theo thời gian chờ | Năng lực của trung tâm công việc, lịch từng công đoạn |
| Ứng dụng xưởng | Phiếu báo công đoạn do người có tài khoản nhập ([ADR 0054](../../adr/0054-nguoi-lam-o-xuong-va-nhan-vien-toi-thieu.md)) | Trạm máy, nhận diện công nhân |
| Cổng tích hợp | Hàng đợi việc, chống gửi trùng, ghi kết quả về lõi ([ADR 0049](../../adr/0049-hoa-don-dien-tu-va-cong-tich-hop.md)) | Loại việc cho ngân hàng, máy chấm công |

## 3. Báo cáo và phân tích (`bi`)

| Mã | Yêu cầu | Nguồn |
|---|---|---|
| BC-1 | Doanh thu theo tháng, khách hàng, mặt hàng, đơn vị; đã trừ hàng trả lại và giảm giá | Mục 2, 5 |
| BC-2 | Lãi gộp theo mặt hàng: doanh thu thuần trừ giá vốn, kể cả phần giá thành phân bổ lại cuối tháng | Mục 5. Q-6 |
| BC-3 | Vòng quay tồn kho theo mặt hàng, nhóm hàng, kho; hàng chậm luân chuyển | Mục 5 |
| BC-4 | Tỷ lệ phế phẩm theo công đoạn, mặt hàng, phân xưởng | Mục 5 |
| BC-5 | Chi phí nhân công trên một sản phẩm, lấy từ bảng giá thành | Mục 5 |
| BC-6 | Dòng tiền: thu, chi theo ngày và theo quỹ; dự kiến thu, chi theo hạn thanh toán | Mục 2, 5 |
| BC-7 | Hiệu suất thiết bị (OEE) cơ bản | Mục 5 (`mfg`). Q-7 |
| BC-8 | Trang tổng quan gộp các số chính của ngày và tháng | Mục 9.3 |
| BC-9 | Số liệu trong ngày chậm tối đa 20 giây; luôn ghi rõ số liệu tính tới lúc nào | Mục 9.7 |
| BC-10 | Chỉ đọc bản sao. Bản sao hỏng thì chỉ báo cáo ngừng, phần còn lại vẫn chạy và vẫn khởi động được | Mục 9.2; [ADR 0019](../../adr/0019-van-hanh-quan-sat-va-cong-quan-ly.md) |
| BC-11 | Giá vốn, giá mua, lương chỉ hiện với người có quyền tương ứng | Mục 10.1 |
| BC-12 | Xuất Excel mọi báo cáo | Đề xuất |

**Vướng kỹ thuật phải chốt trước:**

- Quy tắc hiện nay cấm nối bảng giữa các schema. Báo cáo lại cần nối bán hàng, kho, sản xuất và kế toán (Q-4).
- Mục 5 nói dùng "materialized view". PostgreSQL không áp phân quyền theo dòng (RLS) lên materialized view, nên dữ liệu các doanh nghiệp thuê sẽ nằm chung mà không có lớp chặn nào. Đề xuất không dùng và sửa đặc tả (Q-4).

## 4. Ngân hàng (`fin`, gateway)

| Mã | Yêu cầu | Nguồn |
|---|---|---|
| NH-1 | Nạp tệp sao kê Excel, CSV; mỗi quỹ khai một lần cột nào là ngày, số tiền, nội dung, số tham chiếu | [ADR 0037](../../adr/0037-sao-ke-ngan-hang-va-doi-chieu.md) |
| NH-2 | Tự khớp dòng sao kê với phiếu khi chắc chắn; còn lại vẫn khớp tay | Đề xuất. Q-10 |
| NH-3 | Gom nhiều phiếu chi đã duyệt thành một lệnh chuyển tiền, xuất tệp để nạp lên trang của ngân hàng | Mục 4.2, 4.4. Q-11 |
| NH-4 | Không cho một phiếu chi nằm trong hai lệnh chuyển tiền còn hiệu lực | Đề xuất |
| NH-5 | Gateway có sẵn chỗ cắm nhà cung cấp ngân hàng, chưa nối ngân hàng thật | Mục 9.3. Q-3 |

## 5. Máy chấm công (`hr`, gateway)

| Mã | Yêu cầu | Nguồn |
|---|---|---|
| CG-1 | Lưu từng lượt quẹt: máy, mã thẻ, giờ. Chỉ thêm, nạp lại không sinh dòng trùng | [GĐ 4, Q-6](../gd4/yeu-cau.md) |
| CG-2 | Ghép mã thẻ với nhân viên, có ngày hiệu lực | Đề xuất |
| CG-3 | Suy ra công từ lượt quẹt và ca, **điền vào bảng công nháp**; người vẫn xem, sửa và duyệt như GĐ 4 | Q-12 |
| CG-4 | Liệt kê ngày thiếu lượt quẹt, đi muộn, về sớm, ở lại quá ca | Q-12 |
| CG-5 | Không lưu vân tay hay khuôn mặt | **[CM]** Q-13 |

## 6. Bảo trì thiết bị

| Mã | Yêu cầu |
|---|---|
| BT-1 | Thiết bị: mã, tên, trung tâm công việc, thẻ tài sản cố định tương ứng, trạng thái |
| BT-2 | Kế hoạch bảo trì định kỳ theo số ngày hoặc theo giờ máy chạy |
| BT-3 | Phiếu bảo trì định kỳ do hệ thống lập khi tới hạn; phiếu sửa chữa do người dùng lập khi hỏng |
| BT-4 | Ghi giờ dừng máy và lý do; dùng cho OEE và lịch xưởng |
| BT-5 | Phụ tùng xuất kho qua phiếu kho, gắn với phiếu bảo trì; chi phí vào 6272, 6273 hoặc tài khoản người lập chọn **[CM]** |
| BT-6 | Chi phí và giờ dừng theo từng thiết bị |

## 7. Kho nâng cao (`inv`)

| Mã | Yêu cầu |
|---|---|
| KN-1 | Gợi ý lô khi xuất: lô hết hạn trước xuất trước; không có hạn dùng thì lô nhập trước xuất trước |
| KN-2 | Gợi ý ô khi cất hàng theo quy tắc của doanh nghiệp: ô cố định của mặt hàng, rồi ô đang có cùng mặt hàng, rồi ô trống |
| KN-3 | Danh sách lấy hàng cho nhiều phiếu xuất, xếp theo thứ tự vị trí |
| KN-4 | Tra mã vạch ra mặt hàng, lô, vị trí; in tem mã |
| KN-5 | Chuyển vị trí trong cùng một kho, không đổi giá trị và không có bút toán |
| KN-6 | Cảnh báo dưới tồn tối thiểu (mục 9.7 có nhắc) và lô sắp hết hạn |

Tồn kho vẫn chỉ đổi qua phiếu kho. Gợi ý không tự ghi gì.

## 8. Lịch xưởng (`mfg`) và ứng dụng xưởng

| Mã | Yêu cầu |
|---|---|
| LX-1 | Năng lực trung tâm công việc: số máy, ca làm, tỷ lệ hiệu suất; trừ ngày nghỉ và giờ bảo trì |
| LX-2 | Xếp các công đoạn chưa xong của lệnh đang mở vào trung tâm công việc, không vượt năng lực |
| LX-3 | Báo lệnh sẽ trễ hạn và trung tâm công việc nào là điểm nghẽn |
| LX-4 | Người lập kế hoạch ghim hoặc đổi thứ tự rồi xếp lại |
| XU-1 | Trạm máy đăng nhập một lần; công nhân nhận diện bằng mã thẻ và PIN |
| XU-2 | Trạm xem lệnh, công đoạn đang chờ của trung tâm công việc |
| XU-3 | Công nhân bấm bắt đầu, kết thúc, số đạt, số hỏng, dừng máy; hệ thống gom thành phiếu báo công đoạn **nháp** của ca |
| XU-4 | Quản đốc vẫn trình, người khác vẫn duyệt; tiền khoán và giá thành chỉ tính từ phiếu đã duyệt |

## 9. Đề xuất không làm ở GĐ 5

- **Tách module thành service:** mục 9.6 chỉ cho tách khi có tín hiệu đo được. Hiện chưa có.
- **shopfloor-edge chạy tại xưởng khi mất mạng, thu dữ liệu máy (PLC, cảm biến):** mục 9.6 cũng gắn với tín hiệu từ khách. Chưa có xưởng thật để thử.
- **Nối ngân hàng, BHXH, máy chấm công thật:** cần hợp đồng, tài khoản thử và thiết bị. Chỉ làm chỗ cắm và đường nạp tệp.
- **Màn hình:** giữ quyết định ngày 2026-12-24, giao diện làm sau GĐ 5.

**Đặc tả có nhưng chưa nằm trong checklist nào.** Tôi phát hiện khi soát mục 10 và 12; Q-25 hỏi xử lý lúc nào:

- Sổ kế toán (sổ cái, sổ chi tiết) in PDF và Excel theo mẫu TT99 (mục 12.2). Hiện chỉ có ba báo cáo tài chính.
- Gói lưu trữ khi khách ngừng thuê, và thủ tục tiêu hủy khi hết hạn lưu (mục 12.3, 12.4).
- Báo cáo rà soát quyền hằng quý; cảnh báo đổi tài khoản nhà cung cấp trước kỳ thanh toán, chứng từ lùi ngày (mục 10.5). Phần đổi tài khoản nhà cung cấp hiện đã đòi thêm một cấp duyệt.

## 10. Điểm cần chốt

Người dùng chốt cả 26 điểm theo cột "Đề xuất" ngày 2026-12-25.

### 10.1 Phạm vi

| Mã | Điểm | Các hướng | Đề xuất |
|---|---|---|---|
| Q-1 | **Làm những phần nào, thứ tự nào** | (a) Cả bảy phần. (b) Chỉ báo cáo và ngân hàng rồi dừng. (c) Báo cáo, ngân hàng, chấm công, bảo trì; ba phần còn lại chờ khách hỏi | **(a)**, theo thứ tự: báo cáo → ngân hàng → chấm công → bảo trì → kho nâng cao → lịch xưởng → ứng dụng xưởng. Xong phần nào gộp phần đó, có thể dừng giữa chừng. Bảo trì đứng trước lịch xưởng vì lịch cần giờ dừng máy |
| Q-2 | **Giao diện và ứng dụng di động** | (a) Chỉ API. (b) Làm màn hình trạm máy ngay | **(a)**. Màn hình trạm làm cùng đợt giao diện sau GĐ 5, dạng trang web dùng được trên máy tính bảng, không viết ứng dụng riêng cho iOS, Android |
| Q-3 | **Hệ thống ngoài thật** | (a) Chỗ cắm, bản giả lập và nạp tệp. (b) Chọn nhà cung cấp và nối thật | **(a)**. Nối thật khi có hợp đồng, như hóa đơn điện tử |

### 10.2 Báo cáo

| Mã | Điểm | Các hướng | Đề xuất |
|---|---|---|---|
| Q-4 | **Báo cáo lấy dữ liệu bằng cách nào** | (a) Gọi API của từng module: đọc database chính, không gộp nổi số lớn. (b) View trong `bi` nối thẳng bảng của module khác, đọc ở bản sao. (c) Bảng tổng hợp riêng, worker cập nhật theo sự kiện | **ADR. (b)**: ngoại lệ chỉ cho `bi`, chỉ đọc. View chạy bằng quyền người gọi (`security_invoker`) để RLS vẫn chặn theo doanh nghiệp; luật kiểm trong build buộc điều này. Chậm thật thì chuyển riêng báo cáo đó sang (c). Không dùng materialized view, **sửa đặc tả mục 5** |
| Q-5 | **Giữ kết quả 15 giây ở đâu** | (a) Bộ nhớ của từng core-api. (b) Thêm Redis. (c) Không giữ | **(a)**. Khóa gồm doanh nghiệp, phạm vi đơn vị, quyền xem giá và tham số, để không lộ số giữa hai người khác quyền |
| Q-6 | **Doanh thu và lãi gộp tính theo gì** **[CM]** | (a) Theo ngày hóa đơn điện tử. (b) Theo ngày giao hàng. Giá vốn có thể rơi vào tháng khác doanh thu khi giao cuối tháng, xuất hóa đơn đầu tháng sau | **(a)** cho cả hai: giá vốn của dòng giao hàng đi theo hóa đơn của nó, nên lãi gộp từng mặt hàng đúng nghĩa. Màn hình có dòng đối chiếu với 511, 521, 632 và nêu rõ phần đã giao chưa xuất hóa đơn |
| Q-7 | **OEE tính thế nào** **[CM]** | Khả dụng × hiệu suất × chất lượng. Khả dụng cần giờ dừng máy (bảo trì) và lịch của trung tâm công việc (lịch xưởng) | Lúc làm báo cáo chỉ có hiệu suất (giờ chuẩn / giờ máy thực) và chất lượng (đạt / tổng). Bổ sung khả dụng khi xong bảo trì và lịch xưởng |
| Q-8 | **Người có quyền ở một đơn vị thấy gì** | (a) Mọi số của doanh nghiệp. (b) Chỉ đơn vị mình và cấp dưới | **(b)**. Quyền `reporting.sales:read`, `reporting.inventory:read`, `reporting.production:read`, `reporting.cash:read`, mỗi nhóm có `:export`; giá vốn cần thêm `inventory.cost:read` |
| Q-9 | **Bản sao hỏng lúc khởi động** (điểm chưa chốt cũ) | (a) Giữ như hiện nay: không khởi động. (b) Cảnh báo, kiểm quyền ở lần nối đầu tiên | **ADR 0019 cập nhật. (b)**: chưa kiểm được quyền thì báo cáo trả lỗi 503, phần khác chạy bình thường |

### 10.3 Ngân hàng và chấm công

| Mã | Điểm | Các hướng | Đề xuất |
|---|---|---|---|
| Q-10 | **Tự khớp sao kê tới đâu** | (a) Chỉ gợi ý như hiện nay. (b) Tự khớp khi cùng quỹ, cùng số tiền, nội dung có đúng số chứng từ và chỉ một phiếu thỏa | **(b)**, chạy khi người dùng bấm. Dòng tự khớp có dấu riêng và bỏ khớp được |
| Q-11 | **Lệnh chuyển tiền là gì** | (a) Chứng từ mới phải duyệt lại. (b) Danh sách gom các phiếu đã duyệt, không duyệt lại | **ADR. (b)**: từng phiếu đã duyệt và đăng nhập hai lớp. Người xuất tệp khác người duyệt phiếu chi. Tệp chứa đủ số tài khoản nên cần quyền riêng, đăng nhập hai lớp và lưu mã băm. Bút toán vẫn ghi lúc duyệt phiếu chi như hiện nay |
| Q-12 | **Suy ra công từ lượt quẹt** **[CM]** | (a) Tính thẳng thành bảng công. (b) Chỉ điền nháp; ở lại quá ca không tự thành giờ làm thêm | **ADR. (b)**: giờ quá ca được liệt kê để người lập xác nhận. Làm tròn theo số phút doanh nghiệp khai. Thiếu một lượt quẹt thì để trống và cảnh báo |
| Q-13 | **Dữ liệu sinh trắc** **[CM]** | Máy chấm công dùng vân tay, khuôn mặt | Chỉ nhận mã thẻ và giờ; máy gửi kèm dữ liệu sinh trắc thì từ chối trường đó. Luật Bảo vệ dữ liệu cá nhân 2025 chưa được đọc, cần đối chiếu |
| Q-14 | **Lượt quẹt vào hệ thống bằng đường nào** | (a) Nạp tệp. (b) Máy đẩy vào gateway. (c) Cả hai | **(c)**: mẫu nhập tệp dùng được ngay; gateway có đường nhận chung kèm khóa của từng máy, bộ đọc riêng của từng hãng làm khi có máy |

### 10.4 Bảo trì và kho nâng cao

| Mã | Điểm | Các hướng | Đề xuất |
|---|---|---|---|
| Q-15 | **Bảo trì nằm ở module nào** | (a) Trong `manufacturing`. (b) Module thứ 12 `maintenance`, schema `mnt` | **ADR. (b)**: dữ liệu và người dùng khác hẳn, bán riêng được. Phải sửa đặc tả mục 5 và 9 |
| Q-16 | **Phiếu bảo trì có duyệt không** | (a) Chứng từ có số và duyệt. (b) Phiếu làm việc, không duyệt | **(b)**: phiếu không mang tiền. Tiền nằm ở phiếu xuất phụ tùng và hóa đơn dịch vụ, vốn đã có duyệt |
| Q-17 | **Việc chạy theo lịch của module nghiệp vụ** (điểm chưa chốt cũ) | Lập phiếu bảo trì tới hạn là việc đầu tiên cần lịch. (a) Mở khung job cho module dùng. (b) Module khai việc, `platform` chạy hộ | **ADR. (b)**: một cổng ở `platform.kernel` như cổng nhận kết quả tích hợp; khung job vẫn kín |
| Q-18 | **Sửa chữa lớn** **[CM]** | Sửa chữa làm tăng nguyên giá tài sản, hay chi phí chờ phân bổ 242 | Không tự động. Kế toán dùng chứng từ có sẵn (242, ghi tăng tài sản); phiếu bảo trì chỉ lưu tham chiếu |
| Q-19 | **Gợi ý lô có trái với giá FIFO không** | Giá FIFO đang tính theo lớp nhập, không theo lô vật lý được lấy | Tách rời: lô lấy ra theo hạn dùng, giá vẫn theo phương pháp đã chọn như hiện nay. Gợi ý không bắt buộc, chọn lô khác thì ghi nhận |
| Q-20 | **Chuyển ô trong cùng kho** | (a) Phiếu chuyển kho có duyệt. (b) Phiếu nhẹ, ghi ngay | **ADR 0046 cập nhật. (b)**: không đổi giá trị nên một người làm được, vẫn lưu người và giờ, không sửa. Tổng tồn của kho không đổi |

### 10.5 Lịch xưởng và ứng dụng xưởng

| Mã | Điểm | Các hướng | Đề xuất |
|---|---|---|---|
| Q-21 | **Cách xếp lịch** | (a) Quy tắc: lệnh gấp trước, xếp lần lượt vào chỗ trống sớm nhất. (b) Thư viện tối ưu | **ADR. (a)**: giải thích được, tính tay được. Chạy theo yêu cầu ở worker như MRP. Xem lại khi có số liệu thật cho thấy lịch kém |
| Q-22 | **Lịch có đổi lệnh sản xuất không** | (a) Tự đổi ngày của lệnh. (b) Chỉ là bản kế hoạch, lệnh giữ nguyên | **(b)**. Lệnh trễ thì báo; người lập quyết |
| Q-23 | **Công nhân nhận diện ở trạm thế nào** | (a) Mỗi công nhân một tài khoản. (b) Tài khoản của trạm, cộng mã thẻ và PIN. (c) Chỉ mã thẻ | **ADR. (b)**, như ADR 0054 dự kiến. PIN lưu dạng băm, sai năm lần thì khóa. PIN chỉ dùng để ghi việc của mình, không mở được quyền nào khác |
| Q-24 | **Quản lý vòng đời sản phẩm (PLM)** | (a) Không làm. (b) Yêu cầu thay đổi kỹ thuật: đề nghị đổi BOM hoặc quy trình, có duyệt trước khi đưa vào dùng. (c) Đủ bản vẽ, hồ sơ | **(a)**. BOM và quy trình đã có phiên bản và ngày hiệu lực. Chọn (b) nếu muốn đổi định mức phải qua người thứ hai: hiện một người tự đưa vào dùng được |

### 10.6 Việc còn sót và nghiệm thu

| Mã | Điểm | Các hướng | Đề xuất |
|---|---|---|---|
| Q-25 | **Các mục đặc tả chưa nằm trong checklist nào** (cuối mục 9) | (a) Làm trong GĐ 5. (b) Đưa vào danh sách làm sau GĐ 5. (c) Bỏ | **(a) cho sổ kế toán in theo mẫu**, vì không có sổ thì kế toán chưa dùng thật được; làm cùng phần báo cáo nhưng đặt ở `accounting`. **(b)** cho các mục còn lại |
| Q-26 | **Cổng nghiệm thu** | Đặc tả không đặt cổng | Mỗi phần có số liệu tính tay và test như các giai đoạn trước (mục 11) |

## 11. Cổng đề xuất cho từng phần

| Phần | Coi là đạt khi |
|---|---|
| Báo cáo | Trên dữ liệu của test cổng GĐ 2 và GĐ 3: doanh thu, giá vốn, tiền khớp sổ cái, phần chênh giải thích được bằng số đã giao chưa xuất hóa đơn. Hai doanh nghiệp không thấy số của nhau. Bản sao tắt thì hệ thống vẫn khởi động. 100.000 dòng hóa đơn mỗi báo cáo dưới 2 giây |
| Sổ kế toán | Tổng phát sinh và số dư trên sổ khớp bảng cân đối của bộ số liệu GĐ 1 |
| Ngân hàng | Một tệp sao kê mẫu nạp hai lần không trùng. Tổng tệp lệnh chuyển tiền bằng tổng phiếu chi |
| Chấm công | Một tuần lượt quẹt mẫu của năm người ra đúng công tính tay, gồm ca đêm, thiếu lượt và quá ca |
| Bảo trì | Phiếu định kỳ sinh đúng một lần dù chạy lại. Chi phí phụ tùng khớp sổ cái |
| Kho nâng cao | Gợi ý đúng thứ tự hạn dùng; tổng tồn theo vị trí luôn bằng tồn của kho |
| Lịch xưởng | Ba lệnh trên hai trung tâm công việc ra đúng lịch xếp tay; không ngày nào vượt năng lực |
| Ứng dụng xưởng | Phiếu báo nháp gom từ trạm cho cùng tiền khoán với phiếu nhập tay của test cổng GĐ 4 |

## 12. Dự kiến ADR và các lát

| Lát | Nội dung | ADR dự kiến |
|---|---|---|
| 0 | Nền báo cáo: view `bi`, luật kiểm, kết nối bản sao, giữ kết quả 15 giây; doanh thu, lãi gộp | 0060 Báo cáo đọc chéo schema bằng view; cập nhật 0019 |
| 1 | Tồn kho, phế phẩm, nhân công, dòng tiền, tổng quan; sổ kế toán theo mẫu | |
| 2 | Tệp sao kê, tự khớp, lệnh chuyển tiền | 0061 Lệnh chuyển tiền |
| 3 | Lượt quẹt, suy ra công | 0062 Chấm công từ lượt quẹt |
| 4 | Module bảo trì, việc theo lịch, phần khả dụng của OEE theo giờ dừng máy | 0063 Module bảo trì; 0064 Việc theo lịch của module nghiệp vụ |
| 5 | Kho nâng cao | cập nhật 0046 |
| 6 | Năng lực và lịch xưởng; OEE đủ ba phần | 0065 Xếp lịch xưởng |
| 7 | API trạm xưởng | 0066 Nhận diện công nhân ở trạm |

Thiết kế viết theo từng nhóm lát, không viết một lần cho cả GĐ 5: lát 0–1 trước, vì các phần sau độc lập và có thể đổi thứ tự.
