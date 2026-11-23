package vn.mep.contracts.security;

import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Một quyền được cấp cho người dùng, kèm phạm vi của lần cấp đó (mục 10.1).
 *
 * @param permission mã quyền dạng {@code <module>.<chức năng>:<hành động>}, ví dụ {@code sales.order:approve}
 * @param orgUnitId  đơn vị tổ chức mà quyền có hiệu lực; {@code null} là toàn tenant
 */
public record GrantResponse(String permission, @Nullable UUID orgUnitId) {}
