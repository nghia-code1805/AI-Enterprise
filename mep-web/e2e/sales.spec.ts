import { expect, test, type Page } from '@playwright/test';
import { type Company, createCompany, NAMES } from './company';
import { signIn } from './sign-in';

let company: Company;

test.beforeAll(async ({ browser }) => {
  test.setTimeout(240_000);
  company = await createCompany(browser);
});

/** Gõ vào ô tra cứu đang có con trỏ rồi chọn gợi ý đầu, chỉ bằng bàn phím. */
async function pick(page: Page, text: string): Promise<void> {
  await page.keyboard.type(text);
  // Gợi ý của ô tra cứu, không phải `<option>` của ô chọn đơn vị tính.
  const suggestions = page.locator('[role="option"]');
  await expect(suggestions.filter({ hasText: text })).toBeVisible();
  await page.keyboard.press('ArrowDown');
  await page.keyboard.press('Enter');
  await expect(suggestions).toHaveCount(0);
}

/** `Tab` tới đúng phần tử, như người chỉ dùng bàn phím. */
async function tabTo(page: Page, name: string): Promise<void> {
  const focused = () =>
    page.evaluate(() => {
      const active = document.activeElement as HTMLInputElement | null;
      return `${active?.labels?.[0]?.textContent ?? ''} ${active?.textContent ?? ''}`;
    });
  for (let presses = 0; presses < 40; presses++) {
    if ((await focused()).includes(name)) {
      return;
    }
    await page.keyboard.press('Tab');
  }
  throw new Error(`Bấm Tab 40 lần không tới "${name}".`);
}

async function newOrder(page: Page, customer: string, description: string, lines: [string, string, string][]) {
  await page.goto('/sales/orders/new');
  await page.getByLabel('Khách hàng').focus();
  await pick(page, customer);
  await tabTo(page, 'Kho xuất');
  await pick(page, company.warehouse);
  await tabTo(page, 'Diễn giải');
  await page.keyboard.type(description);
  await tabTo(page, 'Mặt hàng, dòng 1');
  for (const [index, [item, quantity, price]] of lines.entries()) {
    await pick(page, item);
    // Đơn vị tính cơ sở được điền sẵn.
    await expect(page.getByLabel(`ĐVT, dòng ${index + 1}`).locator('option:checked')).toHaveText('Cái');
    await tabTo(page, `Số lượng, dòng ${index + 1}`);
    await page.keyboard.type(quantity);
    await page.keyboard.press('Tab');
    await page.keyboard.type(price);
    // Enter ở dòng cuối thêm dòng mới và đứng ở ô mặt hàng của nó.
    await page.keyboard.press('Enter');
    await expect(page.getByLabel(`Mặt hàng, dòng ${index + 2}`)).toBeFocused();
  }
  await tabTo(page, 'Lưu nháp');
  await page.keyboard.press('Enter');
  await expect(page.getByRole('heading', { level: 1 })).toHaveText('Đơn bán chưa có số');
}

async function submit(page: Page): Promise<void> {
  await page.getByRole('button', { name: 'Gửi duyệt' }).press('Enter');
  await page.getByRole('dialog').getByRole('button', { name: 'Gửi duyệt' }).press('Enter');
  await expect(page.locator('mep-approval-note')).toContainText('Đang chờ duyệt: Trưởng phòng kinh doanh');
}

/** Cổng của C1 lát 1 (thiết kế, mục 8): từ khách hàng mới tới đơn bán có số, bằng vai trò mẫu thật. */
test('đơn bán: lập bằng bàn phím, trả về, sửa, duyệt, phạm vi chi nhánh, sửa đồng thời', async ({ browser }) => {
  test.setTimeout(240_000);
  const customer = `KHE2E-${company.run}`.toUpperCase();
  const seller = await signIn(browser, company.seller, '/');
  const manager = await signIn(browser, company.manager, '/');

  await test.step('Nhân viên tạo khách hàng, trưởng phòng duyệt từ trang chủ; Giám đốc duyệt hạn mức', async () => {
    await expect(seller.getByTestId('user-name')).toContainText(NAMES.seller);
    await expect(seller.getByTestId('home-inbox')).toHaveCount(0);
    await seller.goto('/masterdata/customers/new');
    await seller.getByLabel('Mã khách hàng').fill(customer);
    await seller.getByLabel('Tên', { exact: false }).first().fill('Nội thất Hòa Bình');
    await seller.getByRole('button', { name: 'Lưu' }).click();
    await expect(seller.getByRole('heading', { level: 1 })).toContainText(customer);

    // Không tải lại trang: việc mới tự hiện ra trong một nhịp 15 giây của change feed.
    const row = manager.getByTestId('home-inbox').getByRole('row').filter({ hasText: customer });
    await expect(row).toBeVisible({ timeout: 40_000 });
    await expect(manager.getByTestId('nav-badge')).toBeVisible();
    await row.getByRole('link', { name: 'Khách hàng mới' }).click();
    await manager.getByRole('button', { name: 'Duyệt', exact: true }).click();
    await manager.getByRole('dialog').getByRole('button', { name: 'Duyệt' }).click();
    await expect(manager.locator('mep-page-header')).toContainText('Đang dùng');
    await expect(manager.locator('dl')).toContainText(NAMES.seller);

    await manager.getByRole('tab', { name: 'Hạn mức công nợ' }).click();
    await manager.getByLabel('Hạn mức mới').fill('50.000.000');
    await manager.getByLabel('Lý do tăng hạn mức').fill('Khách mua bàn ghế theo đợt');
    await manager.getByRole('button', { name: 'Gửi đề nghị tăng' }).click();
    await expect(manager.locator('mep-change-list')).toContainText('50.000.000 đ');

    const director = await signIn(browser, company.director, '/');
    await director.getByTestId('home-inbox').getByRole('row').filter({ hasText: customer }).getByRole('link').click();
    await director.locator('mep-change-list').getByRole('button', { name: 'Duyệt' }).click();
    await director.getByRole('dialog').getByRole('button', { name: 'Duyệt' }).click();
    await expect(director.getByTestId('credit-limit')).toHaveText('50.000.000 đ');
    await director.context().close();
  });

  await test.step('Nhân viên lập đơn hai dòng chỉ bằng bàn phím rồi gửi duyệt', async () => {
    await newOrder(seller, customer, 'Đơn bàn ghế đợt 1', [
      [company.chair, '10', '100000'],
      [company.table, '2', '1.500.000'],
    ]);
    await expect(seller.locator('dl.mep-order-totals')).toContainText('4.000.000');
    await submit(seller);
    // Kho trống nên có cảnh báo thiếu hàng, không chặn.
    await expect(seller.getByTestId('order-shortages')).toContainText('Ghế gỗ');
    await expect(seller.getByRole('button', { name: 'Duyệt' })).toHaveCount(0);
  });
  const orderPath = new URL(seller.url()).pathname;

  await test.step('Trưởng phòng thấy đơn ở trang chủ và trả về kèm ý kiến', async () => {
    await manager.goto('/');
    const row = manager.getByTestId('home-inbox').getByRole('row').filter({ hasText: 'Đơn bàn ghế đợt 1' });
    await expect(row).toContainText(NAMES.seller);
    await row.getByRole('link', { name: 'Đơn bán' }).click();
    await expect(manager.locator('mep-approval-note')).toContainText(NAMES.seller);
    await manager.getByRole('button', { name: 'Trả về Nháp' }).click();
    const dialog = manager.getByRole('dialog');
    await dialog.getByRole('textbox').fill('Giảm còn 8 ghế giúp tôi');
    await dialog.getByRole('button', { name: 'Trả về' }).click();
    await expect(manager.locator('mep-document-status')).toContainText('Nháp');
  });

  await test.step('Nhân viên thấy ở mục bị trả về, sửa rồi gửi lại; một trưởng phòng khác duyệt, đơn có số', async () => {
    await seller.goto('/');
    const row = seller.getByTestId('mine-RETURNED').getByRole('row').filter({ hasText: 'Giảm còn 8 ghế giúp tôi' });
    await expect(row).toContainText(NAMES.manager);
    await row.getByRole('link', { name: 'Đơn bán' }).click();
    await seller.getByRole('button', { name: 'Sửa' }).click();
    await seller.getByLabel('Số lượng, dòng 1').fill('8');
    await seller.getByRole('button', { name: 'Lưu nháp' }).click();
    await expect(seller.locator('dl.mep-order-totals')).toContainText('3.800.000');
    await submit(seller);

    // Người đã trả về không duyệt lượt sau (ADR 0022): trang nói rõ, và đơn không nằm trong hàng chờ của người đó.
    await expect(manager.getByTestId('approve-blocked')).toContainText('Bạn từng trả chứng từ này về nháp', {
      timeout: 40_000,
    });
    await expect(manager.getByRole('button', { name: 'Duyệt', exact: true })).toHaveCount(0);

    const deputy = await signIn(browser, company.deputy, '/approvals');
    await deputy.getByRole('row').filter({ hasText: 'Đơn bàn ghế đợt 1' }).getByRole('link').click();
    await deputy.getByRole('button', { name: 'Duyệt', exact: true }).click();
    await deputy.getByRole('dialog').getByRole('button', { name: 'Duyệt' }).click();
    await expect(deputy.getByRole('heading', { level: 1 })).toHaveText(/^Đơn bán DBH-\d{4}-\d{6}$/);
    await expect(deputy.locator('mep-approval-history')).toContainText('Giảm còn 8 ghế giúp tôi');
  });

  await test.step('Người chi nhánh B không thấy đơn, mở thẳng thì báo không tìm thấy', async () => {
    const outsider = await signIn(browser, company.outsider, '/sales/orders');
    await expect(outsider.getByText('Chưa có đơn bán nào trong khoảng ngày này.')).toBeVisible();
    await outsider.goto(orderPath);
    await expect(outsider.getByText('Không mở được đơn bán.')).toBeVisible();
    await expect(outsider.getByText('Đơn bàn ghế đợt 1')).toHaveCount(0);
  });

  await test.step('Hai người cùng sửa một đơn nháp: người lưu sau được báo, không ghi đè', async () => {
    await newOrder(seller, customer, 'Đơn sửa chung', [[company.chair, '1', '100000']]);
    const colleague = await signIn(browser, company.colleague, new URL(seller.url()).pathname);
    await colleague.getByRole('button', { name: 'Sửa' }).click();
    await seller.getByRole('button', { name: 'Sửa' }).click();
    await seller.getByLabel('Diễn giải').fill('Người bán sửa trước');
    await seller.getByRole('button', { name: 'Lưu nháp' }).click();
    await expect(seller.locator('.mep-facts')).toContainText('Người bán sửa trước');
    await colleague.getByLabel('Diễn giải').fill('Đồng nghiệp sửa sau');
    await colleague.getByRole('button', { name: 'Lưu nháp' }).click();
    await colleague.getByRole('button', { name: 'Tải lại' }).click();
    await expect(colleague.getByLabel('Diễn giải')).toHaveValue('Người bán sửa trước');
  });
});
