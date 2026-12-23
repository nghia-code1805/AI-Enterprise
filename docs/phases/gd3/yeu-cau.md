# GĐ 3 · Bản yêu cầu: Sản xuất và giá thành

- **Trạng thái:** Đã duyệt (2026-12-23): người dùng chốt cả 24 phương án đề xuất ở mục 9; điểm có tác động kiến trúc ghi ở ADR 0051–0055, phần còn lại ở [bản thiết kế](thiet-ke.md). Tài liệu 1/4 của GĐ 3. Thứ tự: yêu cầu (tài liệu này) → ADR cho các điểm cần chốt → thiết kế (`thiet-ke.md`) → bộ số liệu cổng (`data/`). Chưa có code.
- **Nguồn:** đặc tả [mục 1](../../spec/01-tom-tat-gia-dinh.md), [3](../../spec/03-du-lieu-chu.md), [4.3, 4.5](../../spec/04-quy-trinh.md), [5](../../spec/05-phan-he.md), [6](../../spec/06-hach-toan.md), [7](../../spec/07-gia-thanh.md), [8](../../spec/08-nhan-su-luong.md), [9](../../spec/09-kien-truc.md), [10](../../spec/10-phan-quyen.md), [11.1](../../spec/11-so-du-dau-ky.md), [12](../../spec/12-luu-tru.md), [13](../../spec/13-lo-trinh.md); checklist [`README.md`](README.md); [`docs/thuat-ngu.md`](../../thuat-ngu.md); các ADR dẫn ở từng mục.
- **Cách đọc:** mỗi yêu cầu có mã (`D-…` định mức, `H-…` kế hoạch, `L-…` lệnh và xưởng, `CL-…` chất lượng, `G-…` giá thành, `C-…` chung) để thiết kế và test dẫn lại. Điểm đặc tả chưa nói hoặc nói chưa đủ để code nằm ở mục 9, mã `Q-…`. Dấu **[CM]** là điểm chuyên môn kế toán cần đối chiếu văn bản (TT99, VAS 02) trước khi chạy với số liệu thật.

## 1. Mục tiêu và cổng

Sau GĐ 3, một doanh nghiệp sản xuất rời rạc (mục 1) lập được kế hoạch, chạy lệnh và biết giá thành thực tế của từng lệnh. Giá vốn hàng bán trên sổ cái khi đó là giá thật, không còn là giá tạm.

Cổng kiểm tra (checklist):

1. Giá thành lệnh mẫu (ghế G01) khớp bảng tính tay. Ví dụ của đặc tả: 500 ghế, NVL 60 triệu, nhân công 15 triệu, sản xuất chung 10 triệu, dở dang cuối kỳ 5 triệu → 80 triệu, tức 160.000 đ/ghế.
2. Đề xuất thêm: sau khi chốt giá thành, 621, 622, 627 về 0, và số dư 152, 154, 155 bằng sổ kho cộng chi phí dở dang của các lệnh (mục 7 bước 7).

## 2. Phạm vi

**Trong phạm vi:**

- Sản xuất (`mfg`): trung tâm công việc, BOM nhiều cấp, routing, dự báo, MPS, MRP, lệnh sản xuất, cấp phát NVL, báo cáo công đoạn, nhập kho sản phẩm.
- Chất lượng (`qms`): tiêu chuẩn kiểm tra, phiếu kiểm tra đầu vào, trong quá trình, thành phẩm; phiếu xử lý lỗi (NCR).
- Kế toán (`acc`): tập hợp 621, 622, 627 theo lệnh, phân bổ, dở dang, bảng giá thành, MFG-CLOSE, điều kiện khóa kỳ.
- Dữ liệu đầu kỳ: BOM, routing, lệnh đang làm kèm chi phí dở dang.

**Ngoài phạm vi:**

- Tính lương, bảo hiểm (HR-PAY, HR-INS): GĐ 4. GĐ 3 vẫn phải có 622, xem Q-11.
- Lập lịch chi tiết theo năng lực máy (APS), bảo trì, ứng dụng di động cho xưởng, thu dữ liệu máy: GĐ 5 (mục 13).
- Đặc tả không nhắc tới, đề xuất không làm (Q-22): thuê gia công ngoài, sản phẩm phụ và đồng sản phẩm, cụm trung gian không nhập kho (phantom), lệnh tái chế riêng, OEE.

## 3. Dữ liệu chủ và phần đã có

| Dữ liệu | Hiện có | Dùng ở GĐ 3 |
|---|---|---|
| Mặt hàng | `md.item` có loại `RAW_MATERIAL`, `SEMI_FINISHED`, `FINISHED_GOOD`; nhóm hạch toán 152, 154, 155 | Vật tư và sản phẩm của BOM |
| Đơn vị | `md.org_unit` có loại `FACTORY`, `WORKSHOP`; dòng sổ cái có `org_unit_id` | Tập hợp và phân bổ 627 theo phân xưởng |
| Kho | Loại `STANDARD`, `CONSIGNMENT`, `WORK_IN_PROGRESS`, `DEFECTIVE` | Kho NVL, kho thành phẩm |
| Phiếu kho | `MoveType` đã có `PRODUCTION_RECEIPT`, `PRODUCTION_ISSUE`, chưa có nguồn nên đang bị từ chối | MFG-ISS, MFG-RCV |
| Giá xuất kho | Bình quân di động hoặc FIFO, giá biết ngay lúc xuất ([ADR 0046](../../adr/0046-phieu-kho-va-gia-xuat-kho.md)) | Mục 7 bước 1 coi như xong ngay khi phiếu ghi sổ |
| Điều chỉnh giá trị tồn | `InventoryApi.adjustCost` chia chênh lệch thành phần còn tồn và phần đã xuất | Mục 7 bước 5 và 6 |

Còn thiếu, GĐ 3 phải thêm:

- **Nhân viên:** phiếu báo công đoạn phải ghi người làm, nhưng `hr.employee` là việc của GĐ 4 (Q-2).
- **Thông số hoạch định của mặt hàng** (tự làm hay mua, thời gian chờ, tồn an toàn, bội số lô): `md.item` chưa có (Q-6).
- **Chiều "lệnh sản xuất" trên sổ cái:** `acc.journal_line` hiện chỉ có đối tượng khách hàng, nhà cung cấp và đơn vị (Q-9).

## 4. Định mức và kế hoạch (`mfg`)

Mục 5: bảng `bom, bom_line, routing, routing_op, work_center, mrp_run, production_order, operation_report`.

### 4.1 Định mức

| Mã | Yêu cầu | Nguồn |
|---|---|---|
| D-1 | BOM: vật tư cho một đơn vị sản phẩm, tỷ lệ hao hụt, phiên bản, ngày hiệu lực | Mục 3, checklist |
| D-2 | BOM nhiều cấp: vật tư của BOM có thể là bán thành phẩm có BOM riêng; không được tạo vòng | Mục 3, 7 bước 4 |
| D-3 | Routing: thứ tự công đoạn, trung tâm công việc, thời gian chuẩn (giờ máy, giờ công), đơn giá khoán từng công đoạn | Mục 3, 8 |
| D-4 | Mỗi ngày một sản phẩm chỉ có một BOM và một routing hiệu lực; lệnh chép phiên bản lúc phát hành nên sửa BOM sau đó không đổi lệnh đang chạy | Mục 4.3 bước 3 |
| D-5 | Tạo và sửa trực tiếp, mọi thay đổi ghi nhật ký (mục 3: chỉ khách hàng, nhà cung cấp và liên kết cần duyệt) | Mục 3. Q-3 |

### 4.2 Kế hoạch

| Mã | Yêu cầu | Nguồn |
|---|---|---|
| H-1 | Dự báo nhu cầu theo mặt hàng và kỳ | Mục 4.3 bước 1 |
| H-2 | MPS gộp dự báo và đơn bán chưa giao thành kế hoạch sản xuất tổng; phục vụ cả MTS lẫn MTO | Mục 1, 4.1 bước 2, 4.3 bước 1 |
| H-3 | MRP: nổ BOM qua mọi cấp, trừ tồn và hàng đang về (đơn mua, lệnh đang làm), ra đề xuất mua NVL và lệnh dự kiến kèm ngày cần | Mục 4.3 bước 2 |
| H-4 | Đề xuất chuyển thành đề nghị mua hoặc lệnh sản xuất ở trạng thái nháp, sau đó đi theo luồng duyệt thường | Mục 4.2 bước 1 |
| H-5 | MRP chạy ở core-worker, không làm chậm màn hình nhập liệu | Mục 9 |

## 5. Lệnh sản xuất và xưởng (`mfg`)

| Mã | Yêu cầu | Nguồn |
|---|---|---|
| L-1 | Lệnh sản xuất: sản phẩm, số lượng, phiên bản BOM và routing, phân xưởng, ngày bắt đầu, ngày xong; là chứng từ có duyệt, nhãn `R10` | Mục 4.3 bước 3, 10.2, 12 |
| L-2 | Xuất NVL cho lệnh theo định mức bằng phiếu xuất kho lập từ lệnh; một lệnh nhiều lần xuất; sự kiện MFG-ISS | Mục 4.3 bước 4 |
| L-3 | Xuất vượt định mức phải duyệt | Mục 4.3 bước 4. Q-5 |
| L-4 | Quản đốc yêu cầu cấp NVL nhưng không xuất kho trực tiếp; thủ kho duyệt phiếu | Mục 10.2 |
| L-5 | Báo cáo công đoạn: giờ máy, giờ công, số đạt, số hỏng, người làm. Là nguồn chung của lương khoán (GĐ 4) và giá thành | Mục 4.3 bước 5, 8, cổng GĐ 4 |
| L-6 | Số đạt của một công đoạn không vượt số đạt của công đoạn trước; số nhập kho không vượt số đạt của công đoạn cuối | Suy từ mục 4.3 |
| L-7 | Nhập kho sản phẩm bằng phiếu nhập lập từ lệnh, giá tạm tính; một lệnh nhiều lần nhập; sự kiện MFG-RCV | Mục 4.3 bước 7. Q-7 |
| L-8 | Đóng lệnh: không xuất, báo hay nhập thêm được nữa; phần NVL thừa phải trả kho trước | Mục 4.3 bước 8. Q-8 |
| L-9 | Tiến độ lệnh hiện trên giao diện trong 15 giây | Mục 9.7 |

## 6. Chất lượng (`qms`)

| Mã | Yêu cầu | Nguồn |
|---|---|---|
| CL-1 | Tiêu chuẩn kiểm tra theo mặt hàng: các chỉ tiêu, ngưỡng, cỡ mẫu, áp dụng cho khâu nào | Mục 5 |
| CL-2 | Phiếu kiểm tra đầu vào (IQC) cho phiếu nhập mua | Mục 4.2 bước 4, 5 |
| CL-3 | Phiếu kiểm tra trong quá trình (IPQC) theo lệnh và công đoạn | Mục 5 |
| CL-4 | Phiếu kiểm tra thành phẩm trước khi nhập kho | Mục 4.3 bước 6 |
| CL-5 | Hàng không đạt không vào tồn, không vào sổ (đang đúng như vậy với hàng mua, [ADR 0048](../../adr/0048-hach-toan-mua-ban-hang.md)) | Mục 6 |
| CL-6 | Phiếu xử lý lỗi (NCR): mô tả, nguyên nhân, quyết định xử lý, người quyết định | Mục 5 |

## 7. Giá thành (`acc`)

| Mã | Yêu cầu | Nguồn |
|---|---|---|
| G-1 | 621 gắn thẳng vào lệnh theo phiếu xuất NVL | Mục 7 |
| G-2 | 622: lương khoán theo báo cáo công đoạn của lệnh; lương thời gian phân bổ theo giờ công | Mục 7. Q-11 |
| G-3 | 627 tập hợp theo phân xưởng, phân bổ theo tiêu thức chọn riêng cho từng phân xưởng: giờ máy, giờ công hoặc chi phí NVL | Mục 7 |
| G-4 | Giá thành đơn vị = (dở dang đầu + 621 + 622 + 627 − dở dang cuối − phế liệu thu hồi) / số đạt nhập kho | Mục 7 |
| G-5 | Dở dang cuối kỳ mặc định theo NVL trực tiếp, có thể chọn sản lượng tương đương | Mục 7. Q-12 |
| G-6 | Tính theo cấp BOM từ dưới lên: bán thành phẩm trước, sản phẩm sau | Mục 7 bước 4 |
| G-7 | Điều chỉnh giá nhập kho từ tạm tính sang thực tế, phần đã bán vào 632 | Mục 6, 7 bước 5–6 |
| G-8 | Chạy lại được nhiều lần cho cùng kỳ, chỉ sinh bút toán ở lần chốt | Mục 7 |
| G-9 | Đối chiếu 152, 154, 155 với sổ kho rồi mới khóa kỳ; kỳ còn 621, 622, 627 chưa kết chuyển thì không khóa được | Mục 7 bước 7; việc để lại của [ADR 0042](../../adr/0042-ket-chuyen-xac-dinh-ket-qua-acc-close.md) |
| G-10 | Giá thành là thông tin nhạy cảm như giá vốn | Mục 10.1 |

Sự kiện (mục 6). Hai dòng cuối chưa có trong đặc tả, chờ Q-8:

| Mã | Nghiệp vụ | Nợ | Có |
|---|---|---|---|
| MFG-ISS | Xuất NVL cho lệnh | 621 | 152 (154 khi xuất bán thành phẩm) |
| MFG-RCV | Nhập kho sản phẩm, giá tạm tính | 155 (154 với bán thành phẩm) | 154 |
| MFG-CLOSE | Kết chuyển chi phí của kỳ | 154 | 621, 622, 627 |
| MFG-CLOSE | Chênh lệch giá thực tế so với tạm tính | 155, 632 | 154 (ngược lại khi giảm) |
| MFG-RET (mới) | NVL thừa trả lại kho | 152 | 621 |
| MFG-SCR (mới) | Phế liệu thu hồi nhập kho | 152 | 154 |

## 8. Yêu cầu chung và việc chuyển từ GĐ trước

| Mã | Yêu cầu | Nguồn |
|---|---|---|
| C-1 | `manufacturing`, `quality` không ghi sổ cái và không gọi `AccountingApi`; bút toán qua sự kiện và quy tắc, quy tắc mặc định nạp khi khởi tạo tenant | ADR 0003, 0033 |
| C-2 | Tồn chỉ đổi qua phiếu kho; `manufacturing` là nguồn của phiếu qua cổng `StockMoveSource` | ADR 0046 |
| C-3 | Chứng từ liên quan tiền, hàng, sổ sách: người khác người lập duyệt | Mục 10, ADR 0022 |
| C-4 | Số lượng scale 4, tiền VND scale 0, làm tròn qua `Amounts`; phân bổ phải hết, phần lẻ dồn vào dòng cuối | ADR 0015 |
| C-5 | Đã ghi sổ thì chỉ đảo | Nguyên tắc 5 |

Việc phải sửa ở phần đã có:

- **Cổng `StockMoveSource` hiện cho mỗi loại chứng từ nguồn đúng một loại phiếu.** Lệnh sản xuất cần ít nhất hai (xuất NVL, nhập sản phẩm), nên khóa của cổng phải đổi thành (loại nguồn, loại phiếu).
- **`SalesApi`, `PurchasingApi`, `HrApi` đang rỗng.** GĐ 3 cần: đơn bán chưa giao, đơn mua chưa nhận, tạo đề nghị mua từ MRP, tra nhân viên.
- **Đối chiếu tồn – sổ cái** đang coi toàn bộ 154 là bán thành phẩm trong kho; phải cộng dở dang của lệnh.
- **Chênh lệch giá hóa đơn mua của NVL đã xuất** hiện vào thẳng 632 (ADR 0048), kể cả khi NVL đó đã vào sản xuất (Q-14).
- **Bộ nhớ của core-api và core-worker** đã dùng gần hết giới hạn 512/448 MiB của compose dev; có thể phải nâng khi thêm MRP và giá thành.

## 9. Điểm cần chốt

**Ngày 2026-12-23 người dùng chốt cả 24 điểm theo cột "Đề xuất".** Bốn điểm ảnh hưởng nhiều nhất tới khối lượng và cách dùng: **Q-1, Q-10, Q-11, Q-21**.

### 9.1 Người và phạm vi

| Mã | Điểm | Các hướng | Đề xuất |
|---|---|---|---|
| Q-1 | **Công nhân xưởng đăng nhập thế nào** (điểm chưa chốt của `.claude/CLAUDE.md`) | (a) Mỗi công nhân một tài khoản Keycloak. (b) Tài khoản chung của trạm máy cộng mã thẻ hoặc PIN. (c) Công nhân không đăng nhập: tổ trưởng hoặc quản đốc lập phiếu báo công đoạn và chọn tên người làm | **ADR. (c)** ở GĐ 3. Biết đúng ai làm mà không phải tạo hàng trăm tài khoản. (b) làm cùng ứng dụng xưởng ở GĐ 5 |
| Q-2 | **Danh sách nhân viên khi chưa có GĐ 4** | (a) Làm sớm phần tối thiểu của `hr.employee`: mã, tên, bộ phận, trạng thái. (b) Bảng công nhân riêng ở `mfg`, GĐ 4 phải gộp lại. (c) Gõ tên tự do | **ADR cùng Q-1. (a)**: mỗi loại dữ liệu một chủ. `manufacturing` đọc `HrApi`; GĐ 4 lấy sản lượng khoán bằng cổng do `hr` khai và `manufacturing` cài, để không thành vòng phụ thuộc |
| Q-21 | **Giao diện** | (a) GĐ 3 chỉ có API như GĐ 1 và 2. (b) Làm màn hình cùng lúc | **(a)**. Lưu ý: `mep-web` vẫn chưa có màn hình nghiệp vụ nào, nên trước khi bán cần một đợt riêng cho giao diện |
| Q-22 | **Các phần ngoài phạm vi ở mục 2** | Làm hay để sau | Để sau. Doanh nghiệp thuê gia công ngoài tạm dùng hóa đơn dịch vụ (PUR-SVC) |

### 9.2 Định mức, kế hoạch, lệnh

| Mã | Điểm | Các hướng | Đề xuất |
|---|---|---|---|
| Q-3 | **BOM và routing có cần duyệt không** | (a) Theo mục 3: không duyệt. (b) Người khác duyệt mỗi phiên bản | **(a)**, thêm một bước "đưa vào dùng": phiên bản đã dùng thì khóa, muốn đổi phải tạo phiên bản mới. Lệnh sản xuất vẫn có người duyệt |
| Q-4 | **MPS và MRP chạy ở đâu, khi nào** | (a) Người dùng bấm chạy, worker xử lý qua hàng đợi outbox có sẵn. (b) Job hằng đêm, phải mở cổng job cho module nghiệp vụ (điểm chưa chốt) | **ADR. (a)**: không cần hạ tầng mới. Mỗi lần chạy tính lại toàn bộ và thay đề xuất cũ. Điểm chưa chốt về job vẫn để mở |
| Q-5 | **Xuất vượt định mức duyệt thế nào** | (a) Chính phiếu xuất đi luồng duyệt riêng khi vượt. (b) Chứng từ xin vượt riêng | **ADR. (a)**, giống đơn bán vượt hạn mức. Luồng mẫu: Giám đốc rồi Thủ kho, doanh nghiệp sửa được. Tỷ lệ cho phép mặc định 0% |
| Q-6 | **Thông số hoạch định và cách tính của MRP** | Đặt ở `md.item` hay bảng riêng của `mfg`; có tính năng lực máy không | Bảng `mfg.item_planning`. Lùi ngày theo thời gian chờ, **không** tính năng lực máy (APS ở GĐ 5). Kế hoạch theo ngày, dự báo theo tháng. Nhu cầu tháng lấy số lớn hơn giữa dự báo và đơn bán |
| Q-7 | **Giá tạm tính khi nhập kho sản phẩm** **[CM]** | (a) Kế toán nhập giá kế hoạch theo mặt hàng, có ngày hiệu lực. (b) Hệ thống tính: NVL theo định mức nhân giá tồn hiện tại, cộng khoán công đoạn | **(a) nếu có, không có thì (b)**. (b) thiếu phần sản xuất chung nên giá tạm hơi thấp, cuối tháng điều chỉnh đủ |
| Q-8 | **NVL thừa và phế liệu** **[CM]** | Mục 7 có trừ phế liệu thu hồi nhưng mục 6 không có sự kiện nào cho nó, cũng không có cho NVL trả kho | **ADR, sửa đặc tả mục 6.** Thêm MFG-RET (theo giá xuất bình quân của chính lệnh) và MFG-SCR (theo giá ước tính người lập nhập) |
| Q-16 | **Giữ NVL cho lệnh** | (a) Lệnh được duyệt thì giữ NVL, có bao nhiêu giữ bấy nhiêu, như đơn bán. (b) Không giữ | **(a)**: tránh hai lệnh cùng tính trên một lượng tồn |
| Q-17 | **Phiếu báo công đoạn** **[CM]** | Mỗi công đoạn một phiếu, hay mỗi ca của phân xưởng một phiếu nhiều dòng; `R5` hay `R10` | Một phiếu mỗi phân xưởng, ngày, ca, nhiều dòng; người khác duyệt; sai thì lập phiếu đảo. `R10`, vì số liệu dùng để tính lương và giá thành (mục 12 xếp "báo cáo tiến độ xưởng" vào `R5`) |

### 9.3 Giá thành

| Mã | Điểm | Các hướng | Đề xuất |
|---|---|---|---|
| Q-9 | **Theo dõi chi phí theo lệnh ở đâu** | (a) Thêm chiều "lệnh sản xuất" vào dòng sổ cái cho 154, 621, 622, 627. (b) Sổ chi phí riêng của giá thành, đối chiếu với sổ cái | **ADR. (a)**: dở dang của từng lệnh chính là số dư 154 của lệnh đó, không có hai con số để lệch nhau |
| Q-10 | **Giá thành là job nhiều bước hay chứng từ chạy tháng** | Mục 7 nói bảy job chạy lại được. Khấu hao, thuế, ngoại tệ, kết chuyển ở GĐ 1 đều đã làm thành chứng từ chạy tháng: hệ thống tính, người khác duyệt, duyệt thì ghi sổ | **ADR, lệch cách làm của mục 7.** Một chứng từ giá thành mỗi tháng, tính cả bảy bước đúng thứ tự trong một lần. Bản nháp tính lại bao nhiêu lần cũng được; bút toán chỉ sinh khi duyệt |
| Q-11 | **622 khi chưa có bảng lương** **[CM]** | (a) Kế toán ghi tổng 622 của phân xưởng bằng phiếu kế toán (Nợ 622 / Có 334), hệ thống chia cho các lệnh. (b) Tự tính 622 = số đạt × đơn giá khoán. (c) Chờ GĐ 4 | **(a)**. Chia theo tiền khoán hoặc giờ công, chọn cho từng phân xưởng. Tổng luôn bằng sổ cái. GĐ 4 chỉ thay phiếu kế toán bằng HR-PAY, cách chia giữ nguyên |
| Q-12 | **Đánh giá dở dang cuối kỳ** **[CM]** | (a) NVL chia theo tỷ lệ số sản phẩm dở dang trên tổng số làm. (b) NVL đã xuất trừ định mức của số đã nhập kho. (c) Sản lượng tương đương | **(a) mặc định**, làm cả (c). Số dở dang lấy từ báo công đoạn; kế toán được sửa theo kiểm kê thực tế, kèm lý do. Lệnh đã đóng thì dở dang bằng 0 |
| Q-13 | **Chi phí vượt mức bình thường** **[CM]** | VAS 02 không cho tính vào giá thành phần NVL, nhân công vượt mức bình thường và chi phí chung cố định do chạy dưới công suất; đặc tả không nhắc | Kế toán nhập phần loại ra cho từng lệnh hoặc phân xưởng, kèm lý do; phần đó vào 632. Hệ thống không tự suy đoán. Phân xưởng có 627 mà cả tháng không có lệnh nào cũng xử lý bằng cách này |
| Q-14 | **Chênh lệch giá của hàng đã xuất** **[CM]** | Bán thành phẩm đã dùng cho lệnh cấp trên; thành phẩm đã bán; NVL có hóa đơn về sau khi đã xuất cho lệnh | Bán thành phẩm: phần đã dùng đi vào lệnh cấp trên. Thành phẩm: phần đã bán vào 632. NVL: **giữ như GĐ 2, vào 632**; ghi rõ là giới hạn, vì lệnh có thể đã chốt |
| Q-15 | **Hàng xuất sang tháng sau trước khi chốt giá thành tháng này** | (a) Chia chênh lệch theo tồn cuối tháng tính giá. (b) Chia theo tồn lúc duyệt, như `adjustCost` hiện nay | **ADR. (a)**: giá vốn đúng tháng. Phải mở rộng `adjustCost` |
| Q-18 | **`accounting` gọi `InventoryApi.adjustCost`** | Quy tắc module 3 cấm kế toán gọi ngược để sửa dữ liệu nghiệp vụ, nhưng mục 7 bước 5 buộc giá thành sửa giá trị tồn. (a) Cho phép đúng một hàm này. (b) Phát sự kiện để kho tự sửa, sổ kho và sổ cái lệch nhau một lúc | **ADR. (a)**, cùng transaction. `accounting` cũng cần đọc `ManufacturingApi` (lệnh, sản lượng, giờ, cấp BOM), chỉ đọc |
| Q-19 | **Bán thành phẩm nằm ở 154 hay 155** **[CM]** | Hiện nhập kho vào 154 (GĐ 2); danh mục TT99 đặt tên 155 là "Sản phẩm" | Giữ 154 theo mục 7. Doanh nghiệp đổi được bằng quy tắc hạch toán, nhưng khi đó đối chiếu 154 và 155 sẽ lệch. Cần kế toán đối chiếu TT99 |

### 9.4 Chất lượng và đầu kỳ

| Mã | Điểm | Các hướng | Đề xuất |
|---|---|---|---|
| Q-20 | **Kiểm tra chất lượng chặn nhập kho tới đâu** | (a) Mặt hàng có tiêu chuẩn cho khâu đó thì phiếu nhập phải có phiếu kiểm tra đã kết luận; mặt hàng không có thì như hiện nay. (b) Chỉ ghi nhận, không chặn | **ADR. (a)**. Kho khai cổng, `quality` cài. Kiểm tra trong quá trình chỉ ghi nhận. NCR ghi quyết định, không tự sinh phiếu kho hay bút toán |
| Q-23 | **Vai trò mẫu cho chất lượng** | Mục 10.2 không có | Thêm vai trò "Nhân viên chất lượng"; sửa đặc tả mục 10.2 |
| Q-24 | **Lệnh đang làm đầu kỳ** | Tổng chi phí dở dang phải bằng số dư 154 (mục 11.1), nhưng 154 còn chứa bán thành phẩm trong kho | Thêm phần thứ năm vào chứng từ số dư đầu kỳ ([ADR 0045](../../adr/0045-so-du-dau-ky.md)): dở dang theo lệnh cộng bán thành phẩm tồn kho phải bằng số dư 154 |

**Lưu ý về ví dụ của cổng.** Với cách (a) của Q-12, ví dụ của mục 7 không ra số sản phẩm dở dang nguyên: 60 triệu × q / (500 + q) = 5 triệu cho q ≈ 45,45 ghế. Vì vậy bộ số liệu cổng sẽ có hai lệnh: lệnh theo đúng ví dụ, với dở dang 5 triệu do kế toán nhập từ kiểm kê; và một lệnh có số tròn để kiểm công thức tự tính.

## 10. Quyền dự kiến

Danh sách chốt trong thiết kế; mã theo `<module>.<chức năng>:<hành động>` (ADR 0020):

- `manufacturing.bom`, `manufacturing.routing`, `manufacturing.plan` (dự báo, MPS, MRP), `manufacturing.order`, `manufacturing.operation-report`.
- `quality.inspection-plan`, `quality.inspection`, `quality.ncr`; `hr.employee:read|create|update`.
- `accounting.costing:read|create|approve`: xem giá thành là quyền nhạy cảm (G-10). Giá kế hoạch (Q-7) cũng vậy.
- Quản đốc lập phiếu xuất NVL (`inventory.stock-move:create`) nhưng không giữ `:approve` (L-4).
- Mục 10.3 không có cặp tách nhiệm nào cho sản xuất, nên không thêm.

## 11. Dự kiến ADR và thứ tự làm

| ADR | Điểm |
|---|---|
| 0051 Lệnh sản xuất và phiếu kho của lệnh | Q-5, Q-8, Q-16 |
| 0052 Giá thành theo lệnh | Q-9, Q-10, Q-12 đến Q-15, Q-18 |
| 0053 MPS và MRP chạy theo yêu cầu qua outbox | Q-4, Q-6 |
| 0054 Người làm ở xưởng và danh sách nhân viên tối thiểu | Q-1, Q-2, Q-17 |
| 0055 Kiểm tra chất lượng chặn nhập kho | Q-20 |
| Không cần ADR | Q-3, Q-7, Q-11, Q-19, Q-21 đến Q-24 |

Thứ tự gợi ý để thiết kế chia lát:

1. Nền: `hr.employee` tối thiểu, trung tâm công việc, BOM, routing và mẫu nhập của chúng; đổi khóa cổng phiếu kho; chiều lệnh trên sổ cái.
2. Lệnh sản xuất, xuất NVL, trả NVL, nhập sản phẩm (MFG-ISS, MFG-RET, MFG-RCV, MFG-SCR).
3. Báo cáo công đoạn.
4. Giá thành, MFG-CLOSE, điều kiện khóa kỳ, đối chiếu 154.
5. Dự báo, MPS, MRP.
6. Chất lượng.
7. Lệnh đang làm đầu kỳ và test cổng.

Giá thành đứng trước MRP và chất lượng vì cổng GĐ 3 nằm ở giá thành, và hai phần kia không làm đổi cách tính.
