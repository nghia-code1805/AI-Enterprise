import type { MepRelatedDocument } from '@ui';

/** Lõi đòi khoảng ngày ở mọi danh sách chứng từ; tìm theo một chứng từ cụ thể thì ngày nào cũng lấy. */
export const ANY_DATE = { from: '2000-01-01', to: '2999-12-31' };
export const FIRST_PAGE = { page: 0, size: 200 };

/** Các chứng từ liên quan theo id, bỏ id trùng. */
export const relatedDocuments = (type: string, ids: readonly string[], canOpen: boolean): MepRelatedDocument[] =>
  [...new Set(ids)].map((id) => ({ type, id, canOpen }));
