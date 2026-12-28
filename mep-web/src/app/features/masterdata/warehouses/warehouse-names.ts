import type { LocationType, WarehouseType } from '@api/generated';

export const WAREHOUSE_TYPE: Readonly<Record<WarehouseType, string>> = {
  STANDARD: 'Kho thường',
  CONSIGNMENT: 'Kho gửi bán',
  WORK_IN_PROGRESS: 'Kho dở dang',
  DEFECTIVE: 'Kho hàng lỗi',
};

export const LOCATION_TYPE: Readonly<Record<LocationType, string>> = { ZONE: 'Khu', RACK: 'Kệ', BIN: 'Ô' };

/** Loại vị trí cha được phép, như `LocationType.allowedParents()` của lõi. */
export const LOCATION_PARENTS: Readonly<Record<LocationType, readonly LocationType[]>> = {
  ZONE: [],
  RACK: ['ZONE'],
  BIN: ['ZONE', 'RACK'],
};

/** Các loại đặt được ngay dưới một vị trí loại `parent`; `null` là gốc của kho. */
export function childLocationTypes(parent: LocationType | null): LocationType[] {
  return (Object.keys(LOCATION_TYPE) as LocationType[]).filter((type) =>
    parent === null ? LOCATION_PARENTS[type].length === 0 : LOCATION_PARENTS[type].includes(parent),
  );
}
