package vn.mep.masterdata.internal.org;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.masterdata.internal.MasterDataErrorCode;
import vn.mep.masterdata.internal.MasterDataLocks;
import vn.mep.masterdata.internal.MasterDataNotFound;
import vn.mep.masterdata.internal.MasterStatus;
import vn.mep.platform.PlatformApi;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.ETags;
import vn.mep.platform.kernel.FieldViolation;
import vn.mep.platform.kernel.TextSearch;

/**
 * Cơ cấu tổ chức (mục 3, ADR 0028): tạo, sửa, chuyển cha, ngừng dùng. Quyền kiểm ở đây
 * ({@code masterdata.org-unit:*}). Mọi thay đổi cấu trúc cây lấy khóa advisory theo tenant để hai người chuyển cha đồng thời
 * không khép vòng cây và hai người tạo cùng mã gặp {@code MEP-MD-CODE-TAKEN} chứ không phải lỗi toàn vẹn.
 */
@Service
public class OrgUnitService {

    private static final String LOCK = "md.org_unit";

    private static final String TOPIC = "md.org_unit";

    private final OrgUnitRepository orgUnits;
    private final MasterDataLocks locks;
    private final JdbcClient jdbc;
    private final PlatformApi platform;

    OrgUnitService(OrgUnitRepository orgUnits, MasterDataLocks locks, JdbcClient jdbc, PlatformApi platform) {
        this.orgUnits = orgUnits;
        this.locks = locks;
        this.jdbc = jdbc;
        this.platform = platform;
    }

    @PreAuthorize("hasAuthority('masterdata.org-unit:read')")
    @Transactional(readOnly = true)
    public Page<OrgUnit> page(@Nullable String q, @Nullable MasterStatus status, Pageable pageable) {
        return TextSearch.of(q).page(orgUnits, TextSearch.equal("status", status), pageable);
    }

    @PreAuthorize("hasAuthority('masterdata.org-unit:read')")
    @Transactional(readOnly = true)
    public OrgUnit get(UUID id) {
        return orgUnits.findById(id).orElseThrow(() -> MasterDataNotFound.of("đơn vị tổ chức", id));
    }

    @PreAuthorize("hasAuthority('masterdata.org-unit:create')")
    @Transactional
    public OrgUnit create(
            String code,
            String name,
            OrgUnitType type,
            @Nullable UUID parentId,
            @Nullable String taxCode,
            @Nullable String address,
            @Nullable String phone) {
        locks.lock(LOCK);
        requireTaxCodeOnlyForLegalEntity(type, taxCode);
        requireContactFits(type, address, phone);
        if (orgUnits.existsByCodeIgnoreCase(code)) {
            throw codeTaken(code);
        }
        requireParentFits(type, parentId);
        OrgUnit saved = orgUnits.saveAndFlush(new OrgUnit(code, name, type, parentId, taxCode, address, phone));
        platform.notifyChange(TOPIC, saved.requireId());
        return saved;
    }

    /** Sửa tên, cha, mã số thuế, địa chỉ, điện thoại, trạng thái nếu bản ghi vẫn ở phiên bản {@code expectedVersion} (ADR 0014). */
    @PreAuthorize("hasAuthority('masterdata.org-unit:update')")
    @Transactional
    public OrgUnit update(
            UUID id,
            long expectedVersion,
            String name,
            @Nullable UUID parentId,
            @Nullable String taxCode,
            @Nullable String address,
            @Nullable String phone,
            MasterStatus status) {
        locks.lock(LOCK);
        OrgUnit unit = orgUnits.findForUpdate(id).orElseThrow(() -> MasterDataNotFound.of("đơn vị tổ chức", id));
        ETags.requireVersion(unit, expectedVersion);
        requireTaxCodeOnlyForLegalEntity(unit.getUnitType(), taxCode);
        requireContactFits(unit.getUnitType(), address, phone);
        if (!java.util.Objects.equals(unit.getParentId(), parentId)) {
            requireParentFits(unit.getUnitType(), parentId);
            requireNoCycle(id, parentId);
        }
        if (status == MasterStatus.INACTIVE && unit.getStatus() == MasterStatus.ACTIVE) {
            requireNothingActiveBelow(id, unit.getName());
        }
        if (status == MasterStatus.ACTIVE && unit.getStatus() == MasterStatus.INACTIVE && parentId != null) {
            requireActive(parentId);
        }
        unit.update(name, parentId, taxCode, address, phone, status);
        OrgUnit saved = orgUnits.saveAndFlush(unit);
        platform.notifyChange(TOPIC, saved.requireId());
        return saved;
    }

    // ---------------------------------------------------------------- quy tắc

    private void requireParentFits(OrgUnitType type, @Nullable UUID parentId) {
        if (type == OrgUnitType.LEGAL_ENTITY) {
            if (parentId != null) {
                throw parentInvalid("Pháp nhân là gốc của cây tổ chức, không có đơn vị cha");
            }
            return;
        }
        if (parentId == null) {
            throw parentInvalid("Đơn vị loại " + type + " phải thuộc một đơn vị cha");
        }
        OrgUnit parent = active(parentId);
        if (!type.allowedParents().contains(parent.getUnitType())) {
            throw parentInvalid("Đơn vị loại " + type + " không đặt được dưới đơn vị loại " + parent.getUnitType());
        }
    }

    /** Đi từ cha mới lên gốc; gặp chính {@code id} nghĩa là cha mới là con cháu của nó. */
    private void requireNoCycle(UUID id, @Nullable UUID newParentId) {
        Set<UUID> visited = new HashSet<>();
        UUID cursor = newParentId;
        while (cursor != null) {
            if (cursor.equals(id) || !visited.add(cursor)) {
                throw new BusinessException(
                        MasterDataErrorCode.HIERARCHY_CYCLE,
                        "Không chuyển đơn vị xuống dưới chính nó hoặc dưới đơn vị con của nó");
            }
            Optional<OrgUnit> next = orgUnits.findById(cursor);
            cursor = next.map(OrgUnit::getParentId).orElse(null);
        }
    }

    private void requireNothingActiveBelow(UUID id, String name) {
        if (orgUnits.existsByParentIdAndStatus(id, MasterStatus.ACTIVE)) {
            throw new BusinessException(
                    MasterDataErrorCode.HAS_ACTIVE_CHILDREN,
                    "Đơn vị \"" + name + "\" còn đơn vị con đang dùng; ngừng dùng các đơn vị con trước");
        }
        Long warehouses = jdbc.sql("select count(*) from md.warehouse where org_unit_id = :id and status = 'ACTIVE'")
                .param("id", id)
                .query(Long.class)
                .single();
        if (warehouses > 0) {
            throw new BusinessException(
                    MasterDataErrorCode.IN_USE, "Đơn vị \"" + name + "\" còn kho đang dùng; ngừng dùng các kho trước");
        }
    }

    private OrgUnit active(UUID id) {
        OrgUnit unit = orgUnits.findById(id).orElseThrow(() -> referenceInactive());
        if (unit.getStatus() != MasterStatus.ACTIVE) {
            throw referenceInactive();
        }
        return unit;
    }

    private void requireActive(UUID id) {
        active(id);
    }

    private static void requireTaxCodeOnlyForLegalEntity(OrgUnitType type, @Nullable String taxCode) {
        if (taxCode != null && type != OrgUnitType.LEGAL_ENTITY) {
            List<FieldViolation> problems = new ArrayList<>();
            problems.add(new FieldViolation("taxCode", "Chỉ pháp nhân mới có mã số thuế."));
            throw new BusinessException(CommonErrorCode.VALIDATION, "Đơn vị tổ chức không hợp lệ.", problems);
        }
    }

    private static void requireContactFits(OrgUnitType type, @Nullable String address, @Nullable String phone) {
        if (type.hasContact()) {
            return;
        }
        List<FieldViolation> problems = new ArrayList<>();
        if (address != null) {
            problems.add(new FieldViolation("address", "Chỉ pháp nhân và chi nhánh mới khai địa chỉ."));
        }
        if (phone != null) {
            problems.add(new FieldViolation("phone", "Chỉ pháp nhân và chi nhánh mới khai điện thoại."));
        }
        if (!problems.isEmpty()) {
            throw new BusinessException(CommonErrorCode.VALIDATION, "Đơn vị tổ chức không hợp lệ.", problems);
        }
    }

    private static BusinessException parentInvalid(String detail) {
        return new BusinessException(MasterDataErrorCode.PARENT_INVALID, detail);
    }

    private static BusinessException referenceInactive() {
        return new BusinessException(
                MasterDataErrorCode.REFERENCE_INACTIVE, "Đơn vị cha đã ngừng dùng hoặc không có trong doanh nghiệp");
    }

    private static BusinessException codeTaken(String code) {
        return new BusinessException(MasterDataErrorCode.CODE_TAKEN, "Mã đơn vị \"" + code + "\" đã được dùng");
    }
}
