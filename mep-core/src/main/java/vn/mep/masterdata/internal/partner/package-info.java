/**
 * Khách hàng {@code md.customer} và nhà cung cấp {@code md.supplier} (ADR 0028), {@code /api/customers} và {@code /api/suppliers}.
 * Hai bảng riêng (ADR 0008) dùng chung vòng đời {@code DRAFT → ACTIVE ⇄ INACTIVE} ở {@link vn.mep.masterdata.internal.partner.Partner}.
 * <p>
 * Nội bộ module <b>Dữ liệu chủ</b>; module khác không truy cập gói này.
 */
@NullMarked
package vn.mep.masterdata.internal.partner;

import org.jspecify.annotations.NullMarked;
