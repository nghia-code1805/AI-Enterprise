package vn.mep.platform.internal.iam;

import java.util.List;

/**
 * Mười một vai trò mẫu của mục 10.2, dùng làm dữ liệu khởi tạo cho tenant mới ({@link DefaultRoleProvisioner}); doanh nghiệp
 * tự sửa sau đó. {@code permissions} là các quyền mà vai trò <b>được làm</b>; quyền thuộc chức năng chưa làm (kho, mua hàng,
 * sản xuất, lương, quỹ…) chưa có trong danh mục nên chưa liệt kê: module cài đặt chức năng thêm quyền vào danh mục cùng
 * migration và vào bảng này. Vai trò chưa có quyền nào vẫn được tạo để doanh nghiệp thấy đủ bộ vai trò của mục 10.2.
 * <p>
 * Cột "Không được làm" của mục 10.2 được giữ bằng cách <b>không</b> liệt kê quyền tương ứng ở đây (ví dụ Quản trị doanh
 * nghiệp không có {@code *:approve} của chứng từ nghiệp vụ) và bằng cảnh báo tách nhiệm lúc giao vai trò ({@link DutyPairs}).
 */
public final class DefaultRoleTemplates {

    private DefaultRoleTemplates() {}

    /** Một vai trò mẫu. */
    public record Template(String name, String description, List<String> permissions) {}

    /** Tên vai trò Quản trị doanh nghiệp: người đầu tiên của tenant mới được giao vai trò này lúc khởi tạo (ADR 0021). */
    public static final String ENTERPRISE_ADMIN = "Quản trị doanh nghiệp";

    /** Tên vai trò Giám đốc: người xác nhận ngoại lệ tách nhiệm. */
    public static final String DIRECTOR = "Giám đốc";

    /** Mười một vai trò mẫu theo thứ tự của mục 10.2. */
    public static final List<Template> ALL = List.of(
            new Template(
                    ENTERPRISE_ADMIN,
                    "Tạo người dùng, giao vai trò, cấu hình luồng duyệt; không duyệt chứng từ nghiệp vụ",
                    List.of(
                            "platform.user:read",
                            "platform.user:create",
                            "platform.user:update",
                            "platform.account-request:read",
                            "platform.account-request:create",
                            "platform.import-batch:read",
                            "platform.import-batch:create",
                            "platform.import-batch:post",
                            "platform.import-batch:cancel",
                            "platform.role:read",
                            "platform.role:create",
                            "platform.role:update",
                            "platform.role:cancel",
                            "platform.user-role:read",
                            "platform.user-role:create",
                            "platform.user-role:cancel",
                            "platform.approval-flow:read",
                            "platform.approval-flow:create",
                            "platform.approval-flow:update",
                            "platform.tenant-setting:read",
                            "platform.tenant-setting:update",
                            "masterdata.org-unit:read",
                            "masterdata.org-unit:create",
                            "masterdata.org-unit:update",
                            "masterdata.uom:read",
                            "masterdata.uom:create",
                            "masterdata.uom:update",
                            "masterdata.warehouse:read",
                            "masterdata.warehouse:create",
                            "masterdata.warehouse:update",
                            "masterdata.location:read",
                            "masterdata.location:create",
                            "masterdata.location:update",
                            "masterdata.item:read",
                            "masterdata.item:create",
                            "masterdata.item:update",
                            "masterdata.uom-conversion:read",
                            "masterdata.uom-conversion:create",
                            "masterdata.uom-conversion:update",
                            "accounting.account:read")),
            new Template(
                    "Nhân viên bán hàng",
                    "Báo giá, đơn bán; không xem giá vốn, không duyệt đơn vượt hạn mức",
                    List.of(
                            "sales.quote:create",
                            "sales.order:read",
                            "sales.order:create",
                            "masterdata.customer:read",
                            "masterdata.customer:create",
                            "masterdata.customer:update",
                            "masterdata.customer:cancel",
                            "masterdata.org-unit:read",
                            "masterdata.uom:read",
                            "masterdata.item:read",
                            "masterdata.uom-conversion:read")),
            new Template(
                    "Trưởng phòng kinh doanh",
                    "Duyệt đơn bán, chiết khấu trong hạn mức; không sửa hóa đơn đã phát hành",
                    List.of(
                            "sales.order:read",
                            "sales.order:approve",
                            "masterdata.customer:read",
                            "masterdata.customer:approve",
                            "masterdata.customer:cancel",
                            "masterdata.customer-credit-limit:update")),
            new Template(
                    "Nhân viên mua hàng",
                    "Đề nghị mua, đơn mua; không xác nhận nhập kho, không duyệt thanh toán",
                    List.of(
                            "purchasing.price:read",
                            "masterdata.supplier:read",
                            "masterdata.supplier:create",
                            "masterdata.supplier:update",
                            "masterdata.supplier:cancel",
                            "masterdata.org-unit:read",
                            "masterdata.uom:read",
                            "masterdata.warehouse:read",
                            "masterdata.item:read",
                            "masterdata.uom-conversion:read")),
            new Template(
                    "Thủ kho",
                    "Phiếu nhập, xuất, chuyển, kiểm kê ở kho được giao; không sửa đơn giá, không sửa tồn không qua phiếu",
                    List.of(
                            "masterdata.org-unit:read",
                            "masterdata.uom:read",
                            "masterdata.warehouse:read",
                            "masterdata.location:read",
                            "masterdata.location:create",
                            "masterdata.location:update",
                            "masterdata.item:read",
                            "masterdata.uom-conversion:read")),
            new Template(
                    "Quản đốc, kế hoạch",
                    "Lệnh sản xuất, báo công đoạn, yêu cầu cấp nguyên vật liệu; không xuất kho trực tiếp",
                    List.of(
                            "masterdata.item:read",
                            "masterdata.uom-conversion:read",
                            "masterdata.org-unit:read",
                            "masterdata.uom:read",
                            "masterdata.warehouse:read",
                            "masterdata.location:read")),
            new Template("Nhân sự", "Hồ sơ, chấm công, tính lương; không duyệt chi lương", List.of("hr.salary:read")),
            new Template(
                    "Kế toán viên",
                    "Phiếu kế toán, đối chiếu, xử lý sự kiện hạch toán lỗi; không khóa hoặc mở kỳ",
                    List.of(
                            "accounting.account:read",
                            "accounting.account:create",
                            "masterdata.item:read",
                            "masterdata.uom-conversion:read",
                            "accounting.journal:read",
                            "accounting.journal:create",
                            "accounting.period:read",
                            "accounting.posting-rule:read",
                            "accounting.posting-event:read",
                            "accounting.posting-event:post",
                            "accounting.open-item:read",
                            "accounting.open-item:update",
                            "accounting.netting:read",
                            "accounting.netting:create",
                            "finance.cash-account:read",
                            "finance.cash-account:create",
                            "finance.cash-account:update",
                            "finance.receipt:read",
                            "finance.receipt:create",
                            "masterdata.customer:read",
                            "masterdata.supplier:read",
                            "masterdata.customer-supplier-link:read",
                            "masterdata.customer-supplier-link:create",
                            "masterdata.customer-supplier-link:cancel",
                            "masterdata.org-unit:read",
                            "masterdata.uom:read",
                            "masterdata.warehouse:read")),
            new Template(
                    "Kế toán trưởng",
                    "Duyệt bút toán thủ công, khóa và mở kỳ, ký báo cáo tài chính; không tự lập rồi tự duyệt cùng một chứng từ",
                    List.of(
                            "accounting.account:read",
                            "accounting.account:create",
                            "accounting.account:update",
                            "masterdata.item:read",
                            "masterdata.uom-conversion:read",
                            "accounting.journal:read",
                            "accounting.journal:approve",
                            "accounting.period:read",
                            "accounting.period:create",
                            "accounting.period:approve",
                            "accounting.period:reopen",
                            "accounting.posting-rule:read",
                            "accounting.posting-rule:create",
                            "accounting.posting-rule:update",
                            "accounting.posting-event:read",
                            "accounting.posting-event:post",
                            "accounting.posting-event:cancel",
                            "accounting.open-item:read",
                            "accounting.open-item:update",
                            "accounting.open-item:cancel",
                            "accounting.netting:read",
                            "accounting.netting:approve",
                            "finance.cash-account:read",
                            "finance.receipt:read",
                            "finance.receipt:approve",
                            "masterdata.customer:read",
                            "masterdata.customer:approve",
                            "masterdata.customer:cancel",
                            "masterdata.customer-credit-limit:update",
                            "masterdata.supplier:read",
                            "masterdata.supplier:approve",
                            "masterdata.supplier:cancel",
                            "masterdata.customer-supplier-link:read",
                            "masterdata.customer-supplier-link:approve",
                            "masterdata.customer-supplier-link:update",
                            "masterdata.customer-supplier-link:cancel",
                            "masterdata.org-unit:read",
                            "masterdata.uom:read",
                            "masterdata.warehouse:read")),
            new Template(
                    "Thủ quỹ",
                    "Phiếu thu, phiếu chi tiền mặt đã duyệt; không lập đề nghị thanh toán",
                    List.of("finance.cash-account:read", "finance.receipt:read", "finance.receipt:create")),
            new Template(
                    DIRECTOR,
                    "Duyệt ở hạn mức cao nhất, xem toàn bộ báo cáo, xác nhận ngoại lệ tách nhiệm",
                    List.of(
                            "platform.user-role:approve",
                            "platform.separation-exception:read",
                            "platform.separation-exception:approve",
                            "platform.approval-flow:read",
                            "sales.order:read",
                            "sales.order:approve",
                            "accounting.account:read",
                            "accounting.journal:read",
                            "accounting.period:read",
                            "hr.salary:read",
                            "inventory.cost:read",
                            "purchasing.price:read",
                            "platform.legal-param:read",
                            "masterdata.customer:read",
                            "masterdata.customer:approve",
                            "masterdata.customer:cancel",
                            "masterdata.customer-credit-limit:update",
                            "masterdata.supplier:read",
                            "masterdata.supplier:approve",
                            "masterdata.supplier:cancel",
                            "masterdata.org-unit:read",
                            "masterdata.uom:read",
                            "masterdata.warehouse:read",
                            "masterdata.location:read")));
}
