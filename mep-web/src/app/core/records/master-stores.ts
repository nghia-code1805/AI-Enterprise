import type { ListUrlConfig } from '../state';
import { throwError } from 'rxjs';
import { MasterFilter, readMasterFilter } from '@shared/records';

/** Bộ lọc chung và các cột sắp được của danh mục có mã và tên. */
export const MASTER_LIST_URL: ListUrlConfig<MasterFilter> = {
  filterKeys: ['q', 'status'],
  sorts: ['code', 'name', 'createdAt'],
  readFilter: readMasterFilter,
};

/** Danh mục này không có bước duyệt nên không có chuyển trạng thái: ngừng dùng là một lần sửa. */
export const noTransition = () => throwError(() => new Error('Danh mục này không có bước chuyển trạng thái.'));
