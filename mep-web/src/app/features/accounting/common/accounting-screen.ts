import type { OpenItemView } from '@api/generated';
import { MfaGate } from '@core/session';
import { approval } from '@core/testing/documents';
import { Screen } from '@core/testing/screen';
import { provideMepUi } from '@ui';
import { ACCOUNTING_ROUTES } from '../accounting.routes';

/** Dùng chung cho test của các màn hình kế toán: mọi quyền đều giao ở toàn doanh nghiệp. */
export function accountingScreen(permissions: readonly string[]): Screen {
  const screen = new Screen([{ path: 'accounting', children: ACCOUNTING_ROUTES }], permissions, [
    provideMepUi(),
    { provide: MfaGate, useValue: { ensure: () => Promise.resolve(true), require: () => Promise.resolve(true) } },
  ]);
  screen.grants.set(permissions.map((permission) => ({ permission, orgUnitId: null })));
  return screen;
}

/** Trả lời lịch sử, trạng thái duyệt và bút toán của chứng từ vừa mở. */
export async function answerDesk(screen: Screen, url: string, type: string, id: string): Promise<void> {
  for (const target of screen.pending(`${url}/history`)) {
    await screen.reply(target, []);
  }
  for (const target of screen.pending(`/api/documents/${type}/${id}/approval`)) {
    await screen.reply(target, approval());
  }
  for (const target of screen.pending('/api/journal-entries/of-document')) {
    await screen.reply(target, []);
  }
  await screen.nameLabels();
}

/** Ô nhập của một dòng trong bảng dòng. */
export function cell(screen: Screen, row: number, field: string): HTMLInputElement {
  const found = screen
    .root()
    .querySelector<HTMLInputElement>(`[data-row="${String(row)}"][data-field="${field}"] :is(input, select)`);
  if (found === null) {
    throw new Error(`Không thấy ô ${field} của dòng ${String(row)}`);
  }
  return found;
}

/** Chọn tài khoản ở một dòng: gõ, chờ gợi ý, chọn đúng số hiệu. */
export async function pickAccount(screen: Screen, row: number, code: string): Promise<void> {
  const field = cell(screen, row, 'accountCode');
  // jsdom không trả tiêu điểm về ô sau khi bấm gợi ý như trình duyệt: rời ô rồi vào lại, kẻo PrimeNG xóa chữ vừa gõ.
  field.blur();
  await screen.settle();
  field.focus();
  await screen.type(field, code);
  await new Promise((resolve) => setTimeout(resolve, 320));
  await screen.reply(screen.request('GET', '/api/postable-accounts'), {
    items: [{ code, name: `Tài khoản ${code}`, detail: false }],
    more: false,
  });
  // Danh sách gợi ý của lần chọn trước có thể chưa đóng hẳn: tìm đúng dòng của số hiệu này.
  const option = Array.from(document.querySelectorAll<HTMLElement>('[role="option"]')).find((shown) =>
    shown.textContent.includes(code),
  );
  if (option === undefined) {
    throw new Error(`Không thấy gợi ý ${code}`);
  }
  option.click();
  await screen.settle();
}

export const openItem = (extra: Partial<OpenItemView> = {}): OpenItemView => ({
  id: 'k1',
  accountCode: '131',
  partnerType: 'CUSTOMER',
  partnerId: 'kh',
  side: 'DEBIT',
  amount: '3000000',
  openAmount: '3000000',
  docDate: '2026-12-01',
  dueDate: '2026-12-15',
  orgUnitId: 'cn-a',
  journalEntryId: 'but-toan',
  sourceDocType: 'SALES_INVOICE',
  sourceDocId: 'hd-1',
  sourceDocNo: 'HDB-2026-000001',
  settlesDocType: null,
  settlesDocId: null,
  status: 'OPEN',
  version: 0,
  ...extra,
});
