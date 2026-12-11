# Bộ số liệu mẫu của GĐ 0

Doanh nghiệp mẫu theo [mục 1 của đặc tả](../../../spec/01-tom-tat-gia-dinh.md): sản xuất ghế gỗ **G01**, một pháp nhân, hai nhà máy. Bộ này qua cổng "Tạo doanh nghiệp thuê mới, nạp đủ danh mục mẫu" bằng test `TenantOnboardingIT` (`mep-core`), đọc đúng các tệp ở thư mục này.

Mọi mã số thuế là số bịa cho thử nghiệm, không thuộc doanh nghiệp thật.

## Nhập bằng tệp (`/api/import-batches`, [ADR 0030](../../../adr/0030-nhap-danh-muc-hang-loat.md))

| Tệp | Loại (`kind`) | Số dòng | Ghi chú |
|---|---|---|---|
| `kho.csv` | `WAREHOUSE` | 5 | cần đơn vị tổ chức `NM01`, `NM02` đã có |
| `khach-hang.csv` | `CUSTOMER` | 6 | vào `DRAFT`, người khác người nạp phải duyệt; một khách không có mã số thuế |
| `nha-cung-cap.csv` | `SUPPLIER` | 5 | vào `DRAFT`; một nhà cung cấp chưa có đánh giá |
| `mat-hang.csv` | `ITEM` | 9 | cần đơn vị tính `CAI`, `M3`, `LIT` đã có |

Thứ tự: đơn vị tổ chức và đơn vị tính (làm tay) → kho → mặt hàng → khách hàng, nhà cung cấp.

## Làm tay (chưa có nhập hàng loạt)

Đơn vị tổ chức (`POST /api/org-units`):

| Mã | Tên | Loại | Cha |
|---|---|---|---|
| `DN01` | Công ty TNHH Nội thất Việt Mộc | `LEGAL_ENTITY` | |
| `NM01` | Nhà máy 1 Bình Dương | `FACTORY` | `DN01` |
| `NM02` | Nhà máy 2 Bình Dương | `FACTORY` | `DN01` |

Đơn vị tính (`POST /api/uoms`): `CAI` (Cái, 0 chữ số thập phân), `M3` (Mét khối, 3), `LIT` (Lít, 2).

## Quyền cần để nhập

Một người phải giữ cả `platform.import-batch:*` và quyền tạo của loại (xem ADR 0030). Vai trò mẫu **Quản trị doanh nghiệp** có quyền nhập và tạo kho, mặt hàng nhưng **không** có `masterdata.customer:create` hay `masterdata.supplier:create`: muốn nhập khách hàng, nhà cung cấp thì giao thêm vai trò **Nhân viên bán hàng** và **Nhân viên mua hàng** cho người nạp (test làm đúng điều này). Người nạp không tự duyệt được bản nháp mình nạp (`MEP-MD-SELF-APPROVAL`).
