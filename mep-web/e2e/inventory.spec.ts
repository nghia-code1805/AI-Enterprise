import { expect, test, type Page } from '@playwright/test';
import { type Company, coreAs, createCompany, NAMES, userToken } from './company';
import { signIn } from './sign-in';

let company: Company;

test.beforeAll(async ({ browser }) => {
  test.setTimeout(240_000);
  company = await createCompany(browser);
});

interface Made {
  id: string;
}

const today = () => new Date(Date.now() + 7 * 3_600_000).toISOString().slice(0, 10);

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

/** Phần nhập của luồng mua và phần xuất của luồng bán (thiết kế C2, mục 9), bằng vai trò mẫu thật; đơn mua, đơn bán lập qua API. */
test('kho: phòng mua lập phiếu nhập, thủ kho trả về rồi xác nhận; phòng bán lập phiếu xuất', async ({ browser }) => {
  test.setTimeout(240_000);
  const buy = coreAs(await userToken(browser, company.buyer));
  const lead = coreAs(await userToken(browser, company.director));
  const sell = coreAs(await userToken(browser, company.seller));
  const manage = coreAs(await userToken(browser, company.manager));
  const find = async (path: string, code: string): Promise<{ id: string; orgUnitId: string; baseUomId: string }> => {
    const { items } = await buy<{ items: { id: string; orgUnitId: string; baseUomId: string }[] }>(
      'GET',
      `${path}?q=${code}`,
    );
    return items[0]!;
  };
  const approve = (by: typeof lead, record: string, body?: object) => by('POST', `${record}/approve`, body, record);
  // Tên riêng của lần chạy: bộ này chạy được nhiều lần trên cùng database.
  const supplierName = `Gỗ An Phát ${company.run}`;
  const customerName = `Nội thất Hòa Bình ${company.run}`;
  const decision = { comment: null, exceptionReason: null };

  const chair = await find('/api/items', company.chair);
  const table = await find('/api/items', company.table);
  const warehouse = await find('/api/warehouses', company.warehouse);
  const common = { docDate: today(), orgUnitId: warehouse.orgUnitId, warehouseId: warehouse.id };

  await test.step('Chuẩn bị: nhà cung cấp, khách hàng, đơn mua đã duyệt', async () => {
    const supplier = await buy<Made>('POST', '/api/suppliers', {
      code: `NCC-${company.run}`,
      name: supplierName,
      address: null,
      paymentTermDays: 30,
      rating: null,
      taxCode: null,
    });
    await approve(lead, `/api/suppliers/${supplier.id}`);
    const line = (itemId: string, uomId: string, quantity: string) => ({
      itemId,
      uomId,
      quantity,
      unitPrice: '100000',
      discountAmount: null,
      expectedDate: today(),
    });
    const order = await buy<Made>('POST', '/api/purchase-orders', {
      ...common,
      supplierId: supplier.id,
      description: 'Mua bàn ghế đợt 1',
      lines: [line(chair.id, chair.baseUomId, '10'), line(table.id, table.baseUomId, '4')],
    });
    await buy('POST', `/api/purchase-orders/${order.id}/submit`, { comment: null });
    await approve(lead, `/api/purchase-orders/${order.id}`, decision);
  });

  const buyer = await signIn(browser, company.buyer, '/inventory/work');
  const keeper = await signIn(browser, company.keeper, '/inventory/work');

  await test.step('Nhân viên mua lập phiếu nhập từ việc của kho rồi gửi thủ kho', async () => {
    const waiting = buyer
      .getByRole('region', { name: /^Chờ nhận/ })
      .getByRole('row')
      .filter({ hasText: supplierName });
    await expect(waiting).toContainText('2 mặt hàng');
    await waiting.getByRole('link', { name: 'Lập phiếu nhập' }).click();
    await expect(buyer.getByRole('heading', { level: 1 })).toHaveText('Lập phiếu nhập kho: nhập mua');
    await expect(buyer.getByLabel('Số đạt, dòng 1')).toHaveValue('10');
    await buyer.getByRole('button', { name: 'Lưu nháp' }).click();
    await expect(buyer.getByRole('heading', { level: 1 })).toHaveText('Phiếu nhập kho chưa có số');
    await expect(buyer.locator('.mep-facts')).toContainText(/Nhập mua theo DMH-\d{4}-\d{6}/);
    await confirm(buyer, 'Gửi duyệt');
    await expect(buyer.locator('mep-approval-note')).toContainText('Đang chờ duyệt');
    await expect(buyer.getByRole('button', { name: 'Xác nhận' })).toHaveCount(0);
  });

  await test.step('Thủ kho thấy phiếu chờ, đếm thiếu nên trả về; phòng mua sửa số không đạt', async () => {
    const row = keeper
      .getByRole('region', { name: /^Chờ xác nhận/ })
      .getByRole('row')
      .filter({ hasText: supplierName });
    await expect(row).toBeVisible({ timeout: 40_000 });
    await expect(row).toContainText(NAMES.buyer);
    await row.getByRole('link').first().click();
    await confirm(keeper, 'Trả về Nháp', 'Trả về', 'Hai ghế gãy chân');
    await expect(keeper.locator('mep-document-status')).toContainText('Nháp');

    await expect(buyer.locator('mep-document-status')).toContainText('Nháp', { timeout: 40_000 });
    await buyer.getByRole('button', { name: 'Sửa', exact: true }).click();
    await buyer.getByLabel('Số đạt, dòng 1').fill('8');
    await buyer.getByLabel('Không đạt, dòng 1').fill('2');
    await buyer.getByRole('button', { name: 'Lưu nháp' }).click();
    await confirm(buyer, 'Gửi duyệt');
  });

  await test.step('Chính thủ kho đó xác nhận được lượt sau; tồn đổi ngay, không thấy giá', async () => {
    await expect(keeper.getByRole('button', { name: 'Xác nhận' })).toBeVisible({ timeout: 40_000 });
    await keeper.getByRole('button', { name: 'Xác nhận' }).click();
    await expect(keeper.getByRole('dialog')).toContainText('Nhập 2 mặt hàng vào Kho chi nhánh A.');
    await keeper.getByRole('dialog').getByRole('button', { name: 'Xác nhận' }).click();
    await expect(keeper.getByRole('heading', { level: 1 })).toHaveText(/^Phiếu nhập kho PNK-\d{4}-\d{6}$/);
    await expect(keeper.getByText('Đơn giá')).toHaveCount(0);
    await keeper.goto(`/inventory/balances?q=${company.chair}`);
    await expect(keeper.getByRole('row').filter({ hasText: company.chair })).toContainText('8');
    await keeper.getByRole('tab', { name: 'Theo ô và lô' }).click();
    await expect(keeper.getByRole('row').filter({ hasText: company.chair })).toContainText('Chưa xếp ô');
  });

  await test.step('Đơn bán đã duyệt: nhân viên bán lập phiếu xuất với chỗ lấy điền sẵn, thủ kho xác nhận', async () => {
    const customer = await sell<Made>('POST', '/api/customers', {
      code: `KH-${company.run}`,
      name: customerName,
      address: null,
      paymentTermDays: 30,
      taxCode: null,
    });
    await approve(manage, `/api/customers/${customer.id}`);
    const order = await sell<Made>('POST', '/api/sales-orders', {
      ...common,
      customerId: customer.id,
      deliveryDate: today(),
      description: 'Bán ghế',
      lines: [{ itemId: chair.id, uomId: chair.baseUomId, quantity: '3', unitPrice: '0', discountPercent: null }],
    });
    await sell('POST', `/api/sales-orders/${order.id}/submit`, { comment: null });
    await approve(manage, `/api/sales-orders/${order.id}`, decision);

    const seller = await signIn(browser, company.seller, '/inventory/work');
    await seller
      .getByRole('row')
      .filter({ hasText: customerName })
      .getByRole('link', { name: 'Lập phiếu xuất' })
      .click();
    await expect(seller.getByLabel('Lấy ở lô, ô, dòng 1').locator('option:checked')).toHaveText('Chưa xếp ô · còn 8');
    await expect(seller.getByLabel('Số lượng, dòng 1')).toHaveValue('3');
    await seller.getByRole('button', { name: 'Lưu nháp' }).click();
    await confirm(seller, 'Gửi duyệt');
    await expect(seller.locator('mep-approval-note')).toContainText('Đang chờ duyệt');

    await keeper.goto(new URL(seller.url()).pathname);
    await keeper.getByRole('button', { name: 'Xác nhận' }).click();
    await expect(keeper.getByRole('dialog')).toContainText('Xuất 3 Cái Ghế gỗ khỏi Kho chi nhánh A.');
    await keeper.getByRole('dialog').getByRole('button', { name: 'Xác nhận' }).click();
    await expect(keeper.getByRole('heading', { level: 1 })).toHaveText(/^Phiếu xuất kho PXK-\d{4}-\d{6}$/);
    await keeper.goto(`/inventory/balances?q=${company.chair}`);
    await expect(keeper.getByRole('row').filter({ hasText: company.chair })).toContainText('5');
  });

  await test.step('Thủ kho lập phiếu đảo; không tự xác nhận được phiếu mình lập', async () => {
    await keeper.goto('/inventory/moves?moveType=PURCHASE');
    await keeper.getByRole('link', { name: /^PNK-/ }).click();
    await confirm(keeper, 'Lập phiếu đảo', 'Lập phiếu đảo', 'Nhập nhầm đơn');
    await expect(keeper.locator('.mep-facts')).toContainText('Nhập mua (phiếu đảo)');
    await expect(keeper.locator('.mep-facts')).toContainText(/Phiếu nhập kho PNK-\d{4}-\d{6}/);
    await expect(keeper.getByRole('button', { name: 'Sửa', exact: true })).toHaveCount(0);
    await confirm(keeper, 'Gửi duyệt');
    await expect(keeper.getByTestId('approve-blocked')).toBeVisible();
    await expect(keeper.getByRole('button', { name: 'Xác nhận' })).toHaveCount(0);
  });
});
