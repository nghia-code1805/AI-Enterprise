# GĐ 5 · Bản thiết kế: Chấm công từ lượt quẹt thẻ (lát 3)

- **Trạng thái:** Đã duyệt (2026-12-25): người dùng duyệt cả 16 quyết định `TK-31`…`TK-46` ở mục 9.
- **Đầu vào:** [bản yêu cầu](yeu-cau.md) (CG-1…CG-5, Q-12, Q-13, Q-14), [ADR 0062](../../adr/0062-cham-cong-tu-luot-quet-the.md), bảng công của [GĐ 4](../gd4/thiet-ke.md) mục 4. Số liệu tính tay ở [data/README.md](data/README.md) mục 9.
- **[CM]** là điểm cần nhân sự hoặc người am hiểu luật lao động đối chiếu.

## 1. Phạm vi

| Có | Không |
|---|---|
| Máy chấm công, thẻ của nhân viên, phân ca | Bộ đọc riêng của từng hãng máy |
| Nhận lượt quẹt từ tệp và từ máy đẩy qua gateway | Vân tay, khuôn mặt, ảnh chụp lúc quẹt |
| Suy ra công, điền vào bảng công nháp | Tự trình, tự duyệt bảng công |
| Nêu đi muộn, về sớm, thiếu lượt, ở lại quá ca | Trừ giờ ra ngoài giữa ca; phạt đi muộn |
| Bổ sung và loại lượt quẹt có lý do | Nhân viên tự giải trình trên điện thoại |

Chỉ `hr`, `platform` (quyền, cặp tách nhiệm, số dòng tối đa của mẫu nhập) và gateway đổi. Không thêm phụ thuộc module, không bút toán, không sự kiện mới. Bảng công, bảng lương giữ nguyên cách duyệt và cách tính.

## 2. Dữ liệu

| Bảng | Nội dung |
|---|---|
| `hr.time_clock` | Máy: mã, tên, nơi đặt, trạng thái, mã băm khóa, lần gửi gần nhất, số lượt bị từ chối gần nhất |
| `hr.time_card` | Thẻ: mã thẻ, nhân viên, từ ngày, đến ngày. Một mã thẻ một ngày chỉ thuộc một người; một người được có nhiều thẻ |
| `hr.shift_assignment` | Phân ca: nhân viên, ca, từ ngày, đến ngày. Một người một ngày tối đa một dòng |
| `hr.time_punch` | Lượt quẹt: nguồn (`DEVICE`, `FILE`, `MANUAL`), máy, mã thẻ, giờ; lượt nhập tay ghi thẳng nhân viên và lý do. Ba cột loại bỏ: ai, lúc nào, lý do |
| `hr.punch_setting` | Một dòng mỗi doanh nghiệp, bốn số ở mục 4.4 |

- `hr.shift` thêm cột `break_start` (giờ bắt đầu nghỉ giữa ca), không bắt buộc.
- Lượt của máy và của tệp trùng (máy, mã thẻ, giờ tới giây) thì bỏ qua, không báo lỗi.
- Mã thẻ là chữ, giữ số 0 ở đầu.
- `hr.time_punch` chỉ thêm. Ứng dụng chỉ được sửa ba cột loại bỏ, và chỉ một lần.
- Lượt của mã thẻ chưa gán vẫn được lưu. Gán thẻ sau thì lượt cũ tính được ngay.
- `mep_readonly` không đọc được `hr.time_punch` và `hr.time_card`, như dữ liệu cá nhân khác (ADR 0056).

## 3. Nhận lượt quẹt

### 3.1 Từ tệp

Mẫu nhập `TIME_PUNCH`: mã máy, mã thẻ, ngày (`yyyy-mm-dd`), giờ (`HH:mm` hoặc `HH:mm:ss`). Dùng khung nhập có sẵn: đọc thử, báo lỗi theo dòng, ghi một lần.

Khung nhập hiện giới hạn 2.000 dòng mỗi tệp. Một xưởng 200 người quẹt bốn lượt mỗi ngày có khoảng 20.000 dòng một tháng, nên riêng mẫu này nhận tới 20.000 dòng; các mẫu khác giữ 2.000.

Hai tệp chồng ngày nhau nạp được, dòng đã có thì bỏ qua và được đếm.

Thêm hai mẫu `TIME_CARD` và `SHIFT_ASSIGNMENT`.

### 3.2 Từ máy, qua gateway

`POST /api/timeclock/punches` ở **gateway**, header `X-Device-Key`:

```json
{"punches": [{"cardNo": "0001", "punchedAt": "2027-01-04T07:55:00+07:00"}]}
```

1. Gateway kiểm dạng: tối đa 1.000 lượt và 256 KiB (quá cỡ là 413); trường lạ, mã thẻ gửi dạng số, giờ không có múi giờ là 400. Khóa sai dạng là 401, không hỏi lõi.
2. Gateway băm khóa, gọi `POST /api/integration/time-punches` của lõi bằng token dịch vụ sẵn có.
3. Lõi gọi hàm `hr.accept_time_punches`: tra máy đang dùng theo mã băm, ghi các lượt vào đúng doanh nghiệp, trả số đếm.
4. Máy nhận `{accepted, duplicates, rejected}` chỉ sau khi lõi đã ghi xong. Lõi không trả lời thì máy nhận 503 kèm `Retry-After` và gửi lại.
5. Khóa không ứng với máy đang dùng nào thì lõi trả `422 MEP-HR-TIME-CLOCK-KEY-INVALID`, gateway đổi thành 401. Lõi không trả 401 ở đây, vì gateway sẽ hiểu là token của chính nó hỏng.

Gửi danh sách rỗng là cách thử khóa lúc lắp máy.

Lượt có mã thẻ sai dạng, giờ ở tương lai quá 10 phút hoặc cũ hơn 366 ngày bị từ chối riêng từng lượt, các lượt khác vẫn nhận. Danh sách máy hiện lần gửi gần nhất, tổng số lượt bị từ chối và lần từ chối gần nhất, vì thường là máy sai giờ.

Gateway không lưu lượt quẹt, không ghi mã thẻ hay khóa vào log. Đường này phải mở ra ngoài cho máy ở xưởng; tài liệu triển khai ghi rõ chỉ mở đúng đường này, kèm giới hạn tốc độ ở load balancer.

### 3.3 Khóa của máy

`PUT /api/time-clocks/{id}/key` sinh khóa mới (32 byte ngẫu nhiên), trả khóa **một lần**; khóa cũ hết tác dụng ngay. Dùng `PUT` vì phản hồi của `POST` nằm lại 24 giờ trong bảng chống gửi trùng. Lõi chỉ giữ SHA-256, nhật ký thay đổi ghi `***`.

### 3.4 Bổ sung và loại lượt

- `POST /api/time-punches`: nhân viên, giờ, lý do 10–500 ký tự. Người đó phải có thẻ hiệu lực ngày ấy.
- `POST /api/time-punches/{id}/void`: loại một lượt, kèm lý do.
- Bị từ chối khi ngày đó đã nằm trên bảng công đã duyệt (`409 MEP-HR-TIME-PUNCH-CLOSED`): đảo bảng công trước.
- **Người đã bổ sung hoặc loại lượt của một ngày trong bảng công thì không duyệt được bảng công đó.** Họ đã sửa số liệu của nó, dù không chạm vào chứng từ. Xét cả tháng của mọi nhân viên có dòng trên bảng công, vì loại một lượt có thể làm mất cả dòng; không có ngoại lệ của Giám đốc.

## 4. Suy ra công

Phép tính thuần Java `PunchCalculator`, đối chiếu với mục 9 của số liệu. Chỉ xét người **có thẻ hiệu lực** ngày đó; người không có thẻ (quản lý, bán hàng) thì bảng công của họ không bị đụng tới.

### 4.1 Lượt nào thuộc ngày nào

Mỗi ngày có một ca: ca được phân, không có thì ca mặc định. Ngày nghỉ cũng có ca, để biết lượt quẹt thuộc ngày nào.

Ranh giới giữa hai ngày là **điểm giữa** giờ ra của ca hôm trước và giờ vào của ca hôm sau. Ca hành chính 08:00–17:00 thì ranh giới là 00:30; ca đêm 22:00–06:00 thì là 14:00. Công của ca đêm ghi vào ngày bắt đầu ca.

### 4.2 Từ lượt ra giờ

1. Các lượt cách lượt giữ lại trước đó dưới 5 phút coi là quẹt lặp, bỏ.
2. Giờ vào là lượt đầu, giờ ra là lượt cuối. Lượt ở giữa chỉ để xem. Quẹt lặp lúc ra (16:58 rồi 17:01) thì giờ ra là lượt sau cùng. Giây không tính.
3. **Đi muộn, về sớm** trong mức bỏ qua thì coi như đúng giờ. Vượt mức thì tính cả phần muộn, làm tròn lên theo bước.
4. **Giờ thường** là giờ có mặt trong ca trừ nghỉ giữa ca, tối đa giờ chuẩn của ca. Ca dài hơn giờ chuẩn (ca 12 giờ) thì phần dư là giờ ngoài chuẩn.
5. **Giờ đêm** là phần giờ thường nằm trong 22:00–06:00, không quá số giờ đêm khai ở ca.
6. **Giờ ngoài chuẩn** gồm phần dư của ca và phần ở lại sau ca, làm tròn xuống theo bước, chia ngày và đêm theo đồng hồ. Dưới mức tối thiểu thì không nêu. Đến sớm trước ca không tính.
7. **Có đơn nghỉ một phần ngày** thì giờ thường tối đa bằng phần ngày còn lại; đủ phần đó thì không báo đi muộn, về sớm. Đơn không ghi nghỉ đầu hay cuối ca, nên mức bỏ qua và làm tròn áp vào **số phút còn thiếu** so với phần phải làm. Làm nhiều hơn phần đó thì phần dư là giờ ngoài chuẩn.
8. **Ngày nghỉ hằng tuần, ngày lễ:** mọi giờ có mặt trừ nghỉ giữa ca là giờ ngoài chuẩn, không áp mức bỏ qua.

Ca có nghỉ giữa ca mà chưa khai `break_start` thì không tính được, báo ngay ở đầu kết quả. Nếu không biết giờ nghỉ, người về lúc 12:00 sẽ bị trừ oan một giờ.

### 4.3 Điều cần người xem

| Loại | Khi nào | Bảng công |
|---|---|---|
| `NO_SHIFT` | Có lượt nhưng chưa phân ca và doanh nghiệp không có ca mặc định | Để trống |
| `SHIFT_INCOMPLETE` | Ca có nghỉ giữa ca mà chưa khai giờ bắt đầu nghỉ | Chưa điền được (`422`), nêu mã ca |
| `NO_PUNCH` | Ngày làm việc không có lượt, đơn nghỉ không phủ hết ngày | Để trống |
| `MISSING_PUNCH` | Chỉ có một lượt | Để trống |
| `OUTSIDE_SHIFT` | Có lượt nhưng không chạm ca | Để trống |
| `LATE`, `EARLY_LEAVE` | Quá mức bỏ qua; kèm số phút thật | Điền số đã trừ |
| `OVERSTAY` | Có giờ ngoài chuẩn ở ngày làm việc | Chỉ điền giờ thường |
| `WORKED_ON_DAY_OFF` | Có mặt ngày nghỉ, ngày lễ | Để trống giờ làm thêm |
| `PUNCH_ON_LEAVE` | Có lượt trong ngày nghỉ cả ngày theo đơn | Theo đơn |

Ngày chưa qua hết ranh giới cuối thì chưa xét.

### 4.4 Bốn số doanh nghiệp khai

`GET|PUT /api/punch-settings` (`hr.setting:read|update`):

| Trường | Mặc định | Ý nghĩa |
|---|---|---|
| `graceMinutes` | 0 | Mức bỏ qua đi muộn, về sớm |
| `roundingMinutes` | 1 | Bước làm tròn: 1, 5, 10, 15 hoặc 30 |
| `overtimeMinMinutes` | 30 | Ở lại ít hơn thì không nêu |
| `duplicateMinutes` | 5 | Hai lượt gần hơn là quẹt lặp |

Làm tròn 15 hay 30 phút theo hướng bất lợi cho người lao động có thể trái nguyên tắc trả lương theo giờ làm thực tế, nên mặc định là 1 phút **[CM]**.

## 5. Điền vào bảng công

`GET /api/timesheets/{id}/punch-review`: từng người từng ngày có ca, giờ vào, giờ ra, giờ đề xuất, các điều cần xem, và dòng đang có trên bảng công. Cần thêm quyền `hr.time-punch:read` vì có giờ vào, giờ ra. Kèm số lượt nhập tay của ngày, để người duyệt thấy.

`POST /api/timesheets/{id}/apply-punches` (`If-Match`), thân gồm `includeSubUnits` và danh sách giờ làm thêm được xác nhận:

```json
{"includeSubUnits": true,
 "overtime": [{"employeeId": "…", "workDate": "2027-01-07", "dayHours": "2.5", "nightHours": "0"}]}
```

- Tính lại mọi ngày đã qua của tháng cho người có thẻ. Ghi ca, giờ thường, giờ đêm, đơn nghỉ và ngày lễ.
- **Giờ làm thêm đang có trên dòng được giữ nguyên**, trừ ngày có trong `overtime`.
- Giờ xác nhận không được vượt số giờ lượt quẹt cho thấy (`422 MEP-HR-TIMESHEET-INVALID`). Muốn hơn thì sửa thẳng dòng bảng công, và cảnh báo bên dưới sẽ hiện.
- Ngày không chắc thì xóa giờ thường của dòng, kể cả giờ do bước "điền sẵn" ghi trước đó. Dòng không còn gì thì bỏ.
- Dòng của người không có thẻ giữ nguyên.
- Bấm lại nhiều lần cho cùng kết quả.

`GET /api/timesheets/{id}/checks` thêm hai cảnh báo cho người duyệt, không chặn:

- `PUNCH_MISMATCH`: số ngày mà giờ thường trên bảng công khác giờ suy ra từ lượt quẹt.
- `OVERTIME_NOT_PUNCHED`: số giờ làm thêm nhiều hơn lượt quẹt cho thấy.

Người có thẻ nhưng cả tháng không có lượt nào thì hiện ở `PUNCH_MISMATCH`, nên tắt máy hay quên nạp tệp không trôi qua im lặng.

## 6. API còn lại

| Đường | Việc |
|---|---|
| `/api/time-clocks` | Danh sách, tạo, sửa, ngừng dùng máy; `PUT …/{id}/key` |
| `/api/time-cards` | Gán thẻ, đóng thẻ (đặt ngày kết thúc) |
| `/api/shift-assignments` | Phân ca, sửa, xóa |
| `/api/time-punches` | Xem theo người, theo ngày, hoặc `?unmatched=true` cho thẻ chưa gán; phân trang bằng con trỏ |

Đổi thẻ hoặc phân ca của ngày đã nằm trên bảng công đã duyệt thì được, nhưng không đổi bảng công đó; `checks` của nó sẽ hiện khác.

## 7. Quyền

| Quyền mới | Nhạy cảm | Hai lớp | Vai trò mẫu nhận |
|---|---|---|---|
| `hr.time-clock:read` | | | Quản trị doanh nghiệp, nhân sự |
| `hr.time-clock:create`, `:update` | | có | Quản trị doanh nghiệp |
| `hr.time-card:read`, `:create`, `:update` | | | Nhân sự |
| `hr.shift-assignment:read`, `:create`, `:update` | | | Nhân sự, người lập bảng công ở xưởng |
| `hr.time-punch:read` | có | | Nhân sự, trưởng phòng nhân sự, người lập bảng công ở xưởng |
| `hr.time-punch:create`, `:cancel` | | | Nhân sự |

- Gán thẻ, phân ca, bổ sung và loại lượt kiểm phạm vi theo đơn vị của nhân viên.
- Cặp tách nhiệm mới `SOD-TIME-CLOCK`: `hr.time-clock:update` với `hr.timesheet:create` và `hr.timesheet:approve`. Người cầm khóa máy không làm bảng công.
- Quyền dịch vụ `integration.time-punch:write` chỉ cho client của gateway, nằm ngoài danh mục quyền của doanh nghiệp.
- Doanh nghiệp đã có phải giao tay quyền.

## 8. Chia lát và test

| Lát | Nội dung | Xong khi |
|---|---|---|
| **3a** | Máy, thẻ, phân ca, giờ nghỉ của ca, lượt quẹt, ba mẫu nhập, bổ sung và loại lượt | Tệp mẫu nạp hai lần vẫn 64 lượt |
| **3b** | Phép tính, xem lại, điền bảng công, hai cảnh báo, chặn người sửa lượt duyệt | Một tuần của năm người ra đúng mục 9 của số liệu |
| **3c** | Khóa máy, đường nhận ở gateway, hàm ghi ở lõi | Máy giả gửi lượt qua cả đường gateway – lõi bằng tiến trình thật |

Test bắt buộc ngoài đường thuận:

- Đổi từ ca chiều sang ca đêm giữa tuần; ở lại quá nửa đêm; ca đêm của ngày cuối tháng ra ở tháng sau.
- Quẹt hai lần lúc vào, không quẹt lúc ra: là thiếu lượt, không phải công 0 giờ.
- Điền sẵn cả tháng rồi điền từ lượt quẹt: ngày không có lượt không còn 8 giờ.
- Bấm điền hai lần, giữa hai lần có giờ làm thêm gõ tay: giờ đó còn nguyên.
- Khóa của doanh nghiệp A không ghi được vào doanh nghiệp B; khóa cũ sau khi đổi bị từ chối; máy ngừng dùng bị từ chối.
- Yêu cầu có trường `fingerprint` bị từ chối, và giá trị của nó không xuất hiện ở phản hồi hay log.
- Lõi tắt giữa chừng: máy nhận 503, gửi lại không trùng.
- Người bổ sung lượt duyệt bảng công: bị từ chối.

Triển khai: lõi lên trước gateway, vì gateway gọi đường mới của lõi. Không có loại sự kiện mới nên không phải dừng core-worker.

## 9. Quyết định đã duyệt

| Mã | Quyết định | Vì sao | Mục |
|---|---|---|---|
| TK-31 | Bảng phân ca riêng, không đoán ca | Đoán sai mà không ai biết; ca xoay nhập được bằng tệp | 4.1 |
| TK-32 | Ranh giới ngày là điểm giữa hai ca | Dùng được cho ca đêm và ở lại muộn mà không phải khai thêm | 4.1 |
| TK-33 | Chỉ xét lượt đầu và lượt cuối; không trừ giờ ra ngoài giữa ca | Máy không phân biệt chắc chắn vào hay ra | 4.2 |
| TK-34 | Thêm giờ bắt đầu nghỉ giữa ca; ca chưa khai thì không tính | Thiếu nó thì về giữa buổi bị trừ oan | 4.2 |
| TK-35 | Bốn số khai; mặc định không bỏ qua, bước 1 phút **[CM]** | An toàn nhất về luật; doanh nghiệp tự nới | 4.4 |
| TK-36 | Người không có thẻ thì không đụng tới | Quản lý thường không chấm công | 4 |
| TK-37 | Quên quẹt thì bổ sung lượt, không sửa kết quả | Tính lại không mất chỗ đã sửa; người duyệt thấy lượt nhập tay | 3.4 |
| TK-38 | Người bổ sung, loại lượt không duyệt được bảng công của ngày đó | Họ đã tác động tới số giờ được trả tiền | 3.4 |
| TK-39 | Giờ làm thêm phải xác nhận từng ngày, không vượt lượt quẹt | Đúng Q-12; muốn hơn thì phải gõ tay và bị nêu tên | 5 |
| TK-40 | Lệch giữa bảng công và lượt quẹt chỉ cảnh báo | Có việc ngoài xưởng, đi công tác; người duyệt quyết | 5 |
| TK-41 | Mẫu `TIME_PUNCH` nhận 20.000 dòng mỗi tệp | 2.000 dòng chỉ đủ hai ngày rưỡi của xưởng 200 người | 3.1 |
| TK-42 | Gateway chuyển tiếp ngay, không lưu | Không thêm một kho dữ liệu cá nhân | 3.2 |
| TK-43 | Mỗi máy một khóa, hiện một lần, do quản trị doanh nghiệp cấp | Người lập bảng công không giả được máy | 3.3, 7 |
| TK-44 | Cặp tách nhiệm `SOD-TIME-CLOCK`, **thêm vào đặc tả mục 10.3** | Như trên, và chặn cả khi giao vai trò tùy ý | 7 |
| TK-45 | Chỉ nhận mã thẻ và giờ; trường lạ thì từ chối cả yêu cầu | Lỡ nhận dữ liệu sinh trắc là phát sinh nghĩa vụ theo Điều 31 | 3.2 |
| TK-46 | Xóa lượt quẹt sau 24 tháng **[CM]**; việc xóa làm ở lát 4 | Luật buộc không giữ quá mức cần; bảng công đã giữ số giờ | ADR 0062 |
