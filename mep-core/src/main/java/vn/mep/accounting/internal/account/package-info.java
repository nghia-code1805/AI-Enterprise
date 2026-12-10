/**
 * Hệ thống tài khoản kế toán: danh mục TT99 {@code acc.system_account} (chỉ đọc) và tài khoản chi tiết của tenant
 * {@code acc.account} (ADR 0029), {@code /api/system-accounts} và {@code /api/accounts}.
 * <p>
 * Nội bộ module <b>Kế toán</b>; module khác không truy cập gói này.
 */
@NullMarked
package vn.mep.accounting.internal.account;

import org.jspecify.annotations.NullMarked;
