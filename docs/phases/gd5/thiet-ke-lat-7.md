# GĐ 5 · Bản thiết kế: API trạm xưởng (lát 7)

- **Trạng thái:** Đã duyệt (2026-12-26): người dùng duyệt cả 18 quyết định `TK-97`…`TK-114` ở mục 10. TK-101, TK-105, TK-106, TK-107 nên hỏi lại người phụ trách xưởng.
- **Đầu vào:** [bản yêu cầu](yeu-cau.md) (XU-1…XU-4, Q-2, Q-23), [ADR 0066](../../adr/0066-nhan-dien-cong-nhan-o-tram.md). Số liệu tính tay ở [data/README.md](data/README.md) mục 13.
- **[CM]** là điểm cần người phụ trách xưởng đối chiếu.

## 1. Phạm vi

| Có | Không |
|---|---|
| Khai trạm, cấp và đổi PIN, phiên của công nhân | Màn hình trạm (sau GĐ 5) |
| Việc đang chờ của trung tâm, theo lịch xưởng | Ghi việc khi mất mạng |
| Bắt đầu, kết thúc, số đạt, số hỏng, dừng máy | Thu số đếm tự động từ máy |
| Gom thành phiếu báo công đoạn nháp; đối chiếu phiếu với số ở trạm | Hiện tiền khoán ở trạm |

Không bút toán, không chứng từ mới. Cách duyệt phiếu báo, tính tiền khoán và giá thành giữ nguyên.

## 2. Dữ liệu

| Bảng | Nội dung |
|---|---|
| `hr.employee_pin` | Mỗi nhân viên một dòng: mã băm, phải đổi hay chưa, số lần sai liên tiếp, khóa tới lúc nào |
| `mfg.station` | Mã, tên, trung tâm công việc, tài khoản, trạng thái |
| `mfg.station_session` | Phiên: trạm, nhân viên, lúc mở, lúc bấm gần nhất, lúc đóng |
| `mfg.station_entry` | Dòng việc: trạm, nhân viên, công đoạn, máy, lúc bắt đầu, lúc kết thúc, số đạt, số hỏng; ngày và ca; số công nhân đã bấm khi bị sửa; phiếu báo đã gom vào |

`mep_readonly` không đọc được `hr.employee_pin`. Nhật ký thay đổi ghi `***` cho mã băm.

## 3. Trạm (XU-1)

`GET|POST /api/stations`, `GET|PUT /api/stations/{id}`.

- Một trạm thuộc một trung tâm đang dùng và **đã khai năng lực**: ca của dòng việc lấy từ đó.
- Một tài khoản gắn với tối đa một trạm. Tài khoản phải có hồ sơ đang hoạt động.
- Mã không đổi, không xóa. Ngừng dùng thì phiên đang mở đóng ngay.
- Mọi đường `/api/station/…` tìm trạm theo tài khoản đang đăng nhập. Tài khoản không gắn trạm nào thì bị từ chối, kể cả khi có quyền.

## 4. PIN và phiên (XU-1)

**Cấp PIN:** `PUT /api/employees/{id}/pin` sinh sáu số ngẫu nhiên và trả một lần. Cấp lại thì PIN cũ hết tác dụng và khóa được mở. `DELETE` thu hồi.

**Nhận diện:** `PUT /api/station/sessions/{id phiên do trạm sinh}` với mã thẻ và PIN.

| Tình huống | Kết quả |
|---|---|
| Thẻ còn hiệu lực, nhân viên đang làm việc, PIN đúng | Mở phiên; phiên trước của trạm đóng |
| PIN đúng nhưng còn là PIN được cấp | Mở phiên, chỉ đổi PIN được |
| Sai thẻ, sai PIN, chưa có PIN, đang khóa | `422 MEP-MFG-STATION-SIGN-IN-FAILED`, cùng một câu |

- Năm lần sai liên tiếp: khóa 15 phút. Đúng một lần thì số đếm về 0.
- Đổi PIN: `PUT /api/station/sessions/{id}/pin`, phải nhập lại PIN đang dùng (sai cũng tính vào năm lần khóa), để người khác không chiếm được PIN từ một phiên bỏ quên. Không nhận PIN sáu số giống nhau, dãy tăng hoặc giảm liền, hay trùng PIN được cấp.
- Phiên hết sau ba phút không bấm, hoặc `DELETE /api/station/sessions/{id}`.
- Dùng cùng thẻ với máy chấm công (`hr.time_card`). Nhận diện ở trạm **không** tính là chấm công.

## 5. Việc đang chờ (XU-2)

`GET /api/station/operations`: công đoạn còn việc của trung tâm, trên lệnh đã duyệt chưa đóng.

- Có trong lịch xưởng thì theo giờ bắt đầu của lịch; phần còn lại đứng sau, theo hạn của lệnh.
- Mỗi dòng: số lệnh, mặt hàng, tên công đoạn, số còn phải làm, giờ và máy theo lịch, ai đang làm. Không có tiền khoán.
- Số còn phải làm trừ cả số đã bấm ở trạm mà phiếu chưa duyệt.
- `GET /api/station/machines`: máy của trung tâm và máy nào đang dừng.

## 6. Ghi việc (XU-3)

| Đường | Việc |
|---|---|
| `GET /api/station/sessions/{id}/entries` | Việc đang mở và việc 24 giờ qua của chính mình ở trạm này; không gia hạn phiên |
| `POST /api/station/sessions/{id}/entries` | Bắt đầu: công đoạn, máy |
| `POST /api/station/sessions/{id}/entries/{dòng}/finish` | Kết thúc: số đạt, số hỏng |
| `PUT /api/station/sessions/{id}/entries/{dòng}` | Sửa số của chính mình trước khi gom |
| `POST /api/station/sessions/{id}/machine-stops`, `…/{máy}/resume` | Dừng máy kèm lý do; máy chạy lại |

- Giờ lấy theo máy chủ, bỏ phần giây.
- Mỗi người tối đa một việc đang mở. **[CM]** Bắt đầu việc khác thì phải kết thúc việc cũ trước.
- Trung tâm có khai máy thì phải chọn máy. Nhiều người cùng một máy được.
- Kết thúc với 0 đạt, 0 hỏng được phép: chỉ tính giờ.
- Số vượt mức mà phiếu báo sẽ chặn (công đoạn trước chưa đạt đủ, quá số lượng lệnh) thì vẫn ghi và trả cảnh báo. Hàng đã nằm trên bàn, từ chối cũng không làm nó biến mất.
- Máy chạy lại thì giờ mất tính theo ca của trung tâm, như gợi ý của lát 6; tổ bảo trì sửa được ở `/api/downtimes`. Ghi chú có mã trạm và mã nhân viên.
- Tài khoản trạm không có quyền ghi giờ dừng máy ở `/api/downtimes`. Cổng chỉ nhận máy thuộc trung tâm của trạm, và trạm chỉ báo chạy lại lần dừng đang mở của máy đó. Lần dừng để bảo trì thì tổ bảo trì báo chạy lại, trạm không báo được. Giờ dừng ghi tới giây.
- Công nhân không sửa được số khi việc đã gom hoặc quản đốc đã sửa; danh sách việc của họ nêu lý do quản đốc đã ghi.

**Ca của một dòng việc:** ca có giờ bắt đầu gần nhất, không muộn hơn lúc bấm cộng 60 phút. Đến sớm tối đa một giờ vẫn vào đúng ca sắp tới; làm thêm sau ca thì thuộc ca vừa xong. Ngày của dòng là ngày bắt đầu ca. Ngày nghỉ vẫn dùng các ca thường ngày.

## 7. Từ dòng việc tới phiếu báo (XU-3, XU-4)

**Xem và sửa:** `GET /api/station-entries` lọc theo phân xưởng, ngày, ca, chưa gom, chưa kết thúc. Quản đốc `PUT` sửa giờ, số lượng; `POST` bổ sung dòng khi trạm hỏng; `POST …/{id}/void` loại dòng. Cả ba cần lý do 10–500 ký tự. Số công nhân đã bấm được giữ lại.

- Giờ bỏ phần giây, không ở tương lai, mỗi dòng tối đa 24 giờ. Một người không có hai dòng chồng giờ.
- Đổi giờ thì ngày và ca tính lại; dòng sang ca khác thì rời phiếu nháp của ca cũ.
- Người đã sửa, bổ sung hoặc loại dòng việc của một ca thì không duyệt được phiếu báo của ca đó, kể cả khi người khác bấm gom. Không có ngoại lệ, như lượt quẹt thẻ ở lát 3.

**Gom:** `POST /api/operation-reports/from-station` với phân xưởng, ngày, ca.

1. Còn dòng chưa kết thúc thì từ chối và liệt kê từng dòng.
2. Chưa có phiếu của ca đó thì lập phiếu nháp. Có phiếu nháp do lần gom trước lập thì thay hết dòng của nó (cần `If-Match`). Có phiếu gõ tay hoặc đã trình thì `409 MEP-MFG-REPORT-DUPLICATE`.
3. Các dòng việc cùng nhân viên, cùng công đoạn cộng thành một dòng phiếu. Đơn giá khoán chép từ công đoạn lúc gom, như phiếu gõ tay.

| Số trên dòng phiếu | Cách tính |
|---|---|
| Giờ công | Kết thúc − bắt đầu, trừ phần trùng giờ nghỉ của ca |
| Giờ máy | Như giờ công, trừ thêm lúc máy dừng; phút đã tính cho người bắt đầu trước thì không tính lại **[CM]**. Trung tâm chưa khai máy thì bằng 0 |
| Số đạt, số hỏng | Cộng các dòng |

Giờ dừng máy không trừ khỏi giờ công: người vẫn có mặt. **[CM]**

**Sau khi gom:** dòng việc khóa khi phiếu đã trình; trả về nháp thì mở lại. Sửa dòng việc không tự sửa phiếu nháp: đối chiếu báo lệch, quản đốc gom lại. Phiếu gom từ trạm không đổi được phân xưởng, ngày hay ca, nếu không ca cũ gom ra phiếu thứ hai và tiền khoán bị trả hai lần. Phiếu bị xóa, hoặc phiếu đảo của nó đã ghi sổ, thì các dòng lại ở trạng thái chưa gom.

**Người duyệt đối chiếu:** `GET /api/operation-reports/{id}/station-check` nêu dòng phiếu lệch so với trạm, dòng do quản đốc sửa, bổ sung hay loại, kèm lý do. Chỉ báo, không chặn.

**Đóng lệnh** bị từ chối khi lệnh còn dòng việc chưa vào phiếu đã duyệt, để không mất tiền khoán của công nhân.

**Xóa** bằng việc theo lịch `station-purge`: dòng việc thuộc phiếu đã ghi sổ hoặc đã loại sau 24 tháng, phiên sau 30 ngày. Dòng chưa vào phiếu nào thì giữ. Phiếu báo giữ theo hạn riêng của nó.

## 8. Quyền và tách nhiệm

| Quyền | Dùng cho | Vai trò mẫu |
|---|---|---|
| `manufacturing.station:read\|create\|update` | Khai trạm; ghi cần đăng nhập hai lớp | Quản trị doanh nghiệp |
| `manufacturing.station-work:read\|create` | Mọi đường `/api/station/…` | Trạm máy (vai trò mẫu mới) |
| `hr.employee-pin:update` | Cấp, thu hồi PIN; nhạy cảm, đăng nhập hai lớp | Trưởng phòng nhân sự |

Xem, sửa dòng việc và gom dùng `manufacturing.operation-report:read|create` có sẵn, theo phạm vi phân xưởng.

| Cặp mới | Vì sao |
|---|---|
| `SOD-STATION`: `manufacturing.station-work:create` với `manufacturing.operation-report:create\|approve` | Tài khoản trạm nhiều người cùng dùng |
| `SOD-STATION-PIN`: `hr.employee-pin:update` với `manufacturing.operation-report:create\|approve` | Người cấp PIN ghi được sản lượng mang tên người khác |

## 9. Chia lát, test, triển khai

| Lát | Nội dung | Xong khi |
|---|---|---|
| **7a** | Trạm, PIN, phiên, việc đang chờ, bắt đầu, kết thúc | Năm lần sai thì khóa, 15 phút sau tự mở; PIN không có mặt ở bảng, log hay nhật ký nào |
| **7b** | Dừng máy, sửa dòng việc, gom, đối chiếu, xóa theo hạn | Ngày mẫu ở mục 13 ra đúng số tính tay; phiếu gom từ trạm cho đúng 14.400.000 tiền khoán của test cổng GĐ 4 |

Test bắt buộc ngoài đường thuận:

- Quét mọi bảng, nhật ký thay đổi và log sau khi nhận diện: không chỗ nào có PIN hay mã băm SHA-256 của yêu cầu mang PIN.
- Mười yêu cầu sai PIN cùng lúc: đếm đủ và khóa.
- Phiên của trạm này không dùng được ở trạm khác; phiên cũ hết tác dụng khi người sau nhận diện.
- Nhân viên nghỉ việc, thẻ hết hạn, trạm ngừng dùng: không nhận diện được.
- Hai lần bấm kết thúc cùng lúc, hai lần gom cùng lúc: một lần có tác dụng.
- Ca đêm, đến sớm, làm thêm, làm ngày Chủ nhật: đúng ngày và ca.
- Đảo phiếu rồi gom lại: không mất và không nhân đôi dòng nào.
- Tháng đã chốt giá thành hoặc đã duyệt lương: gom và duyệt bị chặn như phiếu gõ tay.
- Hai doanh nghiệp không thấy trạm và dòng việc của nhau.

Triển khai: không có loại sự kiện mới. Có một việc theo lịch mới. Doanh nghiệp đã có phải tạo tay vai trò "Trạm máy" và giao quyền.

## 10. Quyết định đã duyệt

| Mã | Quyết định | Vì sao | Mục |
|---|---|---|---|
| TK-97 | Một trạm thuộc một trung tâm công việc, một tài khoản | Việc hiện ra ngắn gọn; lộ mật khẩu thì chỉ lộ một trung tâm | 3 |
| TK-98 | PIN sáu số do hệ thống cấp, phải đổi ở lần đầu | Người cấp không giữ PIN đang dùng | 4 |
| TK-99 | Sai năm lần khóa 15 phút, tự mở | Ca đêm không có người cấp lại; dò hết PIN vẫn mất nhiều năm | 4 |
| TK-100 | Mỗi trạm một phiên, ba phút không bấm thì hết | Người sau không bấm nhầm tên người trước | 4 |
| TK-101 | Dùng chung thẻ với máy chấm công; nhận diện không tính là chấm công **[CM]** | Một người một thẻ; công vẫn theo máy chấm công | 4 |
| TK-102 | Việc xếp theo lịch xưởng, việc chưa có lịch đứng sau | Lịch của lát 6 có chỗ dùng; chưa xếp lịch vẫn làm được | 5 |
| TK-103 | Trạm không hiện tiền khoán | Màn hình ở chỗ nhiều người đi qua | 5 |
| TK-104 | Giờ theo máy chủ, trạm không gửi giờ | Chỉnh đồng hồ máy tính bảng thì đổi được giờ công | 6 |
| TK-105 | Mỗi người một việc đang mở **[CM]** | Trông hai máy cùng lúc thì giờ công bị tính hai lần; quản đốc chia lại ở dòng việc | 6 |
| TK-106 | Giờ máy trừ lúc máy dừng, giờ công thì không **[CM]** | Người vẫn có mặt và vẫn được trả lương | 7 |
| TK-107 | Nhiều người một máy thì giờ máy chỉ tính một lần, cho người bắt đầu trước **[CM]** | Cộng cả hai thì máy chạy quá 24 giờ một ngày | 7 |
| TK-108 | Vượt số lượng thì cảnh báo, không từ chối ở trạm | Chặn thật nằm ở lúc duyệt phiếu, khi đã biết đủ các công đoạn | 6 |
| TK-109 | Ca lấy theo giờ bắt đầu gần nhất, cho đến sớm 60 phút | Một quy tắc cho đến sớm, làm thêm và ca đêm | 6 |
| TK-110 | Quản đốc bấm gom, hệ thống không tự lập phiếu | Phiếu phải có người lập chịu trách nhiệm | 7 |
| TK-111 | Gom lại thì thay hết dòng của phiếu nháp | Số đúng nằm ở dòng việc; sửa ở đó thì gom bao nhiêu lần cũng ra cùng số | 7 |
| TK-112 | Sửa, bổ sung, loại dòng việc phải có lý do và giữ số gốc | Công nhân và người duyệt thấy ai đã đổi số của mình | 7 |
| TK-113 | Còn dòng việc chưa vào phiếu đã duyệt thì không đóng được lệnh | Đóng rồi thì không báo được nữa, công nhân mất tiền | 7 |
| TK-114 | Xóa dòng việc sau 24 tháng, phiên sau 30 ngày | Dữ liệu cá nhân, cùng hạn với lượt quẹt thẻ | 7 |
