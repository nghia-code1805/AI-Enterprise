# ADR 0042: Kết chuyển xác định kết quả kinh doanh ACC-CLOSE và điều kiện khóa kỳ

- **Trạng thái:** Đã chấp nhận
- **Ngày:** 2026-12-22
- **Liên quan:** [mục 4.5](../spec/04-quy-trinh.md), [mục 6](../spec/06-hach-toan.md), [mục 9](../spec/09-kien-truc.md), ADR 0023, ADR 0032, ADR 0033, ADR 0040, ADR 0041

## Bối cảnh

Đây là việc 6 của GĐ 1: "Kết chuyển ACC-CLOSE (911 → 421) và khóa kỳ (chỉ khi outbox không còn sự kiện chờ/lỗi của kỳ)". Phần khóa kỳ đã có từ ADR 0032 và 0033:

- khóa theo thứ tự, có MFA;
- `PeriodCloseCheck` chặn khi còn chứng từ chưa ghi sổ, còn sự kiện hạch toán lỗi, hoặc outbox còn sự kiện chưa hạch toán.

Còn thiếu bút toán kết chuyển. Mục 6 ghi dòng ACC-CLOSE là "511, 515, 711 → 911; 911 → 632, 635, 641, 642, 811, 821; lãi/lỗ cuối cùng vào 421". Mục 4.5 đặt kết chuyển ở bước 6, sau đánh giá lại ngoại tệ và bù trừ, trước bước khóa kỳ.

Có hai chỗ mục 6 không nói:

- Danh mục TT99 có TK 521 (giảm trừ doanh thu), không có tài khoản con.
- TK 421 có hai tài khoản con: 4211 (lũy kế đến cuối năm trước) và 4212 (năm nay).

## Quyết định

Làm theo khuôn của ADR 0040 và 0041: chứng từ chạy theo tháng do người dùng lập, hệ thống tính dòng từ sổ cái, duyệt đủ cấp thì ghi sổ trong cùng transaction, sai thì đảo bằng phiếu đảo, duyệt phiếu đảo cần MFA. Dưới đây chỉ ghi những chỗ khác.

**1. Chứng từ `acc.closing_run` và dòng `acc.closing_run_line`**

- Loại `CLOSING_RUN`, số `KC-…`, lưu `R10`, tách nhiệm `FULL`.
- Luồng duyệt chọn theo giá trị tuyệt đối của lãi hoặc lỗ.
- Ngày chứng từ là ngày cuối tháng; phiếu đảo ghi cùng ngày chứng từ gốc.
- Người dùng chọn pháp nhân, tháng và ba tài khoản nhận: doanh thu nhận số giảm trừ (`511…`), xác định kết quả (`911…`), lợi nhuận chưa phân phối năm nay (`4212…`). Bỏ trống thì dùng 511, 911, 4212.
- API `/api/closing-runs`. Quyền `accounting.closing:read|create|approve`, không nhạy cảm.
- Lỗi `MEP-ACC-CLOSING-INVALID` (422) và `MEP-ACC-CLOSING-STALE` (409).

**2. Cách tính (lớp thuần `Closing`)**

Đầu vào là số dư lũy kế (Nợ trừ Có) đến cuối tháng của từng số hiệu tài khoản. Tính theo ba bước:

| Bước | Tài khoản kết chuyển | Sang |
|---|---|---|
| `DEDUCTION` | 521… | tài khoản doanh thu đã chọn |
| `RESULT` | 511…, 515…, 711…, 632…, 635…, 641…, 642…, 811…, 821… | 911 đã chọn |
| `SUMMARY` | mọi 911… | 4212 đã chọn |

- Số chuyển của mỗi dòng bằng số dư của tài khoản cộng phần các bước trước chuyển vào.
- Số chuyển dương thì ghi Nợ tài khoản nhận / Có tài khoản kết chuyển; số chuyển âm thì ngược lại. Vì vậy các trường hợp sau không cần nhánh riêng:
  - tháng lỗ;
  - 521 lớn hơn doanh thu (511 dư Nợ thì Nợ 911 / Có 511);
  - 8212 dư Có (thu nhập thuế hoãn lại).
- Không đụng 621, 622, 623, 627, 154: các tài khoản này thuộc giá thành (MFG-CLOSE, GĐ 3).
- Dòng có số chuyển 0 vẫn nằm trên chứng từ nhưng không sinh bút toán.
- Tháng không còn gì để kết chuyển thì báo 422.

**3. Bút toán ghi nguồn `CLOSING`**

- Bút toán ghi `source_type = CLOSING` (giá trị đã có ở ADR 0032), không ghi `MANUAL`. Báo cáo kết quả kinh doanh lấy phát sinh doanh thu và chi phí không gồm kết chuyển.
- Mỗi dòng chứng từ thành một cặp dòng bút toán, theo thứ tự dòng. Từ dòng chứng từ (bước, tài khoản, tài khoản nhận, số chuyển) báo cáo đọc được đối ứng 511/521.
- Mỗi chứng từ có đúng một bút toán: chỉ mục duy nhất một phần `journal_entry_closing_source_uq`. Hàm `GeneralLedger.entryOf(nguồn, loại, id)` tìm bút toán gốc khi đảo.

**4. Nhiều chứng từ mỗi tháng, mỗi lần một chứng từ đang làm**

- Khác ACC-VAT và ACC-FX: một tháng có thể có nhiều chứng từ đã ghi sổ. Mỗi chứng từ kết chuyển số dư **còn lại** đến cuối tháng.
- Bút toán ghi thêm vào tháng sau lần kết chuyển (kỳ vẫn mở) được kết chuyển bằng **chứng từ bổ sung**, không phải đảo rồi lập lại.
- Mỗi tháng chỉ một chứng từ chưa ghi sổ, kể cả phiếu đảo.

**5. Thứ tự tháng và đảo**

- Không lập, trình hay duyệt chứng từ (trừ phiếu đảo) của tháng M khi cuối tháng M−1 còn số dư ở các tài khoản trên hoặc ở 911. Nếu không chặn, số dư bỏ sót của tháng trước bị kết chuyển vào tháng này.
- Đảo **không** bị chặn theo thứ tự tháng (khác ACC-VAT): đảo trả số dư về đúng tháng của nó. Sau đó điều kiện trên chặn lập chứng từ mới cho các tháng sau, cho tới khi tháng đó được kết chuyển lại.
- Lúc trình và lúc duyệt, dòng tính lại từ sổ cái phải trùng chứng từ, nếu không là 409 STALE (`POST …/recalculate`).
- Duyệt cấp cuối lấy khóa độc quyền `ACCOUNT_TREE` rồi khóa xếp hàng các chứng từ kết chuyển, như ADR 0040 mục 6.

**6. Khóa kỳ chặn khi còn số dư chưa kết chuyển**

- Thêm bean `ClosingRunCloseCheck`. Khóa kỳ bị từ chối (`MEP-ACC-PERIOD-HAS-PENDING`) khi:
  - còn chứng từ kết chuyển chưa ghi sổ có ngày trong kỳ; hoặc
  - cuối kỳ còn số dư ở 521…, các tài khoản của bước `RESULT`, hoặc 911… (quên kết chuyển, hoặc có bút toán ghi thêm sau lần kết chuyển).
- Hệ quả: mọi tháng có doanh thu hay chi phí phải kết chuyển trước khi khóa. Đây là bước 6 rồi 7 của mục 4.5.

**7. Lệch so với mục 6:** thêm bước 521 → 511 và đích là 4212 (không phải 421 tổng hợp, vì TT99 không cho hạch toán vào tài khoản có con). Đặc tả mục 6 (md và docx) đã ghi bổ sung.

**8. Điều chưa làm** (chủ ý):

- **Chuyển 4212 sang 4211 đầu năm sau.** Việc này theo năm, không theo tháng, và 4212 là tài khoản bảng cân đối nên không về 0 theo logic trên. Làm thành việc riêng trước khi khóa tháng 1 của năm sau (cùng báo cáo tài chính, chỉ tiêu 421a/421b).
- **Kết quả theo từng đơn vị phụ thuộc.** Chứng từ gộp toàn tenant như ACC-VAT; `org_unit_id` chỉ là pháp nhân lập chứng từ.
- **Tính thuế TNDN.** Kế toán tự ghi 82111 trước khi kết chuyển; chứng từ bổ sung làm tăng lợi nhuận thì tự điều chỉnh 82111.
- **621, 622, 627 trong điều kiện khóa kỳ:** thêm khi có MFG-CLOSE (GĐ 3).
- **Số dư đầu kỳ (mục 11).** Chứng từ số dư đầu kỳ nên từ chối số dư khác 0 ở 5xx–8xx và 911; lợi nhuận lũy kế đầu năm nhập vào 4212. Nếu không, tháng đầu tiên bị chặn ngay. Ghi để việc nhập số dư đầu kỳ làm theo.

## Hệ quả

- Tenant đã có phải giao tay quyền `accounting.closing:*`. Tenant khởi tạo mới nhận quyền từ vai trò mẫu: kế toán viên lập, kế toán trưởng duyệt.
- Hạch toán không qua `acc.posting_rule` và không qua outbox.
- Khóa kỳ bây giờ đòi kết chuyển xong. Dữ liệu đã ghi doanh thu hay chi phí mà chưa có chứng từ kết chuyển thì phải kết chuyển trước khi khóa.
- Kỳ đã khóa trước bản phát hành này mà còn số dư ở các tài khoản trên (dữ liệu dev, staging) chặn việc lập chứng từ của tháng mở đầu tiên. Cách gỡ: mở lại các kỳ theo thứ tự ngược (có MFA, lý do) tới tháng sớm nhất còn số dư, rồi kết chuyển từ tháng đó trở đi.
- Trong mỗi bước, dòng xếp theo thứ tự tiền tố của bước (doanh thu và thu nhập trước giá vốn và chi phí, như mục 6) rồi theo số hiệu; bút toán theo đúng thứ tự dòng.
- Điểm kế toán cần đối chiếu văn bản gốc trước khi chạy với số liệu thật [CM]:
  - Phụ lục II TT99: 521 không có tài khoản con; 821 gồm 8211 (82111, 82112) và 8212.
  - Giải thích TK 511/521, 821 của TT99 và VAS 17: kết chuyển 8212 dư Có.
  - Hướng dẫn TK 421 của TT99: thời điểm chuyển 4212 sang 4211.
