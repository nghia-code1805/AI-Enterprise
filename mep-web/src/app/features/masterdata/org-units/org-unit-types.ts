import type { OrgUnitType } from '@api/generated';

export const ORG_UNIT_TYPE: Readonly<Record<OrgUnitType, string>> = {
  LEGAL_ENTITY: 'Pháp nhân',
  BRANCH: 'Chi nhánh',
  FACTORY: 'Nhà máy',
  WORKSHOP: 'Phân xưởng',
  DEPARTMENT: 'Phòng ban',
  COST_CENTER: 'Trung tâm chi phí',
};

const ABOVE_DEPARTMENT: readonly OrgUnitType[] = ['LEGAL_ENTITY', 'BRANCH', 'FACTORY', 'WORKSHOP', 'DEPARTMENT'];

/** Loại cấp trên được phép, như `OrgUnitType.allowedParents()` của lõi (lõi vẫn là nơi từ chối cuối cùng). */
export const ALLOWED_PARENTS: Readonly<Record<OrgUnitType, readonly OrgUnitType[]>> = {
  LEGAL_ENTITY: [],
  BRANCH: ['LEGAL_ENTITY'],
  FACTORY: ['LEGAL_ENTITY', 'BRANCH'],
  WORKSHOP: ['FACTORY'],
  DEPARTMENT: ABOVE_DEPARTMENT,
  COST_CENTER: ABOVE_DEPARTMENT,
};

/** Các loại đặt được ngay dưới một đơn vị loại `parent`; `null` là gốc của cây. */
export function childTypes(parent: OrgUnitType | null): OrgUnitType[] {
  return (Object.keys(ORG_UNIT_TYPE) as OrgUnitType[]).filter((type) =>
    parent === null ? ALLOWED_PARENTS[type].length === 0 : ALLOWED_PARENTS[type].includes(parent),
  );
}

/** Có địa chỉ, điện thoại riêng để in trên sổ và hóa đơn. */
export const hasContact = (type: OrgUnitType | null): boolean => type === 'LEGAL_ENTITY' || type === 'BRANCH';
