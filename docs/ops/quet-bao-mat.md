# Quét bảo mật động (HawkScan)

`stackhawk.yml` ở thư mục gốc cấu hình HawkScan (StackHawk) quét lõi `mep-core` đang chạy. Kết quả lên https://app.stackhawk.com (ứng dụng `mep-core`, môi trường `Development`). Không đặt khóa hay mật khẩu vào file này: khóa API và tài khoản quét lấy từ biến môi trường.

## Chuẩn bị một lần

1. Cài `hawk` (6.0.0 trở lên): tải `.msi` từ `https://download.stackhawk.com/hawkdocs/hawk.manifest.json` (nhóm `windows-x64`), cài với quyền quản trị. `hawk version` phải chạy được.
2. Đặt `HAWK_API_KEY` trong biến môi trường của người dùng (không commit, không dán vào chat). Mọi lệnh `hawk` đọc khóa qua `API_KEY=$HAWK_API_KEY` (PowerShell: `$env:API_KEY = $env:HAWK_API_KEY`).

## Chạy quét

Quét ghi dữ liệu thử vào database (các `POST` của nó), nên chạy trên stack riêng, không dùng project `mep` (dữ liệu dev):

```powershell
$env:POSTGRES_PORT='57440'; $env:KEYCLOAK_PORT='8390'
docker compose -p mep-hawk up -d
$env:MEP_DB_URL='jdbc:postgresql://localhost:57440/mep'; $env:MEP_OIDC_ISSUER='http://localhost:8390/realms/mep'
java -Xmx768m -jar mep-core/target/mep-core-0.1.0-SNAPSHOT.jar --spring.profiles.active=api,dev
```

Profile `dev` là bắt buộc: lõi chỉ nhận token của client `mep-dev-cli` khi chạy profile này, và `application-dev.yml` cấp quyền cho người dùng mẫu. Quét bằng `admin.a` (có quyền quản trị và danh mục dữ liệu chủ); mật khẩu dev trùng tên đăng nhập, chỉ dành cho máy dev.

```powershell
$env:API_KEY = $env:HAWK_API_KEY
$env:SCAN_USERNAME='admin.a'; $env:SCAN_PASSWORD='admin.a'
$env:OIDC_TOKEN_ENDPOINT='http://localhost:8390/realms/mep/protocol/openid-connect/token'
$env:COMMIT_SHA=(git rev-parse HEAD); $env:BRANCH_NAME=(git rev-parse --abbrev-ref HEAD)
hawk validate config stackhawk.yml
hawk validate api stackhawk.yml
hawk perch start stackhawk.yml     # bắt buộc trước validate auth; xong thì: hawk perch stop
hawk validate auth stackhawk.yml
hawk scan stackhawk.yml --hawk-mem 1g
```

Dọn sau khi quét: dừng JVM của lõi, rồi `docker compose -p mep-hawk down -v` (chỉ project `mep-hawk`, không bao giờ project `mep`).

## Điểm cần biết

- **Token:** Keycloak trả `access_token`; khối `tokenExtraction` (`$.access_token`) là bắt buộc, thiếu thì HawkScan báo "No token found" và không gắn `Authorization`.
- **`hawk validate auth` treo** nếu chưa `hawk perch start`; tiến trình `java` của engine nằm ở `~\.hawk\bin\jdk` và có thể mồ côi, giữ khóa thư mục phiên (`perch start` báo "being used by another process"): dừng đúng tiến trình đó.
- **`POST` thiếu `Idempotency-Key`:** mọi `POST /api/**` của người dùng bắt buộc có khóa (ADR 0014), HawkScan không tự sinh nên các `POST` của nó bị 400 trước khi tới service. Phủ `POST` của lần quét này vì thế thấp: các lỗi ở thân `POST` chưa được thử. Hướng cải thiện: một script `hawkAddOn` gắn khóa duy nhất cho mỗi request.
- **`/api/operator/**`** chỉ nhận client dịch vụ, token người dùng nhận 403: được quét nhưng không đi sâu.
- **RAM:** heap mặc định của engine là 9 GB; máy dev ít RAM thì hạ bằng `--hawk-mem`.
- **"Scan error" ngay lần quét đầu:** chạy `hawk perch stop` sát trước `hawk scan` (hoặc để engine perch còn dở) làm lần quét đầu thoát mã 1 với một lỗi `unknown` và không có phát hiện nào; chạy lại `hawk scan` là bình thường. Chạy `--json-output` ra thân lỗi này, bỏ cờ đó để thấy log của engine.
- **Lần quét 2026-12-15** (sau lát 1 việc 4 GĐ 1, thêm `/api/receipts`, `/api/cash-accounts`): 351 URL được thăm, đăng nhập thành công, 0 High, 0 Medium, 19 Low cùng một loại "Insecure HTTP Method - DELETE" ở `OPTIONS` của các đường `/{id}` có `DELETE` có chủ ý (vai trò, phiếu kế toán nháp, chứng từ bù trừ nháp, phiếu thu nháp), giống kết quả đầu tiên; chưa đánh dấu trên nền tảng.
- **Kết quả đầu tiên** (commit `fc7f2d7`): 81 đường dẫn, mọi đường trong `openapi.json` đều được thăm, 2 phát hiện mức Low cùng loại ("Insecure HTTP Method - DELETE" ở `OPTIONS /api/roles/{id}`): `DELETE` là phương thức có chủ ý (xóa vai trò), không token bị 401, thiếu `If-Match` bị 428.
