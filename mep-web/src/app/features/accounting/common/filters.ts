/** Phần đổi của bộ lọc; `null` là bỏ điều kiện đó. */
export type FilterChange<F> = { [K in keyof F]?: F[K] | null };

/** Đổi vài điều kiện của bộ lọc. Không có gì đổi thật (ô chọn vừa hiện lại đúng giá trị cũ) thì không tải lại danh sách. */
export function changeFilter<F extends object>(
  store: { filter(): F; setFilter(filter: F): void },
  change: FilterChange<F>,
): void {
  const before = store.filter();
  const next = Object.fromEntries(
    Object.entries({ ...before, ...change }).filter(([, value]) => value !== null && value !== undefined),
  ) as F;
  if (JSON.stringify(next) !== JSON.stringify(before)) {
    store.setFilter(next);
  }
}
