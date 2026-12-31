import { expect, test, type Page } from '@playwright/test';
import { createOwnCompany, stepUp, type OwnCompany } from './own-company';
import { signIn } from './sign-in';

type Person = 'cashier' | 'accountant' | 'chief' | 'director' | 'buyer' | 'seller' | 'manager';

/** Bộ hạch toán chạy ở core-worker, rồi trang tự đổi theo trong một nhịp 15 giây. */
const POSTED_WITHIN = { timeout: 60_000 };

let company: OwnCompany<Person>;

test.beforeAll(async ({ browser }) => {
  test.setTimeout(300_000);
  company = await createOwnCompany(browser, {
    cashier: ['Thủ quỹ', 'Mai Thị Thủ Quỹ'],
    accountant: ['Kế toán viên', 'Ngô Thị Kế Toán'],
    chief: ['Kế toán trưởng', 'Đặng Văn Kế Toán Trưởng'],
    director: ['Giám đốc', 'Vũ Thị Giám Đốc'],
    buyer: ['Nhân viên mua hàng', 'Bùi Văn Mua Hàng'],
    seller: ['Nhân viên bán hàng', 'Nguyễn Thị Bán Hàng'],
    manager: ['Trưởng phòng kinh doanh', 'Trần Văn Trưởng Phòng'],
  });
});

/** Gõ vào ô tra cứu rồi chọn gợi ý. */
async function pick(page: Page, label: string | RegExp, text: string): Promise<void> {
  await page.getByRole('combobox', { name: label }).fill(text);
  const suggestions = page.locator('[role="option"]');
  await suggestions.filter({ hasText: text }).click();
  await expect(suggestions).toHaveCount(0);
}

/** Bấm nút của trang, rồi nút trong hộp thoại. */
async function confirm(page: Page, button: string, accept = button, comment?: string): Promise<void> {
  await page.getByRole('button', { name: button, exact: true }).click();
  const dialog = page.getByRole('dialog');
  if (comment !== undefined) {
    await dialog.getByRole('textbox').fill(comment);
  }
  await dialog.getByRole('button', { name: accept, exact: true }).click();
  await expect(dialog).toHaveCount(0);
  // Hộp thoại đóng trước khi lõi ghi xong: nút mất đi mới là xong, người kế tiếp mở trang mới thấy đúng trạng thái.
  await expect(page.getByRole('button', { name: button, exact: true })).toHaveCount(0);
}

const title = (page: Page) => page.getByRole('heading', { level: 1 });
const pathOf = (page: Page) => new URL(page.url()).pathname;
const today = () => new Date(Date.now() + 7 * 3_600_000).toISOString().slice(0, 10);
const dmy = (date: string) => date.split('-').reverse().join('/');
const startOfMonth = () => `${today().slice(0, 7)}-01`;
const row = (page: Page, text: string) => page.getByRole('row').filter({ hasText: text });
const PARTNER = 'Cơ khí Hòa Phát';

/** Một công ty vừa là khách hàng vừa là nhà cung cấp, có liên kết bù trừ; một quỹ tiền mặt; năm tài chính. */
async function prepare(): Promise<{ customerId: string; cashAccountId: string }> {
  const { core, legalEntity, run } = company;
  const taxCode = String(Date.now()).slice(-10);
  const partner = { code: `CK-${run}`, name: `${PARTNER} ${run}`, address: null, paymentTermDays: 30, taxCode };
  const customer = await core.seller<{ id: string }>('POST', '/api/customers', partner);
  await core.manager('POST', `/api/customers/${customer.id}/approve`, undefined, `/api/customers/${customer.id}`);
  const supplier = await core.buyer<{ id: string }>('POST', '/api/suppliers', { ...partner, rating: null });
  await core.director('POST', `/api/suppliers/${supplier.id}/approve`, undefined, `/api/suppliers/${supplier.id}`);
  const link = await core.accountant<{ id: string }>('POST', '/api/customer-supplier-links', {
    customerId: customer.id,
    supplierId: supplier.id,
    effectiveFrom: startOfMonth(),
    note: null,
  });
  const linkPath = `/api/customer-supplier-links/${link.id}`;
  await core.chief('POST', `${linkPath}/approve`, undefined, linkPath);
  const cash = await core.accountant<{ id: string }>('POST', '/api/cash-accounts', {
    code: 'TM',
    name: 'Quỹ tiền mặt',
    kind: 'CASH',
    ledgerAccountCode: '111',
    orgUnitId: legalEntity,
    bankName: null,
    bankAccountNo: null,
  });
  await core.chief('POST', '/api/fiscal-years', { year: Number(today().slice(0, 4)) });
  return { customerId: customer.id, cashAccountId: cash.id };
}

/** Nhập một phần số dư đầu kỳ từ trang của chứng từ rồi quay về trang đó. */
async function importPart(page: Page, tab: RegExp, lines: readonly string[]): Promise<void> {
  await page.getByRole('tab', { name: tab }).click();
  await page.getByRole('tabpanel').getByRole('link', { name: 'Nhập từ tệp' }).click();
  await page
    .locator('input[type="file"]')
    .setInputFiles({ name: 'so-du.csv', mimeType: 'text/csv', buffer: Buffer.from(lines.join('\n'), 'utf8') });
  await page.getByRole('button', { name: `Ghi ${String(lines.length - 1)} dòng` }).click();
  await page.getByRole('dialog').getByRole('button', { name: 'Ghi', exact: true }).click();
  await page.getByRole('link', { name: 'Về số dư đầu kỳ' }).click();
  await expect(page.getByRole('tab', { name: tab })).toContainText(`(${String(lines.length - 1)})`);
}

/** Chọn tài khoản ở một dòng định khoản. */
async function account(page: Page, line: number, code: string): Promise<void> {
  await page.locator(`[data-row="${String(line)}"][data-field="accountCode"] input`).fill(code);
  const suggestions = page.locator('[role="option"]');
  await suggestions.filter({ hasText: new RegExp(`^\\s*${code} ·`) }).click();
  await expect(suggestions).toHaveCount(0);
}

/** Tích một khoản công nợ rồi gõ số dùng lần này. */
async function take(page: Page, side: number, item: string, amount: string): Promise<void> {
  const line = page.locator('mep-open-item-table').nth(side).getByRole('row').filter({ hasText: item });
  await line.getByRole('checkbox').check();
  await line.getByRole('textbox', { name: 'Lần này' }).fill(amount);
}

/** Luồng sổ sách (thiết kế C3, mục 9), bằng vai trò mẫu thật. */
test('sổ sách: số dư đầu kỳ, ghi tăng, phiếu kế toán, hạch toán lỗi, khớp tay, bù trừ, ghi giảm', async ({
  browser,
}) => {
  test.setTimeout(600_000);
  const { customerId, cashAccountId } = await test.step('Chuẩn bị qua API: đối tác, liên kết bù trừ, quỹ', prepare);
  const { core, legalEntity, login, run } = company;
  const partner = `${PARTNER} ${run}`;
  const accountant = await signIn(browser, login.accountant, '/accounting/opening-balance');
  const chief = await signIn(browser, login.chief, '/');
  let assetPath = '';

  await test.step('Kế toán lập số dư đầu kỳ, nhập ba phần từ tệp; đối chiếu khớp mới gửi duyệt được', async () => {
    await accountant.getByLabel('Ngày chuyển đổi').fill(dmy(startOfMonth()));
    await pick(accountant, /^Đơn vị/, `PN-${run}`);
    await accountant.getByRole('button', { name: 'Lập chứng từ' }).click();
    await expect(title(accountant)).toHaveText('Số dư đầu kỳ chưa có số');
    await importPart(accountant, /^Số dư tài khoản/, [
      'account_code,debit,credit,description',
      '111,5000000,,',
      '112,20000000,,',
      '131,11000000,,',
      '211,24000000,,',
      '2141,,6000000,',
      '331,,6000000,',
      '41111,,48000000,',
    ]);
    await expect(accountant.getByTestId('opening-next')).toContainText('Còn chỗ lệch');
    await expect(accountant.getByRole('button', { name: 'Gửi duyệt' })).toHaveCount(0);
    await importPart(accountant, /^Công nợ theo hóa đơn/, [
      'account_code,partner_code,invoice_no,invoice_date,due_date,debit,credit,description',
      `131,CK-${run},HD-01,2025-10-05,,4000000,,`,
      `131,CK-${run},HD-02,2025-11-05,,7000000,,`,
      `331,CK-${run},GO-09,2025-11-20,,,6000000,`,
    ]);
    await importPart(accountant, /^Tài sản cố định/, [
      'code,name,org_unit_code,asset_account,accumulated_account,expense_account,original_cost,accumulated_depreciation,remaining_months,in_service_date',
      `MAY-CU,Máy cưa cũ,PN-${run},211,2141,6274,24000000,6000000,36,2025-01-10`,
    ]);
    await expect(accountant.getByTestId('opening-next')).toContainText('Mọi phần đã khớp');
    await confirm(accountant, 'Gửi duyệt');
    await chief.goto(pathOf(accountant));
    await confirm(chief, 'Duyệt');
    await expect(title(chief)).toHaveText(/^Số dư đầu kỳ SDDK-\d{4}-\d{6}$/);
  });

  await test.step('Kế toán ghi tăng một máy mới; duyệt xong có thẻ và bút toán', async () => {
    await accountant.goto('/accounting/fixed-assets');
    await expect(row(accountant, 'MAY-CU')).toContainText('18.000.000');
    await accountant.getByRole('link', { name: 'Lập chứng từ ghi tăng' }).click();
    await pick(accountant, /^Nhà cung cấp/, partner);
    await pick(accountant, /^Đơn vị/, `PN-${run}`);
    await accountant.getByLabel('Diễn giải').fill('Mua máy cắt CNC');
    await accountant.getByLabel('Mã thẻ').fill('MAY-CNC');
    await accountant.getByRole('textbox', { name: /^Tên/ }).fill('Máy cắt CNC');
    await accountant.getByLabel('Nguyên giá, chưa thuế').fill('36.000.000');
    await accountant.getByLabel('Tiền thuế GTGT được khấu trừ').fill('3.600.000');
    await accountant.getByLabel('Số tháng sử dụng').fill('36');
    await pick(accountant, /^Tài khoản nguyên giá/, '211');
    await expect(accountant.getByRole('combobox', { name: /^Tài khoản hao mòn/ })).toHaveValue(/^2141/);
    await pick(accountant, /^Chi phí khấu hao/, '6274');
    await accountant.getByRole('button', { name: 'Lưu nháp' }).click();
    await expect(title(accountant)).toHaveText('Chứng từ ghi tăng chưa có số');
    await confirm(accountant, 'Gửi duyệt');
    await chief.goto(pathOf(accountant));
    await confirm(chief, 'Duyệt');
    await expect(title(chief)).toHaveText(/^Chứng từ ghi tăng TSCD-\d{4}-\d{6}$/);
    await expect(chief.locator('mep-document-entries')).toContainText('39.600.000');
    await accountant.goto('/accounting/fixed-assets?q=cnc');
    await accountant.getByRole('link', { name: 'MAY-CNC' }).click();
    await expect(title(accountant)).toHaveText('MAY-CNC · Máy cắt CNC');
    await expect(accountant.getByTestId('card-source')).toContainText('TSCD-');
    assetPath = pathOf(accountant);
  });

  await test.step('Phiếu kế toán: khách trả một triệu bằng tiền mặt, ghi thẳng vào sổ', async () => {
    await accountant.goto('/accounting/journal-vouchers/new');
    await pick(accountant, /^Đơn vị/, `PN-${run}`);
    await accountant
      .getByRole('textbox', { name: /^Diễn giải/ })
      .first()
      .fill('Khách trả tiền tại xưởng');
    await account(accountant, 0, '111');
    await accountant.locator('[data-row="0"][data-field="debit"] input').fill('1.000.000');
    if ((await accountant.locator('[data-row="1"]').count()) === 0) {
      await accountant.getByRole('button', { name: 'Thêm dòng' }).click();
    }
    await account(accountant, 1, '131');
    await accountant.locator('[data-row="1"][data-field="partnerId"] input').fill(partner);
    await accountant.locator('[role="option"]').filter({ hasText: partner }).click();
    await accountant.locator('[data-row="1"][data-field="credit"] input').fill('1.000.000');
    await accountant.getByRole('button', { name: 'Lưu nháp' }).click();
    await expect(title(accountant)).toHaveText('Phiếu kế toán chưa có số');
    await confirm(accountant, 'Gửi duyệt');
    await chief.goto(pathOf(accountant));
    await confirm(chief, 'Duyệt');
    await expect(title(chief)).toHaveText(/^Phiếu kế toán PKT-\d{4}-\d{6}$/);
  });

  await test.step('Phiếu thu duyệt lúc quy tắc đang ngừng thì nằm ở Hạch toán lỗi; dùng lại quy tắc rồi chạy lại', async () => {
    await chief.goto('/accounting/posting-rules');
    await row(chief, 'Thu tiền khách hàng').getByRole('link').first().click();
    await stepUp(company, chief, login.chief, 'Ngừng dùng');
    await confirm(chief, 'Ngừng dùng');
    const rulePath = pathOf(chief);
    const receipt = await core.cashier<{ id: string }>('POST', '/api/receipts', {
      kind: 'CUSTOMER',
      docDate: today(),
      orgUnitId: legalEntity,
      cashAccountId,
      customerId,
      supplierId: null,
      payerName: 'Lê Văn Khách',
      amount: '2000000',
      bankRef: null,
      description: 'Khách ứng tiền',
      lines: [],
      salaryReturnIds: [],
    });
    const path = `/api/receipts/${receipt.id}`;
    await core.cashier('POST', `${path}/submit`, { comment: null });
    await core.chief('POST', `${path}/approve`, { comment: null, exceptionReason: null }, path);
    await accountant.goto('/accounting/posting-events');
    await expect(row(accountant, 'PT-')).toBeVisible(POSTED_WITHIN);
    await row(accountant, 'PT-').getByRole('link').first().click();
    await expect(accountant.getByTestId('posting-error')).toContainText('quy tắc');
    await chief.goto(rulePath);
    await confirm(chief, 'Dùng lại');
    await accountant.getByRole('button', { name: 'Chạy lại' }).click();
    await expect(accountant.locator('mep-page-header mep-tag')).toContainText('Đã vào sổ');
  });

  await test.step('Khớp tay: hai lần khách trả vào hóa đơn thứ nhất, còn nợ một triệu', async () => {
    await accountant.goto('/accounting/open-items/clear');
    await pick(accountant, 'Khách hàng', partner);
    await take(accountant, 0, 'HD-01', '3.000.000');
    await take(accountant, 1, 'PKT-', '1.000.000');
    await expect(accountant.getByRole('button', { name: 'Khớp', exact: true })).toBeDisabled();
    await take(accountant, 1, 'PT-', '2.000.000');
    await accountant.getByRole('button', { name: 'Khớp', exact: true }).click();
    await expect(
      accountant.locator('mep-open-item-table').first().getByRole('row').filter({ hasText: 'HD-01' }),
    ).toContainText('1.000.000');
    await expect(accountant.locator('mep-open-item-table').nth(1)).toContainText('Không có khoản nào bên Có.');
  });

  await test.step('Bù trừ: sáu triệu của hóa đơn thứ hai với khoản nợ mua gỗ; hai bên mở lại đúng số còn thiếu', async () => {
    await accountant.goto('/accounting/nettings/new');
    await pick(accountant, /^Khách hàng/, partner);
    await expect(accountant.getByTestId('linked-supplier')).toContainText(partner);
    await pick(accountant, /^Đơn vị/, `PN-${run}`);
    await accountant.getByLabel('Số biên bản bù trừ').fill('BB-01');
    await accountant.getByLabel('Ngày biên bản').fill(dmy(today()));
    await accountant.getByLabel('Diễn giải').fill('Bù trừ theo biên bản');
    await take(accountant, 0, 'HD-02', '6.000.000');
    await take(accountant, 1, 'GO-09', '6.000.000');
    await accountant.getByRole('button', { name: 'Lưu nháp' }).click();
    await expect(title(accountant)).toHaveText('Chứng từ bù trừ chưa có số');
    await confirm(accountant, 'Gửi duyệt');
    await chief.goto(pathOf(accountant));
    await confirm(chief, 'Duyệt');
    await expect(title(chief)).toHaveText(/^Chứng từ bù trừ BTCN-\d{4}-\d{6}$/);
    await accountant.goto('/accounting/open-items');
    // Hai hóa đơn mỗi cái còn một triệu; phía nhà cung cấp còn tiền mua máy.
    await expect(row(accountant, partner)).toContainText('2.000.000');
  });

  await test.step('Ghi giảm chiếc máy vừa mua: hệ thống tính giá trị còn lại, duyệt xong thẻ hết dùng', async () => {
    await accountant.goto(assetPath);
    await accountant.getByRole('link', { name: 'Ghi giảm', exact: true }).click();
    await expect(accountant.locator('[data-field="card"] input')).toHaveValue('MAY-CNC · Máy cắt CNC');
    await accountant.getByLabel('Hình thức').selectOption({ label: 'Mất, hỏng' });
    await pick(accountant, /^Đơn vị/, `PN-${run}`);
    await accountant.getByLabel('Số biên bản').fill('BB-02');
    await accountant.getByLabel('Ngày biên bản').fill(dmy(today()));
    await accountant.getByLabel('Lý do').fill('Máy cháy, không sửa được');
    await accountant.getByRole('button', { name: 'Lưu nháp' }).click();
    await expect(accountant.getByTestId('written-off')).toContainText('36.000.000');
    await confirm(accountant, 'Gửi duyệt');
    await chief.goto(pathOf(accountant));
    await confirm(chief, 'Duyệt');
    await expect(title(chief)).toHaveText(/^Chứng từ ghi giảm GGTS-\d{4}-\d{6}$/);
    await expect(chief.locator('mep-document-entries')).toContainText('811');
    await accountant.goto(assetPath);
    await expect(accountant.locator('mep-page-header mep-tag')).toContainText('Đã ghi giảm');
    await expect(accountant.getByRole('link', { name: /^Ghi giảm tài sản GGTS-/ })).toBeVisible();
  });
});
