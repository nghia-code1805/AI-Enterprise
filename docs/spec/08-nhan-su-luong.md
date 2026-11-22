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

Tăng ca tính 150% ngày thường, 200% ngày nghỉ hằng tuần, 300% ngày lễ (Bộ luật Lao động 2019); phần trả cao hơn giờ làm bình thường được loại khỏi thu nhập chịu thuế.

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
| Trần lương đóng BHXH | 20 lần mức tham chiếu | | Luật BHXH 2024, Điều 31 |
| Lương tối thiểu vùng I / II / III / IV | 5,31 / 4,73 / 4,14 / 3,70 triệu đ/tháng | | NĐ 293/2025/NĐ-CP |
| Giảm trừ gia cảnh | 15,5 triệu (bản thân), 6,2 triệu mỗi người phụ thuộc | | NQ 110/2025/UBTVQH15 |
| Biểu thuế TNCN (thu nhập tính thuế/tháng) | ≤10 tr: 5% · 10–30: 10% · 30–60: 20% · 60–100: 30% · >100: 35% | | Luật 109/2025/QH15, áp dụng cho tiền lương từ kỳ tính thuế 2026 |

**Ví dụ minh họa:** lương 20 triệu, đóng bảo hiểm trên 20 triệu, không người phụ thuộc → bảo hiểm 2,1 triệu; thu nhập tính thuế 2,4 triệu; thuế 120.000 đ; thực nhận 17,78 triệu. Doanh nghiệp chi thêm 4,3 triệu bảo hiểm và 0,4 triệu KPCĐ.

## Thiết kế dữ liệu

- `plt.legal_param(key, region, value, effective_from, effective_to, source_doc)`: đổi luật thì thêm dòng mới, không sửa dòng cũ.
- `hr.pay_component(code, kind, formula, taxable, insurable, gl_account)`: `kind` là thu nhập, khấu trừ hoặc chi phí doanh nghiệp; công thức viết bằng biểu thức và được tính theo thứ tự phụ thuộc.
- `hr.payslip` lưu bản chụp các tham số đã dùng, nên tính lại tháng cũ vẫn ra đúng số cũ.
