import { numberAttribute } from '@angular/core';
import type { Params } from '@angular/router';
import { assertPageAndSize, ListQuery } from './paging';

/** Cách một danh sách nằm trên địa chỉ trang: `?q=co+khi&status=DRAFT&page=2&sort=name,desc`. */
export interface ListUrlConfig<F extends object> {
  /** Các trường của bộ lọc có trên địa chỉ trang; mỗi trường là một chuỗi. */
  filterKeys: readonly (keyof F & string)[];
  /**
   * Dựng bộ lọc từ các giá trị đọc được. Địa chỉ trang do người dùng gõ hoặc gửi cho nhau: giá trị lạ (trạng thái không có thật)
   * thì bỏ, không gửi sang lõi.
   */
  readFilter(values: Readonly<Partial<Record<keyof F & string, string>>>): F;
  /** Các thứ tự được nhận (tên thuộc tính của `@SortableBy`); thứ tự khác trên địa chỉ trang bị bỏ. */
  sorts?: readonly string[];
}

export interface ListDefaults {
  sort: string | null;
  size: number;
}

const PAGE_PATTERN = /^\d{1,6}$/;

function single(params: Params, name: string): string | null {
  const value: unknown = params[name];
  return typeof value === 'string' && value !== '' ? value : null;
}

function wholeNumber(text: string | null): number | null {
  return text !== null && PAGE_PATTERN.test(text) ? numberAttribute(text) : null;
}

/** Đọc truy vấn từ tham số của địa chỉ trang. Không bao giờ ném: phần nào sai thì lấy mặc định. */
export function readListQuery<F extends object>(
  params: Params,
  url: ListUrlConfig<F>,
  defaults: ListDefaults,
): ListQuery<F> {
  const values: Partial<Record<keyof F & string, string>> = {};
  for (const key of url.filterKeys) {
    const value = single(params, key);
    if (value !== null) {
      values[key] = value;
    }
  }
  const sort = single(params, 'sort');
  const [property, direction] = (sort ?? '').split(',');
  const sortAllowed =
    property !== undefined &&
    (url.sorts ?? []).includes(property) &&
    (direction === undefined || direction === 'asc' || direction === 'desc');
  // Trên địa chỉ, trang đếm từ 1 như số trang người dùng thấy ở cuối bảng.
  const page = (wholeNumber(single(params, 'page')) ?? 1) - 1;
  const size = wholeNumber(single(params, 'size')) ?? defaults.size;
  const query = { filter: url.readFilter(values), sort: sortAllowed ? sort : defaults.sort };
  try {
    assertPageAndSize(page, size);
    return { ...query, page, size };
  } catch {
    return { ...query, page: 0, size: defaults.size };
  }
}

/** Tham số để ghi lên địa chỉ trang; `null` là gỡ tham số. Giá trị bằng mặc định thì gỡ, cho địa chỉ ngắn. */
export function writeListQuery<F extends object>(
  query: ListQuery<F>,
  url: ListUrlConfig<F>,
  defaults: ListDefaults,
): Record<string, string | null> {
  const params: Record<string, string | null> = {};
  for (const key of url.filterKeys) {
    const value: unknown = query.filter[key];
    params[key] = typeof value === 'string' && value !== '' ? value : null;
  }
  params['page'] = query.page === 0 ? null : String(query.page + 1);
  params['size'] = query.size === defaults.size ? null : String(query.size);
  params['sort'] = query.sort === defaults.sort ? null : query.sort;
  return params;
}
