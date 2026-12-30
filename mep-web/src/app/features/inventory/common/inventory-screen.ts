import { MfaGate } from '@core/session';
import { Screen } from '@core/testing/screen';
import { provideMepUi } from '@ui';
import { INVENTORY_ROUTES } from '../inventory.routes';

/** Dùng chung cho test của các màn hình kho. */
export const inventoryScreen = (permissions: readonly string[], mfaOk = true): Screen =>
  new Screen([{ path: 'inventory', children: INVENTORY_ROUTES }], permissions, [
    provideMepUi(),
    { provide: MfaGate, useValue: { ensure: () => Promise.resolve(mfaOk), require: () => Promise.resolve(mfaOk) } },
  ]);

const at = (screen: Screen, grid: string, row: number, field: string): HTMLElement => {
  const found = screen
    .root()
    .querySelector<HTMLElement>(`mep-line-grid[label="${grid}"] td[data-row="${String(row)}"][data-field="${field}"]`);
  if (found === null) {
    throw new Error(`Bảng "${grid}" không có ô ${field} ở dòng ${String(row)}`);
  }
  return found;
};

/** Ô nhập của một bảng dòng. */
export const cell = (screen: Screen, grid: string, row: number, field: string): HTMLInputElement => {
  const input = at(screen, grid, row, field).querySelector<HTMLInputElement>(':is(input, select)');
  if (input === null) {
    throw new Error(`Ô ${field} ở dòng ${String(row)} không nhập được`);
  }
  return input;
};

export const cellText = (screen: Screen, grid: string, row: number, field: string): string =>
  at(screen, grid, row, field).textContent.replace(/\s+/g, ' ').trim();

/** Đổi ô chọn trong bảng. */
export async function choose(screen: Screen, target: HTMLInputElement, value: string): Promise<void> {
  target.value = value;
  target.dispatchEvent(new Event('change', { bubbles: true }));
  await screen.settle();
}

/** Chọn một mặt hàng ở bảng dòng: gõ, trả lời danh sách gợi ý, chọn dòng đầu, rồi trả lời các lần tra đơn vị tính. */
export async function pickItem(
  screen: Screen,
  input: HTMLInputElement,
  id: string,
  baseUomId: string | null,
): Promise<void> {
  input.focus();
  await screen.type(input, id);
  await new Promise((resolve) => setTimeout(resolve, 320));
  await screen.reply(screen.request('GET', '/api/items'), {
    items: [{ id, code: id.toUpperCase(), name: `Hàng ${id}`, itemType: 'RAW_MATERIAL' }],
    page: 0,
    size: 20,
    totalItems: 1,
    totalPages: 1,
  });
  const own = input.closest('mep-lookup')?.querySelector<HTMLElement>('[role="option"]');
  (own ?? Array.from(document.querySelectorAll<HTMLElement>('[role="option"]')).at(-1))?.click();
  await screen.settle();
  if (baseUomId !== null) {
    await screen.reply(screen.request('GET', `/api/items/${id}`), { id, baseUomId });
    await screen.reply(screen.request('GET', `/api/items/${id}/uom-conversions`), {
      items: [],
      page: 0,
      size: 200,
      totalItems: 0,
      totalPages: 0,
    });
    await screen.nameLabels();
  }
}
