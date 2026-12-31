import { readFile } from 'node:fs/promises';
import { expect, test, type Page } from '@playwright/test';
import { call } from './operator';
import { createOwnCompany, importCsv, stepUp, type OwnCompany } from './own-company';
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
const debt = (page: Page, name: string) => page.getByRole('row').filter({ hasText: name });

/** Số dư đầu kỳ ngày đầu tháng này: khách nợ hai hóa đơn cũ, doanh nghiệp nợ một hóa đơn cũ. */
async function openBooks(): Promise<void> {
  const { core, token, legalEntity, run } = company;
  const start = `${today().slice(0, 7)}-01`;
  const customer = await core.seller<{ id: string }>('POST', '/api/customers', {
    code: `KH-${run}`,
    name: `Nội thất Hòa Bình ${run}`,
    address: null,
    paymentTermDays: 30,
    taxCode: null,
  });
  await core.manager('POST', `/api/customers/${customer.id}/approve`, undefined, `/api/customers/${customer.id}`);
  const supplier = await core.buyer<{ id: string }>('POST', '/api/suppliers', {
    code: `NCC-${run}`,
    name: `Gỗ An Phát ${run}`,
    address: null,
    paymentTermDays: 30,
    rating: null,
    taxCode: null,
  });
  await core.director('POST', `/api/suppliers/${supplier.id}/approve`, undefined, `/api/suppliers/${supplier.id}`);
  await core.accountant('POST', `/api/suppliers/${supplier.id}/bank-accounts`, {
    bankName: 'Techcombank',
    accountNo: '19033334444',
    accountHolder: 'CONG TY GO AN PHAT',
  });

  await core.accountant('POST', '/api/cash-accounts', {
    code: 'TM',
    name: 'Quỹ tiền mặt',
    kind: 'CASH',
    ledgerAccountCode: '111',
    orgUnitId: legalEntity,
    bankName: null,
    bankAccountNo: null,
  });
  const bank = await core.accountant<{ id: string }>('POST', '/api/cash-accounts', {
    code: 'VCB',
    name: 'Vietcombank',
    kind: 'BANK',
    ledgerAccountCode: '112',
    orgUnitId: legalEntity,
    bankName: 'Vietcombank',
    bankAccountNo: '0011002233',
  });

  // Mẫu tệp khai lần đầu nên chưa có phiên bản nào.
  const layout = (name: string, body: object) =>
    call(token.accountant, 'PUT', `/api/cash-accounts/${bank.id}/${name}-layout`, body, '"0"');
  await layout('statement', {
    dateColumn: 'Ngày',
    descriptionColumns: ['Nội dung'],
    refColumn: 'Số tham chiếu',
    balanceColumn: 'Số dư',
    debitColumn: 'Ghi nợ',
    creditColumn: 'Ghi có',
    amountColumn: null,
    dateFormat: 'DMY_SLASH',
    thousandsSeparator: 'COMMA',
    csvDelimiter: 'SEMICOLON',
  });
  await layout('transfer', {
    fileFormat: 'CSV',
    columns: [
      { title: 'So tai khoan', field: 'ACCOUNT_NO' },
      { title: 'Chu tai khoan', field: 'ACCOUNT_HOLDER' },
      { title: 'So tien', field: 'AMOUNT' },
      { title: 'Noi dung', field: 'CONTENT' },
    ],
    contentMaxLength: 100,
    maxRows: 100,
    bankCodes: [],
  });

  await core.chief('POST', '/api/fiscal-years', { year: Number(start.slice(0, 4)) });
  const opening = await core.accountant<{ id: string }>('POST', '/api/opening-balances', {
    orgUnitId: legalEntity,
    docDate: start,
    description: 'Chuyển số dư từ sổ cũ',
  });
  await importCsv(token.accountant, 'OPENING_ACCOUNT', [
    'account_code,debit,credit,description',
    '111,5000000,,',
    '112,20000000,,',
    '131,11000000,,',
    '331,,6000000,',
    '41111,,30000000,',
  ]);
  await importCsv(token.accountant, 'OPENING_OPEN_ITEM', [
    'account_code,partner_code,invoice_no,invoice_date,due_date,debit,credit,description',
    `131,KH-${run},HD-01,2025-10-05,,4000000,,`,
    `131,KH-${run},HD-02,2025-11-05,,7000000,,`,
    `331,NCC-${run},GO-09,2025-11-20,,,6000000,`,
  ]);
  const openingPath = `/api/opening-balances/${opening.id}`;
  await core.accountant('POST', `${openingPath}/submit`, { comment: null });
  await core.chief('POST', `${openingPath}/approve`, { comment: null, exceptionReason: null }, openingPath);
}

/** Luồng tiền (thiết kế C3, mục 9), bằng vai trò mẫu thật. */
test('tiền: thu nợ đầu kỳ, chi có hai người duyệt, lệnh chuyển tiền, đối chiếu sao kê', async ({ browser }) => {
  test.setTimeout(600_000);
  await test.step('Chuẩn bị qua API: đối tác, hai quỹ, số dư đầu kỳ', openBooks);
  const { login, run } = company;
  const customer = `Nội thất Hòa Bình ${run}`;
  const supplier = `Gỗ An Phát ${run}`;
  const cashier = await signIn(browser, login.cashier, '/finance/receipts/new');
  const accountant = await signIn(browser, login.accountant, '/finance/payments/new');
  const chief = await signIn(browser, login.chief, '/');
  const director = await signIn(browser, login.director, '/');
  let orderCode = '';
  let statementPath = '';

  await test.step('Thủ quỹ thu tiền mặt, đóng một phần hóa đơn đầu kỳ thứ hai; kế toán trưởng duyệt', async () => {
    await pick(cashier, /^Khách hàng/, customer);
    await cashier.getByLabel('Quỹ').selectOption({ label: 'TM · Quỹ tiền mặt' });
    await cashier.getByLabel('Người nộp tiền').fill('Lê Văn Khách');
    await cashier.getByLabel('Diễn giải').fill('Thu tiền hàng còn nợ');
    await debt(cashier, 'HD-02').getByRole('checkbox').check();
    await expect(cashier.getByLabel('Số tiền thu')).toHaveValue('7.000.000');
    await debt(cashier, 'HD-02').getByRole('textbox', { name: 'Đóng lần này' }).fill('3.000.000');
    await expect(cashier.getByLabel('Số tiền thu')).toHaveValue('3.000.000');
    await cashier.getByRole('button', { name: 'Lưu nháp' }).click();
    await expect(title(cashier)).toHaveText('Phiếu thu chưa có số');
    await confirm(cashier, 'Gửi duyệt');
    await chief.goto(pathOf(cashier));
    await confirm(chief, 'Duyệt');
    await expect(title(chief)).toHaveText(/^Phiếu thu PT-\d{4}-\d{6}$/);
    await expect(cashier.locator('mep-document-status')).toContainText('Đã ghi sổ', POSTED_WITHIN);
    await expect(cashier.locator('mep-settled-lines')).toContainText('HD-02');
    // Hóa đơn thứ hai chỉ còn bốn triệu, hóa đơn thứ nhất nguyên vẹn.
    await cashier.goto('/finance/receipts/new');
    await pick(cashier, /^Khách hàng/, customer);
    await expect(debt(cashier, 'HD-01')).toContainText('4.000.000');
    await expect(debt(cashier, 'HD-02')).toContainText('4.000.000');
  });

  await test.step('Kế toán chi cho nhà cung cấp có tài khoản vừa khai: cần kế toán trưởng rồi Giám đốc duyệt', async () => {
    await pick(accountant, /^Nhà cung cấp/, supplier);
    await accountant.getByLabel('Quỹ').selectOption({ label: 'VCB · Vietcombank' });
    await accountant
      .getByLabel('Tài khoản nhận')
      .selectOption({ label: 'Techcombank · 19033334444 · CONG TY GO AN PHAT' });
    await expect(accountant.getByTestId('payee-recent')).toBeVisible();
    await expect(accountant.getByLabel('Người nhận tiền')).toHaveValue(supplier);
    await accountant.getByLabel('Diễn giải').fill('Trả tiền gỗ');
    await debt(accountant, 'GO-09').getByRole('checkbox').check();
    await expect(accountant.getByLabel('Số tiền chi')).toHaveValue('6.000.000');
    await accountant.getByRole('button', { name: 'Lưu nháp' }).click();
    await expect(title(accountant)).toHaveText('Phiếu chi chưa có số');
    await confirm(accountant, 'Gửi duyệt');
    const path = pathOf(accountant);
    await chief.goto(path);
    await stepUp(company, chief, login.chief, 'Duyệt');
    await confirm(chief, 'Duyệt');
    await expect(chief.locator('mep-document-status')).toContainText('Chờ duyệt');
    await director.goto(path);
    await stepUp(company, director, login.director, 'Duyệt');
    await confirm(director, 'Duyệt');
    await expect(title(director)).toHaveText(/^Phiếu chi PC-\d{4}-\d{6}$/);
    await expect(accountant.locator('mep-document-status')).toContainText('Đã ghi sổ', POSTED_WITHIN);
  });

  await test.step('Lập lệnh chuyển tiền, xuất tệp: tệp có đúng số tài khoản và số tiền đã duyệt', async () => {
    await accountant.goto('/finance/transfer-orders');
    await accountant.getByRole('link', { name: 'Lập lệnh' }).click();
    await accountant.getByRole('checkbox', { name: /^Chọn phiếu PC-/ }).check();
    await expect(accountant.getByTestId('picked')).toContainText('Đã chọn 1 phiếu, tổng 6.000.000 đồng');
    await accountant.getByRole('button', { name: 'Lập lệnh' }).click();
    await expect(title(accountant)).toHaveText(/^Lệnh LCT-\d{4}-\d{6}$/);
    orderCode = (await title(accountant).innerText()).replace('Lệnh ', '');
    await stepUp(company, accountant, login.accountant, 'Xuất tệp');
    const downloading = accountant.waitForEvent('download');
    await confirm(accountant, 'Xuất tệp');
    const file = await readFile(await (await downloading).path(), 'utf8');
    expect(file).toContain('19033334444');
    expect(file).toContain('6000000');
    await expect(accountant.getByRole('button', { name: 'Tải tệp' })).toBeVisible();
    // Người duyệt phiếu trong lệnh không xuất được, người xuất không tự hủy được.
    await expect(accountant.getByRole('button', { name: 'Hủy lệnh' })).toHaveCount(0);
  });

  await test.step('Nạp sao kê từ tệp rồi tự khớp: lệnh chuyển tiền khớp theo mã lệnh', async () => {
    const day = dmy(today());
    await accountant.goto('/finance/bank-statements');
    await accountant.getByRole('link', { name: 'Nạp từ tệp' }).click();
    await accountant.getByLabel('Tài khoản ngân hàng').selectOption({ label: 'VCB · Vietcombank' });
    await accountant.locator('input[type="file"]').setInputFiles({
      name: 'sao-ke.csv',
      mimeType: 'text/csv',
      buffer: Buffer.from(
        [
          'Ngày;Nội dung;Số tham chiếu;Ghi nợ;Ghi có;Số dư',
          `${day};CHUYEN TIEN THEO ${orderCode};FT001;6,000,000;;14,000,000`,
          `${day};NOI THAT HOA BINH TRA TIEN HANG;FT002;;4,000,000;18,000,000`,
          `${day};PHI CHUYEN TIEN;FT003;11,000;;17,989,000`,
        ].join('\n'),
      ),
    });
    await expect(accountant.getByTestId('preview-summary')).toContainText('3 giao dịch');
    await accountant.getByRole('button', { name: 'Nạp sao kê' }).click();
    await expect(title(accountant)).toHaveText(/^Sao kê VCB-/);
    statementPath = pathOf(accountant);
    await accountant.getByRole('button', { name: 'Tự khớp' }).click();
    await expect(accountant.getByTestId('auto-outcome')).toContainText('Tự khớp được 1 giao dịch');
    await expect(accountant.getByRole('tab', { name: 'Chưa xử lý (2)' })).toBeVisible();
  });

  await test.step('Lập phiếu thu ngay từ giao dịch tiền vào, duyệt xong thì khớp', async () => {
    await accountant.getByRole('button', { name: /NOI THAT HOA BINH/ }).click();
    await accountant.getByRole('link', { name: 'Lập phiếu thu' }).click();
    await expect(accountant.getByLabel('Số tiền thu')).toHaveValue('4.000.000');
    await expect(accountant.getByLabel('Số tham chiếu của ngân hàng')).toHaveValue('FT002');
    await pick(accountant, /^Khách hàng/, customer);
    await accountant.getByLabel('Người nộp tiền').fill('Nội thất Hòa Bình');
    await debt(accountant, 'HD-01').getByRole('checkbox').check();
    await accountant.getByRole('button', { name: 'Lưu nháp' }).click();
    await confirm(accountant, 'Gửi duyệt');
    await chief.goto(pathOf(accountant));
    await confirm(chief, 'Duyệt');
    await expect(title(chief)).toHaveText(/^Phiếu thu PT-/);
    await accountant.goto(statementPath);
    await accountant.getByRole('button', { name: /NOI THAT HOA BINH/ }).click();
    await accountant.getByRole('button', { name: 'Khớp', exact: true }).click();
    await expect(accountant.getByRole('tab', { name: 'Chưa xử lý (1)' })).toBeVisible();
  });

  await test.step('Bỏ qua dòng phí kèm lý do; sao kê đối chiếu xong', async () => {
    await accountant.getByRole('button', { name: /PHI CHUYEN TIEN/ }).click();
    await confirm(accountant, 'Bỏ qua', 'Bỏ qua', 'Phí chuyển tiền, ghi bằng phiếu kế toán');
    await expect(accountant.getByRole('tab', { name: 'Chưa xử lý (0)' })).toBeVisible();
    await expect(accountant.getByRole('button', { name: 'Tự khớp' })).toHaveCount(0);
    await accountant.goto('/finance/bank-statements');
    await expect(accountant.getByRole('row').filter({ hasText: 'VCB-' })).toContainText('3/3');
  });
});
