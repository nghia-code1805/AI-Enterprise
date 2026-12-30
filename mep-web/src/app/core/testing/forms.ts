import type { Screen } from './screen';

export const pageOf = (items: readonly unknown[], totalItems = items.length) => ({
  items,
  page: 0,
  size: 200,
  totalItems,
  totalPages: 1,
});

/** Đổi ô chọn theo nhãn. */
export async function select(screen: Screen, label: string, value: string): Promise<void> {
  const field: HTMLElement = screen.field(label);
  (field as HTMLSelectElement).value = value;
  field.dispatchEvent(new Event('change', { bubbles: true }));
  await screen.settle();
}

/** Gõ vào ô tra cứu rồi chọn dòng gợi ý đầu tiên. */
export async function pick(screen: Screen, label: string, path: string, rows: readonly object[]): Promise<void> {
  const field = screen.field(label);
  field.focus();
  await screen.type(field, 'ab');
  await new Promise((resolve) => setTimeout(resolve, 320));
  await screen.reply(screen.request('GET', path), pageOf(rows));
  // Danh sách gợi ý của ô vừa chọn trước đó có thể chưa đóng hẳn.
  const own = field.closest('mep-lookup')?.querySelector<HTMLElement>('[role="option"]');
  (own ?? document.querySelector<HTMLElement>('[role="option"]'))?.click();
  await screen.settle();
}
