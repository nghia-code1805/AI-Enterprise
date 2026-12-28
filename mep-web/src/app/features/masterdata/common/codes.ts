/** `10 chữ số` hoặc `10 chữ số - 3 chữ số`, như `PartnerFields.TAX_CODE_PATTERN` của lõi. */
export const TAX_CODE_PATTERN = /^\s*\d{10}(-\d{3})?\s*$/;
export const TAX_CODE_HINT = '10 chữ số, hoặc 10 chữ số, gạch ngang, 3 chữ số. Trống là không có mã số thuế.';
/** Mã của kho, vị trí, đơn vị tổ chức, đối tác. */
export const CODE_PATTERN = /^[A-Za-z0-9][A-Za-z0-9._-]*$/;
/** Mã của mặt hàng và đơn vị tính: thêm dấu gạch chéo. */
export const CODE_WITH_SLASH_PATTERN = /^[A-Za-z0-9][A-Za-z0-9._/-]*$/;
export const CODE_HINT = 'Chữ không dấu, số, dấu chấm, gạch. Không đổi được sau khi lưu.';
