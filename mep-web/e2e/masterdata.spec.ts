import { expect, test, type Page } from '@playwright/test';
import { type Company, createCompany, NAMES } from './company';
import { signIn } from './sign-in';

let company: Company;

test.beforeAll(async ({ browser }) => {
  test.setTimeout(240_000);
  company = await createCompany(browser);
});

const heading = (page: Page) => page.getByRole('heading', { level: 1 });
const dialog = (page: Page) => page.getByRole('dialog');

/** Gõ vào ô tra cứu rồi chọn gợi ý. */
async function pick(page: Page, label: string, text: string): Promise<void> {
  await page.getByLabel(label).pressSequentially(text);
  await page.locator('[role="option"]').filter({ hasText: text }).first().click();
}

/** Chọn tệp CSV dựng tại chỗ ở ô của trang nhập. */
async function chooseCsv(page: Page, name: string, rows: string[]): Promise<void> {
  await page
    .locator('input[type="file"]')
    .setInputFiles({ name, mimeType: 'text/csv', buffer: Buffer.from(rows.join('\n'), 'utf8') });
}

/** Cổng của C1 lát 2 (thiết kế, mục 7), bằng vai trò mẫu thật. */
test('danh mục: tổ chức, kho, nhập mặt hàng và nhà cung cấp từ tệp, liên kết bù trừ', async ({ browser }) => {
  test.setTimeout(240_000);
  const { run } = company;
  const code = (prefix: string) => `${prefix}-${run}`;
  // Hai số cuối cùng của một mã số thuế chỉ dùng cho lần chạy này.
  const taxCode = String(Date.now()).slice(-10);
  const admin = await signIn(browser, company.admin, '/masterdata/org-units');

  await test.step('Quản trị lập pháp nhân có địa chỉ, chi nhánh, đơn vị tính, kho và vị trí', async () => {
    await admin.getByRole('link', { name: 'Thêm pháp nhân' }).click();
    await admin.getByLabel('Mã đơn vị').fill(code('PNX'));
    await admin.getByLabel('Tên', { exact: false }).first().fill('Nội thất Hòa Bình');
    await admin.getByLabel('Địa chỉ').fill('Số 12 đường Láng, Hà Nội');
    await admin.getByRole('button', { name: 'Lưu' }).click();
    await admin.getByRole('searchbox').fill(code('PNX'));
    await admin
      .getByRole('row')
      .filter({ hasText: code('PNX') })
      .getByRole('link', { name: /^Thêm/ })
      .click();
    await admin.getByLabel('Loại').selectOption({ label: 'Chi nhánh' });
    await admin.getByLabel('Mã đơn vị').fill(code('CNX'));
    await admin.getByLabel('Tên', { exact: false }).first().fill('Chi nhánh Đông Anh');
    await admin.getByRole('button', { name: 'Lưu' }).click();
    await expect(admin).toHaveURL(/org-units(\?|$)/);

    await admin.goto('/masterdata/uoms/new');
    await admin.getByLabel('Mã đơn vị tính').fill(code('THUNG'));
    await admin.getByLabel('Tên', { exact: false }).first().fill('Thùng');
    await admin.getByLabel('Số chữ số lẻ của số lượng').selectOption({ label: '0' });
    await admin.getByRole('button', { name: 'Lưu' }).click();
    await expect(admin).toHaveURL(/uoms(\?|$)/);

    await admin.goto('/masterdata/warehouses/new');
    await admin.getByLabel('Mã kho').fill(code('KHOX'));
    await admin.getByLabel('Tên', { exact: false }).first().fill('Kho Đông Anh');
    await pick(admin, 'Đơn vị', code('CNX'));
    await admin.getByRole('button', { name: 'Lưu' }).click();
    await expect(heading(admin)).toHaveText(`${code('KHOX')} · Kho Đông Anh`);
    await admin.getByRole('tab', { name: 'Vị trí' }).click();
    await admin.getByRole('link', { name: 'Thêm khu' }).click();
    await admin.getByLabel('Mã vị trí').fill('A');
    await admin.getByLabel('Tên', { exact: false }).first().fill('Khu A');
    await admin.getByRole('button', { name: 'Lưu' }).click();
    await expect(admin.getByRole('row').filter({ hasText: 'Khu A' })).toBeVisible();
  });

  await test.step('Quản trị nhập mặt hàng: thấy đúng dòng lỗi, nạp tệp đã sửa, ghi, tìm không dấu', async () => {
    const header = 'code,name,item_type,base_uom_code';
    const good = `${code('TU')},Tủ gỗ sồi,FINISHED_GOOD,${code('CAI')}`;
    await admin.goto('/masterdata/items');
    await admin.getByRole('link', { name: 'Nhập từ tệp' }).last().click();
    await expect(heading(admin)).toHaveText('Nhập từ tệp: Mặt hàng');
    const template = admin.waitForEvent('download');
    await admin.getByRole('button', { name: 'Mẫu Excel' }).click();
    expect((await template).suggestedFilename()).toBe('mau-item.xlsx');

    await chooseCsv(admin, 'mat-hang.csv', [
      header,
      good,
      `${code('KE')},Kệ gỗ,FINISHED_GOOD,KHONG-CO`,
      `${code('TU')},Tủ trùng mã,FINISHED_GOOD,${code('CAI')}`,
    ]);
    await expect(admin.locator('mep-page-header')).toContainText('Tệp có 2 dòng lỗi');
    await expect(admin.getByRole('row').filter({ hasText: 'KHONG-CO' })).toContainText('base_uom_code');
    await expect(admin.getByRole('button', { name: /^Ghi/ })).toHaveCount(0);

    await admin.getByRole('button', { name: 'Nạp tệp khác' }).click();
    await chooseCsv(admin, 'mat-hang.csv', [header, good, `${code('KE')},Kệ gỗ,FINISHED_GOOD,${code('CAI')}`]);
    await admin.getByRole('button', { name: 'Ghi 2 dòng' }).click();
    await dialog(admin).getByRole('button', { name: 'Ghi' }).click();
    await admin.getByRole('link', { name: 'Xem mặt hàng' }).click();
    await admin.getByRole('searchbox').fill(`tu go soi ${run}`);
    await admin.getByRole('link', { name: code('TU') }).click();
    await expect(heading(admin)).toHaveText(`${code('TU')} · Tủ gỗ sồi`);
  });

  await test.step('Quản trị thêm quy đổi 1 Thùng = 24 Cái và một mã vạch', async () => {
    await admin.getByRole('tab', { name: 'Đơn vị quy đổi' }).click();
    await admin.getByRole('button', { name: 'Thêm đơn vị quy đổi' }).click();
    await pick(admin, 'Đơn vị tính', code('THUNG'));
    await admin.getByLabel('Hệ số').fill('24');
    await admin.getByRole('button', { name: 'Lưu' }).click();
    await expect(admin.getByRole('list', { name: 'Đơn vị quy đổi' })).toContainText('24');
    await admin.getByRole('tab', { name: 'Mã vạch' }).click();
    await admin.getByLabel('Mã vạch', { exact: false }).last().fill(`893${run}`);
    await admin.getByRole('button', { name: 'Thêm', exact: true }).click();
    await expect(admin.getByRole('list', { name: 'Mã vạch' })).toContainText(`893${run}`);
  });

  await test.step('Nhân viên mua hàng nhập nhà cung cấp; kế toán trưởng duyệt từ hàng chờ', async () => {
    const buyer = await signIn(browser, company.buyer, '/imports/new/SUPPLIER');
    await expect(buyer.locator('mep-page-header')).toContainText('Bạn không tự duyệt được');
    await chooseCsv(buyer, 'nha-cung-cap.csv', [
      'code,name,tax_code,payment_term_days',
      `${code('NCC')},Gỗ Bình Minh,${taxCode},45`,
    ]);
    await buyer.getByRole('button', { name: 'Ghi 1 dòng' }).click();
    await dialog(buyer).getByRole('button', { name: 'Ghi' }).click();
    await buyer.getByRole('link', { name: 'Xem nhà cung cấp chờ duyệt' }).click();
    await buyer.getByRole('link', { name: code('NCC') }).click();
    await expect(heading(buyer)).toHaveText(`${code('NCC')} · Gỗ Bình Minh`);
    await expect(buyer.getByRole('button', { name: 'Duyệt' })).toHaveCount(0);

    const chief = await signIn(browser, company.chief, '/approvals');
    await chief
      .getByRole('row')
      .filter({ hasText: code('NCC') })
      .getByRole('link')
      .click();
    await chief.getByRole('button', { name: 'Duyệt', exact: true }).click();
    await dialog(chief).getByRole('button', { name: 'Duyệt' }).click();
    await expect(chief.locator('mep-page-header')).toContainText('Đang dùng');
    await expect(chief.locator('dl')).toContainText(NAMES.buyer);
  });

  await test.step('Kế toán viên đề nghị liên kết cặp được gợi ý; kế toán trưởng duyệt', async () => {
    const seller = await signIn(browser, company.seller, '/masterdata/customers/new');
    await seller.getByLabel('Mã khách hàng').fill(code('KH'));
    await seller.getByLabel('Tên', { exact: false }).first().fill('Gỗ Bình Minh');
    await seller.getByLabel('Mã số thuế').fill(taxCode);
    await seller.getByRole('button', { name: 'Lưu' }).click();
    await expect(heading(seller)).toContainText(code('KH'));
    const chief = await signIn(browser, company.chief, new URL(seller.url()).pathname);
    await chief.getByRole('button', { name: 'Duyệt', exact: true }).click();
    await dialog(chief).getByRole('button', { name: 'Duyệt' }).click();
    await expect(chief.locator('mep-page-header')).toContainText('Đang dùng');

    const accountant = await signIn(browser, company.accountant, '/masterdata/partner-links');
    await accountant.getByRole('button', { name: `Đề nghị liên kết ${code('KH')} với ${code('NCC')}` }).click();
    await accountant.getByRole('button', { name: 'Gửi đề nghị' }).click();
    const proposed = accountant.getByRole('row').filter({ hasText: taxCode });
    await expect(proposed).toContainText('Chờ duyệt');

    await chief.goto('/approvals?type=CUSTOMER_SUPPLIER_LINK');
    await chief.getByRole('row').filter({ hasText: 'Gỗ Bình Minh' }).first().getByRole('link').click();
    await chief.getByRole('button', { name: 'Duyệt', exact: true }).click();
    await dialog(chief).getByRole('button', { name: 'Duyệt' }).click();
    await expect(chief.locator('mep-page-header')).toContainText('Đang hiệu lực');
  });

  await test.step('Nhân viên bán hàng chỉ thấy loại tệp mình tạo được, không thấy lần nhập của bộ phận khác', async () => {
    const seller = await signIn(browser, company.seller, '/imports');
    const kinds = seller.getByTestId('import-kinds').getByRole('link');
    // Tồn kho đầu kỳ có ở đây vì vai trò bán hàng lập được phiếu kho (đề nghị giao hàng); phiếu nhập từ tệp vẫn chờ Thủ kho duyệt.
    await expect(kinds).toHaveText(['Khách hàng', 'Số dư đầu kỳ: tồn kho', 'Số dư đầu kỳ: đơn bán đang dở']);
    await expect(seller.getByText('nha-cung-cap.csv')).toHaveCount(0);
    await expect(seller.getByText('Chưa có lần nhập nào.')).toBeVisible();
  });
});
