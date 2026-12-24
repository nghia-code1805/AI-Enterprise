# 8. Nhân sự – tiền lương

Bảng lương là một chuỗi khoản lương có công thức, tính trên tham số pháp lý theo ngày hiệu lực; năm 2026 người lao động đóng 10,5% và doanh nghiệp đóng 21,5% bảo hiểm, thuế TNCN dùng biểu 5 bậc với giảm trừ 15,5 triệu cho bản thân.

```math
\begin{aligned}
\text{Gross} &= L_{\text{thời gian}} + L_{\text{sản phẩm}} + \text{Phụ cấp} + \text{Tăng ca}\\
L_{\text{thời gian}} &= \text{Lương HĐ} \times \frac{\text{Công thực tế}}{\text{Công chuẩn}}\\
L_{\text{sản phẩm}} &= \sum \left(\text{Số đạt} \times \text{Đơn giá công đoạn}\right)\\
\text{TN tính thuế} &= \text{TN chịu thuế} - \text{BH}_{\text{NLĐ}} - 15{,}5\text{ tr} - 6{,}2\text{ tr} \times \text{số NPT}\\
\text{Net} &= \text{Gross} - \text{BH}_{\text{NLĐ}} - \text{Thuế TNCN} - \text{Tạm ứng}
\end{aligned}
```

Tăng ca tính 150% ngày thường, 200% ngày nghỉ hằng tuần, 300% ngày lễ (Bộ luật Lao động 2019); làm đêm cộng 30%, làm thêm ban đêm cộng thêm 20% đơn giá ban ngày của ngày đó. Tiền làm đêm và làm thêm giờ đúng quy định được miễn thuế TNCN toàn bộ; phần trả vượt mức hoặc vượt giới hạn giờ của luật thì chịu thuế (NĐ 253/2026/NĐ-CP, Điều 26). Bảo hiểm tính theo tháng lương, thuế tính theo tháng trả lương.

## Tham số pháp lý nạp sẵn cho 2026

Lưu trong `plt.legal_param`; **đối chiếu văn bản gốc trước khi dùng thật**.

| Tham số | Người lao động | Doanh nghiệp | Căn cứ |
|---|---|---|---|
| BHXH hưu trí, tử tuất | 8% | 14% | Luật BHXH 2024 |
| BHXH ốm đau, thai sản | — | 3% | Luật BHXH 2024 |
| Bảo hiểm TNLĐ-BNN | — | 0,5% (0,3% nếu được chấp thuận) | NĐ 58/2020, sửa đổi bởi NĐ 158/2025 |
| BHYT | 1,5% | 3% | NĐ 188/2025/NĐ-CP |
| BHTN | 1% | 1% | Luật Việc làm 2025 |
| Kinh phí công đoàn | — | 2% | Luật Công đoàn |
| Trần lương đóng BHXH, BHYT (sàn bằng mức tham chiếu) | 20 lần mức tham chiếu | | Luật BHXH 2024, Điều 31 |
| Trần lương đóng BHTN | 20 lần lương tối thiểu vùng | | Luật Việc làm 2025 |
| Mức tham chiếu | 2,34 triệu đ/tháng; từ 01/07/2026: 2,53 triệu | | NĐ 161/2026/NĐ-CP |
| Lương tối thiểu vùng I / II / III / IV | 5,31 / 4,73 / 4,14 / 3,70 triệu đ/tháng | | NĐ 293/2025/NĐ-CP |
| Lương tối thiểu vùng I / II / III / IV từ 01/01/2027 | 5,70 / 5,08 / 4,45 / 4,04 triệu đ/tháng | | NĐ 399/2026/NĐ-CP |
| Giảm trừ gia cảnh | 15,5 triệu (bản thân), 6,2 triệu mỗi người phụ thuộc | | NQ 110/2025/UBTVQH15 |
| Biểu thuế TNCN (thu nhập tính thuế/tháng) | ≤10 tr: 5% · 10–30: 10% · 30–60: 20% · 60–100: 30% · >100: 35% | | Luật 109/2025/QH15, áp dụng cho tiền lương từ kỳ tính thuế 2026 |
| Hợp đồng dưới 3 tháng hoặc không hợp đồng | Khấu trừ 10% khi trả từ 5 triệu đ/lần, trừ khi có cam kết | | NĐ 253/2026/NĐ-CP, Điều 50 |
| Cá nhân không cư trú | 20% thu nhập chịu thuế | | NĐ 253/2026/NĐ-CP, Điều 64 |
| Tiền ăn giữa ca trả bằng tiền | Miễn thuế tới 1,2 triệu đ/tháng, từ 01/07/2026 | | NĐ 253/2026/NĐ-CP, Điều 8 |

**Ví dụ minh họa:** lương 20 triệu, đóng bảo hiểm trên 20 triệu, không người phụ thuộc → bảo hiểm 2,1 triệu; thu nhập tính thuế 2,4 triệu; thuế 120.000 đ; thực nhận 17,78 triệu. Doanh nghiệp chi thêm 4,3 triệu bảo hiểm và 0,4 triệu KPCĐ.

## Thiết kế dữ liệu

- `plt.legal_param(key, region, value, effective_from, effective_to, source_doc)`: đổi luật thì thêm dòng mới, không sửa dòng cũ.
- `hr.pay_component(code, kind, formula, tax_treatment, insurable, account_code)`: `kind` là thu nhập, khấu trừ hoặc chi phí doanh nghiệp; công thức viết bằng biểu thức hẹp (bốn phép tính, `MIN`, `MAX`, `IF`, tên khoản lương và biến cho sẵn), có phiên bản theo ngày hiệu lực và được tính theo thứ tự phụ thuộc; bảo hiểm và thuế do hệ thống tính.
- `hr.payslip` lưu bản chụp các tham số đã dùng, nên tính lại tháng cũ vẫn ra đúng số cũ.
