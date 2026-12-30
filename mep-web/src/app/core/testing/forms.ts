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

/** Mặt hàng trả về khi tra theo mã: đơn vị cơ sở `cai`, bán được cả theo `thung`. */
export const itemByCode = (code: string, extra: object = {}) => ({
  item: {
    id: code.toLowerCase(),
    code,
    name: `Hàng ${code}`,
    status: 'ACTIVE',
    itemType: 'MERCHANDISE',
    accountingGroup: 'MERCHANDISE',
    baseUomId: 'cai',
    ...extra,
  },
  uoms: [
    { id: 'thung', code: 'THUNG', name: 'Thùng', inactive: false },
    { id: 'cai', code: 'CAI', name: 'Cái', inactive: false },
  ],
});

/** Mở hộp "Dán từ Excel", dán rồi trả lời lần tra mã. */
export async function pasteRows(screen: Screen, text: string, found: readonly object[]): Promise<void> {
  if (screen.root().querySelector('#mep-paste-text') === null) {
    await screen.click('Dán từ Excel');
  }
  await screen.type(screen.field('Dán vùng đã chép'), text);
  await new Promise((resolve) => setTimeout(resolve, 320));
  await screen.reply(screen.request('GET', '/api/items/by-codes'), found);
}
