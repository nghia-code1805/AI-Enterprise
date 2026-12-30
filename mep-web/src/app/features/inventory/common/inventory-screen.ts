import type { ScanMatch } from '@api/generated';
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

/** Một chỗ khớp của mã vừa quét. */
export const scanMatch = (extra: Partial<ScanMatch> = {}): ScanMatch => ({
  kind: 'ITEM',
  active: true,
  itemId: 'thep',
  itemCode: 'THEP',
  itemName: 'Thép cuộn',
  uomId: 'kg',
  uomName: 'Kg',
  lotId: null,
  lotNo: null,
  expiryDate: null,
  warehouseId: null,
  warehouseCode: null,
  locationId: null,
  locationCode: null,
  ...extra,
});
export const scanBin = (locationId: string, locationCode: string, warehouseId = 'kho1'): ScanMatch =>
  scanMatch({
    kind: 'LOCATION',
    itemId: null,
    itemCode: null,
    itemName: null,
    uomId: null,
    uomName: null,
    warehouseId,
    warehouseCode: warehouseId.toUpperCase(),
    locationId,
    locationCode,
  });

/** Gõ mã rồi Enter như máy quét. */
export async function typeScan(screen: Screen, code: string): Promise<KeyboardEvent> {
  const field = screen.field('Quét mã');
  field.value = code;
  const enter = new KeyboardEvent('keydown', { key: 'Enter', bubbles: true, cancelable: true });
  field.dispatchEvent(enter);
  await screen.settle();
  return enter;
}

/** Quét một mã và trả lời các chỗ khớp; `factors` là hệ số của các đơn vị khác đơn vị cơ sở, cần ở lần đầu của mỗi mặt hàng. */
export async function scan(
  screen: Screen,
  matches: readonly ScanMatch[],
  units?: { baseUomId: string; factors?: Readonly<Record<string, string>> },
): Promise<void> {
  await typeScan(screen, 'MA');
  await screen.reply(screen.request('GET', '/api/scan'), matches as unknown as object);
  const itemId = matches[0]?.itemId ?? null;
  if (units !== undefined && itemId !== null) {
    for (const target of screen.pending(`/api/items/${itemId}`)) {
      await screen.reply(target, { id: itemId, baseUomId: units.baseUomId });
    }
    for (const target of screen.pending(`/api/items/${itemId}/uom-conversions`)) {
      await screen.reply(target, {
        items: Object.entries(units.factors ?? {}).map(([uomId, factor]) => ({ uomId, factor, status: 'ACTIVE' })),
        page: 0,
        size: 200,
        totalItems: 1,
        totalPages: 1,
      });
    }
  }
}
export const scanAnswer = (screen: Screen): string =>
  screen.text('mep-scan-box [role="alert"]') || screen.text('mep-scan-box [role="status"]');
