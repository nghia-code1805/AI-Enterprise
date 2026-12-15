/**
 * Công nợ mở và khớp công nợ (ADR 0034): {@code acc.open_item} (mỗi dòng sổ cái 131/331 có đối tượng là một khoản mở, do
 * {@link vn.mep.accounting.internal.openitem.OpenItemBook#posted} ghi trong transaction ghi sổ), {@code acc.clearing} và
 * {@code acc.clearing_line} (lần khớp đích danh, khi đảo, bằng tay). Đọc và khớp tay qua {@code /api/open-items},
 * {@code /api/open-item-clearings}.
 */
@NullMarked
package vn.mep.accounting.internal.openitem;

import org.jspecify.annotations.NullMarked;
