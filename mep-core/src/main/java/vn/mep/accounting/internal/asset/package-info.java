/**
 * Tài sản cố định và khấu hao (ADR 0038): thẻ TSCĐ {@code acc.fixed_asset}, chứng từ ghi tăng {@code ASSET_ACQUISITION}
 * (FA-ACQ) và chứng từ chạy khấu hao {@code DEPRECIATION_RUN} (ACC-DEP). Cả hai chứng từ theo khung của {@code platform}, duyệt đủ
 * cấp thì cùng transaction ghi sổ qua {@code GeneralLedger}; khấu hao đường thẳng theo tháng.
 */
@NullMarked
package vn.mep.accounting.internal.asset;

import org.jspecify.annotations.NullMarked;
