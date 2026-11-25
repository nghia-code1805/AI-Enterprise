# ADR 0015: Làm tròn `HALF_UP`, một lần ở cuối phép tính, chỉ ở `Amounts`

- **Trạng thái:** Đã chấp nhận
- **Ngày:** 2026-11-24
- **Liên quan:** [kế hoạch M5](../superpowers/plans/2026-11-24-base-m5-co-che-dung-chung.md) (task 1), [mục 9.4](../spec/09-kien-truc.md) (tiền và số lượng dùng `BigDecimal`), [mục 1](../spec/01-tom-tat-gia-dinh.md) (VND làm tròn 0 chữ số thập phân), [ADR 0006](0006-tham-so-phap-ly-co-ngay-hieu-luc.md), [ADR 0009](0009-rao-chan-chat-luong-tu-dong.md), [ADR 0012](0012-nhan-dung-chung-trong-platform.md)

## Bối cảnh

Đặc tả chốt kiểu và scale (VND 0 chữ số thập phân, đơn giá và số lượng 4) nhưng chưa nói **làm tròn thế nào** khi một phép tính cho ra nhiều chữ số hơn scale. Điểm này được ghi là "chưa chốt" từ lúc dựng bộ công cụ, hẹn chốt lần đầu có phép chia hoặc tính thuế. Sắp tới có ngay: thành tiền dòng chứng từ (`số lượng × đơn giá`), thuế GTGT theo tỷ lệ, phân bổ chi phí, khấu hao, lương và bảo hiểm.

Không chốt sớm thì ba lỗi có thật sẽ xảy ra:

- **Mỗi nơi một kiểu.** `RoundingMode` rải khắp module: cùng một dòng hàng, `sales` làm tròn `HALF_UP`, `accounting` làm tròn `HALF_EVEN`, hóa đơn và bút toán lệch nhau một đồng mà không ai biết lỗi ở đâu.
- **Làm tròn từng bước.** Làm tròn số lượng, rồi tích, rồi thuế cộng dồn sai số; tổng các dòng không khớp tổng chứng từ, và kết quả đổi theo thứ tự tính.
- **Lệch với cách người kế toán tính tay.** `HALF_EVEN` (làm tròn chẵn) ra `2` cho `2,5` nhưng `4` cho `3,5`: đúng về thống kê, nhưng kế toán và cơ quan thuế quen "từ 0,5 trở lên thì làm tròn lên", và đối chiếu số liệu bằng tay sẽ lệch.

## Quyết định

**Một chế độ làm tròn: `RoundingMode.HALF_UP`.** Nửa thì làm tròn ra xa số không: `2,5 → 3`, `-2,5 → -3`, `1234,4999 → 1234`. Cùng một hằng `Amounts.ROUNDING` cho mọi chỗ.

**Scale cố định theo loại giá trị** (khớp mục 9.4):

| Loại | Scale | Hằng |
|---|---|---|
| Tiền VND | 0 | `Amounts.VND_SCALE` |
| Số lượng | 4 | `Amounts.QUANTITY_SCALE` |
| Đơn giá | 4 | `Amounts.UNIT_PRICE_SCALE` |

**Làm tròn một lần, ở cuối mỗi phép tính dẫn xuất.** Các thừa số, tỷ lệ và số bị chia giữ nguyên độ chính xác đầu vào; chỉ kết quả cuối được làm tròn về scale của nó. Ví dụ `lineAmount(0,00005; 30000)` là `1,5 → 2`, không phải `0,0001 × 30000 = 3` (làm tròn số lượng trước rồi mới nhân). Thuế theo tỷ lệ: `vndPercentOf(base, ratePercent)` = `base × ratePercent / 100` làm tròn VND một lần.

**Chỉ lớp `vn.mep.platform.kernel.Amounts` làm tròn.** Nằm ở `kernel` nên mọi module dùng được ([ADR 0012](0012-nhan-dung-chung-trong-platform.md)). Giao diện:

- `vnd(value)`, `quantity(value)`, `unitPrice(value)`: làm tròn về scale của loại tương ứng;
- `lineAmount(quantity, unitPrice)`: tích, làm tròn VND;
- `vndPercentOf(base, ratePercent)`: `ratePercent` là phần trăm (`10` là 10%), không phải hệ số (`0,1`);
- `divide(dividend, divisor, scale)`: số chia bằng 0 thì `ArithmeticException`.

Tham số `null` ném `NullPointerException` kèm tên tham số. Cần một cách làm tròn chưa có thì thêm vào `Amounts`, không tự gọi `RoundingMode` ở module.

**Phạm vi:** `Amounts` chỉ có ở `mep-core`. `mep-integration` (gateway) chỉ phụ thuộc `mep-contracts`, còn `mep-contracts` là Java thuần không phụ thuộc `mep-core`, nên cả hai không dùng được `Amounts`. `ArchitectureRulesTest` chặn rải `RoundingMode` trong code của `mep-core` và `mep-contracts`; code của gateway chưa được kiểm. DTO dùng chung chỉ truyền số đã làm tròn (dạng chuỗi); gateway cần tính tiền thì xin làm ở lõi hoặc ghi ADR riêng, không tự gọi `RoundingMode`.

**Quy tắc ArchUnit `ROUNDING_ONLY_IN_AMOUNTS` chặn trong build** ([ADR 0009](0009-rao-chan-chat-luong-tu-dong.md)): ngoài `Amounts`, không lớp nào được gọi hay tham chiếu method hoặc constructor của `BigDecimal` có tham số `RoundingMode` hoặc `MathContext` (`setScale(int, RoundingMode)`, `divide(BigDecimal, int, RoundingMode)`, `divide(BigDecimal, RoundingMode)`, `divide(BigDecimal, MathContext)`, `round(MathContext)`, cũng như `multiply`, `add`, `sqrt`, constructor có `MathContext`), hay dạng cũ làm tròn bằng hằng số nguyên (`setScale(int, int)`, `divide(BigDecimal, int[, int])`). `setScale(int)` không kèm chế độ làm tròn vẫn được dùng: nó ném lỗi khi phải bỏ chữ số khác 0, không tự làm tròn. `NO_DIVIDE_WITHOUT_SCALE` (cấm `divide` thiếu scale hoặc `RoundingMode`) vẫn giữ.

**Cùng đợt mở rộng `NO_FLOATING_POINT`:** quy tắc cấm `double`/`float` giờ bắt cả kiểu "dính" số thực ở field, tham số và kiểu trả về: mảng (`double[]`, `Double[]`) và tham số kiểu (`List<Double>`, `Map<String, Float>`, `List<? extends Double>`), kể cả lồng nhiều tầng. Trước đó chỉ bắt đúng kiểu `double`/`float`/`Double`/`Float`, nên `List<Double>` lọt qua.

**Ngoài phạm vi:**

- **Ngoại tệ và tỷ giá:** scale riêng của tiền ngoại tệ và của tỷ giá là điểm chưa chốt (làm khi có ACC-FX). `Amounts` chưa có hàm cho chúng; khi chốt thì bổ sung hằng và hàm vào cùng lớp, `HALF_UP` vẫn áp dụng.
- **Giá trị của thuế suất và tỷ lệ bảo hiểm:** là tham số pháp lý đọc từ `plt.legal_param` theo ngày hiệu lực ([ADR 0006](0006-tham-so-phap-ly-co-ngay-hieu-luc.md)). `Amounts` chỉ áp tỷ lệ đã đọc được lên số tiền, không chứa con số nào của luật.
- **Quy tắc phân bổ phần dư** (chia một khoản cho nhiều dòng sao cho tổng khớp, ví dụ dồn đồng lẻ vào dòng cuối): làm ở nơi cần đầu tiên (phân bổ chi phí, giá thành), trên nền `Amounts`.

## Hệ quả

- Một quyết định, một chỗ code, một quy tắc build: đổi chế độ làm tròn sau này là sửa một hằng và chạy lại test, không phải rà từng module. Bù lại, khi đổi thì mọi con số đã ghi sổ trước đó vẫn là số cũ (chứng từ đã ghi sổ không sửa); chỉ chứng từ mới ra số theo chế độ mới.
- `HALF_UP` thiên về làm tròn lên một chút khi cộng nhiều số lẻ nửa. Với VND scale 0 và cách làm tròn một lần ở cuối thì độ lệch này không cộng dồn qua các bước, và khớp cách kế toán tính tay; không có yêu cầu thống kê nào buộc dùng `HALF_EVEN`.
- Tổng các dòng làm tròn riêng từng dòng có thể lệch với tổng làm tròn một lần của cả chứng từ vài đồng. Đây là hệ quả của "mỗi dòng một thành tiền VND", đúng với hóa đơn (mỗi dòng ghi thành tiền nguyên đồng) và là quy tắc phân bổ phần dư ở mục "Ngoài phạm vi" khi cần ép tổng khớp.
- Code mới không dùng `setScale`/`divide` có chế độ làm tròn trực tiếp được nữa: thêm việc "đi qua `Amounts`" vào mỗi tính năng có tiền. Đổi lại build đỏ ngay chỗ rải `RoundingMode`, không đợi đến lúc số liệu lệch.
- Xem lại khi: có yêu cầu pháp lý hay hợp đồng với khách hàng đòi chế độ làm tròn khác (ví dụ thuế phải làm tròn xuống), hoặc khi chốt scale ngoại tệ.
