package vn.mep.platform.internal.approval;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.platform.internal.iam.DefaultRoleTemplates;
import vn.mep.platform.internal.iam.Role;
import vn.mep.platform.internal.iam.RoleRepository;

/**
 * Luồng duyệt mẫu cho tenant mới (thiết kế GĐ 2 mục 6.3 và 17): đơn bán một cấp Trưởng phòng kinh doanh, đơn bán ngoại lệ (vượt
 * hạn mức công nợ hoặc chiết khấu) hai cấp Trưởng phòng kinh doanh rồi Giám đốc, báo giá một cấp Trưởng phòng kinh doanh, kiểm kê kho hai
 * cấp Kế toán trưởng rồi Giám đốc (mục 10.4), bảng lương hai cấp Trưởng phòng nhân sự rồi Giám đốc. Đơn
 * bán ngoại lệ bắt buộc có luồng cấu hình ({@code requiresConfiguredFlow}), nên tenant không có luồng này thì không trình được
 * đơn vượt hạn mức.
 * <p>
 * Chạy lúc khởi tạo tenant, sau vai trò mẫu ({@code TenantProvisioner}); không {@code @PreAuthorize} vì không có người dùng.
 * Loại chứng từ đã có ít nhất một luồng thì bỏ qua (doanh nghiệp đã tự cấu hình); vai trò mẫu đã bị đổi tên thì bỏ qua luồng
 * cần vai trò đó. Tenant khởi tạo trước lát 3 của GĐ 2 phải tạo luồng tay ở {@code /api/approval-flows}.
 */
@Component
public class DefaultApprovalFlows {

    /** Loại chứng từ của đơn bán (khai ở {@code sales}; {@code platform} không phụ thuộc module nghiệp vụ nên chép chuỗi). */
    static final String SALES_ORDER = "SALES_ORDER";

    /** Loại luồng của đơn bán ngoại lệ. */
    static final String SALES_ORDER_EXCEPTION = "SALES_ORDER_EXCEPTION";

    /** Loại chứng từ của báo giá. */
    static final String QUOTATION = "QUOTATION";

    /** Loại chứng từ của biên bản kiểm kê (khai ở {@code inventory}); bắt buộc có luồng. */
    static final String STOCK_COUNT = "STOCK_COUNT";

    /** Loại luồng của phiếu xuất nguyên vật liệu vượt định mức (khai ở {@code inventory}); bắt buộc có luồng. */
    static final String STOCK_ISSUE_OVER_NORM = "STOCK_ISSUE_OVER_NORM";

    /** Loại chứng từ của bảng lương (khai ở {@code hr}); bắt buộc có luồng. */
    static final String PAYROLL = "PAYROLL";

    /** Một luồng mẫu: loại, tên, tên các vai trò theo thứ tự cấp. */
    record Template(String docType, String name, List<String> roleNames) {}

    static final List<Template> ALL = List.of(
            new Template(SALES_ORDER, "Đơn bán", List.of(DefaultRoleTemplates.SALES_MANAGER)),
            new Template(
                    SALES_ORDER_EXCEPTION,
                    "Đơn bán vượt hạn mức hoặc chiết khấu",
                    List.of(DefaultRoleTemplates.SALES_MANAGER, DefaultRoleTemplates.DIRECTOR)),
            new Template(QUOTATION, "Báo giá", List.of(DefaultRoleTemplates.SALES_MANAGER)),
            new Template(
                    STOCK_COUNT,
                    "Kiểm kê kho",
                    List.of(DefaultRoleTemplates.CHIEF_ACCOUNTANT, DefaultRoleTemplates.DIRECTOR)),
            new Template(
                    STOCK_ISSUE_OVER_NORM,
                    "Xuất nguyên vật liệu vượt định mức",
                    List.of(DefaultRoleTemplates.DIRECTOR, DefaultRoleTemplates.STOREKEEPER)),
            new Template(
                    PAYROLL, "Bảng lương", List.of(DefaultRoleTemplates.HR_MANAGER, DefaultRoleTemplates.DIRECTOR)));

    private final ApprovalFlowRepository flows;
    private final ApprovalFlowLevelRepository levels;
    private final RoleRepository roles;

    DefaultApprovalFlows(ApprovalFlowRepository flows, ApprovalFlowLevelRepository levels, RoleRepository roles) {
        this.flows = flows;
        this.levels = levels;
        this.roles = roles;
    }

    /**
     * Tạo các luồng mẫu chưa có trong tenant hiện tại.
     *
     * @return số luồng đã tạo mới
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public int provision() {
        int created = 0;
        for (Template template : ALL) {
            if (flows.existsByDocType(template.docType())) {
                continue;
            }
            List<UUID> roleIds = new ArrayList<>();
            for (String roleName : template.roleNames()) {
                Optional<Role> role = roles.findByName(roleName);
                role.ifPresent(found -> roleIds.add(found.requireId()));
            }
            if (roleIds.size() != template.roleNames().size()) {
                continue;
            }
            ApprovalFlow flow =
                    flows.saveAndFlush(new ApprovalFlow(template.docType(), template.name(), null, null, 0, true));
            for (int i = 0; i < roleIds.size(); i++) {
                levels.save(new ApprovalFlowLevel(flow.requireId(), i + 1, roleIds.get(i)));
            }
            created++;
        }
        levels.flush();
        return created;
    }
}
