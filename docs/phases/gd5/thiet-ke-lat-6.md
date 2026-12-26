# GĐ 5 · Bản thiết kế: Năng lực và lịch xưởng (lát 6)

- **Trạng thái:** Đã duyệt (2026-12-26): người dùng duyệt cả 17 quyết định `TK-80`…`TK-96` ở mục 9. TK-86, TK-87, TK-90, TK-94, TK-95 nên hỏi lại người phụ trách xưởng.
- **Đầu vào:** [bản yêu cầu](yeu-cau.md) (LX-1…LX-4, Q-7, Q-21, Q-22), [ADR 0065](../../adr/0065-xep-lich-xuong.md). Số liệu tính tay ở [data/README.md](data/README.md) mục 12.
- **[CM]** là điểm cần người phụ trách xưởng đối chiếu.

## 1. Phạm vi

| Có | Không |
|---|---|
| Năng lực trung tâm công việc: số chỗ làm, ca, hiệu suất, ngày riêng | Năng lực theo tay nghề của từng công nhân |
| Xếp lịch lệnh đang mở, tới phút, theo chỗ làm | Tìm phương án tối ưu; tự dời ngày của lệnh |
| Báo lệnh trễ, chỗ nghẽn, tải theo ngày | Kiểm vật tư đã đủ chưa (MRP và phiếu giữ hàng đã lo) |
| Ưu tiên lệnh, ghim giờ công đoạn rồi xếp lại | Một công đoạn chia chạy song song trên nhiều máy |
| OEE đủ ba phần; gợi ý giờ mất khi dừng máy | Giờ chuẩn bị máy giữa hai mặt hàng |

Không bút toán, không chứng từ mới, không đổi giá thành.

## 2. Dữ liệu

| Bảng (`mfg`) | Nội dung |
|---|---|
| `work_center_capacity` | Mỗi trung tâm một dòng: số chỗ làm, hiệu suất phần trăm, ngày bắt đầu có năng lực, các ca thường ngày (cột mảng `shift_ids`, id ca của `hr`) |
| `work_center_day` | Ngày riêng: các ca của đúng ngày đó (`shift_ids`), rỗng là nghỉ |
| `capacity_day` | Giờ kế hoạch đã chốt của một trung tâm trong một ngày |
| `schedule_priority`, `schedule_pin` | Thứ tự ưu tiên của lệnh; giờ ghim của công đoạn |
| `schedule_run` | Lần chạy: giờ gốc, ngày cuối, trạng thái, số lệnh, số lệnh trễ |
| `schedule_operation`, `schedule_order`, `schedule_load`, `schedule_issue` | Kết quả của lần chạy xong gần nhất |

Thêm cột `mnt.downtime.expected_end_at`: dự kiến máy chạy lại, không bắt buộc.

## 3. Năng lực (LX-1)

`GET|PUT /api/work-centers/{id}/capacity`, quyền của trung tâm công việc.

- **Số chỗ làm** là số máy, hoặc số bàn khi công đoạn làm tay. Từ 1 đến 200.
- **Hiệu suất** 1–200%. Việc 8 giờ chuẩn ở trung tâm 80% chiếm 10 giờ. **[CM]**
- **Ca** chọn từ danh sách ca đã có. Các ca của một trung tâm không chồng giờ nhau, kể cả ca qua đêm. Ca có nghỉ giữa giờ phải khai giờ bắt đầu nghỉ.
- **Ngày nghỉ** lấy từ lịch chung: nghỉ hằng tuần và ngày lễ.
- **Ngày riêng** `PUT /api/work-centers/{id}/days/{ngày}` thay lịch chung của ngày đó: Chủ nhật làm bù, ngày tắt máy, ngày tăng ca. Bỏ ngày riêng thì trở về lịch chung.
- Chưa khai năng lực thì trung tâm không xếp lịch được. Hệ thống không tự đoán là một máy một ca.

`hr` không biết ca nào đang được xưởng dùng. Ca bị ngừng hoặc mất giờ bắt đầu nghỉ thì lần xếp lịch báo vấn đề ở trung tâm đó.

**Chốt giờ kế hoạch.** Việc theo lịch `capacity-days` chạy mỗi đêm, ghi giờ kế hoạch của hôm qua và mọi ngày còn thiếu kể từ ngày bắt đầu có năng lực:

> Giờ kế hoạch = số chỗ làm × tổng giờ ca, đã trừ nghỉ giữa giờ. Ngày nghỉ ghi 0.

Giờ của ca qua đêm tính cho ngày bắt đầu ca. Đổi số máy hay ca chỉ có tác dụng từ hôm nay. Khai hoặc sửa ngày riêng của một ngày đã chốt thì số của ngày đó được tính lại ngay, có nhật ký thay đổi.

## 4. Xếp lịch (LX-2)

`POST /api/schedule-runs` nhận ngày cuối (mặc định 60 ngày, tối đa 180), trả `202`; core-worker tính. Đang có lần chạy thì `409`; quá 15 phút chưa xong thì yêu cầu mới thay nó.

### 4.1 Việc cần xếp

Lệnh đã duyệt, chưa đóng, còn công đoạn chưa xong. Lệnh nháp không vào lịch.

> Số còn phải làm = nhỏ hơn giữa (số lượng lệnh − số đạt) và (số công đoạn trước sẽ giao − số đạt − số hỏng)

Công đoạn đầu chỉ có vế thứ nhất. Hỏng nhiều ở công đoạn sau thì lệnh sẽ thiếu số; hệ thống báo thiếu bao nhiêu và không tự thêm việc ở công đoạn trước.

> Thời gian chiếm = giờ máy chuẩn × số còn phải làm / hiệu suất, làm tròn lên phút

Công đoạn không có giờ máy thì dùng giờ công chuẩn. Không có cả hai thì coi là tức thì và báo vấn đề.

### 4.2 Thứ tự xếp

1. Công đoạn đã ghim, theo giờ ghim.
2. Công đoạn đang làm dở (đã báo sản lượng, công đoạn trước đã xong), từ giờ gốc.
3. Từng lệnh: có số ưu tiên trước (số nhỏ trước), rồi hạn sớm trước, rồi ngày bắt đầu, rồi số lệnh. Trong một lệnh xếp theo thứ tự công đoạn.

### 4.3 Quy tắc đặt một công đoạn

- Bắt đầu sớm nhất ở giờ muộn nhất trong ba: giờ gốc, đầu ngày bắt đầu của lệnh, giờ xong của công đoạn trước.
- Chọn chỗ làm cho giờ xong sớm nhất; bằng nhau thì chỗ có số nhỏ.
- Một công đoạn ở đúng một chỗ làm từ đầu tới cuối. Nó dừng qua giờ nghỉ, qua đêm, qua giờ bảo trì rồi làm tiếp; không công đoạn nào chen vào giữa.
- Chỗ trống giữa hai việc đã xếp dùng được nếu đủ chứa trọn công đoạn.
- Công đoạn sau chờ công đoạn trước xong hết số, không gối đầu. **[CM]**
- Không xong trước ngày cuối thì công đoạn đó và các công đoạn sau của lệnh không có giờ; lệnh nằm ở mục vấn đề.
- Giờ gốc là lúc yêu cầu, làm tròn lên phút, và được lưu trên lần chạy. Worker chạy lại sự kiện thì ra đúng lịch cũ.
- Ca bắt đầu trong ngày cuối tính trọn, kể cả ca đêm. Xong đúng 24:00 là xong trong ngày đó.
- Nhân sự sửa ca sau khi xưởng đã khai năng lực (ca ngừng dùng, thiếu giờ bắt đầu nghỉ, hai ca chồng giờ): vẫn xếp theo ca đó và báo vấn đề; phần giờ chồng chỉ tính một lần.

### 4.4 Máy và giờ bảo trì

Cổng `MachineAvailability` do `maintenance` cài, trả các thiết bị đang dùng của trung tâm xếp theo mã, kèm khoảng không dùng được. Thiết bị thứ nhất là chỗ làm 1, và cứ thế. Nhiều thiết bị hơn số chỗ làm thì báo vấn đề, phần thừa không dùng.

| Nguồn | Trừ thế nào |
|---|---|
| Phiếu bảo trì đang mở, có ngày dự kiến từ hôm nay và số giờ dự kiến | Số giờ làm việc đầu tiên của ngày đó, thiếu thì lấn sang ngày sau |
| Phiếu đang mở thiếu ngày, thiếu giờ, hoặc đã quá ngày | Không trừ; báo số phiếu |
| Máy đang dừng, có giờ dự kiến chạy lại | Từ giờ gốc tới giờ đó |
| Máy đang dừng, không có giờ dự kiến | Tới hết ngày của giờ gốc; báo vấn đề |

## 5. Kết quả (LX-3)

| Đường | Nội dung |
|---|---|
| `GET /api/schedule-runs`, `/{id}` | Tình trạng, giờ gốc, số lệnh, số lệnh trễ, danh sách vấn đề |
| `GET /api/schedule/operations?workCenterId=&from=&to=` | Lịch: chỗ làm, mã máy, lệnh, công đoạn, số lượng, bắt đầu, kết thúc |
| `GET /api/schedule/orders?late=` | Mỗi lệnh: giờ xong, hạn, số ngày trễ, giờ chờ, nơi chờ lâu nhất, số thiếu |
| `GET /api/schedule/load?from=&to=` | Mỗi trung tâm mỗi ngày: giờ có, giờ đã xếp, phần trăm |

- **Trễ** khi ngày xong sau hạn của lệnh. Lệnh không xong trước ngày cuối mà hạn cũng không sau ngày cuối thì chắc chắn trễ; số ngày trễ để trống.
- **Giờ có** của ngày đầu chỉ là phần còn lại từ giờ gốc.
- **Giờ chờ** của một công đoạn là số giờ trung tâm mở cửa kể từ lúc công đoạn làm được tới lúc nó bắt đầu.
- **Nơi chờ lâu nhất** của lệnh trễ là trung tâm có giờ chờ lớn nhất. Lệnh trễ mà không chờ ở đâu thì ghi "không phải do thiếu máy": bắt đầu muộn hoặc việc quá dài.
- **Điểm nghẽn** của xưởng là trung tâm có tổng giờ chờ của các lệnh trễ lớn nhất.

Mỗi lần chạy xong thay kết quả cũ. Các lần chạy cũ chỉ giữ dòng tổng hợp. Lệnh đã đóng sau khi xếp vẫn hiện tới lần chạy sau, có dấu "đã đóng".

## 6. Can thiệp của người lập lịch (LX-4)

- `PUT|DELETE /api/schedule-priorities/{lệnh}`: số ưu tiên 1–999.
- `PUT|DELETE /api/schedule-pins/{công đoạn}`: giờ bắt đầu.
- Không có tác dụng cho tới lần xếp lịch sau. Lịch không tự chạy lại.
- Ghim không phải mệnh lệnh tuyệt đối: máy bận hoặc ngoài giờ làm thì dời tới lúc sớm nhất sau đó và báo vấn đề. Công đoạn trước xong sau giờ ghim cũng báo, và giữ nguyên giờ ghim để người lập thấy chỗ mâu thuẫn.
- Giờ ghim đã qua mà việc chưa xong thì xếp từ giờ gốc.
- Ghim của công đoạn đã xong hoặc lệnh đã đóng bị bỏ qua, không phải dọn.
- Ghim trước ngày bắt đầu của lệnh thì vẫn theo ghim, và báo.
- Giờ chờ của việc ghim tính từ giờ ghim: ghim muộn là ý của người lập lịch, không phải chờ máy.
- Công đoạn trước không xếp được thì công đoạn ghim phía sau vẫn giữ giờ, và báo.

## 7. OEE và giờ mất (Q-7) **[CM]**

Báo cáo hiệu suất thiết bị có thêm giờ kế hoạch và OEE cho trung tâm đã chốt đủ mọi ngày của kỳ:

> Khả dụng = giờ máy đã báo / (giờ kế hoạch − giờ dừng có kế hoạch)
>
> OEE = khả dụng × hiệu suất × chất lượng, tính từ số gốc rồi mới làm tròn

- **Đổi cách tính khả dụng so với lát 4:** giờ không ai báo nay bị tính là mất. Báo cáo có cột riêng "giờ chưa rõ lý do" = giờ kế hoạch − dừng có kế hoạch − giờ đã báo − giờ mất đã ghi.
- Trung tâm chưa đủ số chốt vẫn dùng số gần đúng của lát 4 và để trống OEE. Kỳ có hôm nay hoặc ngày sau cũng vậy, vì các ngày đó chưa chốt.
- Lý do dừng mới `NO_ORDER` (không có việc), tính là dừng có kế hoạch như bảo trì. Nếu không, tháng ít đơn hàng sẽ ra OEE thấp dù máy tốt.
- Khả dụng trên 100% vẫn hiện, kèm ghi chú: xưởng làm ngoài giờ mà chưa khai ngày riêng.

**Gợi ý giờ mất:** `GET /api/downtimes/suggested-lost-hours?equipmentId=&from=&to=` trả số giờ làm việc của trung tâm nằm trong lần dừng. Người ghi vẫn quyết số cuối cùng.

## 8. Quyền, chia lát, test, triển khai

**Quyền:** không thêm mã mới. Năng lực dùng `manufacturing.work-center:read|update`. Lịch dùng `manufacturing.plan:read|create|update`: xem, chạy, ưu tiên và ghim. Vai trò mẫu "Quản đốc, kế hoạch" đã có đủ ba quyền này từ GĐ 3 nên không phải đổi gì.

| Lát | Nội dung | Xong khi |
|---|---|---|
| **6a** | Năng lực, ngày riêng, chốt giờ mỗi đêm, OEE, gợi ý giờ mất | OEE của `TT2` ra 71,25%; đổi số máy không đổi OEE tháng trước |
| **6b** | Cổng máy, xếp lịch, ưu tiên, ghim, trễ hạn, điểm nghẽn, tải | Ba lệnh trên hai trung tâm ra đúng lịch xếp tay, trước và sau khi ghim |

Test bắt buộc ngoài đường thuận:

- Dữ liệu ngẫu nhiên nhiều lệnh: không chỗ làm nào có hai việc cùng lúc, không việc nào ngoài giờ mở, không công đoạn nào bắt đầu trước khi công đoạn trước xong (trừ công đoạn ghim có báo vấn đề), không ngày nào vượt năng lực.
- Chạy lại trên cùng dữ liệu và cùng giờ gốc ra đúng lịch cũ.
- Ca qua đêm, qua cuối tuần, qua ngày lễ; ngày riêng mở Chủ nhật.
- Lịch chạy xong không đổi dòng nào của lệnh sản xuất.
- Trung tâm chưa khai năng lực, lệnh không có quy trình, công đoạn không có giờ chuẩn: các lệnh khác vẫn có lịch.
- Hai yêu cầu chạy cùng lúc: một bị từ chối. Worker chạy lại sự kiện: kết quả không nhân đôi.
- Worker tắt ba đêm: đêm sau chốt đủ ba ngày.
- 500 lệnh, mỗi lệnh 5 công đoạn, 20 trung tâm: xong dưới 5 giây.
- Hai doanh nghiệp không thấy lịch của nhau.

Triển khai: `mfg.ScheduleRequested` là loại sự kiện mới nên dừng core-worker cũ trước. OEE chỉ có từ ngày doanh nghiệp khai năng lực; không dựng lại cho quá khứ.

## 9. Quyết định đã duyệt

| Mã | Quyết định | Vì sao | Mục |
|---|---|---|---|
| TK-80 | Chưa khai năng lực thì không xếp, không đoán một máy một ca | Lịch đoán trông giống lịch thật | 3 |
| TK-81 | Dùng lại ca và ngày lễ của nhân sự; mỗi trung tâm chọn ca của mình | Một nơi khai, không lệch với chấm công | 3 |
| TK-82 | Ngày riêng thay cả danh sách ca của ngày đó | Một cách cho cả làm bù, tăng ca và tắt máy | 3 |
| TK-83 | Chốt giờ kế hoạch mỗi đêm; đổi năng lực chỉ có tác dụng từ hôm nay | OEE cũ không tự đổi | 3 |
| TK-84 | Chỉ xếp lệnh đã duyệt | Lệnh nháp chưa chắc làm; muốn biết trước thì xem tải còn trống | 4.1 |
| TK-85 | Số hỏng không tự thêm việc ở công đoạn trước, chỉ báo thiếu | Làm bù hay chấp nhận thiếu là việc của quản đốc | 4.1 |
| TK-86 | Mỗi công đoạn chạy trên một chỗ làm **[CM]** | Tính tay được; cần chạy song song thì tách lệnh | 4.3 |
| TK-87 | Công đoạn sau chờ công đoạn trước xong hết **[CM]** | An toàn, dễ hiểu; lịch dài hơn thực tế ở xưởng làm gối đầu | 4.3 |
| TK-88 | Không trước ngày bắt đầu của lệnh | MRP đặt ngày đó theo lúc vật tư về | 4.3 |
| TK-89 | Việc đang làm dở được giữ chỗ trước các lệnh gấp hơn | Tháo khuôn giữa chừng tốn hơn chờ | 4.2 |
| TK-90 | Chưa tính giờ chuẩn bị máy **[CM]** | Quy trình chưa có số này; tạm bù bằng hiệu suất | 1 |
| TK-91 | Bảo trì đặt ở đầu ngày dự kiến | Phiếu bảo trì chỉ có ngày, chưa có giờ | 4.4 |
| TK-92 | Máy đang dừng không rõ khi nào chạy lại thì trừ hết ngày, kèm cảnh báo | Trừ mãi thì cả xưởng trễ; không trừ thì xếp việc vào máy hỏng | 4.4 |
| TK-93 | Ghim được dời khi máy bận, và luôn báo | Từ chối cả lần chạy vì một ghim cũ thì không ai dùng ghim | 6 |
| TK-94 | Khả dụng tính trên giờ kế hoạch; giờ không ai báo là giờ mất **[CM]** | Ba phần nhân lại mới đúng nghĩa OEE | 7 |
| TK-95 | Thêm lý do dừng "không có việc", không trừ vào khả dụng **[CM]** | Thiếu đơn hàng không phải lỗi của máy | 7 |
| TK-96 | Dùng quyền kế hoạch có sẵn, không thêm mã | Cùng một người lập MRP và lịch | 8 |
