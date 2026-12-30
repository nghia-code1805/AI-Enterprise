# Mã lỗi của API

Mọi lỗi của API lõi trả về dạng `application/problem+json` (RFC 9457) kèm một **mã lỗi ổn định**. Giao diện và tích hợp rẽ nhánh theo `code`, không theo `detail` (câu chữ có thể đổi) và không theo `title`. Quyết định ở [ADR 0014](../adr/0014-quy-uoc-rest-api.md); mã dùng chung nằm ở `vn.mep.platform.kernel.CommonErrorCode` (nhóm `API`) `DocumentErrorCode` (nhóm `PLT`, khung chứng từ) và `vn.mep.platform.internal.iam.AccessErrorCode` (nhóm `PLT`, người dùng và vai trò) và `vn.mep.platform.internal.tenant.TenantErrorCode` (nhóm `PLT`, sổ tenant), và `ErrorCodeCatalogTest` làm hỏng build theo cả hai chiều: mã có trong bốn enum đó mà thiếu dòng ở bảng dưới đây, hoặc mã `MEP-API-*`/`MEP-PLT-*` có ở bảng mà không còn trong enum.

## Dạng thân lỗi

```json
{
  "type": "urn:mep:problem:MEP-API-VALIDATION",
  "title": "Dữ liệu không hợp lệ",
  "status": 400,
  "detail": "Dữ liệu gửi lên có 2 lỗi, xem chi tiết ở từng ô.",
  "instance": "/api/sales-orders",
  "code": "MEP-API-VALIDATION",
  "traceId": "4bf92f3577b34da6a3ce929d0e0e4736",
  "errors": [
    { "field": "lines[0].quantity", "message": "Số lượng phải lớn hơn 0" },
    { "field": "customerId", "message": "Phải chọn khách hàng" }
  ]
}
```

Hình dạng này có trong `docs/api/openapi.json` ở schema `ProblemDetail` (và `FieldViolation` cho phần tử của `errors`): cả tám member đều bắt buộc, và mọi operation khai nó làm phản hồi `default` kiểu `application/problem+json`, nên client sinh từ tài liệu dùng một kiểu lỗi duy nhất.

| Member | Ý nghĩa |
|---|---|
| `type` | `urn:mep:problem:<code>`; ổn định như `code`. |
| `title` | Tiêu đề tiếng Việt của loại lỗi, cùng một chuỗi cho mỗi mã (cột "Tiêu đề" dưới đây). |
| `status` | Mã HTTP; khớp status của phản hồi. |
| `detail` | Câu tiếng Việt cụ thể, hiển thị được cho người dùng. |
| `instance` | Đường dẫn của request, không kèm query. |
| `code` | Mã lỗi `MEP-…`. |
| `traceId` | 32 ký tự hex thường; người dùng đọc cho bộ phận hỗ trợ để tra log. Cũng có ở request attribute `vn.mep.traceId` và MDC `traceId`. |
| `errors` | Luôn có mặt; mảng rỗng khi không có lỗi theo field. Mỗi phần tử `{ "field", "message" }`. |

Thân lỗi không bao giờ chứa tên lớp Java, stack, thông điệp gốc của ngoại lệ, tên ràng buộc database hay câu SQL.

## Mã lỗi chung (nhóm `API`)

| Mã | HTTP | Tiêu đề | Khi nào | Giao diện nên |
|---|---|---|---|---|
| `MEP-API-VALIDATION` | 400 | Dữ liệu không hợp lệ | Dữ liệu gửi lên vi phạm ràng buộc kiểm tra; `errors[]` liệt kê từng field. | Tô đỏ các ô theo `errors[].field`, hiển thị `message` cạnh ô. |
| `MEP-API-MALFORMED-BODY` | 400 | Nội dung gửi lên không đọc được | Thân không phải JSON hợp lệ, sai kiểu dữ liệu, hoặc có field lạ (kể cả `tenantId`). | Coi là lỗi lập trình giao diện: báo lỗi chung và ghi lại `traceId`. |
| `MEP-API-INVALID-PARAMETER` | 400 | Tham số không hợp lệ | Tham số query, path hoặc header sai dạng: `size` ngoài 1–200, `sort` không thuộc danh sách cho phép, `cursor` hỏng, `If-Match` sai dạng (không phải `"<số>"` hay `W/"<số>"`; không nhận `*` và danh sách). | Báo lỗi chung; không tự thử lại với cùng giá trị. |
| `MEP-API-IDEMPOTENCY-KEY-INVALID` | 400 | Thiếu hoặc sai khóa chống gửi trùng | `POST` thiếu `Idempotency-Key` hoặc khóa không phải 1–128 ký tự `[A-Za-z0-9._:-]`. | Lỗi lập trình giao diện: sinh khóa (UUID) cho mỗi lần người dùng bấm gửi. |
| `MEP-API-REQUEST-REJECTED` | 400 hoặc status thật | Yêu cầu bị từ chối | Mã dự phòng cho lỗi 4xx chưa có mã riêng (ví dụ `ResponseStatusException(418)`, hoặc 409 chung không phải xung đột phiên bản: khi đó `status` là 409 còn mã vẫn là mã này). Với mã này `status` của thân lỗi là status thật; 400 chỉ là giá trị danh nghĩa của enum. | Hiển thị `detail`; không rẽ nhánh theo status. |
| `MEP-API-UNAUTHENTICATED` | 401 | Chưa đăng nhập hoặc phiên đã hết hạn | Thiếu token, token sai hoặc hết hạn. | Chuyển sang đăng nhập lại, sau đăng nhập quay về trang cũ. |
| `MEP-API-FORBIDDEN` | 403 | Không có quyền thực hiện | Đã đăng nhập nhưng thiếu quyền của thao tác. | Báo "không có quyền", ẩn hoặc vô hiệu nút tương ứng; không đăng nhập lại. |
| `MEP-API-NOT-FOUND` | 404 | Không tìm thấy | Đường dẫn không tồn tại hoặc bản ghi không có (kể cả bản ghi của tenant khác: không phân biệt để không lộ sự tồn tại). | Hiển thị trang "không tìm thấy" hoặc làm mới danh sách. |
| `MEP-API-METHOD-NOT-ALLOWED` | 405 | Phương thức không được hỗ trợ | Đường dẫn có nhưng không nhận phương thức HTTP này. | Lỗi lập trình giao diện: báo lỗi chung. |
| `MEP-API-NOT-ACCEPTABLE` | 406 | Không trả được định dạng yêu cầu | Header `Accept` đòi định dạng lõi không sinh được. | Lỗi lập trình giao diện: báo lỗi chung. |
| `MEP-API-CONFLICT` | 409 | Dữ liệu đã bị người khác sửa | `If-Match` lệch phiên bản hoặc khóa lạc quan thất bại: người khác đã sửa bản ghi này. Chỉ hai trường hợp đó: 409 chung của code khác (ví dụ `ResponseStatusException(409)`) là `MEP-API-REQUEST-REJECTED`. | Hộp thoại "Dữ liệu đã bị người khác sửa"; tải lại bản ghi để người dùng xem và sửa lại; không tự ghi đè. |
| `MEP-API-DATA-INTEGRITY` | 409 | Dữ liệu vi phạm ràng buộc | Vi phạm ràng buộc database (trùng mã, khóa ngoại…) mà service không bắt thành lỗi nghiệp vụ riêng. | Hiển thị `detail`; mã nghiệp vụ cụ thể hơn của module (nếu có) ưu tiên hơn mã này. |
| `MEP-API-IDEMPOTENCY-IN-PROGRESS` | 409 | Yêu cầu trùng đang được xử lý | Cùng `Idempotency-Key` đang chạy ở request khác và request này chờ khóa của chính khóa đó quá hạn (`lock_timeout`). Chỉ xảy ra ở bước chờ khóa chống gửi trùng. | Chờ vài giây rồi gửi lại **cùng khóa**; không sinh khóa mới. |
| `MEP-API-PAYLOAD-TOO-LARGE` | 413 | Nội dung gửi lên quá lớn | Thân yêu cầu vượt giới hạn (1 MiB với `POST` có `Idempotency-Key`). | Báo cho người dùng giảm kích thước dữ liệu. |
| `MEP-API-UNSUPPORTED-MEDIA-TYPE` | 415 | Kiểu nội dung không được hỗ trợ | `Content-Type` của yêu cầu không được hỗ trợ. | Lỗi lập trình giao diện: báo lỗi chung. |
| `MEP-API-IDEMPOTENCY-KEY-REUSED` | 422 | Khóa chống gửi trùng đã dùng cho yêu cầu khác | Cùng `Idempotency-Key` nhưng đường dẫn, query hoặc nội dung khác lần trước. | Lỗi lập trình giao diện: mỗi yêu cầu khác nhau phải có khóa khác nhau. |
| `MEP-API-PRECONDITION-REQUIRED` | 428 | Thiếu phiên bản dữ liệu (If-Match) | `PUT`/`PATCH`/`DELETE` trên bản ghi có phiên bản mà thiếu `If-Match`. | Lỗi lập trình giao diện: gửi `If-Match` bằng `ETag` đã nhận ở lần đọc trước. |
| `MEP-API-INTERNAL` | 500 | Lỗi hệ thống | Lỗi không lường trước. Thân không lộ nguyên nhân; log của lõi có `traceId` cùng stack. | Báo lỗi chung kèm `traceId` để người dùng đọc cho bộ phận hỗ trợ. |
| `MEP-API-BUSY` | 503 | Hệ thống đang bận, vui lòng thử lại | Tài nguyên chưa sẵn sàng, thử lại sau được: hết thời gian chờ khóa dòng hoặc quá thời gian câu lệnh (`lock_timeout`, `statement_timeout`), xung đột tuần tự hóa hay deadlock, pool kết nối cạn (chờ kết nối quá 5 giây), database mất kết nối hoặc quá nhiều kết nối. Không phải khóa chống gửi trùng: trường hợp đó là `MEP-API-IDEMPOTENCY-IN-PROGRESS`. Ghi log `WARN`, không `ERROR`. | Báo "thử lại sau" và cho bấm thử lại; với thao tác ghi, thử lại bằng **cùng** `Idempotency-Key`. |

## Mã lỗi của khung chứng từ (nhóm `PLT`)

Do `vn.mep.platform.kernel.DocumentErrorCode` khai (đặt ở `kernel` chứ không ở `internal`, vì mọi chứng từ kế thừa `DocumentEntity` và ném các mã này; xem [ADR 0017](../adr/0017-co-che-nghiep-vu-dung-chung.md), mục "Khung chứng từ"). `ErrorCodeCatalogTest` kiểm bảng này theo cả hai chiều như bảng trên.

| Mã | HTTP | Tiêu đề | Khi nào | Giao diện nên |
|---|---|---|---|---|
| `MEP-PLT-DOCUMENT-INVALID-STATE` | 409 | Trạng thái chứng từ không cho phép thao tác này | Thao tác không hợp với trạng thái hiện tại của chứng từ: gửi duyệt hoặc sửa chứng từ không còn là nháp, duyệt chứng từ không ở trạng thái chờ duyệt, ghi sổ chứng từ chưa duyệt; hoặc database chặn (xóa chứng từ không phải nháp, sửa chứng từ đã ghi sổ hay dòng của nó, lùi trạng thái đã duyệt). Chứng từ đã ghi sổ thì không sửa, không xóa, chỉ lập chứng từ đảo. Khi database là bên chặn (không đi qua kiểm tra của ứng dụng), `detail` là một câu cố định đúng cho mọi trạng thái bị chặn (không còn là Nháp nên không sửa, xóa, lùi trạng thái; đang chờ duyệt thì trả về Nháp rồi sửa; đã duyệt hoặc đã ghi sổ thì lập chứng từ đảo), không có tên bảng hay id dòng. | Tải lại chứng từ (có thể người khác vừa đổi trạng thái) rồi hiển thị trạng thái hiện tại; chứng từ đang chờ duyệt thì gợi ý trả về Nháp để sửa, chứng từ đã duyệt hoặc đã ghi sổ thì gợi ý lập chứng từ đảo. |
| `MEP-PLT-SELF-APPROVAL` | 403 | Người lập không được tự duyệt chứng từ | Người duyệt chính là người lập chứng từ (`created_by`). Kiểm trước khi hỏi luồng duyệt và trước khi cấp số, nên chứng từ không đổi. | Báo "cần người khác duyệt"; ẩn hoặc vô hiệu nút Duyệt với người lập; không đăng nhập lại. |
| `MEP-PLT-SEPARATION-VIOLATION` | 403 | Người duyệt không được duyệt chứng từ này vì đã tham gia xử lý nó | Người duyệt đã sửa chứng từ hoặc dòng của nó, đã trình, hoặc đã duyệt một cấp khác của cùng lượt trình (theo mức tách nhiệm của loại chứng từ, [ADR 0022](../adr/0022-tach-nhiem-nguoi-duyet-da-sua-hoac-trinh.md)); ngoại lệ của Giám đốc không bỏ được trường hợp đã duyệt một cấp khác; cũng khi xin duyệt bằng ngoại lệ mà doanh nghiệp chưa bật ngoại lệ, người duyệt thiếu quyền `platform.separation-exception:approve` hoặc lý do ngắn hơn 10 hay dài hơn 500 ký tự. `errors[]` liệt kê các hành động xung đột. Chứng từ không đổi. | Báo "cần người khác duyệt"; Giám đốc đã bật ngoại lệ thì mở hộp thoại nhập lý do rồi gửi lại với lý do; không đăng nhập lại. |
| `MEP-PLT-APPROVER-NOT-ELIGIBLE` | 403 | Người duyệt không giữ vai trò của cấp duyệt hiện tại | Luồng duyệt của doanh nghiệp (`plt.approval_flow`) đòi cấp hiện tại do người giữ một vai trò duyệt, và người duyệt không giữ vai trò đó ở đơn vị của chứng từ. Chứng từ không đổi. | Báo "chưa đến lượt hoặc không thuộc vai trò duyệt cấp này"; ẩn nút Duyệt với người không thuộc vai trò. |
| `MEP-PLT-APPROVAL-FLOW-MISSING` | 422 | Chưa cấu hình luồng duyệt cho chứng từ này | Chứng từ chỉ được duyệt theo một luồng đã cấu hình (ví dụ đơn bán vượt hạn mức công nợ đi luồng `SALES_ORDER_EXCEPTION`, GĐ 2) mà doanh nghiệp chưa có luồng đang dùng nào khớp loại luồng và giá trị của nó, lúc trình hoặc lúc duyệt (luồng bị ngừng dùng sau khi trình). Chứng từ không đổi. | Báo "chưa cấu hình luồng duyệt"; người quản trị thêm luồng ở `/api/approval-flows` rồi trình hoặc duyệt lại. |
| `MEP-PLT-NUMBERING-UNAVAILABLE` | 503 | Chưa cấp được số chứng từ | Duyệt chứng từ cần cấp số nhưng số kế tiếp của dãy dài quá 30 ký tự (dãy một năm vượt giới hạn) hoặc context không có bộ cấp số. Chứng từ giữ nguyên trạng thái chờ duyệt. Với dãy vượt giới hạn hoặc ngày chứng từ ngoài khoảng năm 1900–9999, thử lại không giúp gì. | Báo "chưa cấp được số chứng từ, thử lại sau"; nếu lặp lại thì báo quản trị cùng `traceId` (dãy số vượt giới hạn độ dài). |

## Mã lỗi của quản lý người dùng, vai trò và quyền (nhóm `PLT`)

Do `vn.mep.platform.internal.iam.AccessErrorCode` khai ([ADR 0020](../adr/0020-nguoi-dung-vai-tro-quyen-va-pham-vi-du-lieu.md)); `ErrorCodeCatalogTest` giữ khớp hai chiều như hai nhóm trên.

| Mã | HTTP | Tiêu đề | Khi nào | Giao diện nên |
|---|---|---|---|---|
| `MEP-PLT-DUTY-CONFLICT` | 422 | Giao quyền này làm một người giữ cả hai phía của cặp việc cần tách nhiệm | Giao vai trò, hoặc đổi quyền của một vai trò đang có người giữ, làm một người giữ cả hai phía của một cặp việc ở mục 10.3 (ví dụ tính lương và duyệt chi lương) mà chưa có ngoại lệ còn hiệu lực. `errors[]` liệt kê từng cặp (`field` là mã cặp `SOD-…`, `message` nêu người và tên cặp). Không có gì được ghi. | Hiện cảnh báo kèm danh sách cặp; người có quyền `platform.user-role:approve` (Giám đốc) được hỏi xác nhận kèm lý do rồi gửi lại cùng yêu cầu có `exception.reason`; người khác báo cần Giám đốc xác nhận. |
| `MEP-PLT-DUTY-EXCEPTION-FORBIDDEN` | 403 | Không có quyền xác nhận ngoại lệ tách nhiệm | Yêu cầu có `exception` nhưng người gọi không giữ `platform.user-role:approve`, hoặc thiếu lý do. | Ẩn nút xác nhận ngoại lệ với người không có quyền; báo cần Giám đốc xác nhận. |
| `MEP-PLT-UNKNOWN-PERMISSION` | 422 | Mã quyền không có trong danh mục | Tập quyền gửi lên có mã không có trong `plt.permission`. `errors[]` nêu từng mã lạ. | Tải lại danh mục quyền (`GET /api/permissions`) rồi chọn lại; đây là lỗi lập trình nếu mã lấy từ danh mục. |
| `MEP-PLT-ROLE-IN-USE` | 409 | Vai trò đang được giao cho người dùng | Xóa vai trò còn đang giao cho ít nhất một người. | Báo phải thu hồi vai trò khỏi người dùng trước khi xóa. |
| `MEP-PLT-ROLE-NAME-TAKEN` | 409 | Tên vai trò đã được dùng | Tạo hoặc đổi tên vai trò trùng tên vai trò khác của doanh nghiệp. | Tô đỏ ô tên, yêu cầu chọn tên khác. |
| `MEP-PLT-ROLE-ALREADY-ASSIGNED` | 409 | Người dùng đã được giao vai trò này ở phạm vi này | Giao lại đúng vai trò và đúng phạm vi đơn vị (hoặc toàn tenant) đã có. | Tải lại danh sách vai trò của người dùng. |
| `MEP-PLT-USER-ALREADY-REGISTERED` | 409 | Người dùng đã có hồ sơ | Đăng ký hồ sơ cho tài khoản Keycloak (`userId` là `sub`) đã có hồ sơ ở doanh nghiệp. | Mở hồ sơ hiện có thay vì tạo mới. |
| `MEP-PLT-ORG-UNIT-NOT-FOUND` | 422 | Đơn vị tổ chức của phạm vi không có hoặc đã ngừng dùng | Giao vai trò (`POST /api/users/{id}/roles`) kèm `orgUnitId` không có trong doanh nghiệp hoặc đã `INACTIVE` ([ADR 0028](../adr/0028-du-lieu-chu-md.md)). | Tải lại cây tổ chức rồi chọn lại phạm vi. |
| `MEP-PLT-MFA-REQUIRED` | 401 | Cần xác thực hai lớp cho thao tác này | Người dùng giữ quyền cần đăng nhập hai lớp (duyệt chi, khóa kỳ, quản trị…) nhưng token của request chưa đạt mức `acr` hoặc lần đăng nhập gốc đã quá `max-age` (ADR 0023, RFC 9470). Kèm header `WWW-Authenticate: Bearer error="insufficient_user_authentication", acr_values, max_age` và thuộc tính `acr_values`, `max_age` ở thân. Người không giữ quyền không nhận mã này mà nhận 403. | Không tự chuyển sang trang đăng nhập (mất dữ liệu đang nhập, `POST` không gửi lại tự động được): hiện thông báo kèm nút "Xác thực" đăng nhập lại với `acr_values` và `max_age` của lỗi, rồi người dùng gửi lại. |
| `MEP-PLT-SELF-DISABLE` | 422 | Không thể tự vô hiệu hóa tài khoản của mình | Người dùng đặt trạng thái `DISABLED` cho chính hồ sơ của mình. | Báo cần người khác vô hiệu hóa; ẩn lựa chọn này trên hồ sơ của chính mình. |
| `MEP-PLT-SELF-GRANT` | 422 | Không tự nâng quyền cho mình được | Người dùng tự giao vai trò cho mình, hoặc thêm quyền vào vai trò mình đang giữ, khi doanh nghiệp còn quản trị viên khác làm được việc đó. Doanh nghiệp chỉ có một quản trị viên thì không bị chặn. | Hiện `detail`: nhờ một quản trị viên khác. |
| `MEP-PLT-LAST-ADMIN` | 422 | Doanh nghiệp phải còn ít nhất một người quản trị | Thu hồi vai trò, đổi quyền của vai trò, vô hiệu hóa hoặc khóa người dùng mà sau đó không còn ai đang hoạt động xem được người dùng, vai trò và giao được vai trò ở toàn doanh nghiệp. | Hiện `detail`: giao vai trò quản trị cho người khác trước. |

## Mã lỗi của sổ tenant (nhóm `PLT`)

Do `vn.mep.platform.internal.tenant.TenantErrorCode` khai ([ADR 0021](../adr/0021-so-tenant-plt-tenant.md)); `ErrorCodeCatalogTest` giữ khớp hai chiều như các nhóm trên.

| Mã | HTTP | Tiêu đề | Khi nào | Giao diện nên |
|---|---|---|---|---|
| `MEP-PLT-TENANT-INACTIVE` | 403 | Doanh nghiệp chưa được kích hoạt hoặc đang tạm ngưng | Tenant trong token chưa đăng ký ở `plt.tenant` hoặc đang `SUSPENDED`; kiểm ở mọi request của người dùng, trước controller (không phân biệt hai trường hợp để không lộ tenant có tồn tại hay không). Tạm ngưng có hiệu lực chậm nhất `mep.tenant.status-cache-ttl` (30 giây) ở bản api khác bản đã xử lý lệnh. | Báo "doanh nghiệp đang tạm ngưng, liên hệ bên cung cấp dịch vụ", không đăng nhập lại và không thử lại tự động. |
| `MEP-PLT-TENANT-CODE-TAKEN` | 409 | Mã doanh nghiệp đã được đăng ký | Bên vận hành đăng ký tenant (`POST /api/operator/tenants`) với mã đã có; gửi lại một yêu cầu đã thành công (mất phản hồi) cũng ra mã này mà không kèm `id` của tenant đã tạo: bên vận hành tra `id` ở `plt.tenant_event` hay log của lần gọi đầu, chưa có API tra theo mã (ADR 0021, Hệ quả). | Chỉ dành cho công cụ vận hành: báo mã đã dùng. |

## Mã lỗi của tham số pháp lý (nhóm `PLT`)

Do `vn.mep.platform.internal.legalparam.LegalParamErrorCode` khai ([ADR 0027](../adr/0027-tham-so-phap-ly-chi-ben-van-hanh-ghi.md)); `ErrorCodeCatalogTest` giữ khớp hai chiều như các nhóm trên.

| Mã | HTTP | Tiêu đề | Khi nào | Giao diện nên |
|---|---|---|---|---|
| `MEP-PLT-LEGAL-PARAM-NOT-FOUND` | 422 | Chưa có tham số pháp lý có hiệu lực ở ngày này | `PlatformApi.legalParam(khóa, vùng, ngày)` không có dòng hiệu lực: khóa chưa nạp, ngày trước dòng đầu tiên, vùng không có, hoặc dòng mới nhất đã hết hạn (`effective_to`) mà không có dòng thay. Là dữ liệu cấu hình thiếu chứ không phải lỗi của người gọi, nên tính thuế hay lương dừng thay vì dùng một con số đoán; bên vận hành thêm dòng bằng `POST /api/operator/legal-params`. | Hiện `detail` (`show-detail`). |
| `MEP-PLT-LEGAL-PARAM-UNIT-MISMATCH` | 409 | Đơn vị khác với các dòng đã có của khóa này | Bên vận hành thêm dòng cho khóa đã có nhưng đổi đơn vị (`PERCENT`, `VND`, `MULTIPLE`): chặn nhầm từ phần trăm sang đồng. Muốn đổi đơn vị thì dùng khóa mới. | Hiện `detail` (`show-detail`). |

## Mã lỗi của yêu cầu tài khoản (nhóm `PLT`)

Do `vn.mep.platform.internal.account.AccountRequestErrorCode` khai ([ADR 0024](../adr/0024-tai-khoan-nguoi-dung-hang-doi-yeu-cau.md)); `ErrorCodeCatalogTest` giữ khớp hai chiều như các nhóm trên.

| Mã | HTTP | Tiêu đề | Khi nào | Giao diện nên |
|---|---|---|---|---|
| `MEP-PLT-ACCOUNT-REQUEST-DUPLICATE` | 409 | Đã có yêu cầu đang xử lý cho tên đăng nhập hoặc người dùng này | Quản trị doanh nghiệp gửi yêu cầu tạo tài khoản cho tên đăng nhập (không phân biệt hoa thường) đang có yêu cầu `PENDING`/`CLAIMED`, hoặc yêu cầu khóa người dùng đang có yêu cầu khóa mở. Nhập CSV không ném mã này: dòng trùng được báo `DUPLICATE` trong kết quả từng dòng. | Hiện `detail` (`show-detail`). |
| `MEP-PLT-ACCOUNT-REQUEST-LIMIT` | 422 | Quá nhiều yêu cầu tài khoản đang chờ xử lý | Doanh nghiệp đã có `mep.account-requests.max-open` (mặc định 200) yêu cầu `PENDING`/`CLAIMED`: chặn làm ngập hàng đợi của bên vận hành; chờ bên vận hành xử lý bớt rồi gửi lại. | Hiện `detail` (`show-detail`). |
| `MEP-PLT-ACCOUNT-REQUEST-ACCOUNT-TAKEN` | 409 | Tài khoản đã thuộc về doanh nghiệp khác | Bên vận hành báo xong (`POST /api/operator/account-requests/{id}/complete`) với `keycloakSub` đã là hồ sơ người dùng của doanh nghiệp khác (gõ nhầm, hoặc tài khoản Keycloak dùng chung): id hồ sơ là khóa chính toàn bảng nên không tạo được. Yêu cầu giữ nguyên `CLAIMED`, bên vận hành báo lại với tài khoản đúng. | Chỉ dành cho công cụ vận hành: báo lỗi cho người xử lý. |
| `MEP-PLT-ACCOUNT-REQUEST-INVALID-STATE` | 409 | Yêu cầu không ở trạng thái cho phép thao tác này | Bên vận hành nhận yêu cầu không còn `PENDING`, báo xong yêu cầu chưa nhận hoặc do bên khác nhận, hoặc từ chối yêu cầu đã xong hoặc do bên khác nhận (`/api/operator/account-requests/{id}/…`); gửi lại một thao tác đã thành công cũng ra mã này. | Chỉ dành cho công cụ vận hành: tải lại hàng đợi. |

## Mã lỗi của nhập danh mục hàng loạt (nhóm `PLT`)

Do `vn.mep.platform.internal.importing.ImportErrorCode` khai ([ADR 0030](../adr/0030-nhap-danh-muc-hang-loat.md)); `ErrorCodeCatalogTest` giữ khớp hai chiều như các nhóm trên. Ngoài các mã này, ghi chính thức bị từ chối `MEP-API-FORBIDDEN` khi người bấm ghi không phải người đã tải tệp lên.

| Mã | HTTP | Tiêu đề | Khi nào | Giao diện nên |
|---|---|---|---|---|
| `MEP-PLT-IMPORT-UNKNOWN-KIND` | 400 | Loại danh mục không nhập hàng loạt được | `kind` của `GET /api/import-templates/{kind}` hoặc `POST /api/import-batches` không phải một trong `CUSTOMER`, `SUPPLIER`, `ITEM`, `WAREHOUSE` (xem `GET /api/import-kinds`). | Hiện `detail` (`show-detail`). |
| `MEP-PLT-IMPORT-FILE-INVALID` | 400 | Tệp nhập không hợp lệ | Tệp rỗng, không đọc được (không phải UTF-8 với CSV; hỏng hoặc không phải bảng tính với .xlsx; zip giải nén quá lớn), thiếu cột bắt buộc hay có cột lạ ở dòng tiêu đề, quá số dòng tối đa (`mep.imports.max-rows`, mặc định 2000). Lỗi của riêng từng dòng không ra mã này: lô vẫn được tạo kèm tệp lỗi. | Hiện `detail` (`show-detail`). |
| `MEP-PLT-IMPORT-DUPLICATE-FILE` | 409 | Tệp này đã được nạp trước đó | Cùng nội dung tệp (SHA-256), cùng loại danh mục với một lô còn `STAGED` hoặc đã `COMMITTED` của doanh nghiệp (mục 11.3: nạp lại không tạo bản ghi trùng). Hủy lô cũ nếu muốn nạp lại. `errors[]` có một dòng `existingBatchId`, `message` là mã lô cũ. | Hiện `detail` (`show-detail`). |
| `MEP-PLT-IMPORT-HAS-ERRORS` | 409 | Lô nhập còn dòng lỗi | Ghi chính thức (`POST /api/import-batches/{id}/commit`) khi lô còn dòng lỗi từ lúc nạp, hoặc dữ liệu đã đổi từ lúc nạp nên kiểm lại ra lỗi (ví dụ mã vừa bị dùng). `errors[]` nêu tối đa 20 lỗi đầu; các lỗi phát hiện lúc ghi chỉ có trong `errors[]` này (không lưu): sửa tệp, hủy lô và nạp lại. Không đổi gì ở dữ liệu thật. | Hiện `detail` (`show-detail`). |
| `MEP-PLT-IMPORT-NOT-STAGED` | 409 | Lô nhập không còn ở vùng tạm | Ghi, hủy hoặc tải tệp lỗi của lô đã `COMMITTED` hay `CANCELLED`. | Hiện `detail` (`show-detail`). |
| `MEP-PLT-IMPORT-TOO-MANY-OPEN` | 422 | Quá nhiều lô nhập đang chờ ghi | Doanh nghiệp đã có `mep.imports.max-open-batches` (mặc định 20) lô `STAGED`; ghi hoặc hủy bớt. Tính cả lô của bộ phận khác mà người gọi không thấy. | Hiện `detail` (`show-detail`). |

## Mã lỗi của luồng duyệt (nhóm `PLT`)

Do `vn.mep.platform.internal.approval.ApprovalErrorCode` khai ([ADR 0022](../adr/0022-tach-nhiem-nguoi-duyet-da-sua-hoac-trinh.md)); `ErrorCodeCatalogTest` giữ khớp hai chiều như các nhóm trên.

| Mã | HTTP | Tiêu đề | Khi nào | Giao diện nên |
|---|---|---|---|---|
| `MEP-PLT-APPROVAL-FLOW-NAME-TAKEN` | 409 | Tên luồng duyệt đã được dùng cho loại chứng từ này | Tạo hoặc đổi tên luồng trùng tên một luồng khác của cùng loại chứng từ trong doanh nghiệp. | Báo ở ô tên, giữ nguyên các ô khác. |
| `MEP-PLT-APPROVAL-FLOW-ROLE-UNKNOWN` | 422 | Vai trò của cấp duyệt không có trong doanh nghiệp | Một cấp duyệt trỏ tới vai trò không tồn tại (đã xóa, hoặc của doanh nghiệp khác). | Tải lại danh sách vai trò rồi chọn lại. |

## Mã lỗi của dữ liệu chủ (nhóm `MD`)

Do `vn.mep.masterdata.internal.MasterDataErrorCode` khai ([ADR 0028](../adr/0028-du-lieu-chu-md.md)); `ErrorCodeCatalogTest` giữ khớp hai chiều như các nhóm trên.

| Mã | HTTP | Tiêu đề | Khi nào | Giao diện nên |
|---|---|---|---|---|
| `MEP-MD-CODE-TAKEN` | 409 | Mã đã được dùng | Tạo đơn vị tổ chức, đơn vị tính, kho, mặt hàng với mã đã có trong doanh nghiệp, hoặc vị trí với mã đã có trong cùng kho; thêm quy đổi cho một đơn vị mà mặt hàng đã có quy đổi đang dùng (không có ô mã: báo ở ô đơn vị, gợi ý ngừng dùng dòng cũ trước). | Báo ở ô mã (hoặc ô đơn vị của quy đổi), giữ nguyên các ô khác. |
| `MEP-MD-PARENT-INVALID` | 422 | Đơn vị cha không hợp lệ | Đơn vị hoặc vị trí có loại không đặt được dưới loại của cha (ví dụ phân xưởng dưới chi nhánh), thiếu cha khi cần, có cha khi là gốc (pháp nhân, khu), hoặc vị trí cha ở kho khác. | Chỉ liệt kê các cha hợp lệ theo loại ở ô chọn cha. |
| `MEP-MD-HIERARCHY-CYCLE` | 422 | Thay đổi này làm cây bị khép vòng | Chuyển đơn vị xuống dưới chính nó hoặc dưới đơn vị con của nó. | Loại đơn vị đó và con cháu của nó khỏi ô chọn cha. |
| `MEP-MD-HAS-ACTIVE-CHILDREN` | 409 | Còn mục con đang dùng | Ngừng dùng đơn vị còn đơn vị con đang dùng, kho còn vị trí đang dùng, hoặc vị trí còn vị trí con đang dùng. | Báo phải ngừng dùng các mục con trước, kèm liên kết tới danh sách con. |
| `MEP-MD-IN-USE` | 409 | Đang được bản ghi khác sử dụng | Ngừng dùng đơn vị tổ chức còn kho đang dùng, hoặc đơn vị tính còn mặt hàng hay quy đổi đang dùng; ngừng dùng khách hàng, nhà cung cấp, mặt hàng, kho, vị trí hoặc đổi nhóm hạch toán của mặt hàng mà module khác báo đang dùng (cổng `MasterDataUsage`, GĐ 2: tồn kho, chứng từ chưa xong), mỗi lý do một dòng `errors[]` ở trường `status` hoặc `accountingGroup`. | Báo bản ghi nào còn dùng, đề nghị chuyển sang bản ghi khác trước. |
| `MEP-MD-REFERENCE-INACTIVE` | 422 | Bản ghi được chọn đã ngừng dùng hoặc không tồn tại | Chọn đơn vị cha, đơn vị của kho, kho, vị trí cha, đơn vị tính (của mặt hàng hoặc quy đổi) hoặc mặt hàng (của quy đổi) đã `INACTIVE` hoặc không có trong doanh nghiệp; bật lại mặt hàng hay quy đổi khi đơn vị tính của nó đã ngừng dùng; đề nghị hoặc duyệt liên kết bù trừ khi khách hàng hay nhà cung cấp chưa duyệt, đã ngừng dùng hoặc không có trong doanh nghiệp. | Tải lại danh sách rồi chọn lại; không liệt kê bản ghi đã ngừng dùng ở ô chọn. |
| `MEP-MD-TAX-CODE-TAKEN` | 409 | Mã số thuế đã được dùng | Tạo hoặc sửa khách hàng (nhà cung cấp) với mã số thuế đã có ở một khách hàng (nhà cung cấp) khác trong doanh nghiệp; khách hàng và nhà cung cấp là hai bảng riêng nên không tính chéo. | Báo ở ô mã số thuế, đề nghị mở bản ghi đã có thay vì tạo mới. |
| `MEP-MD-INVALID-STATE` | 409 | Trạng thái hiện tại không cho phép thao tác này | Duyệt bản ghi không còn chờ duyệt, ngừng dùng bản ghi chưa duyệt hoặc đã ngừng dùng, dùng lại bản ghi chưa ngừng dùng; duyệt, hủy hoặc ngừng liên kết bù trừ không ở trạng thái hợp lệ (chỉ duyệt, hủy liên kết `PENDING`; chỉ ngừng liên kết `ACTIVE`). | Tải lại bản ghi, hiện trạng thái mới và chỉ bật các nút hợp với trạng thái đó. |
| `MEP-MD-SELF-APPROVAL` | 403 | Không được tự duyệt bản ghi do mình tạo hoặc sửa | Người tạo, hoặc bất kỳ ai đã sửa khi còn nháp, duyệt khách hàng hay nhà cung cấp chờ duyệt (ADR 0028); người đề nghị duyệt liên kết bù trừ của mình; không có ngoại lệ của Giám đốc. | Ẩn nút duyệt với người tạo; báo cần người khác có quyền duyệt xử lý. |
| `MEP-MD-FIELD-LOCKED` | 409 | Trường này không sửa được sau khi đã duyệt | Sửa tên hoặc mã số thuế của khách hàng, nhà cung cấp đã duyệt (ADR 0028): đổi hai trường này là thành một công ty khác, nên chặn thay vì duyệt lại. Hạn mức công nợ đổi ở `PUT /api/customers/{id}/credit-limit` (quyền riêng). | Khóa hai ô tên và mã số thuế khi trạng thái khác nháp; hạn mức sửa ở màn riêng cho người có quyền. |
| `MEP-MD-ITEM-INVALID` | 422 | Thông tin mặt hàng không hợp lệ | Dịch vụ mà theo dõi lô/seri, có hạn dùng hoặc không thuộc nhóm hạch toán dịch vụ; mặt hàng khác loại dịch vụ mà thuộc nhóm dịch vụ; có hạn dùng mà không theo dõi theo lô; đặt số ngày hạn dùng cho mặt hàng không có hạn dùng (ADR 0028, lát 3). | Chỉ cho chọn tổ hợp hợp lệ; hiển thị `detail`. |
| `MEP-MD-CONVERSION-INVALID` | 422 | Quy đổi đơn vị tính không hợp lệ | Đơn vị quy đổi trùng đơn vị cơ sở của mặt hàng (ADR 0028, lát 3). Hệ số không dương hoặc quá 13 chữ số nguyên, 6 chữ số lẻ bị chặn sớm hơn ở kiểm dữ liệu vào (400 `MEP-API-VALIDATION`, field `factor`). | Hiển thị `detail` ở ô đơn vị; lỗi hệ số hiện ở ô hệ số theo `errors[]`. |
| `MEP-MD-LINK-EXISTS` | 409 | Đã có liên kết bù trừ | Khách hàng hoặc nhà cung cấp đã có liên kết bù trừ đang chờ duyệt hoặc đang hiệu lực (mỗi bên tối đa một; ADR 0028, mục "Cập nhật 2026-12-15"). | Hiển thị `detail`; mở liên kết đang có để duyệt, hủy hoặc ngừng trước. |
| `MEP-MD-LINK-TAX-CODE-MISMATCH` | 422 | Hai bên không cùng mã số thuế | Khách hàng và nhà cung cấp không cùng mã số thuế gốc (10 chữ số đầu), hoặc một bên chưa có mã số thuế: liên kết bù trừ chỉ nối hai mặt của cùng một công ty. | Hiển thị `detail`. |
| `MEP-MD-EXCHANGE-RATE-NOT-FOUND` | 422 | Chưa có tỷ giá | Ngoại tệ chưa có tỷ giá nào từ ngày hỏi trở về trước (ADR 0041); không có tỷ giá mặc định: nhập tỷ giá ở `/api/exchange-rates` trước. |
| `MEP-MD-EXCHANGE-RATE-INVALID` | 422 | Tỷ giá không hợp lệ | Tỷ giá không dương, quá bốn chữ số lẻ hoặc giá bán nhỏ hơn giá mua (ADR 0041); `errors[]` nêu trường sai. |
| `MEP-MD-CREDIT-LIMIT-CHANGE-PENDING` | 409 | Đã có đề nghị tăng hạn mức đang chờ duyệt | Đặt hạn mức cao hơn hiện tại cho khách hàng đã có đề nghị tăng chờ duyệt (ADR 0050). | Mở đề nghị đang chờ để duyệt, từ chối hoặc hủy trước. |
| `MEP-MD-IDENTITY-CHANGE-PENDING` | 409 | Đã có đề nghị sửa thông tin đang chờ duyệt | Lập đề nghị sửa tên, mã số thuế cho khách hàng hoặc nhà cung cấp đã có đề nghị chờ duyệt (ADR 0069). | Mở đề nghị đang chờ để duyệt, từ chối hoặc hủy trước. |
| `MEP-MD-IDENTITY-CHANGE-STALE` | 409 | Thông tin đã đổi kể từ lúc đề nghị | Duyệt đề nghị khi tên hoặc mã số thuế của đối tác đã khác lúc đề nghị (ADR 0069); đề nghị vẫn chờ. | Từ chối hoặc hủy đề nghị cũ rồi lập đề nghị mới. |
| `MEP-MD-CREDIT-LIMIT-CHANGE-STALE` | 409 | Hạn mức đã đổi kể từ lúc đề nghị | Duyệt đề nghị tăng hạn mức khi hạn mức của khách hàng đã khác số lúc đề nghị, ví dụ đã bị giảm (ADR 0050); đề nghị vẫn chờ. | Báo hạn mức hiện tại; từ chối hoặc hủy đề nghị cũ rồi lập đề nghị mới. |
| `MEP-MD-BARCODE-TAKEN` | 409 | Mã vạch đã được dùng | Thêm hoặc dùng lại một mã vạch đang gắn với một mặt hàng (GĐ 5 lát 5b); `detail` nêu mặt hàng đó. | Hiển thị `detail` ở ô mã vạch; muốn chuyển mã thì ngừng dùng ở mặt hàng cũ trước. |

## Mã lỗi của hệ thống tài khoản kế toán (nhóm `ACC`)

Do `vn.mep.accounting.internal.AccountingErrorCode` khai ([ADR 0029](../adr/0029-he-thong-tai-khoan-tt99.md)); `ErrorCodeCatalogTest` giữ khớp hai chiều như các nhóm trên.

| Mã | HTTP | Tiêu đề | Khi nào | Giao diện nên |
|---|---|---|---|---|
| `MEP-ACC-CODE-TAKEN` | 409 | Số hiệu tài khoản đã được dùng | Mở tài khoản chi tiết với số hiệu đã có ở doanh nghiệp (không phân biệt hoa thường). | Báo ở ô số hiệu, giữ nguyên các ô khác. |
| `MEP-ACC-SYSTEM-ACCOUNT-INVALID` | 422 | Tài khoản danh mục không mở được | Tài khoản danh mục (`catalogCode`) không có trong danh mục TT99, là tài khoản tổng hợp (có tài khoản con), hoặc đã hết hiệu lực. | Chọn lại một tài khoản có `leaf = true` từ `GET /api/system-accounts`. |
| `MEP-ACC-PARENT-INVALID` | 422 | Tài khoản cha không hợp lệ | Cha không có, đã ngừng dùng, thuộc tài khoản danh mục khác, số hiệu con không bắt đầu bằng số hiệu cha và dài hơn, hoặc cha không phải tài khoản chi tiết có số hiệu dài nhất làm tiền tố (đã có tài khoản gần hơn, hoặc chưa chọn cha dù đã có); số hiệu mới là tiền tố của tài khoản đã có (tạo tài khoản tổng hợp trước); bật lại tài khoản con khi cha đã ngừng dùng. | Tải lại danh sách rồi chọn lại cha; hiển thị `detail`. |
| `MEP-ACC-HAS-ACTIVE-CHILDREN` | 409 | Còn tài khoản con đang dùng | Ngừng dùng tài khoản còn tài khoản con đang dùng. | Đề nghị ngừng dùng các tài khoản con trước. |
| `MEP-ACC-ACCOUNT-HAS-ENTRIES` | 409 | Tài khoản đã có bút toán | Mở tài khoản chi tiết dưới một tài khoản (chi tiết, hoặc lá của danh mục) đã có bút toán: nó sẽ thành tài khoản tổng hợp còn số phát sinh (ADR 0032). | Hiển thị `detail`; mở tài khoản ngang hàng thay vì tài khoản con. |
| `MEP-ACC-ACCOUNT-HAS-BALANCE` | 409 | Tài khoản còn số dư | Ngừng dùng tài khoản còn số dư Nợ hoặc Có (ADR 0032). | Hiển thị `detail`; kết chuyển số dư trước. |
| `MEP-ACC-LEDGER-BOOK-TOO-LARGE` | 422 | Sổ kế toán quá dài | Xuất sổ kế toán có hơn 20.000 dòng (PDF) hoặc 100.000 dòng (Excel). | Nhắc chia nhỏ khoảng ngày, hoặc xuất Excel thay cho PDF. |
| `MEP-ACC-REPORT-TAG-INVALID` | 422 | Nhãn báo cáo không hợp lệ cho tài khoản | Gắn nhãn báo cáo (`LONG_TERM`, `CASH_EQUIVALENT`, `INTEREST`) cho tài khoản chi tiết không nằm dưới các tài khoản danh mục được phép mang nhãn đó (ADR 0043). | Hiển thị `detail`; chọn nhãn khác hoặc bỏ nhãn. |
| `MEP-ACC-ACCOUNT-NOT-POSTABLE` | 422 | Tài khoản không hạch toán được | Dòng bút toán dùng tài khoản không có, tổng hợp (có tài khoản con hoặc tài khoản chi tiết), đã ngừng dùng, hoặc chưa (hết) hiệu lực ở ngày hạch toán; `errors[]` theo `lines[i].accountCode` (ADR 0032). | Báo ở ô tài khoản của từng dòng. |
| `MEP-ACC-UNBALANCED` | 422 | Bút toán không cân | Bút toán dưới hai dòng, hoặc tổng Nợ khác tổng Có (mục 6, ADR 0032). | Hiển thị `detail` cạnh tổng Nợ/Có. |
| `MEP-ACC-PERIOD-NOT-OPEN` | 422 | Kỳ kế toán không mở | Ngày hạch toán thuộc năm tài chính chưa mở, hoặc kỳ đã khóa (ADR 0032). | Hiển thị `detail`; đổi ngày chứng từ hoặc nhờ Kế toán trưởng mở năm, mở lại kỳ. |
| `MEP-ACC-FISCAL-YEAR-INVALID` | 409 | Không mở được năm tài chính | Năm đã mở, hoặc không liền kề các năm đã mở (ADR 0032). | Hiển thị `detail`. |
| `MEP-ACC-PERIOD-ORDER` | 409 | Sai thứ tự khóa hoặc mở lại kỳ | Khóa kỳ khi kỳ trước chưa khóa hoặc kỳ đã khóa; mở lại kỳ khi kỳ sau đã khóa hoặc kỳ đang mở (ADR 0032). | Tải lại danh sách kỳ; hiển thị `detail`. |
| `MEP-ACC-PERIOD-HAS-PENDING` | 409 | Kỳ còn chứng từ chưa ghi sổ | Khóa kỳ khi còn việc dở của kỳ (`detail` liệt kê): chứng từ chưa ghi sổ (nháp, chờ duyệt) có ngày trong kỳ (ADR 0032), sự kiện hạch toán lỗi hoặc chưa hạch toán (ADR 0033), hoặc còn số dư chưa kết chuyển ở 521, doanh thu, chi phí, 911 (ADR 0042). | Hiển thị `detail`; xử lý các việc đó trước (kết chuyển bổ sung nếu còn số dư). |
| `MEP-ACC-NOT-REVERSIBLE` | 409 | Phiếu không đảo được | Đảo phiếu kế toán chưa ghi sổ, hoặc đảo chính một phiếu đảo (ADR 0032). | Hiển thị `detail`. |
| `MEP-ACC-ALREADY-REVERSED` | 409 | Phiếu đã có phiếu đảo | Phiếu đã có phiếu đảo (kể cả phiếu đảo còn nháp; xóa nháp đó thì lập lại được); ADR 0032. | Mở phiếu đảo đã có; hiển thị `detail`. |
| `MEP-ACC-POSTING-RULE-INVALID` | 422 | Quy tắc hạch toán không hợp lệ | Lưu quy tắc hạch toán thiếu dòng Nợ hoặc Có, dòng có cả (hoặc không có) số hiệu cố định và đường dẫn tài khoản, đường dẫn trường sai dạng, `line.` khi không lặp, đối tượng thiếu cặp, số hiệu cố định không có trong danh mục hay tài khoản chi tiết (ADR 0033); `errors[]` theo dòng. | Đánh dấu từng ô theo `errors[]`. |
| `MEP-ACC-POSTING-RULE-EXISTS` | 409 | Quy tắc hạch toán đã có | Đã có quy tắc cùng mã sự kiện và cùng ngày hiệu lực (ADR 0033). | Mở quy tắc đã có để sửa, hoặc chọn ngày hiệu lực khác. |
| `MEP-ACC-POSTING-RULE-NOT-FOUND` | 422 | Thiếu quy tắc hạch toán | Không có quy tắc đang dùng của mã sự kiện có hiệu lực ở ngày chứng từ. Chỉ là mã lỗi của dòng `ERROR` trong hàng đợi `acc.posting_event`, không trả qua HTTP (ADR 0033). | Hiển thị ở hàng đợi; thêm quy tắc rồi hạch toán lại. |
| `MEP-ACC-POSTING-FIELD-INVALID` | 422 | Nội dung sự kiện không hạch toán được | Trường mà quy tắc trỏ tới thiếu hoặc sai (số tiền lẻ, âm, số thực; id không phải UUID; thiếu ngày chứng từ…). Chỉ là mã lỗi của dòng `ERROR` trong hàng đợi, không trả qua HTTP (ADR 0033). | Hiển thị `errorDetail` ở hàng đợi; sửa quy tắc rồi hạch toán lại, hoặc bỏ qua kèm lý do. |
| `MEP-ACC-POSTING-EVENT-INVALID-STATE` | 409 | Sự kiện hạch toán không ở trạng thái lỗi | Hạch toán lại hoặc bỏ qua sự kiện đã `POSTED` hay `IGNORED` (ADR 0033). | Tải lại sự kiện. |
| `MEP-ACC-REVERSAL-BLOCKED` | 422 | Chưa ghi được bút toán đảo | Chứng từ gốc chưa có bút toán, công nợ của nó đang được khớp tay hay bù trừ (ADR 0067), hoặc thẻ tài sản của hóa đơn mua đã khấu hao sau khi duyệt phiếu đảo (ADR 0068). Chỉ là mã lỗi của dòng `ERROR` trong hàng đợi, không trả qua HTTP. | Làm việc nêu ở `errorDetail` (hủy lần khớp, đảo khấu hao) rồi hạch toán lại. |
| `MEP-ACC-PARTNER-REQUIRED` | 422 | Dòng công nợ thiếu đối tượng | Dòng 131 không có khách hàng hoặc dòng 331 không có nhà cung cấp, ở phiếu kế toán hay sự kiện hạch toán (`errors[].field` là `lines[i].partnerId`; ADR 0034). Bút toán đảo không bị buộc. | Chọn khách hàng hoặc nhà cung cấp cho dòng đó. |
| `MEP-ACC-CLEARING-INVALID` | 422 | Lần khớp công nợ không hợp lệ | Khớp tay khoản mở không có, khác tài khoản hay đối tượng với khoản đầu, số khớp vượt số còn mở, hoặc tổng bên Nợ khác bên Có (ADR 0034). | Tải lại các khoản mở và chọn lại số khớp. |
| `MEP-ACC-CLEARING-INVALID-STATE` | 409 | Lần khớp không hủy được | Hủy lần khớp đã hủy, hoặc lần khớp của chứng từ bù trừ (sửa bằng phiếu đảo chứng từ đó; ADR 0034). | Tải lại lần khớp. |
| `MEP-ACC-FX-NOT-SUPPORTED` | 422 | Ngoại tệ của dòng không được hỗ trợ | Dòng bút toán mang ngoại tệ mà tài khoản là 131/331 (công nợ ngoại tệ chờ GĐ 2), ngoại tệ không có hoặc đã ngừng dùng (bút toán mới), hoặc số ngoại tệ có nhiều chữ số lẻ hơn loại tiền cho phép (ADR 0041); `errors[].field` là `lines[i].currency` hoặc `lines[i].fxAmount` | Bỏ ngoại tệ khỏi dòng, chọn loại tiền đang dùng hoặc sửa số lẻ. |
| `MEP-ACC-PRODUCTION-ORDER-INVALID` | 422 | Lệnh sản xuất của dòng bút toán không hợp lệ | Dòng tài khoản 621 thiếu lệnh sản xuất, tài khoản ngoài 154, 621, 622, 627 mang lệnh, hoặc lệnh không có hay chưa duyệt (thiết kế GĐ 3 mục 9.1); `errors[].field` là `lines[i].productionOrderId` | Chọn hoặc bỏ lệnh ở dòng được nêu. |
| `MEP-ACC-NETTING-INVALID` | 422 | Chứng từ bù trừ không hợp lệ | Lập, trình hoặc duyệt chứng từ bù trừ khi khách hàng và nhà cung cấp chưa có liên kết bù trừ hiệu lực ở ngày chứng từ, khoản mở không phải phải thu 131 (bên Nợ) của khách hàng hay phải trả 331 (bên Có) của nhà cung cấp hoặc phát sinh sau ngày chứng từ, số bù trừ vượt số còn mở, hai bên lệch nhau, hoặc vượt số nhỏ hơn giữa phải thu và phải trả; lúc duyệt kiểm lại dưới khóa (ADR 0034). | Tải lại các khoản mở và sửa chứng từ; nếu khoản đã được khớp chỗ khác thì trả chứng từ về nháp. |
| `MEP-ACC-ASSET-INVALID` | 422 | Chứng từ ghi tăng hoặc thẻ tài sản cố định không hợp lệ | Lập, sửa hoặc trình chứng từ ghi tăng, hoặc đổi thẻ (`PUT /api/fixed-assets/{id}`), khi tài khoản sai nhóm (nguyên giá 211 hoặc 213, hao mòn 214, chi phí khấu hao 627, 641 hoặc 642), có thuế GTGT mà thiếu tài khoản thuế, số tháng sử dụng ngoài khoảng 1–1200 (ADR 0038). | Sửa các trường nêu trong `errors[]` rồi gửi lại. |
| `MEP-ACC-ASSET-CODE-TAKEN` | 409 | Mã thẻ tài sản cố định đã được dùng | Mã thẻ trùng một thẻ đã có (không phân biệt hoa thường) hoặc đang được giữ bởi chứng từ ghi tăng chưa ghi sổ khác (ADR 0038). | Chọn mã khác. |
| `MEP-ACC-DEPRECIATION-INVALID` | 422 | Chứng từ khấu hao không hợp lệ | Tháng đã có chứng từ khấu hao còn hiệu lực (chưa bị đảo), hoặc không có thẻ nào đến hạn khấu hao trong tháng (ADR 0038). | Đảo chứng từ cũ nếu cần tính lại, hoặc chọn tháng khác. |
| `MEP-ACC-DEPRECIATION-STALE` | 409 | Khấu hao đã tính lại cần làm mới | Trình hoặc duyệt chứng từ khấu hao (kể cả phiếu đảo) khi hao mòn lũy kế của một thẻ đã khác lúc tính: có chứng từ khấu hao khác ghi sổ trước, hoặc chạy sai thứ tự tháng, hoặc đảo khi tháng sau đã ghi sổ (ADR 0038). | Trả chứng từ về nháp và tính lại (`POST …/recalculate`); đảo từ tháng mới nhất trở về trước. |
| `MEP-ACC-ASSET-DISPOSAL-INVALID` | 422 | Chứng từ ghi giảm không hợp lệ | Lập, trình hoặc duyệt chứng từ ghi giảm khi có thẻ đã hủy, đã ghi giảm hoặc đã phân bổ hết; ngày trước ngày thẻ được ghi nhận; thẻ đã khấu hao, phân bổ của tháng sau; tài khoản không được phép; thẻ trùng dòng (ADR 0070). Mọi lý do nằm ở `errors[]`. | Sửa theo từng dòng; đã khấu hao tháng sau thì đảo chứng từ khấu hao tháng đó trước. |
| `MEP-ACC-ASSET-DISPOSAL-STALE` | 409 | Chứng từ ghi giảm cần tính lại | Trình hoặc duyệt khi hao mòn, số đã phân bổ, bộ phận hoặc tài khoản của thẻ đã khác lúc tính (ADR 0070). | Trả chứng từ về nháp và tính lại (`POST …/recalculate`). |
| `MEP-ACC-DISPOSAL-INVOICE-INVALID` | 422 | Không gắn được hóa đơn vào chứng từ ghi giảm | Gắn hóa đơn vào chứng từ ghi giảm chưa ghi sổ hoặc đã đảo; hóa đơn chưa có trong sổ cái, đã bị đảo hay thay thế, không có dòng 711 (bán) hoặc 811 (chi phí), đã gắn vào chứng từ khác; gỡ lần gắn đã gỡ (ADR 0070). | Đọc `detail`; hóa đơn chưa ghi sổ thì chờ ghi sổ, bị thay thế thì gắn hóa đơn mới nhất. |
| `MEP-ACC-DEFERRED-EXPENSE-INVALID` | 422 | Chứng từ ghi nhận chi phí chờ phân bổ không hợp lệ | Lập, sửa hoặc trình chứng từ ghi nhận, hoặc đổi thẻ (`PUT /api/deferred-expenses/{id}`), khi tài khoản sai nhóm (chờ phân bổ 242, chi phí 627, 641 hoặc 642, thuế 133), có thuế GTGT mà thiếu tài khoản thuế, tháng bắt đầu phân bổ trước tháng của ngày chứng từ (ADR 0039). | Sửa các trường nêu trong `errors[]` rồi gửi lại. |
| `MEP-ACC-DEFERRED-EXPENSE-CODE-TAKEN` | 409 | Mã thẻ chi phí chờ phân bổ đã được dùng | Mã thẻ trùng một thẻ đã có (không phân biệt hoa thường) hoặc đang được giữ bởi chứng từ ghi nhận chưa ghi sổ khác (ADR 0039). | Chọn mã khác. |
| `MEP-ACC-ALLOCATION-INVALID` | 422 | Chứng từ phân bổ không hợp lệ | Tháng đã có chứng từ phân bổ còn hiệu lực (chưa bị đảo), hoặc không có thẻ nào đến hạn phân bổ trong tháng (ADR 0039). | Đảo chứng từ cũ nếu cần tính lại, hoặc chọn tháng khác. |
| `MEP-ACC-ALLOCATION-STALE` | 409 | Phân bổ đã tính lại cần làm mới | Trình hoặc duyệt chứng từ phân bổ (kể cả phiếu đảo) khi số đã phân bổ của một thẻ đã khác lúc tính: có chứng từ phân bổ khác ghi sổ trước, hoặc chạy sai thứ tự tháng, hoặc đảo khi tháng sau đã ghi sổ (ADR 0039). | Trả chứng từ về nháp và tính lại (`POST …/recalculate`); đảo từ tháng mới nhất trở về trước. |
| `MEP-ACC-VAT-DEDUCTION-INVALID` | 422 | Chứng từ khấu trừ thuế GTGT không hợp lệ | Tháng đã có chứng từ khấu trừ còn hiệu lực (chưa bị đảo); tháng sau đã có chứng từ còn hiệu lực (lập, trình, duyệt hoặc đảo chứng từ của tháng trước); hoặc không có dư Nợ 133 hay dư Có 33311 để khấu trừ (ADR 0040). | Đảo hoặc xóa chứng từ của tháng sau trước, rồi làm lại từ tháng cũ đến mới. |
| `MEP-ACC-VAT-DEDUCTION-STALE` | 409 | Số khấu trừ thuế GTGT đã tính lại cần làm mới | Trình hoặc duyệt chứng từ khấu trừ khi số dư 133 hoặc 33311 của sổ cái đã khác lúc tính (có bút toán mới đến cuối tháng, hoặc chứng từ khác đã ghi sổ) (ADR 0040). | Trả chứng từ về nháp và tính lại (`POST …/recalculate`). |
| `MEP-ACC-FX-REVALUATION-INVALID` | 422 | Chứng từ đánh giá lại ngoại tệ không hợp lệ | Tháng đã có chứng từ đánh giá lại còn hiệu lực (chưa bị đảo); tháng sau đã có chứng từ còn hiệu lực (lập, trình, duyệt hoặc đảo chứng từ của tháng trước); phiếu đảo khác ngày chứng từ gốc; hoặc không có số dư ngoại tệ nào chênh lệch với tỷ giá cuối tháng (ADR 0041). | Đảo hoặc xóa chứng từ của tháng sau trước, rồi làm lại từ tháng cũ đến mới. |
| `MEP-ACC-FX-REVALUATION-STALE` | 409 | Chứng từ đánh giá lại ngoại tệ đã tính lại cần làm mới | Trình hoặc duyệt chứng từ đánh giá lại khi số dư ngoại tệ của sổ cái hoặc dòng tỷ giá cuối tháng đã khác lúc tính (có bút toán ngoại tệ mới, tỷ giá nhập lại, hoặc chứng từ khác đã ghi sổ) (ADR 0041). | Trả chứng từ về nháp và tính lại (`POST …/recalculate`). |
| `MEP-ACC-CLOSING-INVALID` | 422 | Chứng từ kết chuyển không hợp lệ | Tháng đã có một chứng từ kết chuyển chưa ghi sổ (kể cả phiếu đảo); cuối tháng trước còn số dư chưa kết chuyển ở 521, doanh thu, chi phí hoặc 911 (lập, trình hoặc duyệt); phiếu đảo khác ngày chứng từ gốc; hoặc không còn số dư nào để kết chuyển (ADR 0042). | Duyệt hoặc xóa chứng từ đang làm; kết chuyển tháng trước trước; không có gì để kết chuyển thì không cần chứng từ. |
| `MEP-ACC-CLOSING-STALE` | 409 | Chứng từ kết chuyển đã tính lại cần làm mới | Trình hoặc duyệt chứng từ kết chuyển khi số dư cuối tháng của sổ cái đã khác lúc tính (có bút toán mới trong tháng, hoặc chứng từ khác đã ghi sổ) (ADR 0042). | Trả chứng từ về nháp và tính lại (`POST …/recalculate`). |
| `MEP-ACC-INCOME-TAX-INVALID` | 422 | Chứng từ thuế thu nhập doanh nghiệp không hợp lệ | Lập, sửa, tính lại, trình hoặc duyệt chứng từ thuế khi năm đang có chứng từ chưa ghi sổ; đã ghi sổ kỳ sau; lỗ được chuyển vượt thu nhập hoặc quá hạn; không có thuế suất gợi ý; thiếu lý do cho thuế suất khác gợi ý, cho phần giảm thuế hoặc số ngoài hệ thống (ADR 0071). | Sửa theo từng dòng ở `errors[]`; duyệt hoặc xóa chứng từ đang làm; đảo chứng từ kỳ sau trước. |
| `MEP-ACC-INCOME-TAX-STALE` | 409 | Chứng từ thuế thu nhập doanh nghiệp cần tính lại | Trình hoặc duyệt khi lợi nhuận trên sổ, phát sinh 82111 hoặc số thuế đã ghi trong năm đã khác lúc tính (ADR 0071). | Trả chứng từ về nháp và tính lại (`POST …/recalculate`). |
| `MEP-ACC-PROFIT-TRANSFER-INVALID` | 422 | Chứng từ chuyển lợi nhuận không hợp lệ | Lập, tính lại, trình hoặc duyệt chứng từ chuyển lợi nhuận đầu năm khi cuối năm trước còn số dư doanh thu, chi phí hoặc 911; năm đang có chứng từ chưa ghi sổ (kể cả phiếu đảo); hoặc không còn số nào phải chuyển (ADR 0071). | Kết chuyển năm trước xong; duyệt hoặc xóa chứng từ đang làm; không còn gì để chuyển thì không cần chứng từ. |
| `MEP-ACC-PROFIT-TRANSFER-STALE` | 409 | Chứng từ chuyển lợi nhuận cần tính lại | Trình hoặc duyệt khi số dư 4212 cuối năm trước hoặc số đã chuyển trong năm đã khác lúc tính (ADR 0071). | Trả chứng từ về nháp và tính lại (`POST …/recalculate`). |
| `MEP-ACC-COSTING-INVALID` | 422 | Chưa tính được giá thành | Tháng chưa kết thúc, đã có chứng từ còn hiệu lực, tháng trước chưa chốt giá thành hoặc tháng sau đã có chứng từ; còn sự kiện kho, sản xuất chờ hạch toán hoặc lỗi; không có gì để tính; hoặc số liệu không chia được: 621 không ghi cho lệnh, tiêu thức chia bằng 0, phần vượt mức lớn hơn chi phí, lệnh đã đóng không nhập sản phẩm mà còn chi phí, giá thành hay dở dang âm (ADR 0052). | Xử lý từng dòng `errors[]`: hạch toán lại sự kiện lỗi, đổi tiêu thức, sửa phần vượt mức hoặc dở dang nhập tay; chốt giá thành theo thứ tự tháng. |
| `MEP-ACC-COSTING-STALE` | 409 | Chứng từ giá thành đã tính lại cần làm mới | Trình hoặc duyệt cấp cuối chứng từ giá thành khi chi phí trên sổ cái, sản lượng, tồn kho hoặc tiêu thức chia đã khác lúc tính (ADR 0052). | Tính lại (`POST …/recalculate`) rồi trình lại. |
| `MEP-ACC-COSTING-CLOSED` | 409 | Tháng đã chốt giá thành | Ghi sổ phiếu kho, biên bản kiểm kê, phiếu báo công đoạn hoặc đóng lệnh sản xuất với ngày trong tháng đã chốt giá thành hay trước đó (ADR 0052). | Dùng ngày của tháng chưa chốt, hoặc đảo chứng từ giá thành của tháng đó rồi ghi. |
| `MEP-ACC-OPENING-BALANCE-INVALID` | 422 | Chứng từ số dư đầu kỳ không hợp lệ | Ngày chuyển đổi không phải ngày đầu tháng; doanh nghiệp đã có chứng từ số dư đầu kỳ; sổ cái đã có bút toán trước ngày chuyển đổi; chưa lập chứng từ nháp khi nạp tệp; chưa có số dư tài khoản; dòng sai dạng (tài khoản ngoài loại 1–4, hai bên cùng có số, ngày hóa đơn không trước ngày chuyển đổi…); hoặc mã thẻ TSCĐ, thẻ 242 đã có (ADR 0045). | Hiển thị `detail` và `errors[]`; sửa tệp rồi nạp lại phần đó, hoặc xóa bản nháp để làm lại. |
| `MEP-ACC-OPENING-BALANCE-MISMATCH` | 422 | Số dư đầu kỳ chưa khớp | Trình hoặc duyệt khi tổng Nợ khác tổng Có, hoặc số chi tiết khác số dư tài khoản: công nợ theo hóa đơn với 131/331, nguyên giá và hao mòn thẻ TSCĐ với 211/213/214, số còn lại của thẻ 242 với 242 (ADR 0045). | Hiển thị `errors[]` (mỗi tài khoản lệch một dòng); sửa tệp rồi nạp lại phần bị lệch. |
| `MEP-ACC-ENTRY-BEFORE-OPENING` | 422 | Ngày hạch toán trước ngày chuyển đổi số dư đầu kỳ | Ghi bút toán (phiếu kế toán, sự kiện, chứng từ chạy tháng…) có ngày trước ngày chuyển đổi của số dư đầu kỳ đã ghi sổ: sổ cái bắt đầu từ ngày đó (ADR 0045). | Hiển thị `detail`; chọn ngày từ ngày chuyển đổi trở đi. |

Số hiệu không nối tiếp số hiệu tài khoản cấp 1 là `400 MEP-API-VALIDATION` (field `code`), không phải mã `ACC`.

## Mã lỗi của tài chính (nhóm `FIN`)

| Mã | HTTP | Tiêu đề | Khi nào | Giao diện nên |
|---|---|---|---|---|
| `MEP-FIN-CODE-TAKEN` | 409 | Mã quỹ đã được dùng | Mở quỹ có mã trùng một quỹ đã có của doanh nghiệp (không phân biệt hoa thường; ADR 0035). | Chọn mã khác. |
| `MEP-FIN-IN-USE` | 409 | Quỹ còn phiếu chưa ghi sổ | Ngừng dùng quỹ còn phiếu thu nháp, chờ duyệt hoặc đã duyệt chưa hạch toán (ADR 0035). | Hạch toán xong (kể cả hạch toán lại sự kiện lỗi ở `/api/posting-events`) hoặc xóa các phiếu nháp trước. |
| `MEP-FIN-REFERENCE-INVALID` | 422 | Tham chiếu không dùng được | Quỹ, khách hàng, nhà cung cấp, tài khoản nhận tiền hoặc đơn vị của phiếu không có trong doanh nghiệp, đã ngừng dùng, chưa được duyệt (khách hàng), hoặc quỹ thuộc đơn vị khác với đơn vị lập phiếu; kiểm lúc lập, trình và duyệt (`errors[]` nêu từng trường). | Chọn lại quỹ, khách hàng, đơn vị. |
| `MEP-FIN-RECEIPT-INVALID` | 422 | Phiếu thu không hợp lệ | Tổng số tiền đóng vào các chứng từ công nợ vượt số tiền thu (ADR 0035). Phiếu hoàn lương: khoản không còn chờ thu, thuộc pháp nhân khác, tổng khác số tiền thu, hoặc ngày phiếu trước ngày trả lại (ADR 0067). | Giảm số phân bổ, phần còn lại thành tiền ứng trước; phiếu hoàn lương thì chọn lại khoản theo `errors[]`. |
| `MEP-FIN-PAYMENT-INVALID` | 422 | Phiếu chi không hợp lệ | Tổng số tiền đóng vào các chứng từ công nợ vượt số tiền chi (ADR 0036). | Giảm số phân bổ; phần còn lại thành tiền ứng trước cho nhà cung cấp. |
| `MEP-FIN-STATEMENT-INVALID` | 422 | Sao kê không hợp lệ | Số dư cuối kỳ không bằng số dư đầu cộng tiền vào trừ tiền ra, hoặc hai dòng cùng số tham chiếu ngân hàng trong một sao kê (ADR 0037). Khi nạp từ tệp: tệp không đọc được theo mẫu của quỹ, có dòng sai, số dư các dòng không nối tiếp, hoặc số dư nhập kèm khác tệp; `errors[]` nêu từng dòng của tệp. | Sửa các chỗ được nêu hoặc xuất lại tệp, rồi nạp lại; kiểm lại mẫu tệp sao kê của quỹ. |
| `MEP-FIN-STATEMENT-DUPLICATE` | 409 | Sao kê đã được nhập | Số hiệu sao kê đã có ở cùng tài khoản ngân hàng (không phân biệt hoa thường) hoặc một số tham chiếu giao dịch đã có ở sao kê khác của tài khoản đó (ADR 0037). Khi nạp từ tệp: đúng tệp này đã được nạp, hoặc kỳ chồng lên sao kê khác mà có giao dịch thiếu số tham chiếu. | Không nhập lại; sao kê chồng kỳ thì nhập phần chưa có. |
| `MEP-FIN-MATCH-INVALID` | 422 | Không khớp được dòng sao kê | Khớp, bỏ qua hoặc bỏ khớp sai trạng thái dòng, phiếu thuộc quỹ khác, sai chiều (thu khớp tiền vào, chi khớp tiền ra), khác số tiền, chưa duyệt, hoặc đã khớp dòng khác (ADR 0037). Phiếu chi lương và tạm ứng nhận nhiều dòng, nhưng tổng không được vượt số tiền phiếu. | Chọn phiếu từ gợi ý của dòng; bỏ khớp dòng cũ trước khi khớp lại. |
| `MEP-FIN-TRANSFER-ORDER-INVALID` | 422 | Lệnh chuyển tiền không hợp lệ | Phiếu chi chưa duyệt, thuộc quỹ khác, đã ở lệnh khác, đã khớp sao kê, hoặc nộp bảo hiểm, thuế; hai phiếu cùng tài khoản nhận; phiếu lương không đứng riêng; vượt số dòng của mẫu tệp; ngân hàng nhận chưa có mã (ADR 0061). `errors[]` nêu từng phiếu hoặc từng ngân hàng. | Bỏ phiếu được nêu khỏi lệnh, hoặc khai thêm mã ngân hàng ở mẫu tệp chuyển tiền của quỹ. |
| `MEP-FIN-TRANSFER-ORDER-INVALID-STATE` | 409 | Lệnh chuyển tiền sai trạng thái | Xuất, hủy hoặc ghi phiếu chưa trả khi lệnh đã hủy, chưa xuất, hoặc sao kê đã khớp lệnh hay phiếu trong lệnh; tải tệp quá 15 phút (ADR 0061). | Tải lại lệnh; quá hạn tải thì xuất lại. |
| `MEP-FIN-TRANSFER-ORDER-STALE` | 409 | Dữ liệu của lệnh chuyển tiền đã đổi | Tổng danh sách người nhận lương khác số tiền phiếu chi đã duyệt, hoặc mẫu tệp đã đổi giữa lúc xuất và lúc tải (ADR 0061). | Mẫu đổi thì xuất lại. Danh sách lương đổi thì kiểm lại đợt chi lương trước khi chuyển tiền. |
| `MEP-FIN-TRANSFER-ORDER-SEPARATION` | 422 | Phải là người khác làm việc này | Người xuất tệp đã duyệt một phiếu trong lệnh, hoặc người hủy lệnh hay ghi phiếu chưa trả chính là người đã xuất (ADR 0061). | Nhờ người khác có quyền làm. |
| `MEP-FIN-PAYEE-CHANGED` | 409 | Tài khoản nhận tiền đã đổi từ lúc lập phiếu chi | Tài khoản ngân hàng của nhà cung cấp được đổi (ngân hàng, số tài khoản, chủ tài khoản) sau khi phiếu chi chép bản chụp; kiểm lúc trình và lúc duyệt (ADR 0036). | Trả phiếu về nháp, lưu lại phiếu để chép tài khoản mới (người duyệt nên xác minh với nhà cung cấp) rồi trình lại. |
| `MEP-FIN-REFUND-EXCEEDS-CREDIT` | 409 | Số trả lại vượt số đang nợ khách hàng | Trình hoặc duyệt phiếu chi trả tiền khách hàng mà một dòng vượt số còn trả lại được của khoản đó, sau khi trừ phần phiếu chi khác đang giữ (ADR 0069). | Xem lại từng khoản ở danh sách số đang nợ khách, trả phiếu về nháp và sửa dòng bị báo. |
| `MEP-FIN-EXCEEDS-OPEN-AMOUNT` | 409 | Số tiền đóng vượt số còn nợ | Trình hoặc duyệt phiếu thu, phiếu chi nhà cung cấp mà một dòng vượt số còn nợ của khoản được đóng, sau khi trừ phần phiếu khác đang giữ; gồm cả khoản đã đóng hết (ADR 0036). | Chọn lại khoản ở danh sách còn nợ, bớt số ở dòng bị báo; tiền thừa để ở phần trả trước. |
| `MEP-FIN-PAYROLL-DATE` | 422 | Ngày chi lương ngoài tháng trả dự kiến | Phiếu chi lương có ngày khác tháng trả dự kiến của bảng lương, vì thuế TNCN đã tính theo tháng đó (ADR 0059); phần còn lại chi muộn mà chưa nêu lý do. | Chọn ngày trong tháng trả dự kiến; chi phần còn lại sau tháng đó thì nêu `lateReason`. |
| `MEP-FIN-NOT-REVERSIBLE` | 409 | Phiếu chưa đảo được | Phiếu gốc chưa ghi sổ, là phiếu đảo, tiền của nó đang được khớp tay hoặc bù trừ, nằm trong lệnh chuyển tiền chưa xuất tệp hoặc đã xuất mà sao kê chưa khớp, đợt chi lương đã có người bị trả lại tiền, hoặc tạm ứng đã trừ vào bảng lương. Kiểm lúc lập, trình và mỗi lần duyệt phiếu đảo (ADR 0067). | Hiển thị `detail`: nêu việc phải làm trước. |
| `MEP-FIN-ALREADY-REVERSED` | 409 | Phiếu đã có phiếu đảo | Phiếu đã có phiếu đảo, kể cả còn nháp (ADR 0067). | Mở phiếu ở `reversedById`; phiếu đảo còn nháp thì xóa rồi lập lại được. |

## Mã lỗi của kho (nhóm `INV`)

| Mã | HTTP | Tiêu đề | Khi nào | Giao diện nên |
|---|---|---|---|---|
| `MEP-INV-STOCK-MOVE-INVALID` | 422 | Phiếu kho không hợp lệ | Lập, sửa hoặc trình phiếu kho sai: loại phiếu không lập tay được (chỉ tồn đầu kỳ và chuyển kho), kho hay mặt hàng không có hoặc đã ngừng dùng, đơn vị tính không quy đổi được, số lượng không dương, dòng serial khác 1, đơn giá nhập thiếu hoặc nhập cho dòng xuất, vượt phần còn lại của dòng nguồn, hàng vào kho gửi bán không qua chuyển kho (ADR 0046; `errors[]` nêu từng trường). | Sửa các trường được nêu. |
| `MEP-INV-LOT-INVALID` | 422 | Lô hoặc serial không hợp lệ | Mặt hàng theo dõi lô hoặc serial mà thiếu số lô, lô không có (dòng xuất, chuyển), lô đã có với ngày khác, thiếu hạn dùng, hoặc nhập một serial đang có trong kho. | Chọn đúng lô hoặc serial. |
| `MEP-INV-INSUFFICIENT-STOCK` | 409 | Không đủ tồn kho | Lúc ghi sổ, số xuất vượt tồn trừ phần đang giữ của chứng từ khác ở kho, vị trí hoặc lô (kiểm dưới khóa dòng tồn). | Xem tồn ở `/api/stock-balances`, giảm số lượng hoặc chờ nhập hàng. |
| `MEP-INV-REVERSAL-NOT-POSSIBLE` | 409 | Không đảo được phiếu kho | Ghi sổ phiếu đảo của phiếu nhập (hoặc phía kho đến của phiếu chuyển) khi hàng đã xuất, đang giữ, hoặc giá trị tồn đã đổi sau lần nhập. | Đảo các phiếu xuất sau đó trước, hoặc lập phiếu điều chỉnh. |
| `MEP-INV-NOT-REVERSIBLE` | 422 | Phiếu kho không đảo được | Đảo phiếu chưa ghi sổ hoặc đảo một phiếu đảo. | Chỉ đảo phiếu đã ghi sổ. |
| `MEP-INV-ALREADY-REVERSED` | 409 | Phiếu kho đã được đảo | Phiếu đã có phiếu đảo (một phiếu một phiếu đảo). | Mở phiếu đảo đã có. |
| `MEP-INV-SOURCE-UNAVAILABLE` | 422 | Chứng từ nguồn không dùng được | Lập phiếu từ một loại chứng từ nguồn chưa có cổng `StockMoveSource` ở bản đang chạy. | Lập phiếu từ màn hình của chứng từ nguồn. |
| `MEP-INV-COSTING-POLICY-LOCKED` | 409 | Không đổi được phương pháp giá xuất kho | Đổi giữa bình quân di động và FIFO khi năm hiện tại đã có phiếu kho ghi sổ (nhất quán trong niên độ). | Đổi từ đầu năm sau, trước phiếu kho đầu tiên. |
| `MEP-INV-STOCK-COUNT-INVALID` | 422 | Biên bản kiểm kê không hợp lệ | Lập, nhập số đếm hoặc trình biên bản: kho không dùng được hoặc là kho hàng gửi bán, dòng trùng chỗ để hàng, số đếm sai, còn dòng chưa đếm, hàng thừa của mặt hàng hết tồn thiếu đơn giá. | Sửa theo `errors[]`. |
| `MEP-INV-STOCK-COUNT-STALE` | 409 | Số hệ thống của biên bản kiểm kê đã cũ | Trình hoặc duyệt biên bản khi tồn đã đổi (có phiếu kho ghi sổ) sau lúc chép số hệ thống. | Trả biên bản về nháp, chép lại (`POST …/recalculate`), đếm lại các dòng nêu ở `errors[]` rồi trình lại. |
| `MEP-INV-BIN-TRANSFER-INVALID` | 422 | Lần chuyển ô không hợp lệ | Chuyển ô trong kho sai: kho không dùng được, ô không thuộc kho hoặc ô đến đã ngừng dùng, hai đầu trùng nhau, thiếu số lô hoặc lô không có, đơn vị tính không quy đổi được. `errors[]` theo dòng; không dòng nào được chuyển. | Sửa dòng bị báo. Ô trống là "chưa xếp ô". |
| `MEP-INV-BIN-TRANSFER-CONFLICT` | 409 | Hàng ở ô này đang chờ xuất | Phần hàng muốn chuyển đã được phiếu xuất hoặc phiếu chuyển kho chờ duyệt chọn ở đúng ô và lô đó. | Chuyển số còn lại ghi trong `errors[]`, hoặc duyệt hay trả phiếu đó về nháp trước. |
| `MEP-INV-ITEM-SETTING-INVALID` | 422 | Cấu hình mặt hàng theo kho không hợp lệ | Ô cố định không thuộc kho, đã ngừng dùng hoặc còn vị trí con; mặt hàng không lưu kho; đặt số ngày báo trước cho mặt hàng không có hạn dùng. | Chọn một ô đang dùng của kho; để trống số ngày báo trước. |

## Mã lỗi của mua hàng (nhóm `PUR`)

| Mã | HTTP | Tiêu đề | Khi nào | Giao diện nên |
|---|---|---|---|---|
| `MEP-PUR-REQUISITION-INVALID` | 422 | Đề nghị mua không hợp lệ | Lập, sửa hoặc trình đề nghị mua sai: không có dòng, mặt hàng không có, đã ngừng dùng hoặc không lưu kho, đơn vị tính không quy đổi được, số lượng không dương (thiết kế GĐ 2 mục 5.1; `errors[]` nêu từng trường). | Sửa các trường được nêu. |
| `MEP-PUR-REQUISITION-USED` | 409 | Đề nghị mua đã có đơn mua | Lập đơn mua từ một đề nghị mua đã được chuyển thành đơn mua khác (một đề nghị một đơn). | Mở đơn mua đã có. |
| `MEP-PUR-ORDER-INVALID` | 422 | Đơn mua không hợp lệ | Lập, sửa hoặc trình đơn mua sai: không có dòng, số lượng không dương, đơn giá âm hoặc quá bốn chữ số lẻ, chiết khấu âm hoặc lớn hơn thành tiền. | Sửa các trường được nêu. |
| `MEP-PUR-REFERENCE-INVALID` | 422 | Tham chiếu không dùng được | Đơn vị, nhà cung cấp (chưa duyệt hoặc đã ngừng dùng), kho (đã ngừng dùng hoặc là kho gửi bán), mặt hàng hay đơn vị tính của đơn mua không dùng được lúc lập, sửa hoặc trình; phiếu nhập mua không khớp đơn mua (kho, mặt hàng của dòng). | Chọn bản ghi khác. |
| `MEP-PUR-ORDER-NOT-OPEN` | 409 | Đơn mua không còn mở | Nhận hàng hoặc đóng đơn mua chưa duyệt hoặc đã đóng. | Tải lại đơn mua. |
| `MEP-PUR-RECEIPT-EXCEEDS-ORDER` | 409 | Nhận vượt đơn mua | Lúc trình hoặc duyệt phiếu nhập mua, số nhận đạt cộng số không đạt vượt phần còn lại của dòng đơn mua (kiểm dưới khóa đơn mua, nên hai phiếu nhập đồng thời không vượt). | Giảm số lượng hoặc lập đơn mua bổ sung. |
| `MEP-PUR-SELF-RECEIPT` | 422 | Người lập đơn mua không xác nhận nhận hàng | Người lập đơn mua duyệt phiếu nhập kho của chính đơn đó (mục 10.3, cặp `SOD-PURCHASE-RECEIPT`). | Để thủ kho khác duyệt. |
| `MEP-PUR-RECEIPT-INVOICED` | 409 | Phiếu nhập đã có hóa đơn mua | Duyệt phiếu đảo của một phiếu nhập mua mà một dòng đã nằm trên hóa đơn mua. | Đảo hóa đơn mua trước. |
| `MEP-PUR-INVOICE-INVALID` | 422 | Hóa đơn mua không hợp lệ | Lập, sửa hoặc trình hóa đơn mua sai: không có dòng, dòng nhận hàng không có, đã đảo, của nhà cung cấp hay đơn vị khác, trùng dòng, số lượng hoặc đơn giá sai dạng, số hóa đơn của nhà cung cấp đã nhập (`errors[]` nêu từng trường). | Sửa các trường được nêu. |
| `MEP-PUR-INVOICE-QUANTITY-EXCEEDED` | 409 | Vượt số đã nhận chưa lập hóa đơn | Số lập hóa đơn của một dòng vượt phần đã nhận chưa lập hóa đơn của dòng nhận hàng (kiểm lại dưới khóa lúc duyệt, nên cùng một dòng nhận hàng không lập hóa đơn hai lần). | Giảm số lượng; xem `/api/receipt-lines`. |
| `MEP-PUR-INVOICE-STALE` | 409 | Hóa đơn mua cần tính lại | Lúc duyệt, giá tạm của một dòng đã khác lúc trình vì một hóa đơn khác của cùng dòng nhận hàng vừa được ghi, hoặc thuế suất đã đổi sau lúc trình. | Trả hóa đơn về nháp rồi trình lại. |
| `MEP-PUR-RECEIPT-IN-USE` | 409 | Phiếu nhập đã có hàng trả | Lập, trình hoặc duyệt phiếu đảo của một phiếu nhập mua mà lần nhận đã có hàng trả nhà cung cấp (ADR 0068). | Đảo phiếu xuất trả trước. |
| `MEP-PUR-RETURN-EXCEEDS-RECEIPT` | 409 | Trả vượt số đã nhận | Số xuất trả nhà cung cấp vượt phần đã nhận chưa trả của lần nhận, kiểm lúc trình và mỗi lần duyệt. | Hiển thị `errors[]`: số còn trả được. |
| `MEP-PUR-CREDIT-NOTE-INVALID` | 422 | Chứng từ giảm công nợ không hợp lệ | Hóa đơn gốc không phải hóa đơn hàng hóa đã ghi sổ hoặc đã bị đảo, dòng không thuộc hóa đơn, trả hàng thiếu số lượng, giảm giá có số lượng, tổng bằng 0, ngày trước hóa đơn gốc hoặc số hóa đơn điều chỉnh đã nhập. | Hiển thị `errors[]` tại trường. |
| `MEP-PUR-CREDIT-EXCEEDS-INVOICE` | 409 | Giảm vượt hóa đơn gốc | Tổng các lần giảm còn hiệu lực của một dòng vượt số lượng hoặc tiền của dòng hóa đơn gốc. | Hiển thị `errors[]`; giảm số lượng hoặc số tiền. |
| `MEP-PUR-CREDIT-NOTE-STALE` | 409 | Chứng từ giảm công nợ cần tính lại | Lúc duyệt, thuế hoặc giá tạm của một dòng đã khác lúc trình vì chứng từ khác của cùng hóa đơn hoặc cùng lần nhận vừa được ghi. | Trả về nháp rồi trình lại. |
| `MEP-PUR-NOT-REVERSIBLE` | 409 | Chứng từ chưa đảo được | Hóa đơn mua chưa ghi sổ, là phiếu đảo, đã trả tiền hoặc bù trừ dù một phần, tài sản của nó đã khấu hao, hoặc dòng dịch vụ đang gắn phiếu bảo trì. Kiểm lúc lập, trình và mỗi lần duyệt phiếu đảo (ADR 0068); mỗi lý do một dòng `errors[]`. | Hiển thị `detail`: nêu mọi việc phải làm trước. |
| `MEP-PUR-ALREADY-REVERSED` | 409 | Chứng từ đã có phiếu đảo | Chứng từ đã có phiếu đảo, kể cả còn nháp (ADR 0068). | Mở phiếu ở `reversedById`; phiếu đảo còn nháp thì xóa rồi lập lại được. |
| `MEP-PUR-RFQ-INVALID` | 422 | Yêu cầu báo giá không hợp lệ | Dòng hỏi giá, nhà cung cấp hoặc đơn giá sai; bỏ nhà cung cấp đã báo giá; hoặc chọn nhà cung cấp chưa báo giá đủ mọi dòng. | Sửa theo `errors[]`. |
| `MEP-PUR-RFQ-CODE-TAKEN` | 409 | Mã yêu cầu báo giá đã có | Mã trùng (không phân biệt hoa thường) với một yêu cầu báo giá khác của doanh nghiệp. | Đặt mã khác. |
| `MEP-PUR-RFQ-NOT-OPEN` | 409 | Yêu cầu báo giá không còn mở | Sửa, ghi giá, đóng hoặc hủy một yêu cầu đã đóng, đã hủy hoặc đã sinh đơn mua. | Xem đơn mua ở `purchaseOrderId`; muốn chọn lại nhà cung cấp thì xóa đơn mua còn nháp rồi đóng lại. |

## Mã lỗi của bán hàng (nhóm `SAL`)

| Mã | HTTP | Tiêu đề | Khi nào | Giao diện nên |
|---|---|---|---|---|
| `MEP-SAL-PRICE-LIST-INVALID` | 422 | Bảng giá không hợp lệ | Lập hoặc sửa bảng giá sai: tên trống, hết hiệu lực trước ngày bắt đầu, khách hàng chưa duyệt hoặc đã ngừng dùng, không có dòng, mặt hàng không có hoặc đã ngừng dùng, đơn vị tính không quy đổi được, đơn giá âm hoặc quá bốn chữ số lẻ, hai dòng cùng mặt hàng và đơn vị tính (thiết kế GĐ 2 mục 6.1; `errors[]` nêu từng trường). | Sửa các trường được nêu. |
| `MEP-SAL-PRICE-LIST-CODE-TAKEN` | 409 | Mã bảng giá đã có | Mã bảng giá trùng một bảng giá khác của doanh nghiệp (không phân biệt hoa thường). | Chọn mã khác. |
| `MEP-SAL-QUOTATION-INVALID` | 422 | Báo giá không hợp lệ | Lập, sửa hoặc trình báo giá sai: không có dòng, số lượng không dương, chiết khấu ngoài 0–100%, mặt hàng không lưu kho, không có đơn giá và không có bảng giá, hạn hiệu lực trước ngày báo giá. | Sửa các trường được nêu. |
| `MEP-SAL-QUOTATION-USED` | 409 | Báo giá đã có đơn bán | Lập đơn bán từ một báo giá đã được chuyển thành đơn bán khác (một báo giá một đơn). | Mở đơn bán đã có. |
| `MEP-SAL-ORDER-INVALID` | 422 | Đơn bán không hợp lệ | Lập, sửa hoặc trình đơn bán sai: không có dòng, số lượng không dương, chiết khấu ngoài 0–100%, không có đơn giá và không có bảng giá, ngày đơn ngoài hiệu lực của báo giá. | Sửa các trường được nêu. |
| `MEP-SAL-REFERENCE-INVALID` | 422 | Tham chiếu không dùng được | Đơn vị, khách hàng (chưa duyệt hoặc đã ngừng dùng), kho (đã ngừng dùng), mặt hàng hoặc đơn vị tính của chứng từ bán không dùng được; phiếu xuất từ đơn bán chọn kho khác kho của đơn hoặc dòng không thuộc đơn. | Chọn bản ghi khác. |
| `MEP-SAL-CREDIT-LIMIT-EXCEEDED` | 409 | Vượt hạn mức công nợ | Lúc duyệt cấp cuối, đơn bán đi luồng thường mà mức dùng hạn mức (công nợ 131 còn mở + đơn đã duyệt chưa lập hóa đơn + đơn này) nay vượt hạn mức của khách hàng (ADR 0047). | Trả đơn về nháp và trình lại: đơn đi luồng ngoại lệ (Trưởng phòng kinh doanh rồi Giám đốc). |
| `MEP-SAL-ORDER-NOT-OPEN` | 409 | Đơn bán không còn mở | Lập hoặc duyệt phiếu xuất từ đơn bán chưa duyệt hoặc đã đóng; đóng một đơn chưa duyệt hoặc đã đóng. | Tải lại đơn bán. |
| `MEP-SAL-DELIVERY-EXCEEDS-ORDER` | 409 | Giao vượt đơn bán | Lúc trình hoặc duyệt phiếu xuất từ đơn bán, số xuất của một dòng vượt phần chưa giao của dòng đơn (đổi về đơn vị cơ sở). | Giảm số xuất hoặc tải lại đơn bán. |
| `MEP-SAL-DELIVERY-INVOICED` | 409 | Phiếu xuất đã có hóa đơn bán | Duyệt phiếu đảo của một phiếu xuất bán mà một dòng đã nằm trên hóa đơn bán. | Lập hàng bán bị trả lại thay vì đảo phiếu xuất. |
| `MEP-SAL-INVOICE-INVALID` | 422 | Hóa đơn bán không hợp lệ | Lập, sửa, trình hoặc duyệt hóa đơn bán: thiếu dòng, dòng giao hàng không có, bị đảo, của khách hàng hay đơn vị khác, trùng dòng, tổng bằng 0, khách hàng hoặc đơn vị không dùng được, pháp nhân bán hàng chưa có mã số thuế; gửi sai loại dòng của hóa đơn, dòng thu nhập khác dùng tài khoản ngoài 711. | Sửa theo `errors[]`; thiếu mã số thuế thì khai ở cây tổ chức. |
| `MEP-SAL-INVOICE-QUANTITY-EXCEEDED` | 409 | Vượt số đã giao chưa lập hóa đơn | Số lượng của dòng vượt phần đã giao chưa lập hóa đơn, kể cả khi một hóa đơn khác vừa được duyệt trước. | Tải lại danh sách dòng giao hàng, giảm số lượng rồi trình lại. |
| `MEP-SAL-EINVOICE-INVALID-STATE` | 409 | Trạng thái hóa đơn điện tử không cho phép | Gửi lại hóa đơn điện tử khi nó không ở `FAILED` (đang chờ phát hành hoặc đã phát hành), hoặc chứng từ đã hủy. | Tải lại hóa đơn; đang chờ thì đợi kết quả. |
| `MEP-SAL-NOT-CANCELLABLE` | 409 | Chưa hủy được chứng từ | Hủy hóa đơn bán hoặc chứng từ trả lại chưa có kết quả từ chối phát hành (đang chờ, chưa gửi tới nơi, đã phát hành), đã hủy, hoặc hàng trả lại đã về kho. | Chưa gửi tới nơi thì gửi lại; hàng đã về thì đảo phiếu nhập kho trước. |
| `MEP-SAL-NOT-REPLACEABLE` | 409 | Chưa thay thế được hóa đơn | Lập, trình hoặc duyệt hóa đơn thay thế khi hóa đơn cũ chưa ghi sổ, đã có hóa đơn thay thế khác, đã có chứng từ trả lại, hoặc công nợ của nó đang khớp tay hay bù trừ. | Xem `errors[]`; bỏ khớp tay hoặc xử lý chứng từ đang vướng rồi làm lại. |
| `MEP-SAL-RETURN-INVALID` | 422 | Chứng từ trả lại không hợp lệ | Lập, sửa, trình hoặc duyệt chứng từ hàng trả lại, giảm giá: hóa đơn gốc không có, chưa phát hành, đã có hóa đơn thay thế hoặc là hóa đơn thu nhập khác, dòng không thuộc hóa đơn, nhập sai số lượng hay số tiền theo loại chứng từ, kho nhận không dùng được, tổng giảm bằng 0. | Sửa theo `errors[]`. |
| `MEP-SAL-RETURN-EXCEEDS-INVOICE` | 409 | Vượt phần còn lại của hóa đơn | Số lượng trả hoặc số tiền giảm vượt phần còn lại của dòng hóa đơn gốc, kể cả khi một chứng từ khác vừa được duyệt trước. | Xem lại phần còn lại (`GET /api/sales-returns/returnable-lines`), giảm số rồi trình lại. |
| `MEP-SAL-RETURN-STALE` | 409 | Số liệu trả lại đã cũ | Lúc duyệt, số tiền tính lại khác chứng từ vì phần còn lại của hóa đơn gốc vừa đổi. | Trả chứng từ về nháp rồi trình lại. |
| `MEP-SAL-RETURN-NOT-OPEN` | 409 | Chứng từ trả lại không nhận hàng | Lập, trình hoặc duyệt phiếu nhập kho từ chứng từ chưa duyệt, hoặc từ chứng từ chỉ giảm giá. | Duyệt chứng từ trả lại trước. |
| `MEP-SAL-RETURN-RECEIPT-EXCEEDS` | 409 | Nhập vượt số trả lại | Số nhập kho vượt số trả lại chưa về kho. | Giảm số lượng của phiếu nhập. |

## Mã lỗi của sản xuất (nhóm `MFG`)

| Mã | HTTP | Tiêu đề | Khi nào | Giao diện nên |
|---|---|---|---|---|
| `MEP-MFG-WORK-CENTER-INVALID` | 422 | Trung tâm công việc không hợp lệ | Lập hoặc cho dùng lại trung tâm công việc ở một đơn vị không phải phân xưởng đang dùng (thiết kế GĐ 3 mục 4). | Chọn phân xưởng khác. |
| `MEP-MFG-WORK-CENTER-CODE-TAKEN` | 409 | Mã trung tâm công việc đã có | Mã trùng một trung tâm công việc khác của doanh nghiệp (không phân biệt hoa thường). | Chọn mã khác. |
| `MEP-MFG-WORK-CENTER-IN-USE` | 409 | Trung tâm công việc đang được dùng | Ngừng dùng trung tâm công việc còn trên một quy trình công đoạn đang dùng. | Đưa phiên bản quy trình mới vào dùng và ngừng bản cũ trước. |
| `MEP-MFG-BOM-INVALID` | 422 | BOM không hợp lệ | Lập, sửa hoặc đưa vào dùng BOM sai: mặt hàng không phải bán thành phẩm hay sản phẩm đang dùng, không có dòng vật tư, trùng dòng, đơn vị tính không quy đổi được, hao hụt ngoài 0–100%, dòng phế liệu thiếu giá ước tính (`errors[]` nêu từng trường). | Sửa các trường được nêu. |
| `MEP-MFG-BOM-CYCLE` | 422 | BOM tạo thành vòng | Đưa BOM vào dùng làm mặt hàng trở thành vật tư của chính nó, trực tiếp hoặc qua BOM đang dùng ở cấp dưới. | Xem lại vật tư của BOM này và các cấp dưới. |
| `MEP-MFG-ROUTING-INVALID` | 422 | Quy trình công đoạn không hợp lệ | Lập, sửa hoặc đưa vào dùng quy trình sai: mặt hàng không phải bán thành phẩm hay sản phẩm đang dùng, không có công đoạn, trung tâm công việc không có hoặc đã ngừng dùng, giờ chuẩn hoặc đơn giá khoán âm. | Sửa các trường được nêu. |
| `MEP-MFG-VERSION-INVALID-STATE` | 409 | Trạng thái phiên bản không cho phép | Sửa, xóa hoặc đưa vào dùng lần nữa một phiên bản BOM, quy trình đã đưa vào dùng; ngừng dùng một bản không ở trạng thái đang dùng. | Tải lại; muốn đổi nội dung thì chép thành phiên bản mới. |
| `MEP-MFG-EFFECTIVE-DATE-TAKEN` | 409 | Ngày hiệu lực đã có phiên bản khác | Đưa vào dùng một phiên bản có cùng ngày hiệu lực với phiên bản đang dùng khác của mặt hàng. | Đổi ngày hiệu lực hoặc ngừng dùng bản kia. |
| `MEP-MFG-ITEM-PLANNING-INVALID` | 422 | Thông số hoạch định không hợp lệ | Lập hoặc sửa thông số sai: mặt hàng không lưu kho hoặc đã ngừng dùng, mặt hàng đã có thông số, thời gian chờ ngoài 0–1000 ngày, tồn an toàn âm, bội số lô không dương. | Sửa trường được nêu; mặt hàng đã có thì sửa dòng đó. |
| `MEP-MFG-PLANNED-COST-INVALID` | 422 | Giá kế hoạch không hợp lệ | Nhập giá kế hoạch cho mặt hàng không phải bán thành phẩm hay sản phẩm đang dùng, hoặc giá không dương. | Sửa trường được nêu. |
| `MEP-MFG-ORDER-INVALID` | 422 | Lệnh sản xuất không hợp lệ | Lập, sửa hoặc trình lệnh sản xuất sai: đơn vị không phải phân xưởng đang dùng, mặt hàng không phải bán thành phẩm hay sản phẩm đang dùng, kho ngừng dùng hoặc là kho gửi bán, không có dòng vật tư, trùng dòng, dòng phế liệu thiếu giá ước tính (`errors[]` nêu từng trường). | Sửa các trường được nêu. |
| `MEP-MFG-BOM-NOT-FOUND` | 422 | Chưa có BOM hiệu lực | Lập lệnh cho mặt hàng không có BOM đang dùng hiệu lực ở ngày bắt đầu. | Đưa một BOM vào dùng hoặc đổi ngày bắt đầu. |
| `MEP-MFG-ORDER-NOT-OPEN` | 409 | Lệnh sản xuất không mở | Lập, duyệt hoặc đảo phiếu kho, phiếu báo công đoạn của lệnh chưa duyệt hay đã đóng; đóng lệnh không ở trạng thái đang mở. | Tải lại lệnh; lệnh đã đóng thì không ghi thêm được. |
| `MEP-MFG-ORDER-HAS-OPEN-MOVES` | 409 | Lệnh còn phiếu kho chưa ghi sổ | Đóng lệnh khi còn phiếu kho của lệnh ở nháp hoặc chờ duyệt. | Duyệt hoặc xóa các phiếu đó rồi đóng. |
| `MEP-MFG-STOCK-MOVE-INVALID` | 422 | Phiếu kho không khớp lệnh sản xuất | Phiếu kho lập từ lệnh có kho khác kho của lệnh, hoặc dòng không trỏ đúng dòng của lệnh. | Sửa trường được nêu. |
| `MEP-MFG-ISSUE-EXCEEDS-NORM` | 409 | Xuất vượt định mức | Duyệt phiếu xuất đi luồng thường mà nay, do phiếu khác đã ghi sổ trước, tổng xuất vượt định mức cộng dung sai của lệnh (ADR 0051). | Trả phiếu về nháp rồi trình lại để đi luồng duyệt xuất vượt. |
| `MEP-MFG-RETURN-EXCEEDS-ISSUE` | 409 | Trả vượt số đã xuất | Trình hoặc duyệt phiếu trả nguyên vật liệu nhiều hơn số đã xuất chưa trả của dòng định mức, thường vì phiếu trả khác vừa ghi sổ trước (quá số ngay lúc lưu phiếu là `MEP-INV-STOCK-MOVE-INVALID`). | Giảm số trả. |
| `MEP-MFG-RECEIPT-EXCEEDS-OUTPUT` | 409 | Nhập vượt sản lượng | Phiếu nhập sản phẩm (cả số không đạt) vượt số đạt của công đoạn cuối đã duyệt; lệnh không có quy trình thì vượt số lượng lệnh cộng dung sai. | Báo công đoạn trước hoặc giảm số nhập. |
| `MEP-MFG-PLANNED-COST-MISSING` | 422 | Thiếu giá kế hoạch | Nhập sản phẩm không có giá kế hoạch và không tự tính được giá tạm từ định mức. | Kế toán nhập giá kế hoạch của mặt hàng. |
| `MEP-MFG-MOVE-NOT-REVERSIBLE` | 409 | Không đảo được phiếu kho của lệnh | Đảo phiếu xuất khi nguyên vật liệu của nó đã trả kho một phần. | Đảo phiếu trả trước. |
| `MEP-MFG-ORDER-HAS-OPEN-REPORTS` | 409 | Lệnh còn phiếu báo công đoạn chưa ghi sổ | Đóng lệnh khi còn phiếu báo công đoạn (kể cả phiếu đảo) của lệnh ở nháp hoặc chờ duyệt, hoặc còn dòng việc ở trạm chưa vào phiếu đã ghi sổ. | Duyệt hoặc xóa các phiếu đó, gom và duyệt hoặc loại các dòng việc rồi đóng. |
| `MEP-MFG-REPORT-INVALID` | 422 | Phiếu báo công đoạn không hợp lệ | Lập, sửa, trình hoặc duyệt phiếu báo sai: đơn vị không phải phân xưởng đang dùng, công đoạn không có hoặc làm ở phân xưởng khác, ngày phiếu trước ngày lệnh, nhân viên không có hoặc đã nghỉ, dòng trống hoặc số âm, một người có hai dòng cùng công đoạn (`errors[]` nêu từng trường); gom từ trạm khi ca không có dòng việc nào hoặc có người đã nghỉ; đổi phân xưởng, ngày, ca của phiếu gom từ trạm (ADR 0066). | Sửa các trường được nêu; phiếu gom từ trạm thì sửa dòng việc rồi gom lại. |
| `MEP-MFG-REPORT-DUPLICATE` | 409 | Ca này đã có phiếu báo công đoạn | Lập hoặc sửa phiếu trùng phân xưởng, ngày và ca (không phân biệt hoa thường) với một phiếu chưa bị đảo (ADR 0054); gom từ trạm khi ca đã có phiếu gõ tay hoặc phiếu đã trình (ADR 0066). | Bổ sung vào phiếu còn nháp, hoặc đảo phiếu cũ rồi lập lại; gom từ trạm thì xóa phiếu gõ tay còn nháp, hoặc trả phiếu về nháp. |
| `MEP-MFG-REPORT-EXCEEDS` | 409 | Số đạt vượt mức cho phép | Duyệt phiếu làm số đạt lũy kế của một công đoạn vượt công đoạn trước, hoặc công đoạn đầu vượt số lượng lệnh cộng mức cho phép; `errors[]` nêu dòng. | Duyệt phiếu của công đoạn trước trước, hoặc trả phiếu về nháp để sửa số. |
| `MEP-MFG-REPORT-NOT-REVERSIBLE` | 409 | Không đảo được phiếu báo công đoạn | Phiếu chưa ghi sổ, là phiếu đảo hoặc đã có phiếu đảo; hoặc sản lượng của nó đã được công đoạn sau hay phiếu nhập kho dùng tới. | Đảo phiếu nhập kho và phiếu báo của công đoạn sau trước. |
| `MEP-MFG-CAPACITY-INVALID` | 422 | Năng lực không hợp lệ | Khai năng lực hoặc ngày riêng của trung tâm công việc (ADR 0065) với ca đã ngừng dùng, ca chồng giờ nhau hoặc chồng ca của ngày liền kề, ca có nghỉ mà chưa khai giờ bắt đầu nghỉ, trung tâm đã ngừng dùng, hoặc ngày trước khi trung tâm có năng lực (`errors[]` nêu trường). | Sửa trường được nêu. |
| `MEP-MFG-PLAN-INVALID` | 422 | Kế hoạch không hợp lệ | Dự báo, dòng kế hoạch, khoảng ngày chạy MRP hoặc thông tin chuyển đổi đề xuất sai: mặt hàng không dùng được, số lượng không dương, tháng không ghi bằng ngày đầu tháng hoặc đã có dự báo, thiếu phần mua hay phần sản xuất khi chuyển đổi (`errors[]` nêu trường). | Sửa trường được nêu. |
| `MEP-MFG-MRP-RUNNING` | 409 | MRP đang chạy | Yêu cầu chạy MRP khi lần chạy trước của doanh nghiệp chưa xong (mỗi doanh nghiệp một lần, ADR 0053). | Chờ lần chạy đó xong; quá 15 phút không xong thì yêu cầu lại được. |
| `MEP-MFG-SCHEDULE-INVALID` | 422 | Lịch xưởng không hợp lệ | Yêu cầu xếp lịch tới một ngày đã qua hoặc xa hơn 180 ngày; ghim công đoạn vào giờ đã qua hoặc xa hơn 180 ngày (ADR 0065). | Sửa trường được nêu. |
| `MEP-MFG-SCHEDULE-RUNNING` | 409 | Đang xếp lịch | Yêu cầu xếp lịch khi lần trước của doanh nghiệp chưa xong (mỗi doanh nghiệp một lần, ADR 0065). | Chờ lần đó xong; quá 15 phút không xong thì yêu cầu lại sẽ thay nó. |
| `MEP-MFG-STATION-CODE-TAKEN` | 409 | Mã trạm đã có | Mã trùng một trạm khác của doanh nghiệp (không phân biệt hoa thường). | Chọn mã khác. |
| `MEP-MFG-STATION-INVALID` | 422 | Trạm xưởng không hợp lệ | Trung tâm công việc ngừng dùng hoặc chưa khai năng lực; tài khoản không có hồ sơ, đã khóa hoặc đang gắn với trạm khác (ADR 0066). | Sửa trường được nêu. |
| `MEP-MFG-STATION-NOT-ASSIGNED` | 403 | Tài khoản không phải của trạm | Gọi `/api/station/…` bằng tài khoản không gắn với trạm nào đang dùng. | Đăng nhập bằng tài khoản của trạm, hoặc nhờ quản trị gắn tài khoản vào trạm. |
| `MEP-MFG-STATION-SIGN-IN-FAILED` | 422 | Không nhận diện được | Sai thẻ, sai PIN (kể cả PIN đang dùng khi đổi PIN), chưa có PIN, thẻ hết hạn, đã nghỉ việc, hoặc đang bị khóa 15 phút sau năm lần sai liên tiếp. Một câu cho mọi trường hợp. | Quẹt lại; vẫn không được thì chờ 15 phút hoặc hỏi nhân sự cấp PIN mới. |
| `MEP-MFG-STATION-SESSION-ENDED` | 409 | Phiên ở trạm đã hết | Quá ba phút không bấm, người khác vừa nhận diện ở trạm, đã thoát, hoặc gửi lại mã phiên đã dùng. | Quẹt thẻ và nhập PIN lại với mã phiên mới. |
| `MEP-MFG-STATION-PIN-CHANGE-REQUIRED` | 409 | Cần đổi PIN trước | Ghi việc khi còn dùng PIN được cấp. | Đổi PIN ở `PUT /api/station/sessions/{id}/pin`. |
| `MEP-MFG-STATION-ENTRY-INVALID` | 422 | Việc ở trạm không hợp lệ | Công đoạn không làm ở trung tâm của trạm; chưa chọn máy hoặc máy không thuộc trung tâm; không xác định được ca; giờ chưa tới, dài quá 24 giờ hoặc chồng với việc khác của cùng người. | Sửa trường được nêu. |
| `MEP-MFG-STATION-WORK-OPEN` | 409 | Còn việc chưa kết thúc | Bắt đầu việc mới khi còn một việc đang mở, ở trạm này hoặc trạm khác; gom phiếu khi ca còn việc đang mở (`errors[]` nêu từng việc). | Kết thúc việc cũ trước; quản đốc kết thúc hộ bằng cách sửa dòng việc. |
| `MEP-MFG-STATION-ENTRY-STATE` | 409 | Việc ở trạm không ở trạng thái phù hợp | Kết thúc việc đã kết thúc, sửa số của việc chưa kết thúc; công nhân sửa việc quản đốc đã sửa hoặc đã gom; sửa dòng đã loại hoặc đã nằm trên phiếu đã trình. | Tải lại danh sách việc; dòng trên phiếu đã trình thì trả phiếu về nháp hoặc đảo phiếu trước. |
| `MEP-MFG-SUGGESTION-NOT-OPEN` | 409 | Đề xuất không còn mở | Chuyển đổi đề xuất đã chuyển đổi, hoặc đã bị lần chạy MRP sau thay. | Tải lại danh sách đề xuất rồi chọn lại. |

## Mã lỗi của nhân sự (nhóm `HR`)

| Mã | HTTP | Tiêu đề | Khi nào | Giao diện nên |
|---|---|---|---|---|
| `MEP-HR-EMPLOYEE-INVALID` | 422 | Nhân viên không hợp lệ | Tạo nhân viên, chuyển đơn vị hoặc cho làm lại với đơn vị không có hoặc đã ngừng dùng (ADR 0054). | Chọn đơn vị khác. |
| `MEP-HR-EMPLOYEE-CODE-TAKEN` | 409 | Mã nhân viên đã có | Mã trùng một nhân viên khác của doanh nghiệp (không phân biệt hoa thường), kể cả người đã nghỉ. | Chọn mã khác. |
| `MEP-HR-PRIVATE-DATA-EXISTS` | 409 | Đã có dữ liệu cá nhân | Khai dữ liệu cá nhân lần thứ hai cho một nhân viên (ADR 0056). | Tải bản đang có rồi sửa bằng `PUT`. |
| `MEP-HR-BANK-ACCOUNT-EXISTS` | 409 | Đã có tài khoản nhận lương | Thêm hoặc dùng lại một tài khoản khi nhân viên đang có tài khoản khác đang dùng. | Sửa hoặc ngừng dùng tài khoản đang có trước. |
| `MEP-HR-DEPENDENT-INVALID` | 422 | Người phụ thuộc không hợp lệ | Thiếu cả mã số thuế lẫn số giấy tờ, tháng không ghi bằng ngày đầu tháng, hoặc người đó đã được giảm trừ trong cùng tháng ở nhân viên này hay nhân viên khác. | Xem `errors[]`, sửa giấy tờ hoặc khoảng tháng. |
| `MEP-HR-CONTRACT-INVALID` | 422 | Hợp đồng không hợp lệ | Điều khoản sai theo loại hợp đồng, đơn vị không phải pháp nhân đang dùng, sai hợp đồng gốc, trùng ngày hiệu lực với bản đã duyệt, nhân viên đã nghỉ, hoặc nhân viên thuộc hai pháp nhân trong một tháng (ADR 0056). | Xem `errors[]`, sửa bản nháp. |
| `MEP-HR-SETTING-INVALID` | 422 | Thiết lập không hợp lệ | Lưu thiết lập, ngày lễ, vùng lương hoặc ca làm việc sai: thiếu số công chuẩn cố định, trùng ngày lễ, trùng ngày hiệu lực của vùng, giờ chuẩn của ca vượt mức, đã có ca mặc định (thiết kế GĐ 4 mục 4). | Xem `errors[]`, sửa trường được nêu. |
| `MEP-HR-SHIFT-CODE-TAKEN` | 409 | Mã ca đã có | Mã trùng một ca khác của doanh nghiệp (không phân biệt hoa thường). | Chọn mã khác. |
| `MEP-HR-LEAVE-INVALID` | 422 | Đơn nghỉ không hợp lệ | Khoảng ngày hoặc số ngày sai, trùng đơn đã duyệt, nhân viên không làm việc trong khoảng đó, hoặc ngày nghỉ đã nằm trên bảng công đã duyệt. | Xem `errors[]`; ngày đã có trên bảng công thì đảo bảng công trước. |
| `MEP-HR-LEAVE-BALANCE-EXCEEDED` | 409 | Không đủ phép năm | Số ngày phép năm của đơn vượt số còn lại lúc trình hoặc lúc duyệt. | Giảm số ngày, đổi loại nghỉ, hoặc sửa số ngày phép năm. |
| `MEP-HR-TIMESHEET-INVALID` | 422 | Bảng công không hợp lệ | Dòng sai giờ, sai ca, nhân viên ngoài đơn vị hoặc chưa vào làm; lệch đơn nghỉ đã duyệt, lệch lịch, hoặc ngày đó đã có trên bảng công khác. | Xem `errors[]` (`lines[i].…`), sửa dòng được nêu; lịch đã đổi thì trả về nháp và lưu lại. |
| `MEP-HR-TIMESHEET-DUPLICATE` | 409 | Đã có bảng công của tháng | Đơn vị đã có một bảng công còn hiệu lực trong tháng đó. | Mở bảng công đang có; đã ghi sổ mà sai thì đảo rồi lập lại. |
| `MEP-HR-TIMESHEET-NOT-REVERSIBLE` | 409 | Bảng công không đảo được | Bảng công chưa ghi sổ, là phiếu đảo, hoặc đã có phiếu đảo. | Tải lại bảng công. |
| `MEP-HR-TIME-CLOCK-INVALID` | 422 | Dữ liệu chấm công không hợp lệ | Thẻ đã gán cho người khác hoặc phân ca trùng trong khoảng ngày đó; ngày cuối trước ngày đầu; bổ sung lượt quẹt cho người chưa có thẻ, giờ ở tương lai hoặc cũ hơn 366 ngày. | Xem `errors[]`, sửa rồi gửi lại. |
| `MEP-HR-TIME-CLOCK-CODE-TAKEN` | 409 | Mã máy chấm công đã có | Mã trùng một máy khác của doanh nghiệp (không phân biệt hoa thường). | Chọn mã khác. |
| `MEP-HR-PIN-INVALID` | 422 | PIN không hợp lệ | PIN mới dễ đoán (một số lặp lại, dãy liền nhau) hoặc trùng PIN đang dùng; PIN đã bị thu hồi; cấp PIN cho người đã nghỉ việc (ADR 0066). | Chọn PIN khác. |
| `MEP-HR-TIME-CLOCK-KEY-INVALID` | 422 | Khóa máy chấm công không đúng | Gateway chuyển lượt quẹt của một khóa sai, đã thay, hoặc của máy đã ngừng dùng; máy nhận 401. | Cấp khóa mới ở `PUT /api/time-clocks/{id}/key` rồi cài vào máy. |
| `MEP-HR-TIME-PUNCH-CLOSED` | 409 | Ngày công đã duyệt | Bổ sung hoặc loại lượt quẹt của một ngày đã nằm trên bảng công đã duyệt. | Đảo bảng công đó trước. |
| `MEP-HR-PAY-COMPONENT-INVALID` | 422 | Khoản lương không hợp lệ | Mã trùng tên hệ thống, công thức sai cú pháp, gọi khoản chưa hiệu lực hoặc gọi vòng, thiếu cách tính thuế, mức miễn thuế hoặc tài khoản, hoặc ngừng dùng khoản đang cần. | Xem `errors[]`, sửa rồi gửi lại. |
| `MEP-HR-PAY-COMPONENT-CODE-TAKEN` | 409 | Mã khoản lương đã có | Đã có khoản lương mang mã này. | Chọn mã khác, hoặc lập phiên bản mới của khoản đang có. |
| `MEP-HR-PAY-COMPONENT-INVALID-STATE` | 409 | Phiên bản khoản lương không đổi được | Sửa phiên bản đã đưa vào dùng, hoặc ngừng dùng phiên bản không đang dùng. | Lập phiên bản mới để đổi công thức. |
| `MEP-HR-PAYROLL-INVALID` | 422 | Bảng lương không hợp lệ | Đơn vị không phải pháp nhân đang dùng, ngày trả ngoài khoảng, số nhập sai người, sai khoản hoặc sai số tiền; trình khi chưa tính xong, không có người nào hoặc còn lỗi. | Xem `errors[]`; lỗi của từng người ở `GET /api/payrolls/{id}/issues`. |
| `MEP-HR-PAYROLL-DUPLICATE` | 409 | Đã có bảng lương của tháng | Pháp nhân đã có một bảng lương còn hiệu lực của tháng. | Dùng bảng lương đang có. |
| `MEP-HR-PAYROLL-CALCULATING` | 409 | Bảng lương đang được tính | Yêu cầu tính khi lần trước chưa xong. | Chờ `calcStatus` thành `DONE`; quá 15 phút thì yêu cầu lại được. |
| `MEP-HR-PAYROLL-STALE` | 409 | Bảng lương không còn khớp số liệu nguồn | Hợp đồng, bảng công, tiền khoán, người phụ thuộc, tham số hoặc số nhập đổi sau lần tính, thấy lúc trình hoặc duyệt. | Đang chờ duyệt thì trả về nháp; tính lại rồi trình. |
| `MEP-HR-PAYROLL-CLOSED` | 409 | Bảng lương của tháng đã duyệt | Ghi sổ hoặc đảo bảng công, phiếu báo công đoạn có người mà bảng lương của tháng đã duyệt. | Điều chỉnh bằng khoản truy lĩnh, truy thu của tháng sau, hoặc đảo bảng lương trước. |
| `MEP-HR-PAYROLL-NOT-REVERSIBLE` | 409 | Không đảo được bảng lương | Bảng lương chưa ghi sổ, là phiếu đảo, hoặc đã có phiếu đảo. | Chờ bộ hạch toán ghi đủ bút toán; đã có phiếu đảo thì duyệt phiếu đó. |
| `MEP-HR-PAYROLL-PAID` | 409 | Bảng lương đã chi | Đảo bảng lương khi còn người nằm trong đợt chi chưa hủy, hoặc bảo hiểm, thuế của tháng đã nộp (ADR 0059). | Đợt chi chưa trả thì hủy; đã trả thì điều chỉnh bằng khoản truy lĩnh, truy thu của tháng sau. |
| `MEP-HR-ADVANCE-INVALID` | 422 | Tạm ứng lương không hợp lệ | Đơn vị không phải pháp nhân, người không làm việc ở ngày tạm ứng hoặc thuộc pháp nhân khác, trùng người, số tiền sai, trả chuyển khoản mà thiếu tài khoản; `errors[]` nêu từng dòng. | Sửa các dòng được nêu rồi gửi lại. |
| `MEP-HR-PAYOUT-INVALID` | 422 | Đợt chi lương không hợp lệ | Bảng lương chưa ghi sổ hoặc có phiếu đảo; người đã nằm trong đợt chi khác, không có thực nhận hoặc thiếu tài khoản; ngày trả lại trước ngày chi. | Bỏ người được nêu, hoặc bổ sung tài khoản nhận lương. |
| `MEP-HR-PAYABLE-NOT-OPEN` | 409 | Khoản phải trả không còn mở | Đợt chi hoặc tạm ứng đã trả, đã hủy hay đang được phiếu chi khác giữ; khoản lương bị trả lại đang được phiếu thu khác giữ; hủy đợt chi đang có phiếu chi giữ; ghi trả lại cho dòng chưa trả. | Tải lại; phiếu chi đang chờ duyệt thì trả về nháp trước. |
| `MEP-HR-PAYEE-CHANGED` | 409 | Tài khoản nhận lương đã đổi | Tài khoản của người trong đợt chi hoặc tạm ứng đổi, thiếu hoặc ngừng dùng sau khi chép bản chụp; kiểm lúc trình và mỗi lần duyệt phiếu chi. | Trả phiếu chi về nháp; đợt chi thì nhân sự hủy rồi lập lại, tạm ứng thì trình lại phiếu chi. |
| `MEP-HR-CONTRIBUTION-EXCEEDS` | 409 | Vượt số còn phải nộp | Phiếu nộp bảo hiểm, thuế được duyệt khi số còn phải nộp của tháng đã giảm (phiếu khác vừa nộp, bảng lương bị đảo). | Trả phiếu chi về nháp, xem lại số còn phải nộp. |

## Mã lỗi của chất lượng (nhóm `QMS`)

| Mã | HTTP | Tiêu đề | Khi nào | Giao diện nên |
|---|---|---|---|---|
| `MEP-QMS-PLAN-INVALID` | 422 | Tiêu chuẩn kiểm tra không hợp lệ | Lập, sửa hoặc đưa vào dùng tiêu chuẩn sai: mặt hàng không dùng được, cỡ mẫu không dương, không có chỉ tiêu, ngưỡng sai (ADR 0055; `errors[]` nêu trường). | Sửa trường được nêu. |
| `MEP-QMS-PLAN-INVALID-STATE` | 409 | Trạng thái tiêu chuẩn không cho phép | Sửa, xóa, đưa vào dùng bản không còn nháp, hoặc ngừng dùng bản không đang dùng. | Tải lại; muốn đổi nội dung thì lập bản mới. |
| `MEP-QMS-INSPECTION-INVALID` | 422 | Phiếu kiểm tra không hợp lệ | Lập phiếu cho dòng không phải nhập mua hay nhập sản phẩm chưa ghi sổ, cho công đoạn của lệnh không mở, cho mặt hàng không có tiêu chuẩn; hoặc kết luận khi thiếu kết quả, thiếu mẫu, số đạt cộng không đạt khác số của dòng, có chỉ tiêu không đạt mà nhận cả lô không ghi lý do. | Sửa mục được nêu ở `errors[]`. |
| `MEP-QMS-INSPECTION-CONCLUDED` | 409 | Phiếu kiểm tra đã kết luận | Sửa, xóa hoặc kết luận lại phiếu đã kết luận. | Tải lại; cần kiểm lại thì lập phiếu mới cho cùng dòng. |
| `MEP-QMS-INSPECTION-REQUIRED` | 409 | Hàng chưa qua kiểm tra chất lượng | Trình hoặc duyệt phiếu nhập mua, nhập sản phẩm có mặt hàng mang tiêu chuẩn đang dùng mà dòng chưa có kết luận, hoặc số đạt, không đạt khác lần kết luận sau cùng; mỗi dòng một mục `errors[]`. | Kiểm tra hàng, hoặc sửa dòng theo hai số trong thông báo. |
| `MEP-QMS-NCR-INVALID` | 422 | Phiếu xử lý lỗi không hợp lệ | NCR sai bộ phận, mặt hàng, đơn vị; phiếu kiểm tra chưa kết luận; số lượng vượt số không đạt chưa có NCR; trả nhà cung cấp hàng không phải đầu vào; trình khi chưa ghi nguyên nhân. | Sửa trường được nêu. |

## Mã lỗi của báo cáo (nhóm `BI`)

`vn.mep.reporting.internal.ReportingErrorCode`.

| Mã | HTTP | Tiêu đề | Khi nào | Giao diện nên |
|---|---|---|---|---|
| `MEP-BI-UNAVAILABLE` | 503 | Báo cáo tạm thời không xem được | Bản sao đọc không với tới, câu truy vấn quá 15 giây hoặc bị bản sao hủy (ADR 0060). Phần khác của hệ thống vẫn chạy. | Cho thử lại sau ít phút; không chặn các màn hình khác. |
| `MEP-BI-TOO-LARGE` | 422 | Báo cáo quá lớn | Báo cáo có hơn 10.000 dòng nhóm. | Nhắc thu hẹp khoảng ngày hoặc lọc thêm. |

## Mã lỗi của bảo trì (nhóm `MNT`)

`vn.mep.maintenance.internal.MaintenanceErrorCode`.

| Mã | HTTP | Tiêu đề | Khi nào | Giao diện nên |
|---|---|---|---|---|
| `MEP-MNT-CODE-TAKEN` | 409 | Mã đã được dùng | Khai thiết bị hoặc kế hoạch bảo trì trùng mã (không phân biệt hoa thường). | Đánh dấu ô mã. |
| `MEP-MNT-EQUIPMENT-INVALID` | 422 | Thiết bị không hợp lệ | Đơn vị, trung tâm công việc hoặc thẻ tài sản không dùng được; đơn vị không phải phân xưởng của trung tâm; thêm máy thứ hai vào trung tâm đang có kế hoạch tính giờ theo phiếu báo, hoặc chuyển máy đó đi nơi khác. | Hiện `errors[]` ở từng ô. |
| `MEP-MNT-EQUIPMENT-IN-USE` | 409 | Thiết bị còn việc dở | Ngừng dùng thiết bị còn phiếu bảo trì đang mở. | Dẫn tới phiếu đang mở của thiết bị. |
| `MEP-MNT-METER-READING-INVALID` | 422 | Chỉ số giờ máy không hợp lệ | Chỉ số nhỏ hơn dòng trước hoặc lớn hơn dòng sau, ngày ở tương lai, thay đồng hồ vào giữa; loại dòng không phải sau cùng hoặc đang là mốc của một lần bảo trì. | Hiện `errors[]` ở từng ô. |
| `MEP-MNT-PLAN-INVALID` | 422 | Kế hoạch bảo trì không hợp lệ | Thiếu chu kỳ, nguồn giờ không khớp, báo trước không ngắn hơn chu kỳ, thiết bị chưa có chỉ số đồng hồ, trung tâm có nhiều máy. | Hiện `errors[]` ở từng ô. |
| `MEP-MNT-ORDER-INVALID` | 422 | Phiếu bảo trì không hợp lệ | Thiết bị hoặc kế hoạch không dùng được; ngày làm xong ở tương lai hoặc trước lần làm gần nhất; thiếu chỉ số đồng hồ khi hoàn thành. | Hiện `errors[]` ở từng ô. |
| `MEP-MNT-ORDER-ALREADY-OPEN` | 409 | Kế hoạch đã có phiếu đang mở | Lập sớm phiếu của kế hoạch đang có phiếu mở, kể cả phiếu hệ thống vừa lập. | Dẫn tới phiếu đang mở. |
| `MEP-MNT-ORDER-CLOSED` | 409 | Phiếu bảo trì đã đóng | Sửa, hoàn thành hoặc hủy phiếu đã hoàn thành hay đã hủy. | Tải lại phiếu. |
| `MEP-MNT-ORDER-IN-USE` | 409 | Phiếu bảo trì còn việc dở | Hoàn thành hoặc hủy khi còn phiếu xuất phụ tùng chưa ghi sổ; hủy phiếu đã xuất phụ tùng hoặc đã gắn hóa đơn dịch vụ. | Hiện `detail`, dẫn tới phiếu xuất hoặc danh sách dịch vụ. |
| `MEP-MNT-PARTS-INVALID` | 422 | Phụ tùng không hợp lệ | Thiếu kho, kho gửi bán, mặt hàng không phải vật liệu hay công cụ, trùng dòng, sai tài khoản, giảm dưới số đã xuất; hoặc phiếu xuất không khớp danh sách. | Hiện `errors[]` ở từng ô. |
| `MEP-MNT-PARTS-EXCEEDED` | 409 | Xuất vượt danh sách phụ tùng | Trình hoặc duyệt phiếu xuất nhiều hơn số còn được xuất của phiếu bảo trì. | Nhắc người bảo trì sửa danh sách phụ tùng. |
| `MEP-MNT-SERVICE-INVALID` | 422 | Dịch vụ không hợp lệ | Gắn dòng hóa đơn không có, không phải hóa đơn dịch vụ, chưa ghi sổ; gỡ dòng đã gỡ. | Đánh dấu ô số hóa đơn. |
| `MEP-MNT-SERVICE-TAKEN` | 409 | Dịch vụ đã gắn vào phiếu khác | Gắn dòng hóa đơn đang gắn ở một phiếu bảo trì. | Hiện `detail` có mã phiếu đang giữ. |
| `MEP-MNT-DOWNTIME-INVALID` | 422 | Giờ dừng máy không hợp lệ | Giờ chưa tới, giờ kết thúc không sau giờ bắt đầu, giờ mất quá giờ đồng hồ, thiếu ghi chú khi lý do là khác. | Hiện `errors[]` tại ô tương ứng. |
| `MEP-MNT-DOWNTIME-OVERLAP` | 409 | Giờ dừng máy bị chồng | Thiết bị đã có lần dừng chồng giờ, hoặc còn một lần chưa kết thúc. | Hiện `detail` có giờ của lần kia. |
| `MEP-MNT-DOWNTIME-CANCELLED` | 409 | Lần dừng máy đã hủy | Sửa hoặc hủy lần dừng đã hủy. | Tải lại; ghi lần dừng mới nếu cần. |

## Quy tắc đặt mã cho module

- Dạng `MEP-<NHÓM>-<TÊN>`, khớp `^MEP-[A-Z]{2,4}-[A-Z0-9]+(-[A-Z0-9]+)*$`; toàn hệ thống không trùng mã.
- Nhóm `API` dành cho lỗi chung ở trên. Module nghiệp vụ dùng nhóm theo **schema** của mình (`SAL`, `PUR`, `INV`, `ACC`, `PLT`, `MD`, `MFG`, `HR`…), ví dụ `MEP-SAL-CREDIT-LIMIT-EXCEEDED`.
- Mỗi module khai mã lỗi bằng một `enum` cài đặt `vn.mep.platform.kernel.ErrorCode`, đặt trong `internal` của module đó: chỉ module đó ném lỗi này, module khác không phụ thuộc kiểu Java của nó. Hợp đồng công khai là **chuỗi mã** ở file này (và ở `openapi.json`), không phải kiểu Java: giao diện và module khác so khớp chuỗi.
- **Thêm dòng vào bảng của file này cùng lúc với enum của module** (một mục riêng cho nhóm, cùng cột như bảng trên). Mã đã công bố không đổi tên và không đổi nghĩa; hết dùng thì giữ lại và ghi "không còn dùng".
- `title` là tiêu đề chung của loại lỗi; câu cụ thể cho người dùng (có tên đơn hàng, số tiền…) ở `detail` của `BusinessException`.
- Dùng mã chung (`MEP-API-NOT-FOUND`, `MEP-API-CONFLICT`…) khi không có quy tắc nghiệp vụ riêng; chỉ đặt mã riêng khi giao diện cần xử lý khác đi.
- Lỗi nghiệp vụ luôn ném `BusinessException` với mã của module. **`@ResponseStatus` trên một ngoại lệ tự viết bị bỏ qua**: ngoại lệ đó ra 500 `MEP-API-INTERNAL`, không phải status ghi ở annotation. Lõi chỉ ánh xạ `BusinessException`, ngoại lệ chuẩn của Spring MVC, Spring Data và Hibernate, và `ResponseStatusException` (thành `MEP-API-REQUEST-REJECTED` khi là 4xx chưa có mã riêng).
