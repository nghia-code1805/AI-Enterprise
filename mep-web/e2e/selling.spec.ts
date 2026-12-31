import { readFile } from 'node:fs/promises';
import { expect, test, type Page } from '@playwright/test';
import { type Company, coreAs, createCompany, userToken } from './company';
import { signIn } from './sign-in';

/** core-worker gửi việc sang gateway, nhận kết quả rồi ghi sổ, mỗi bước theo nhịp riêng. */
const ISSUED_WITHIN = { timeout: 90_000 };

let company: Company;

test.beforeAll(async ({ browser }) => {
  test.setTimeout(240_000);
  company = await createCompany(browser);
});

/** Gõ vào ô tra cứu rồi chọn gợi ý đầu. */
async function pick(page: Page, label: string | RegExp, text: string): Promise<void> {
  await page.getByRole('combobox', { name: label }).fill(text);
  const suggestions = page.locator('[role="option"]');
  await suggestions.filter({ hasText: text }).click();
  await expect(suggestions).toHaveCount(0);
}

/** Bấm nút của trang, rồi nút cùng việc trong hộp thoại. */
async function confirm(page: Page, button: string, accept = button): Promise<void> {
  await page.getByRole('button', { name: button, exact: true }).click();
  const dialog = page.getByRole('dialog');
  await dialog.getByRole('button', { name: accept, exact: true }).click();
  await expect(dialog).toHaveCount(0);
  // Hộp thoại đóng trước khi lõi ghi xong: nút mất đi mới là xong, người kế tiếp mở trang mới thấy đúng trạng thái.
  await expect(page.getByRole('button', { name: button, exact: true })).toHaveCount(0);
}

const title = (page: Page) => page.getByRole('heading', { level: 1 });
const pathOf = (page: Page) => new URL(page.url()).pathname;
const today = () => new Date(Date.now() + 7 * 3_600_000).toISOString().slice(0, 10);

interface Row {
  id: string;
  orgUnitId: string;
  baseUomId: string;
}

/** Luồng bán (thiết kế C2, mục 9), bằng vai trò mẫu thật: từ bảng giá tới lúc khách trả lại một phần. */
test('bán: bảng giá, báo giá, đơn bán, giao hàng, hóa đơn điện tử, khách trả một phần', async ({ browser }) => {
  test.setTimeout(600_000);
  const customer = `Nội thất Hòa Bình ${company.run}`;
  const buy = coreAs(await userToken(browser, company.buyer));
  const lead = coreAs(await userToken(browser, company.director));
  const stock = coreAs(await userToken(browser, company.keeper));
  const sell = coreAs(await userToken(browser, company.seller));
  const manage = coreAs(await userToken(browser, company.manager));
  const find = async (path: string, code: string): Promise<Row> =>
    (await buy<{ items: Row[] }>('GET', `${path}?q=${code}`)).items[0]!;
  const decision = { comment: null, exceptionReason: null };

  await test.step('Chuẩn bị qua API: khách hàng đã duyệt, 10 ghế trong kho', async () => {
    const made = await sell<Row>('POST', '/api/customers', {
      code: `KHB-${company.run}`,
      name: customer,
      address: null,
      paymentTermDays: 30,
      taxCode: null,
    });
    await manage('POST', `/api/customers/${made.id}/approve`, undefined, `/api/customers/${made.id}`);
    const record = `/api/customers/${made.id}`;
    await manage(
      'PUT',
      `${record}/credit-limit`,
      { creditLimit: '50000000', reason: 'Khách mua bàn ghế theo đợt' },
      record,
    );
    const changes = await lead<{ items: Row[] }>('GET', `/api/customer-credit-limit-changes?customerId=${made.id}`);
    const changePath = `/api/customer-credit-limit-changes/${changes.items[0]!.id}`;
    await lead('POST', `${changePath}/approve`, undefined, changePath);

    // Ghi sổ hóa đơn cần năm tài chính đang mở; bộ kiểm khác có thể đã mở.
    const chief = coreAs(await userToken(browser, company.chief));
    const year = Number(today().slice(0, 4));
    if ((await chief<object[]>('GET', `/api/fiscal-periods?year=${year}`)).length === 0) {
      await chief('POST', '/api/fiscal-years', { year });
    }

    const supplier = await buy<Row>('POST', '/api/suppliers', {
      code: `NCCB-${company.run}`,
      name: `Gỗ An Phát ${company.run}`,
      address: null,
      paymentTermDays: 30,
      rating: null,
      taxCode: null,
    });
    await lead('POST', `/api/suppliers/${supplier.id}/approve`, undefined, `/api/suppliers/${supplier.id}`);
    const chair = await find('/api/items', company.chair);
    const warehouse = await find('/api/warehouses', company.warehouse);
    const order = await buy<Row & { lines: Row[] }>('POST', '/api/purchase-orders', {
      docDate: today(),
      orgUnitId: warehouse.orgUnitId,
      warehouseId: warehouse.id,
      supplierId: supplier.id,
      description: 'Mua ghế để bán',
      lines: [
        {
          itemId: chair.id,
          uomId: chair.baseUomId,
          quantity: '10',
          unitPrice: '60000',
          discountAmount: null,
          expectedDate: null,
        },
      ],
    });
    const orderPath = `/api/purchase-orders/${order.id}`;
    await buy('POST', `${orderPath}/submit`, { comment: null });
    await lead('POST', `${orderPath}/approve`, decision, orderPath);
    const receipt = await buy<Row>('POST', '/api/stock-moves/from-source', {
      sourceDocType: 'PURCHASE_ORDER',
      sourceDocId: order.id,
      moveType: 'PURCHASE',
      docDate: today(),
      note: null,
      lines: null,
    });
    const receiptPath = `/api/stock-moves/${receipt.id}`;
    await buy('POST', `${receiptPath}/submit`, { comment: null });
    await stock('POST', `${receiptPath}/approve`, decision, receiptPath);
  });

  const manager = await signIn(browser, company.manager, '/sales/price-lists/new');
  const seller = await signIn(browser, company.seller, '/sales/quotations');
  const accountant = await signIn(browser, company.accountant, '/');
  const chief = await signIn(browser, company.chief, '/');
  let quotationPath = '';
  let orderPath = '';
  let invoicePath = '';
  let returnPath = '';

  await test.step('Trưởng phòng lập bảng giá chung', async () => {
    await manager.getByLabel('Mã bảng giá').fill(`BG-${company.run}`);
    await manager.getByLabel('Tên', { exact: false }).first().fill('Giá chung');
    await pick(manager, 'Mặt hàng, dòng 1', company.chair);
    await expect(manager.getByLabel('ĐVT, dòng 1').locator('option:checked')).toHaveText('Cái');
    await manager.getByLabel('Đơn giá, dòng 1').fill('120.000');
    await manager.getByRole('button', { name: 'Lưu', exact: true }).click();
    await expect(title(manager)).toHaveText(`BG-${company.run} · Giá chung`);
    await expect(manager.locator('.mep-facts')).toContainText('Mọi khách hàng');
  });

  await test.step('Nhân viên bán lập báo giá, đơn giá tự điền theo bảng giá; trưởng phòng duyệt', async () => {
    await seller.getByRole('link', { name: 'Lập báo giá' }).click();
    await expect(title(seller)).toHaveText('Lập báo giá');
    await pick(seller, /^Khách hàng/, customer);
    await seller.getByLabel('Diễn giải').fill('Ghế cho phòng họp');
    await pick(seller, 'Mặt hàng, dòng 1', company.chair);
    await expect(seller.getByLabel('Đơn giá, dòng 1')).toHaveValue('120.000');
    await seller.getByLabel('Số lượng, dòng 1').fill('5');
    await seller.getByRole('button', { name: 'Lưu nháp' }).click();
    await expect(title(seller)).toHaveText('Báo giá chưa có số');
    await expect(seller.locator('dl.mep-totals')).toContainText('600.000');
    await confirm(seller, 'Gửi duyệt');
    quotationPath = pathOf(seller);

    await manager.goto('/approvals');
    await manager.getByRole('row').filter({ hasText: 'Ghế cho phòng họp' }).getByRole('link').click();
    await confirm(manager, 'Duyệt');
    await expect(title(manager)).toHaveText(/^Báo giá BG-\d{4}-\d{6}$/);
    await expect(manager.getByRole('link', { name: 'Lập đơn bán' })).toHaveCount(0);
  });

  await test.step('Báo giá thành đơn bán, chỉ hỏi kho; báo giá dẫn sang đơn', async () => {
    await seller.goto(quotationPath);
    await seller.getByRole('link', { name: 'Lập đơn bán' }).click();
    await expect(title(seller)).toHaveText(/^Lập đơn bán theo BG-/);
    await pick(seller, /^Kho xuất/, company.warehouse);
    await seller.getByRole('button', { name: 'Lập đơn nháp' }).click();
    await expect(title(seller)).toHaveText('Đơn bán chưa có số');
    await expect(seller.locator('.mep-facts')).toContainText('Ghế cho phòng họp');
    await expect(seller.getByTestId('related')).toContainText(/Báo giá BG-/);
    await confirm(seller, 'Gửi duyệt');
    orderPath = pathOf(seller);

    await manager.goto(orderPath);
    await confirm(manager, 'Duyệt');
    await expect(title(manager)).toHaveText(/^Đơn bán DBH-\d{4}-\d{6}$/);
    await seller.goto(quotationPath);
    await expect(seller.getByTestId('related')).toContainText(/Đơn bán DBH-/);
    await expect(seller.getByRole('link', { name: 'Lập đơn bán' })).toHaveCount(0);
  });

  await test.step('Lập phiếu xuất từ trang đơn, giao 3 trong 5; thủ kho xác nhận, trang đơn tự đổi', async () => {
    await seller.goto(orderPath);
    await seller.getByRole('link', { name: 'Lập phiếu xuất' }).click();
    await expect(seller.getByLabel('Số lượng, dòng 1')).toHaveValue('5');
    await seller.getByLabel('Số lượng, dòng 1').fill('3');
    await seller.getByRole('button', { name: 'Lưu nháp' }).click();
    await expect(title(seller)).toHaveText('Phiếu xuất kho chưa có số');
    await confirm(seller, 'Gửi duyệt');
    const movePath = pathOf(seller);
    await seller.goto(orderPath);
    await expect(seller.getByTestId('related').getByRole('listitem')).toHaveCount(2);

    const keeper = await signIn(browser, company.keeper, movePath);
    await confirm(keeper, 'Xác nhận');
    await expect(title(keeper)).toHaveText(/^Phiếu xuất kho PXK-/);
    const deliveries = seller.getByRole('region', { name: 'Các lần giao hàng' });
    await expect(deliveries).toContainText('Chờ hóa đơn cho 3', { timeout: 40_000 });
    await expect(seller.getByRole('table', { name: 'Hàng bán' })).toContainText('3 / 5');
    await expect(seller.getByTestId('related')).toContainText(/Phiếu xuất kho PXK-/);
    await expect(seller.getByRole('link', { name: 'Lập phiếu xuất' })).toBeVisible();
    await seller.goto('/sales/orders?awaitingDelivery=true');
    await expect(seller.getByRole('row').filter({ hasText: customer })).toContainText('Giao một phần');
  });

  await test.step('Kế toán lập hóa đơn từ danh sách hàng chờ, chỉ xem lại rồi gửi duyệt', async () => {
    await accountant.goto('/sales/invoices?tab=awaiting');
    const waiting = accountant.getByRole('row').filter({ hasText: customer });
    await expect(waiting).toContainText('1 lần giao, 1 dòng hàng');
    await waiting.getByRole('link', { name: 'Lập hóa đơn' }).click();
    await expect(title(accountant)).toHaveText('Lập hóa đơn bán');
    await expect(accountant.getByLabel('Số lượng, dòng 1')).toHaveValue('3');
    await accountant.getByLabel('Diễn giải').fill('Bán ghế đợt một');
    await accountant.getByRole('button', { name: 'Lưu nháp' }).click();
    await expect(title(accountant)).toHaveText('Hóa đơn bán chưa có số');
    await expect(accountant.locator('dl.mep-totals')).toContainText('360.000');
    await confirm(accountant, 'Gửi duyệt');
    invoicePath = pathOf(accountant);
  });

  await test.step('Kế toán trưởng duyệt; hóa đơn tự phát hành rồi ghi sổ, tải được XML', async () => {
    await chief.goto(invoicePath);
    await chief.getByRole('button', { name: 'Duyệt', exact: true }).click();
    const dialog = chief.getByRole('dialog');
    await expect(dialog).toContainText('gửi phát hành hóa đơn điện tử ngay');
    await dialog.getByRole('button', { name: 'Duyệt', exact: true }).click();
    await expect(title(chief)).toHaveText(/^Hóa đơn bán HDB-\d{4}-\d{6}$/);
    await expect(chief.locator('mep-einvoice-note')).toContainText(/Đã phát hành số \d+, ký hiệu /, ISSUED_WITHIN);
    await expect(chief.locator('mep-document-status')).toContainText('Đã ghi sổ', ISSUED_WITHIN);
    const waiting = chief.waitForEvent('download');
    await chief.getByRole('button', { name: 'Tải XML' }).click();
    const file = await (await waiting).path();
    expect(await readFile(file, 'utf8')).toContain(customer);

    await chief.goto('/platform/integration-jobs');
    const job = chief
      .getByRole('row')
      .filter({ hasText: /Hóa đơn bán HDB-/ })
      .first();
    await expect(job).toContainText('Phát hành hóa đơn');
    await expect(job).toContainText('Xong');
  });

  await test.step('Khách trả một ghế: nhân viên bán lập từ hóa đơn, trưởng phòng duyệt', async () => {
    await seller.goto(invoicePath);
    await seller.getByRole('link', { name: 'Lập trả lại, giảm giá' }).click();
    await expect(title(seller)).toHaveText('Lập hàng trả lại, giảm giá');
    await seller.getByLabel('Chọn, dòng 1').check();
    await expect(seller.getByLabel('Số trả, dòng 1')).toHaveValue('3');
    await seller.getByLabel('Số trả, dòng 1').fill('1');
    await pick(seller, /^Kho nhận hàng về/, company.warehouse);
    await seller.getByLabel('Lý do').fill('Ghế gãy chân');
    await seller.getByRole('button', { name: 'Lưu nháp' }).click();
    await expect(title(seller)).toHaveText('Hàng trả lại, giảm giá chưa có số');
    await expect(seller.locator('dl.mep-totals')).toContainText('120.000');
    await confirm(seller, 'Gửi duyệt');
    returnPath = pathOf(seller);

    await manager.goto(returnPath);
    await confirm(manager, 'Duyệt');
    await expect(title(manager)).toHaveText(/^Hàng trả lại, giảm giá TL-\d{4}-\d{6}$/);
    await expect(manager.locator('mep-document-status')).toContainText('Đã ghi sổ', ISSUED_WITHIN);
    await expect(manager.locator('mep-einvoice-note')).toContainText('Đã phát hành số');
  });

  await test.step('Ghế về kho bằng phiếu nhập lập từ chứng từ trả lại; chuỗi chứng từ nối đủ', async () => {
    await seller.goto(returnPath);
    await seller.getByRole('link', { name: 'Lập phiếu nhập kho' }).click();
    await expect(title(seller)).toHaveText('Lập phiếu nhập kho: nhập hàng bán trả lại');
    await expect(seller.getByLabel('Số lượng, dòng 1')).toHaveValue('1');
    await seller.getByRole('button', { name: 'Lưu nháp' }).click();
    await expect(title(seller)).toHaveText('Phiếu nhập kho chưa có số');
    await confirm(seller, 'Gửi duyệt');
    const receiptPath = pathOf(seller);
    const keeper = await signIn(browser, company.keeper, receiptPath);
    await confirm(keeper, 'Xác nhận');
    await expect(title(keeper)).toHaveText(/^Phiếu nhập kho PNK-/);

    await seller.goto(returnPath);
    await expect(seller.getByRole('table', { name: 'Hàng của chứng từ' })).toContainText('1 / 1');
    await expect(seller.getByRole('link', { name: 'Lập phiếu nhập kho' })).toHaveCount(0);
    await seller.goto(orderPath);
    const related = seller.getByTestId('related');
    for (const step of [/Báo giá BG-/, /Phiếu xuất kho PXK-/, /Hóa đơn bán HDB-/, /Hàng bán trả lại, giảm giá TL-/]) {
      await expect(related).toContainText(step);
    }
    await accountant.goto(invoicePath);
    await expect(accountant.getByRole('link', { name: 'Lập thay thế' })).toHaveCount(0);
  });
});
