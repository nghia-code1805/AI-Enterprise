package vn.mep.masterdata;

import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** Pháp nhân của cây tổ chức: tên và mã số thuế (trống khi chưa khai ở đơn vị). */
public record LegalEntityInfo(
        UUID orgUnitId, String name, @Nullable String taxCode) {}
