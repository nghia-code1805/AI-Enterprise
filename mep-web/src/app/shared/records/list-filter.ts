/** Bộ lọc của trang danh sách; mỗi danh mục thu hẹp `status` về bộ trạng thái của nó. */
export interface ListFilter {
  q?: string;
  status?: string;
}

/** Đổi một phần bộ lọc; `undefined` là bỏ điều kiện đó. */
export function changeFilter<F extends ListFilter>(filter: F, change: { [K in keyof F]?: F[K] | undefined }): F {
  const next: object = Object.fromEntries(
    Object.entries({ ...filter, ...change }).filter(([, value]) => value !== undefined),
  );
  return next as F;
}
