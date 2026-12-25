# 9. Kiến trúc kỹ thuật

**Phương án chọn:** lõi mô-đun chạy hai vai trò + một service tích hợp, trên một PostgreSQL có bản sao chỉ đọc; chưa dùng Kafka, chưa dùng Kubernetes. Mọi chứng từ ảnh hưởng sổ sách ghi vào cùng một database, nên sổ kho và sổ cái không thể lệch nhau vì lỗi truyền tin giữa các service.

## 9.1 Vì sao đây là phương án ít rủi ro nhất

| Tiêu chí | Một ứng dụng duy nhất | Lõi + service tích hợp (chọn) |
|---|---|---|
| Sổ kho luôn khớp sổ cái | Có | Có, vẫn chung một database |
| Job nặng (MRP, giá thành, lương) làm chậm màn hình nhập liệu | Có | Không, chạy ở core-worker |
| Hệ thống ngoài chậm hoặc lỗi làm treo nghiệp vụ | Có thể | Không, cách ly ở integration-gateway |
| Một tiến trình chết làm dừng cả hệ thống | Có, nếu chỉ chạy một bản | Không, core-api chạy 2 bản |
| Hạ tầng phải vận hành | Ít nhất | Ít: thêm 1 service nhỏ và 1 bản sao database |

## 9.2 Thành phần triển khai

| Thành phần | Chạy gì | Số bản | Dữ liệu |
|---|---|---|---|
| Frontend | Ứng dụng web Angular, file tĩnh qua CDN | — | — |
| core-api | JAR lõi, profile `api`: REST, nhập và duyệt chứng từ | 2, sau load balancer | PostgreSQL chính |
| core-worker | Cùng JAR, profile `worker`: hạch toán, MRP, giá thành, tính lương, job cuối kỳ, gửi việc sang gateway | 1–2 | PostgreSQL chính |
| integration-gateway | Service nhỏ: hóa đơn điện tử, ngân hàng, BHXH, máy chấm công; giữ chứng thư số, retry, giới hạn tốc độ | 1–2 | Database nhỏ riêng (nhật ký gửi/nhận) |
| Keycloak | Nhà cấp danh tính (OpenID Connect): một realm `mep` cho mọi tenant; đăng nhập, mật khẩu, đăng nhập hai lớp; cấp JWT mang `tenant_id` để gọi lõi | 1 trở lên | Database riêng của Keycloak (dev: database `keycloak` trên cùng PostgreSQL) |
| PostgreSQL | Dịch vụ managed, sao lưu khôi phục theo thời điểm (PITR) | 1 chính + 1 bản sao chỉ đọc | Module reporting đọc từ bản sao |
| Lưu trữ file | Object storage chuẩn S3 cho file đính kèm, PDF hóa đơn | — | — |

![Sơ đồ triển khai · lõi 2 vai trò, 1 gateway, 1 database chính + bản sao](images/deployment.png)

*Nội dung hình:* Người dùng (frontend Angular qua CDN) → Load balancer → core-api #1, core-api #2 (cùng một JAR `mep-core`, hai profile). core-worker (hạch toán từ outbox, MRP, giá thành, lương, job cuối kỳ) gửi việc sang integration-gateway; gateway gọi API ngoài (hóa đơn điện tử, ngân hàng, BHXH, máy chấm công) rồi ghi kết quả qua API của core-api. Lõi đọc/ghi PostgreSQL chính trong cùng transaction (chứng từ, sổ cái, outbox: mọi ghi đều ở đây); PostgreSQL chính sao chép sang bản sao chỉ đọc, module reporting đọc ở đó.

Chỉ integration-gateway nằm ngoài lõi, và nó không tự ghi sổ sách: kết quả luôn đi qua API của lõi, nên PostgreSQL chính vẫn là nơi duy nhất có số liệu kế toán.

**Công nghệ:** Java 21 (LTS), Spring Boot 4.x, Spring Modulith 2.x, PostgreSQL, Flyway, Keycloak làm nhà cấp danh tính từ đầu, không tự cấp JWT (giao diện đăng nhập bằng authorization code + PKCE; lõi dùng Spring Security làm OAuth2 resource server, chỉ nhận JWT do Keycloak cấp; integration-gateway lấy token dịch vụ bằng client credentials), Testcontainers, Docker (hai ảnh: ảnh lõi dùng chung cho core-api và core-worker, chỉ khác profile khi chạy; ảnh integration-gateway). Chạy trên 2 máy ảo hoặc dịch vụ container managed; CI/CD bằng GitHub Actions; Micrometer + Prometheus/Grafana, log JSON tập trung; health, probe và số liệu Prometheus của mỗi tiến trình chỉ mở ở một cổng quản lý riêng không cần token, nên cổng này chỉ nằm trong mạng nội bộ, không đi qua load balancer công cộng. Nên bắt đầu với Spring Boot 4.1.x vì 4.0.x hết hỗ trợ mã nguồn mở vào tháng 12/2026 (xem 9.5).

## 9.3 Cấu trúc code

```text
mep/                         một Git repo, Maven multi-module
├── mep-core/                lõi: 1 JAR, 2 profile (api | worker)
│   └── vn.mep
│       ├── platform/        tenant, iam, approval, numbering, audit, legalparam, outbox
│       ├── masterdata/      org, customer, supplier, item, warehouse
│       ├── sales/  purchasing/  inventory/
│       ├── manufacturing/   bom, routing, mrp, order, shopfloor
│       ├── quality/  hr/  maintenance/
│       ├── accounting/      gl, receivable, payable, asset, costing, tax
│       ├── finance/         cash, bank, budget, loan
│       └── reporting/       chỉ đọc, DataSource trỏ bản sao
├── mep-integration/         integration-gateway
├── mep-contracts/           DTO dùng chung giữa lõi và gateway
└── mep-web/                 frontend

sales/                       (mẫu bên trong một module)
├── SalesApi.java            interface công khai cho module khác
├── events/                  GoodsDelivered, SalesInvoiceIssued (record)
└── internal/                domain, web, infra — module khác không được chạm
```

Tổng hợp module: 12 module trong lõi và 3 module Maven nằm ngoài lõi.

| Module | Nằm ở | Gói con | Schema | Việc chính |
|---|---|---|---|---|
| platform | mep-core | tenant, iam, approval, numbering, audit, legalparam, outbox | `plt` | Tenant, phân quyền, phê duyệt, đánh số chứng từ, nhật ký, tham số pháp lý, hàng đợi sự kiện |
| masterdata | mep-core | org, customer, supplier, item, warehouse | `md` | Dữ liệu chủ; liên kết khách hàng – nhà cung cấp để bù trừ công nợ |
| sales | mep-core | pricing, quotation, order, delivery, invoice, returns | `sal` | Bảng giá, báo giá, đơn bán, giao hàng, hóa đơn điện tử, hàng trả lại |
| purchasing | mep-core | requisition, rfq, order, supplierinvoice | `pur` | Đề nghị mua, báo giá nhà cung cấp, đơn mua, đối chiếu 3 chiều |
| inventory | mep-core | movement, balance, lot, reservation, valuation | `inv` | Phiếu kho, tồn theo lô và vị trí, giữ hàng, giá xuất kho |
| manufacturing | mep-core | bom, routing, mrp, order, shopfloor | `mfg` | Định mức, quy trình công nghệ, MRP, lệnh sản xuất, báo công đoạn |
| quality | mep-core | inspection, ncr | `qms` | Kiểm tra đầu vào, trong quá trình, thành phẩm; xử lý hàng lỗi |
| maintenance | mep-core | equipment, plan, part, order, downtime | `mnt` | Thiết bị, chỉ số giờ máy, kế hoạch và phiếu bảo trì |
| hr | mep-core | personnel, timekeeping, payroll | `hr` | Hồ sơ, hợp đồng, chấm công, lương, bảo hiểm, thuế TNCN |
| accounting | mep-core | gl, receivable, payable, asset, costing, tax | `acc` | Bộ hạch toán, sổ cái, công nợ, TSCĐ, giá thành, thuế, báo cáo tài chính |
| finance | mep-core | cash, bank, budget, loan | `fin` | Thu chi, ngân hàng, dòng tiền, ngân sách, khoản vay |
| reporting | mep-core | dashboard, report | `bi` (view tổng hợp, đọc từ bản sao) | Báo cáo và dashboard, chỉ đọc |
| mep-integration | Service riêng | einvoice, bank, insurance, timeclock | Database riêng | Gateway tới hóa đơn điện tử, ngân hàng, BHXH, máy chấm công |
| mep-contracts | Thư viện | — | — | DTO dùng chung giữa lõi và gateway |
| mep-web | Frontend | — | — | Giao diện web Angular |

### Quy tắc module

- Phân hệ nghiệp vụ → masterdata → platform; không có chiều ngược lại.
- Module chỉ dùng `XxxApi` và `events` của module khác; test `ApplicationModules.of(MepApplication.class).verify()` làm hỏng build nếu vi phạm. Quy tắc này ghi cả trong `CLAUDE.md`.
- `accounting` chỉ phụ thuộc kiểu sự kiện của module khác, không gọi ngược để sửa dữ liệu nghiệp vụ.
- Mỗi module một schema PostgreSQL và một thư mục Flyway; không khóa ngoại và không join chéo schema.

## 9.4 Luồng sự kiện → bút toán (hàng đợi nằm trong PostgreSQL)

1. core-api ghi chứng từ và một dòng sự kiện vào bảng `plt.outbox_event` trong cùng transaction.
2. core-worker lấy sự kiện bằng `SELECT … FOR UPDATE SKIP LOCKED`, nên nhiều worker chạy song song không lấy trùng.
3. Worker ghi bút toán và đánh dấu sự kiện đã xử lý trong cùng một transaction: không mất, không ghi hai lần.
4. Sự kiện lỗi (thiếu quy tắc hạch toán, kỳ đã khóa) chuyển sang trạng thái lỗi để kế toán xử lý, không chặn nghiệp vụ ở kho hay bán hàng.
5. Chỉ được khóa kỳ khi không còn sự kiện chờ hoặc lỗi nào thuộc kỳ đó.

Gửi sang hệ thống ngoài đi cùng đường này: worker lấy sự kiện loại tích hợp, gọi integration-gateway qua HTTP kèm khóa idempotency; gateway làm xong thì gọi API của lõi để ghi kết quả, ví dụ số hóa đơn điện tử.

**Multi-tenant:** mọi bảng có `tenant_id`, PostgreSQL Row-Level Security lọc theo biến phiên đặt từ claim `tenant_id` trong JWT do Keycloak cấp (thuộc tính của người dùng, chỉ quản trị sửa được); lõi không nhận tenant từ đường dẫn, tham số truy vấn, header hay body; test cách ly tenant chạy trong CI. Khách hàng lớn có thể chuyển sang database riêng bằng routing DataSource mà không đổi code nghiệp vụ.

### Quy tắc kỹ thuật bắt buộc

- Tiền và số lượng dùng `BigDecimal`: VND 0 số lẻ, đơn giá và số lượng 4 số lẻ; không dùng `double`.
- Số chứng từ cấp khi duyệt (không phải khi tạo nháp), theo tenant + loại + năm của ngày chứng từ, dạng `<mã loại>-<năm>-<6 chữ số>` (ví dụ `PXK-2026-000123`), liên tục không hở.
- Bút toán đã ghi không sửa, chỉ đảo; mọi bút toán kiểm tra kỳ còn mở.
- Nhật ký thay đổi (ai, lúc nào, giá trị cũ/mới) cho dữ liệu chủ và chứng từ.

## 9.5 Rủi ro còn lại và rào chắn

| Rủi ro | Rào chắn |
|---|---|
| Sửa một module phải triển khai lại cả lõi | Rolling deploy với 2 bản core-api; feature flag cho code làm dở; migration hai bước (thêm cột trước, xóa cột cũ ở lần sau) |
| Ranh giới module bị phá dần | Test verify của Spring Modulith chặn build; cấm join chéo schema; quy tắc ghi trong CLAUDE.md |
| PostgreSQL là điểm hỏng chung | Dịch vụ managed có failover tự động, PITR, diễn tập khôi phục định kỳ |
| Job nặng tranh tài nguyên database | Chạy MRP, giá thành ngoài giờ cao điểm; giới hạn số luồng worker; báo cáo đọc bản sao |
| Hệ thống ngoài chậm hoặc lỗi | Gateway retry có giãn cách, khóa idempotency; chứng từ ở trạng thái "chờ phát hành" thay vì báo lỗi |
| Lộ dữ liệu giữa tenant | `tenant_id` + Row-Level Security; test cách ly tenant trong CI |
| Mỗi nhánh Spring Boot chỉ được hỗ trợ mã nguồn mở khoảng 13 tháng (4.0.x hết hạn 12/2026, 4.1.x hết hạn 07/2027) | Bắt đầu với 4.1.x; mỗi năm nâng lên nhánh mới; dùng Renovate hoặc Dependabot cùng bộ test đầy đủ để nâng an toàn; theo dõi CVE của Spring |

## 9.6 Khi nào tách thêm

Chưa có tín hiệu đo được thì chưa tách, vì mỗi lần tách là thêm hạ tầng và thêm rủi ro.

| Tín hiệu | Hành động |
|---|---|
| Báo cáo chậm hoặc bản sao quá tải kéo dài | Tách reporting thành service riêng với kho dữ liệu nhận qua CDC |
| Khách có xưởng mạng chập chờn hoặc cần thu dữ liệu máy | Thêm app shopfloor-edge tại xưởng |
| Bán riêng gói Nhân sự – Lương, hoặc có nhóm làm HR riêng | Tách hr thành service |
| Từ 3 service trở lên cần chung một luồng sự kiện khối lượng lớn | Lúc đó mới đưa Kafka vào |

## 9.7 Thời gian thực: độ trễ tối đa 10–20 giây

Dữ liệu hiển thị cho người dùng được phép chậm tối đa 10–20 giây, nên giao diện chỉ cần tự hỏi lại server mỗi 15 giây; riêng các kiểm tra lúc ghi vẫn đúng tức thời vì nằm trong transaction.

| Phần | Độ trễ | Cách làm |
|---|---|---|
| Giữ hàng, xuất kho, hạn mức công nợ, cấp số chứng từ | 0 giây | Khóa dòng (`SELECT … FOR UPDATE`) trong transaction |
| Thông báo chờ duyệt, trạng thái hóa đơn điện tử, tiến độ lệnh sản xuất, cảnh báo tồn tối thiểu | ≤ 15 giây | Frontend gọi `GET /api/updates?since=<version>` mỗi 15 giây |
| Bút toán sinh từ outbox | Vài giây | Worker quét outbox mỗi 2–5 giây |
| Dashboard, báo cáo trong ngày | ≤ 20 giây | Đọc bản sao chỉ đọc, cache 15 giây |
| MRP, giá thành, lương, báo cáo tài chính | Theo lô hoặc cuối kỳ | Job của core-worker |

- Endpoint `/api/updates` chỉ so số phiên bản và trả rỗng khi không có gì mới; frontend ngừng hỏi khi tab bị ẩn.
- Ước tính tải: 500 người cùng mở màn hình, hỏi mỗi 15 giây ≈ 33 request/giây, rất nhẹ với 2 bản core-api.
- Không cần WebSocket, Server-Sent Events hay LISTEN/NOTIFY; nếu sau này có màn hình cần dưới 5 giây (ví dụ bảng báo sự cố tại xưởng), chỉ chuyển riêng màn hình đó sang Server-Sent Events.
