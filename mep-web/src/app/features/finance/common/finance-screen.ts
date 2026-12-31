import type { CashAccountView } from '@api/generated';
import { MfaGate } from '@core/session';
import { pageOf } from '@core/testing/forms';
import { Screen } from '@core/testing/screen';
import { provideMepUi } from '@ui';
import { FINANCE_ROUTES } from '../finance.routes';

export const CASH = '01900000-0000-7000-8000-0000000000c1';
export const BANK = '01900000-0000-7000-8000-0000000000c2';

/** Dùng chung cho test của các màn hình quỹ, phiếu thu, phiếu chi. */
export const financeScreen = (permissions: readonly string[]): Screen =>
  new Screen([{ path: 'finance', children: FINANCE_ROUTES }], permissions, [
    provideMepUi(),
    { provide: MfaGate, useValue: { ensure: () => Promise.resolve(true), require: () => Promise.resolve(true) } },
  ]);

export const cashAccount = (extra: Partial<CashAccountView> = {}): CashAccountView => ({
  id: CASH,
  code: 'QTM',
  name: 'Quỹ tiền mặt',
  kind: 'CASH',
  ledgerAccountCode: '1111',
  orgUnitId: 'cn-a',
  bankName: null,
  bankAccountNo: null,
  status: 'ACTIVE',
  ...extra,
});

export const ACCOUNTS: readonly CashAccountView[] = [
  cashAccount(),
  cashAccount({
    id: BANK,
    code: 'VCB',
    name: 'Vietcombank',
    kind: 'BANK',
    ledgerAccountCode: '1121',
    bankName: 'Vietcombank',
    bankAccountNo: '0123456789',
  }),
];

/** Trả lời lần tải danh sách quỹ của trang đang mở, và số dư nếu trang hỏi. */
export async function answerAccounts(
  screen: Screen,
  balances: readonly object[] = [],
  accounts: readonly CashAccountView[] = ACCOUNTS,
): Promise<void> {
  for (const target of screen.pending('/api/cash-accounts')) {
    await screen.reply(target, pageOf(accounts));
  }
  for (const target of screen.pending('/api/cash-accounts/balances')) {
    await screen.reply(target, balances);
  }
}
