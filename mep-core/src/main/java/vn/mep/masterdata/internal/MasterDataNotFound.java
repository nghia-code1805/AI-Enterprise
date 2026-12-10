package vn.mep.masterdata.internal;

import java.util.UUID;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;

/** Dựng lỗi 404 chung của dữ liệu chủ, để thông điệp thống nhất giữa các service. */
public final class MasterDataNotFound {

    private MasterDataNotFound() {}

    public static BusinessException of(String what, UUID id) {
        return new BusinessException(CommonErrorCode.NOT_FOUND, "Không tìm thấy " + what + " " + id);
    }
}
