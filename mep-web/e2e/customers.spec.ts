import { expect, test, type Browser, type Page } from '@playwright/test';

/** Mã riêng cho mỗi lần chạy: `stack.sh up` cho chạy bộ này nhiều lần trên cùng database. */
const CODE = `KH-${Date.now().toString(36).toUpperCase()}`;

/** Mỗi người một phiên trình duyệt riêng, như hai người ngồi hai máy. */
async function signIn(browser: Browser, user: string, path: string): Promise<Page> {
  const page = await (await browser.newContext()).newPage();
  await page.goto(path);
  await page.locator('#username').fill(user);
  await page.locator('#password').fill(user);
  await page.locator('#kc-login').click();
  await expect(page.getByTestId('user-name')).toBeVisible();
  return page;
}

/** Màn hình khách hàng trên lõi thật: người này lập, người khác duyệt, và hai người cùng sửa. */
test('khách hàng: lập, duyệt bởi người khác, đặt hạn mức, sửa đồng thời', async ({ browser }) => {
  const admin = await signIn(browser, 'admin.a', '/masterdata/customers');

  await test.step('Lập khách hàng: người lập không tự duyệt được', async () => {
    await admin.getByRole('link', { name: 'Thêm khách hàng' }).click();
    await admin.getByLabel('Mã khách hàng').fill(CODE);
    await admin.getByLabel('Tên', { exact: false }).first().fill('Cơ khí Đại Phát');
    await admin.getByLabel('Số ngày được nợ').fill('30');
    await admin.getByRole('button', { name: 'Lưu' }).click();
    await expect(admin.getByRole('heading', { level: 1 })).toHaveText(`${CODE} · Cơ khí Đại Phát`);
    await expect(admin.getByRole('button', { name: 'Duyệt' })).toHaveCount(0);
  });

  const manager = await signIn(browser, 'salesmgr.a', '/masterdata/customers?status=DRAFT');

  await test.step('Người khác tìm không dấu, mở từ danh sách và duyệt', async () => {
    await manager.getByRole('searchbox').fill('co khi dai phat');
    await expect(manager).toHaveURL(/q=co/);
    await manager.getByRole('link', { name: CODE }).click();
    await manager.getByRole('button', { name: 'Duyệt' }).click();
    await manager.getByRole('dialog').getByRole('button', { name: 'Duyệt' }).click();
    await expect(manager.locator('mep-page-header')).toContainText('Đang dùng');
    // Không kiểm tên người tạo, người duyệt: người dùng mẫu của bản dev không có hồ sơ `plt.app_user`.
  });

  await test.step('Tăng hạn mức thành đề nghị; người đề nghị chỉ hủy được', async () => {
    await manager.getByRole('tab', { name: 'Hạn mức công nợ' }).click();
    await expect(manager).toHaveURL(/tab=credit/);
    await manager.getByLabel('Hạn mức mới').fill('500.000.000');
    await manager.getByLabel('Lý do tăng hạn mức').fill('Khách mua thêm từ quý tới');
    await manager.getByRole('button', { name: 'Gửi đề nghị tăng' }).click();
    await expect(manager.locator('mep-change-list')).toContainText('500.000.000 đ');
    await expect(manager.getByTestId('credit-limit')).toHaveText('0 đ');
    await expect(manager.getByRole('button', { name: 'Hủy đề nghị' })).toBeVisible();
  });

  await test.step('Hai người cùng sửa: người lưu sau được báo, không ghi đè', async () => {
    const second = await signIn(browser, 'admin.a', new URL(admin.url()).pathname);
    for (const page of [admin, second]) {
      await page.reload();
      await page.getByRole('button', { name: 'Sửa', exact: true }).click();
    }
    await admin.getByLabel('Địa chỉ').fill('Hà Nội');
    await admin.getByRole('button', { name: 'Lưu' }).click();
    await expect(admin.locator('dl')).toContainText('Hà Nội');
    await second.getByLabel('Địa chỉ').fill('Đà Nẵng');
    await second.getByRole('button', { name: 'Lưu' }).click();
    await second.getByRole('button', { name: 'Tải lại' }).click();
    await expect(second.getByLabel('Địa chỉ')).toHaveValue('Hà Nội');
  });

  await test.step('Rời trang khi đang nhập dở thì hỏi', async () => {
    await admin.getByRole('button', { name: 'Sửa', exact: true }).click();
    await admin.getByLabel('Địa chỉ').fill('Huế');
    await admin.getByRole('link', { name: '‹ Khách hàng' }).click();
    await admin.getByRole('dialog').getByRole('button', { name: 'Ở lại' }).click();
    await expect(admin.getByLabel('Địa chỉ')).toHaveValue('Huế');
  });
});
