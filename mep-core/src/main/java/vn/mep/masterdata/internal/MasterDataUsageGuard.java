package vn.mep.masterdata.internal;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import vn.mep.masterdata.MasterDataKind;
import vn.mep.masterdata.MasterDataUsage;
import vn.mep.masterdata.MasterDataUsage.UsageCheck;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.ErrorCode;
import vn.mep.platform.kernel.FieldViolation;

/**
 * Hỏi mọi bean {@link MasterDataUsage} của module nghiệp vụ trước khi ngừng dùng dữ liệu chủ hay đổi nhóm hạch toán của mặt hàng
 * (GĐ 2, thiết kế mục 2.6 và 2.7). Người gọi đã khóa dòng dữ liệu chủ {@code FOR UPDATE} trong transaction đang chạy.
 */
@Component
public class MasterDataUsageGuard {

    private final ObjectProvider<MasterDataUsage> usages;

    MasterDataUsageGuard(ObjectProvider<MasterDataUsage> usages) {
        this.usages = usages;
    }

    /** Ngừng dùng bản ghi đang được dùng: {@code 409 MEP-MD-IN-USE}, mỗi lý do một dòng {@code errors[]}. */
    public void requireDeactivatable(MasterDataKind kind, UUID id, String label) {
        require(
                kind,
                id,
                UsageCheck.DEACTIVATE,
                MasterDataErrorCode.IN_USE,
                "status",
                "Không ngừng dùng được " + label + " vì còn đang được dùng.");
    }

    /**
     * Đổi nhóm hạch toán của mặt hàng đã có tồn hoặc đã có phiếu kho: {@code 409 MEP-MD-IN-USE} ở trường {@code accountingGroup}
     * (không dùng {@code MEP-MD-FIELD-LOCKED}, mã đó nghĩa là "khóa sau khi duyệt" của khách hàng, nhà cung cấp).
     */
    public void requireAccountingGroupChangeable(UUID itemId) {
        require(
                MasterDataKind.ITEM,
                itemId,
                UsageCheck.CHANGE_ACCOUNTING_GROUP,
                MasterDataErrorCode.IN_USE,
                "accountingGroup",
                "Không đổi được nhóm hạch toán vì mặt hàng đã có tồn kho hoặc đã có phiếu kho.");
    }

    private void require(MasterDataKind kind, UUID id, UsageCheck check, ErrorCode code, String field, String detail) {
        List<FieldViolation> reasons = new ArrayList<>();
        usages.orderedStream()
                .flatMap(usage -> usage.usages(kind, id, check).stream())
                .forEach(reason -> reasons.add(new FieldViolation(field, reason)));
        if (!reasons.isEmpty()) {
            throw new BusinessException(code, detail, reasons);
        }
    }
}
