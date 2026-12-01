/**
 * Kết quả phân trang offset của lõi. Bản chép tay của `vn.mep.platform.kernel.PageResult` (quyết định 8 của ADR 0018):
 * `openapi.json` chưa có endpoint danh sách nào nên chưa có kiểu sinh ra. Endpoint danh sách đầu tiên (GĐ 0) phải thêm
 * test khẳng định kiểu sinh ra gán được cho kiểu này.
 *
 * Các số ở đây là đếm dòng/trang (không phải tiền hay số lượng) nên là `number`; tiền và số lượng trong `items` vẫn
 * là chuỗi decimal như mọi nơi khác.
 */
export interface PageResult<T> {
  items: T[];
  /** Số trang (từ 0). */
  page: number;
  /** Kích thước trang đã yêu cầu (không phải số dòng thực có ở trang cuối). */
  size: number;
  /** Tổng số dòng thỏa điều kiện, trên mọi trang. */
  totalItems: number;
  totalPages: number;
}

/**
 * Truy vấn một danh sách offset: trang (từ 0), kích thước, thứ tự và bộ lọc của màn hình. Bản chép của `PageQuery`
 * phía lõi cộng phần `filter` do từng danh sách định nghĩa.
 */
export interface ListQuery<F extends object> {
  page: number;
  size: number;
  /** `<thuộc tính>,asc|desc` hoặc `null` (thứ tự mặc định của lõi: chỉ `id`). Lõi luôn nối thêm `id asc`. */
  sort: string | null;
  filter: F;
}

/** Số dòng mỗi trang khi giao diện không chọn (khớp `PageQuery.DEFAULT_SIZE`). */
export const DEFAULT_PAGE_SIZE = 20;

/** Số dòng tối đa mỗi trang; lõi trả 400 khi vượt, không tự kẹp (khớp `PageQuery.MAX_SIZE`). */
export const MAX_PAGE_SIZE = 200;

/** `page × size` tối đa lõi nhận (`Integer.MAX_VALUE`); lớn hơn là 400 ở lõi. */
const MAX_OFFSET = 2_147_483_647;

/** Tên thuộc tính (cho phép lồng bằng dấu chấm) và hướng tùy chọn; hướng chữ thường như giao diện luôn gửi. */
const SORT_PATTERN = /^[A-Za-z_][A-Za-z0-9_]*(\.[A-Za-z_][A-Za-z0-9_]*)*(,(asc|desc))?$/;

/** Các khóa query dành cho phân trang; bộ lọc không được trùng tên để không đè lên chúng. */
const RESERVED_PARAMS = ['page', 'size', 'sort'] as const;

/** Kiểm trang và kích thước như lõi: `page` nguyên từ 0, `size` nguyên 1–200, `page × size` không vượt `int`. Sai thì ném. */
export function assertPageAndSize(page: number, size: number): void {
  if (!Number.isInteger(page) || page < 0) {
    throw new RangeError(`page phải là số nguyên từ 0, nhận ${String(page)}.`);
  }
  if (!Number.isInteger(size) || size < 1 || size > MAX_PAGE_SIZE) {
    throw new RangeError(`size phải là số nguyên từ 1 đến ${String(MAX_PAGE_SIZE)}, nhận ${String(size)}.`);
  }
  if (page * size > MAX_OFFSET) {
    throw new RangeError(`page × size không được lớn hơn ${String(MAX_OFFSET)}.`);
  }
}

/** Kiểm dạng `<thuộc tính>[,asc|desc]`. Việc thuộc tính có được phép sắp xếp hay không là của lõi (`@SortableBy`). */
export function assertSort(sort: string): void {
  if (!SORT_PATTERN.test(sort)) {
    throw new RangeError('sort phải có dạng <thuộc tính>[,asc|desc].');
  }
}

/**
 * Tham số query của `GET` danh sách: `page`, `size`, `sort` (bỏ khi `null`) cộng các trường bộ lọc có giá trị
 * (`undefined`/`null` bị bỏ; mảng thành nhiều tham số cùng tên ở `ApiClient`). Bộ lọc có khóa `page`/`size`/`sort` là
 * lỗi lập trình (sẽ đè phân trang) nên ném.
 */
export function toListParams<F extends object>(query: ListQuery<F>): Record<string, unknown> {
  const params: Record<string, unknown> = {};
  for (const [key, value] of Object.entries(query.filter)) {
    if ((RESERVED_PARAMS as readonly string[]).includes(key)) {
      throw new RangeError(`Bộ lọc không được dùng tên tham số dành cho phân trang: "${key}".`);
    }
    if (value !== undefined && value !== null) {
      params[key] = value;
    }
  }
  params['page'] = query.page;
  params['size'] = query.size;
  if (query.sort !== null) {
    params['sort'] = query.sort;
  }
  return params;
}
