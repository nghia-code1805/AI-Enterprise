import type { AccountView, SystemAccountView } from '@api/generated';
import type { TreeItem } from '@shared/tree';

/** Một tài khoản trên cây: của danh mục Thông tư 99 (`detail` là `null`), hoặc tài khoản chi tiết doanh nghiệp tự mở. */
export interface AccountNode extends TreeItem {
  code: string;
  name: string;
  detail: AccountView | null;
  /** Tài khoản của danh mục còn cấp dưới do luật quy định thì không mở tài khoản chi tiết ngay dưới nó được. */
  opensDetail: boolean;
}

const catalogId = (code: string): string => `tt99:${code}`;

export function accountNodes(catalog: readonly SystemAccountView[], details: readonly AccountView[]): AccountNode[] {
  return [
    ...catalog.map(({ code, name, leaf, parentCode }) => ({
      id: catalogId(code),
      parentId: parentCode === null ? null : catalogId(parentCode),
      code,
      name,
      detail: null,
      opensDetail: leaf,
    })),
    ...details.map((detail) => ({
      id: detail.id,
      parentId: detail.parentId ?? catalogId(detail.catalogCode),
      code: detail.code,
      name: detail.name,
      detail,
      opensDetail: detail.status === 'ACTIVE',
    })),
  ];
}
