import { expect, test, type Page } from '@playwright/test';
import { type Company, coreAs, createCompany, NAMES, userToken } from './company';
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
/** Bộ hạch toán chạy ở core-worker, rồi trang tự đổi theo trong một nhịp 15 giây. */
const POSTED_WITHIN = { timeout: 60_000 };

/** Cả luồng mua (thiết kế C2, mục 9), bằng vai trò mẫu thật: từ đề nghị mua tới hóa đơn, trả hàng và giảm công nợ. */
test('mua: đề nghị, hỏi giá, đơn mua, nhận hàng, hóa đơn lệch giá, trả hàng và giảm công nợ', async ({ browser }) => {
  test.setTimeout(480_000);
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
  // Ghi sổ cần kỳ kế toán đang mở; bộ kiểm chạy lại trên cùng database thì năm đã có.
  const chiefApi = coreAs(await userToken(browser, company.chief));
  const year = new Date(Date.now() + 7 * 3_600_000).getUTCFullYear();
  if ((await chiefApi<object[]>('GET', `/api/fiscal-periods?year=${year}`)).length === 0) {
    await chiefApi('POST', '/api/fiscal-years', { year });
  }
  const foreman = await signIn(browser, company.foreman, '/purchasing');
  const buyer = await signIn(browser, company.buyer, '/purchasing');
  const director = await signIn(browser, company.director, '/');
  let orderPath = '';
  let movePath = '';
  let invoicePath = '';

  /** Quản đốc lập đề nghị, Giám đốc duyệt, phòng mua mở ra làm tiếp. */
  async function requisition(description: string, lines: [string, string][]): Promise<void> {
    await foreman.goto('/purchasing/requisitions/new');
    await pick(foreman, 'Bộ phận cần hàng', `CNA-${company.run}`);
    await foreman.getByLabel('Mua để làm gì').fill(description);
    for (const [index, [item, quantity]] of lines.entries()) {
      await pick(foreman, `Mặt hàng, dòng ${index + 1}`, item);
      await expect(foreman.getByLabel(`ĐVT, dòng ${index + 1}`).locator('option:checked')).toHaveText('Cái');
      await foreman.getByLabel(`Số lượng, dòng ${index + 1}`).fill(quantity);
      await foreman.getByLabel(`Số lượng, dòng ${index + 1}`).press('Enter');
    }
    await foreman.getByRole('button', { name: 'Lưu nháp' }).click();
    await expect(title(foreman)).toHaveText('Đề nghị mua chưa có số');
    await confirm(foreman, 'Gửi duyệt');
    await expect(foreman.locator('mep-approval-note')).toContainText('Đang chờ duyệt');
    await director.goto(pathOf(foreman));
    await confirm(director, 'Duyệt');
    await expect(title(director)).toHaveText(/^Đề nghị mua DNM-\d{4}-\d{6}$/);
    // Trang đang mở của người lập tự đổi theo trong một nhịp 15 giây.
    await expect(title(foreman)).toHaveText(/^Đề nghị mua DNM-/, { timeout: 40_000 });
    await expect(foreman.getByRole('link', { name: 'Lập đơn mua' })).toHaveCount(0);
    await buyer.goto(pathOf(foreman));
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
    await director.goto(pathOf(buyer));
    await confirm(director, 'Duyệt');
    await expect(title(director)).toHaveText(/^Đơn mua DMH-\d{4}-\d{6}$/);
  });

  await test.step('Đơn đã duyệt: lập phiếu nhập ngay từ đơn, phiếu hiện ở chứng từ liên quan', async () => {
    orderPath = pathOf(buyer);
    await buyer.getByRole('link', { name: 'Lập phiếu nhập' }).click({ timeout: 40_000 });
    await expect(title(buyer)).toHaveText('Lập phiếu nhập kho: nhập mua');
    await buyer.getByRole('button', { name: 'Lưu nháp' }).click();
    await expect(title(buyer)).toHaveText('Phiếu nhập kho chưa có số');
    movePath = pathOf(buyer);
    await buyer.goto(orderPath);
    await expect(buyer.getByTestId('related').getByRole('listitem')).toHaveCount(3);
    await expect(buyer.getByTestId('related').locator(`a[href="${movePath}"]`)).toBeVisible();
    await expect(buyer.locator('[data-field="receivedQuantity"]').first()).toContainText('0 / 10');
  });

  const keeper = await signIn(browser, company.keeper, '/inventory/work');
  await test.step('Thủ kho đếm thấy hàng hỏng nên trả về; phòng mua sửa số không đạt; thủ kho xác nhận', async () => {
    await buyer.goto(movePath);
    await confirm(buyer, 'Gửi duyệt');
    await keeper.goto(movePath);
    await confirm(keeper, 'Trả về Nháp', 'Trả về', 'Hai ghế gãy chân');
    await expect(buyer.locator('mep-document-status')).toContainText('Nháp', { timeout: 40_000 });
    await buyer.getByRole('button', { name: 'Sửa', exact: true }).click();
    await buyer.getByLabel('Số đạt, dòng 1').fill('8');
    await buyer.getByLabel('Không đạt, dòng 1').fill('2');
    await buyer.getByRole('button', { name: 'Lưu nháp' }).click();
    await confirm(buyer, 'Gửi duyệt');
    await keeper.goto(movePath);
    await confirm(keeper, 'Xác nhận');
    await expect(title(keeper)).toHaveText(/^Phiếu nhập kho PNK-/);
  });

  const accountant = await signIn(browser, company.accountant, '/purchasing/invoices?tab=awaiting');
  const chief = await signIn(browser, company.chief, '/');
  await test.step('Kế toán lập hóa đơn từ danh sách chờ; đơn giá cao hơn đơn mua thì báo cần thêm cấp duyệt', async () => {
    await accountant.getByRole('row').filter({ hasText: cheap }).getByRole('link', { name: 'Lập hóa đơn' }).click();
    await expect(accountant.getByLabel('Số lượng, dòng 1')).toHaveValue('8');
    await expect(accountant.getByLabel('Đơn giá, dòng 1')).toHaveValue('95.000');
    await expect(accountant.getByTestId('invoice-variance')).toHaveCount(0);
    await accountant.getByLabel('Đơn giá, dòng 1').fill('97.000');
    await expect(accountant.getByRole('row').nth(1)).toContainText('Đơn mua 95.000, lệch +2,11%');
    await expect(accountant.getByTestId('invoice-variance')).toContainText('cần thêm một cấp duyệt');
    await accountant.getByLabel('Ký hiệu hóa đơn').fill('1C26TAP');
    await accountant.getByLabel('Số hóa đơn').fill('125');
    await accountant.getByLabel('Diễn giải').fill('Bàn ghế văn phòng');
    await accountant.getByRole('button', { name: 'Lưu nháp' }).click();
    await expect(title(accountant)).toHaveText('Hóa đơn mua chưa có số');
    await expect(accountant.locator('dl.mep-totals')).toContainText('1.976.000');
    await expect(accountant.locator('.mep-facts')).toContainText('1C26TAP 125');
    await confirm(accountant, 'Gửi duyệt');
    invoicePath = pathOf(accountant);
  });

  await test.step('Kế toán trưởng duyệt cấp một, Giám đốc duyệt cấp thêm vì lệch giá; hóa đơn vào sổ', async () => {
    await chief.goto(invoicePath);
    await expect(chief.getByTestId('invoice-variance')).toContainText('có thêm một cấp duyệt');
    await confirm(chief, 'Duyệt');
    await expect(chief.locator('mep-document-status')).toContainText('Chờ duyệt');
    await director.goto(invoicePath);
    await confirm(director, 'Duyệt');
    await expect(title(director)).toHaveText(/^Hóa đơn mua HDMV-\d{4}-\d{6}$/);
    await expect(accountant.locator('mep-document-status')).toContainText('Đã ghi sổ', POSTED_WITHIN);
    await expect(accountant.getByRole('link', { name: 'Lập giảm công nợ' })).toBeVisible();
    await expect(accountant.getByRole('button', { name: 'Lập phiếu đảo' })).toBeVisible();
  });

  await test.step('Trả hai ghế: phòng mua lập phiếu xuất trả từ đơn mua, thủ kho xác nhận', async () => {
    await buyer.goto(orderPath);
    await expect(buyer.getByRole('row').filter({ hasText: 'Đủ chứng từ' })).toHaveCount(2);
    await buyer.getByRole('link', { name: 'Trả hàng' }).click();
    await buyer.getByLabel('Số lượng, dòng 1').fill('2');
    await buyer.getByRole('button', { name: 'Xóa dòng 2' }).click();
    await buyer.getByRole('button', { name: 'Lưu nháp' }).click();
    await expect(title(buyer)).toHaveText('Phiếu xuất kho chưa có số');
    await confirm(buyer, 'Gửi duyệt');
    await keeper.goto(pathOf(buyer));
    await confirm(keeper, 'Xác nhận');
    await expect(title(keeper)).toHaveText(/^Phiếu xuất kho PXK-/);
  });

  await test.step('Đơn mua nói còn chờ hóa đơn điều chỉnh; kế toán lập giảm công nợ, kế toán trưởng duyệt', async () => {
    await accountant.goto(orderPath);
    await expect(accountant.getByText('Đã trả 2, chờ hóa đơn điều chỉnh cho 2')).toBeVisible();
    await accountant.getByRole('link', { name: 'Lập giảm công nợ' }).click();
    await expect(accountant.getByLabel('Chọn, dòng 1')).toBeChecked();
    await expect(accountant.getByLabel('Chọn, dòng 2')).not.toBeChecked();
    await expect(accountant.getByLabel('Số trả, dòng 1')).toHaveValue('2');
    await accountant.getByLabel('Số hóa đơn điều chỉnh').fill('126');
    await accountant.getByLabel('Diễn giải').fill('Trả hai ghế nứt mặt');
    await accountant.getByRole('button', { name: 'Lưu nháp' }).click();
    await expect(title(accountant)).toHaveText('Giảm công nợ nhà cung cấp chưa có số');
    await expect(accountant.locator('dl.mep-totals')).toContainText('194.000');
    await confirm(accountant, 'Gửi duyệt');
    await chief.goto(pathOf(accountant));
    await expect(chief.locator('mep-approval-note')).toContainText(NAMES.accountant);
    await confirm(chief, 'Duyệt');
    await expect(title(chief)).toHaveText(/^Giảm công nợ nhà cung cấp GCN-\d{4}-\d{6}$/);
    await expect(chief.locator('mep-document-status')).toContainText('Đã ghi sổ', POSTED_WITHIN);
    await accountant.goto(orderPath);
    await expect(accountant.getByRole('row').filter({ hasText: 'Đủ chứng từ' })).toHaveCount(2);
    // Hỏi giá, đề nghị mua, phiếu nhập, phiếu xuất trả, hóa đơn, giảm công nợ.
    await expect(accountant.getByTestId('related').getByRole('listitem')).toHaveCount(6);
  });

  await test.step('Lập đơn thẳng từ đề nghị: chỉ hỏi nơi mua và kho, rồi mở đơn để điền giá', async () => {
    await requisition('Ghế dự phòng', [[company.chair, '5']]);
    const requisitionPath = pathOf(buyer);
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
