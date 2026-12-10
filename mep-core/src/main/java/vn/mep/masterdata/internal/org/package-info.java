/**
 * Cơ cấu tổ chức {@code md.org_unit} (ADR 0028): cây pháp nhân – chi nhánh – nhà máy – phân xưởng – phòng ban – trung tâm chi
 * phí, {@code /api/org-units}, và việc cài {@code OrgUnitDirectory} cho {@code platform}.
 * <p>
 * Nội bộ module <b>Dữ liệu chủ</b>; module khác không truy cập gói này.
 */
@NullMarked
package vn.mep.masterdata.internal.org;

import org.jspecify.annotations.NullMarked;
