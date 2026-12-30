import { expect, test, type Page } from '@playwright/test';
import { type Company, coreAs, createCompany, userToken } from './company';
import { signIn } from './sign-in';

let company: Company;

test.beforeAll(async ({ browser }) => {
  test.setTimeout(240_000);
  company = await createCompany(browser);
});

/** Gõ vào ô tra cứu rồi chọn gợi ý đầu. */
async function pick(page: Page, label: string, text: string): Promise<void> {
  await page.getByRole('combobox', { name: label }).fill(text);
  const suggestions = page.locator('[role="option"]');
  await suggestions.filter({ hasText: text }).click();
  await expect(suggestions).toHaveCount(0);
}

/** Bấm nút của trang, rồi nút cùng việc trong hộp thoại. */
async function confirm(page: Page, button: string): Promise<void> {
  await page.getByRole('button', { name: button, exact: true }).click();
  const dialog = page.getByRole('dialog');
  await dialog.getByRole('button', { name: button, exact: true }).click();
  await expect(dialog).toHaveCount(0);
}

const title = (page: Page) => page.getByRole('heading', { level: 1 });

/** Phần đầu của luồng mua (thiết kế C2, mục 9), bằng vai trò mẫu thật: đề nghị mua → hỏi giá hai nơi → đơn mua → sẵn sàng nhập kho. */
test('mua: đề nghị mua, hỏi giá hai nơi, chọn nơi rẻ hơn, duyệt đơn; và lập đơn thẳng từ đề nghị', async ({
  browser,
}) => {
  test.setTimeout(240_000);
  const buy = coreAs(await userToken(browser, company.buyer));
  const lead = coreAs(await userToken(browser, company.director));
  const cheap = `Gỗ An Phát ${company.run}`;
  const dear = `Gỗ Bình Minh ${company.run}`;

  for (const [code, name] of [
    ['NCCA', cheap],
    ['NCCB', dear],
  ] as const) {
    const { id } = await buy<{ id: string }>('POST', '/api/suppliers', {
      code: `${code}-${company.run}`,
      name,
      address: null,
      paymentTermDays: 30,
      rating: null,
      taxCode: null,
    });
    await lead('POST', `/api/suppliers/${id}/approve`, undefined, `/api/suppliers/${id}`);
  }
  const buyer = await signIn(browser, company.buyer, '/purchasing');
  const director = await signIn(browser, company.director, '/');

  /** Phòng mua lập đề nghị, Giám đốc duyệt ở trang của nó. */
  async function requisition(description: string, lines: [string, string][]): Promise<void> {
    await buyer.goto('/purchasing/requisitions/new');
    await pick(buyer, 'Bộ phận cần hàng', `CNA-${company.run}`);
    await buyer.getByLabel('Mua để làm gì').fill(description);
    for (const [index, [item, quantity]] of lines.entries()) {
      await pick(buyer, `Mặt hàng, dòng ${index + 1}`, item);
      await expect(buyer.getByLabel(`ĐVT, dòng ${index + 1}`).locator('option:checked')).toHaveText('Cái');
      await buyer.getByLabel(`Số lượng, dòng ${index + 1}`).fill(quantity);
      await buyer.getByLabel(`Số lượng, dòng ${index + 1}`).press('Enter');
    }
    await buyer.getByRole('button', { name: 'Lưu nháp' }).click();
    await expect(title(buyer)).toHaveText('Đề nghị mua chưa có số');
    await confirm(buyer, 'Gửi duyệt');
    await expect(buyer.locator('mep-approval-note')).toContainText('Đang chờ duyệt');
    await director.goto(new URL(buyer.url()).pathname);
    await confirm(director, 'Duyệt');
    await expect(title(director)).toHaveText(/^Đề nghị mua DNM-\d{4}-\d{6}$/);
    // Trang đang mở tự đổi theo trong một nhịp 15 giây.
    await expect(buyer.getByRole('link', { name: 'Lập đơn mua' })).toBeVisible({ timeout: 40_000 });
  }

  await test.step('Đề nghị mua hai mặt hàng, duyệt rồi hỏi giá hai nơi', async () => {
    await expect(buyer.locator('mep-module-pages')).toContainText('Yêu cầu báo giá');
    await requisition('Bàn ghế cho văn phòng', [
      [company.chair, '10'],
      [company.table, '4'],
    ]);
    await buyer.getByRole('link', { name: 'Hỏi giá', exact: true }).click();
    await expect(title(buyer)).toHaveText(/^Hỏi giá theo DNM-/);
    await expect(buyer.getByLabel('Mã', { exact: false }).first()).toHaveValue(/^HG-DNM-/);
    await pick(buyer, 'Nhà cung cấp 1', cheap);
    await buyer.getByRole('button', { name: '+ Thêm nhà cung cấp' }).click();
    await pick(buyer, 'Nhà cung cấp 2', dear);
    await buyer.getByRole('button', { name: 'Lưu', exact: true }).click();
    await expect(title(buyer)).toHaveText(/^Yêu cầu báo giá HG-DNM-/);
  });

  await test.step('Ghi giá từng nơi, bảng so sánh chỉ ra giá thấp nhất', async () => {
    const quote = async (supplier: string, prices: string[]) => {
      await buyer.getByRole('columnheader').filter({ hasText: supplier }).getByRole('button').click();
      for (const [index, price] of prices.entries()) {
        await buyer.getByLabel(`Đơn giá, chưa thuế, dòng ${index + 1}`).fill(price);
      }
      await buyer.getByRole('button', { name: 'Lưu báo giá' }).click();
      await expect(buyer.locator('mep-rfq-price-table')).toBeVisible();
    };
    await quote(cheap, ['95.000', '300.000']);
    await quote(dear, ['90.000', '350.000']);
    const total = buyer.getByRole('row').filter({ hasText: 'Tổng trước thuế' });
    await expect(total.getByRole('cell').first()).toContainText('2.150.000');
    await expect(total.getByRole('cell').first()).toContainText('Thấp nhất');
    await expect(total.getByRole('cell').nth(1)).toHaveText('2.300.000');
  });

  await test.step('Chọn nơi rẻ hơn thì có đơn mua nháp đúng giá; gửi duyệt, Giám đốc duyệt', async () => {
    await buyer.getByRole('button', { name: 'Chọn nhà cung cấp' }).click();
    await buyer.getByRole('radio', { name: cheap }).check();
    await pick(buyer, 'Kho nhận', company.warehouse);
    await buyer.getByRole('button', { name: 'Chọn và lập đơn mua' }).click();
    await expect(title(buyer)).toHaveText('Đơn mua chưa có số');
    await expect(buyer.locator('dl.mep-totals')).toContainText('2.150.000');
    await expect(buyer.getByTestId('related').getByRole('listitem')).toHaveCount(2);
    await confirm(buyer, 'Gửi duyệt');
    await director.goto(new URL(buyer.url()).pathname);
    await confirm(director, 'Duyệt');
    await expect(title(director)).toHaveText(/^Đơn mua DMH-\d{4}-\d{6}$/);
  });

  await test.step('Đơn đã duyệt: lập phiếu nhập ngay từ đơn, phiếu hiện ở chứng từ liên quan', async () => {
    const orderPath = new URL(buyer.url()).pathname;
    await buyer.getByRole('link', { name: 'Lập phiếu nhập' }).click({ timeout: 40_000 });
    await expect(title(buyer)).toHaveText('Lập phiếu nhập kho: nhập mua');
    await buyer.getByRole('button', { name: 'Lưu nháp' }).click();
    await expect(title(buyer)).toHaveText('Phiếu nhập kho chưa có số');
    const { pathname } = new URL(buyer.url());
    await buyer.goto(orderPath);
    await expect(buyer.getByTestId('related').getByRole('listitem')).toHaveCount(3);
    await expect(buyer.getByTestId('related').locator(`a[href="${pathname}"]`)).toBeVisible();
    await expect(buyer.locator('[data-field="receivedQuantity"]').first()).toContainText('0 / 10');
  });

  await test.step('Lập đơn thẳng từ đề nghị: chỉ hỏi nơi mua và kho, rồi mở đơn để điền giá', async () => {
    await requisition('Ghế dự phòng', [[company.chair, '5']]);
    const requisitionPath = new URL(buyer.url()).pathname;
    await buyer.getByRole('link', { name: 'Lập đơn mua' }).click();
    await pick(buyer, 'Nhà cung cấp', dear);
    await pick(buyer, 'Kho nhận', company.warehouse);
    await buyer.getByRole('button', { name: 'Lập đơn và điền giá' }).click();
    await expect(buyer.getByLabel('Đơn giá, dòng 1')).toHaveValue('');
    await buyer.getByLabel('Đơn giá, dòng 1').fill('92.000');
    await buyer.getByRole('button', { name: 'Lưu nháp' }).click();
    await expect(buyer.locator('dl.mep-totals')).toContainText('460.000');
    await buyer.goto(requisitionPath);
    await expect(buyer.getByTestId('requisition-order').getByRole('link')).toBeVisible();
    await expect(buyer.getByRole('link', { name: 'Lập đơn mua' })).toHaveCount(0);
  });
});
