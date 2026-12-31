import { expect, test, type Page } from '@playwright/test';
import { type Company, coreAs, createCompany, userToken } from './company';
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
async function confirm(page: Page, button: string, accept = button): Promise<void> {
  await page.getByRole('button', { name: button, exact: true }).click();
  const dialog = page.getByRole('dialog');
  await dialog.getByRole('button', { name: accept, exact: true }).click();
  await expect(dialog).toHaveCount(0);
  // Hộp thoại đóng trước khi lõi ghi xong: nút mất đi mới là xong, người kế tiếp mở trang mới thấy đúng trạng thái.
  await expect(page.getByRole('button', { name: button, exact: true })).toHaveCount(0);
}
async function pick(page: Page, label: string, text: string): Promise<void> {
  // Nhãn của ô bắt buộc có thêm dấu sao.
  await page.getByLabel(label).first().fill(text);
  await page.getByRole('option').filter({ hasText: text }).first().click();
  // Danh sách đóng thì PrimeNG mới trả con trỏ về ô này: điền ô khác trước lúc đó là mất chữ vừa điền.
  await expect(page.locator('.p-autocomplete-overlay')).toHaveCount(0);
}
/** Máy quét gõ từng chữ rồi Enter. */
async function scan(page: Page, code: string): Promise<void> {
  const field = page.getByLabel('Quét mã');
  await field.pressSequentially(code);
  await field.press('Enter');
}
/** Câu trả lời của lần quét: vùng thông báo còn lại luôn có mặt nhưng trống. */
const answer = (page: Page) =>
  page.locator('mep-scan-box').locator('[role="status"], [role="alert"]').filter({ hasText: /\S/ });
const heading = (page: Page) => page.getByRole('heading', { level: 1 });
const title = async (page: Page) => (await heading(page).textContent())!.trim();

async function download(page: Page, button: string): Promise<{ name: string; head: string }> {
  const [file] = await Promise.all([page.waitForEvent('download'), page.getByRole('button', { name: button }).click()]);
  const chunks: Buffer[] = [];
  for await (const chunk of await file.createReadStream()) {
    chunks.push(chunk as Buffer);
  }
  return { name: file.suggestedFilename(), head: Buffer.concat(chunks).subarray(0, 5).toString('latin1') };
}

/** Luồng Kho của thiết kế C2, mục 9, bằng vai trò mẫu thật; danh mục, tồn đầu kỳ, đơn mua và đơn bán lập qua API. */
test('kho: chuyển kho, xuất dùng chung, kiểm kê hai cấp, quét mã, dán từ Excel, bản in', async ({ browser }) => {
  test.setTimeout(420_000);
  const admin = coreAs(await userToken(browser, 'admin.a', 'mep-dev-otp-secret-admin-a'));
  const buy = coreAs(await userToken(browser, company.buyer));
  const keep = coreAs(await userToken(browser, company.keeper));
  const lead = coreAs(await userToken(browser, company.director));
  const sell = coreAs(await userToken(browser, company.seller));
  const manage = coreAs(await userToken(browser, company.manager));
  const decision = { comment: null, exceptionReason: null };
  type Found = { id: string; orgUnitId: string; baseUomId: string };
  const find = async (path: string, code: string) =>
    (await admin<{ items: Found[] }>('GET', `${path}?q=${code}`)).items[0]!;
  const settle = async (by: typeof buy, approver: typeof buy, record: string) => {
    await by('POST', `${record}/submit`, { comment: null });
    await approver('POST', `${record}/approve`, decision, record);
  };

  const { run } = company;
  const [OIL, SECOND, SUPPLIER, CUSTOMER] = [`DAU-${run}`, `KHO2-${run}`, `NCC-${run}`, `KH-${run}`];
  const chair = await find('/api/items', company.chair);
  const warehouse = await find('/api/warehouses', company.warehouse);
  const common = { docDate: today(), orgUnitId: warehouse.orgUnitId, warehouseId: warehouse.id };
  const paid = { address: null, paymentTermDays: 30, taxCode: null };
  let receipt = '';
  let purchaseOrder = '';
  let quotation = '';
  let salesOrder = '';

  await test.step('Chuẩn bị: dầu theo lô, kho thứ hai, hai ô, tồn đầu kỳ, đơn mua, báo giá, đơn bán', async () => {
    const item = (code: string, name: string, lot: boolean) =>
      admin<Made>('POST', '/api/items', {
        code,
        name,
        itemType: 'RAW_MATERIAL',
        baseUomId: chair.baseUomId,
        accountingGroup: null,
        hasExpiry: null,
        shelfLifeDays: null,
        tracking: lot ? 'LOT' : 'NONE',
        vatCategory: null,
      });
    const oil = await item(OIL, 'Dầu bôi trơn', true);
    for (let at = 1; at <= 18; at++) {
      await item(`VT${String(at).padStart(2, '0')}-${run}`, `Vật tư ${String(at)}`, false);
    }
    await admin('POST', '/api/warehouses', {
      code: SECOND,
      name: 'Kho phụ',
      orgUnitId: warehouse.orgUnitId,
      warehouseType: 'STANDARD',
      address: null,
    });
    const place = (code: string, locationType: string, parentId: string | null) =>
      admin<Made>('POST', '/api/locations', {
        code,
        name: `Ô ${code}`,
        locationType,
        parentId,
        pickOrder: null,
        warehouseId: warehouse.id,
      });
    const zone = await place('A', 'ZONE', null);
    const bin = await place('A-01', 'BIN', zone.id);

    const line = (itemId: string, quantity: string, lotNo: string | null, locationId: string | null) => ({
      itemId,
      uomId: chair.baseUomId,
      quantity,
      lotNo,
      locationId,
      unitCost: '50000',
      allocationExpenseAccountCode: null,
      allocationMonths: null,
      allocationStart: null,
      amount: null,
      expenseAccountCode: null,
      expenseOrgUnitId: null,
      expiryDate: null,
      inspectionNote: null,
      manufacturedOn: null,
      rejectedQuantity: null,
      sourceLineId: null,
      toLocationId: null,
    });
    const opening = await buy<Made>('POST', '/api/stock-moves', {
      moveType: 'OPENING',
      docDate: today(),
      warehouseId: warehouse.id,
      toWarehouseId: null,
      note: 'Tồn đầu kỳ',
      lines: [line(oil.id, '30', 'L1', bin.id), line(chair.id, '12', null, null)],
    });
    receipt = `/api/stock-moves/${opening.id}`;
    await settle(buy, keep, receipt);

    const supplier = await buy<Made>('POST', '/api/suppliers', {
      ...paid,
      code: SUPPLIER,
      name: SUPPLIER,
      rating: null,
    });
    await lead('POST', `/api/suppliers/${supplier.id}/approve`, undefined, `/api/suppliers/${supplier.id}`);
    const bought = { itemId: chair.id, uomId: chair.baseUomId, quantity: '5', unitPrice: '100000' };
    purchaseOrder = `/api/purchase-orders/${
      (
        await buy<Made>('POST', '/api/purchase-orders', {
          ...common,
          supplierId: supplier.id,
          description: 'Mua ghế',
          lines: [{ ...bought, discountAmount: null, expectedDate: null }],
        })
      ).id
    }`;
    await settle(buy, lead, purchaseOrder);

    const customer = await sell<Made>('POST', '/api/customers', { ...paid, code: CUSTOMER, name: CUSTOMER });
    await manage('POST', `/api/customers/${customer.id}/approve`, undefined, `/api/customers/${customer.id}`);
    const sold = [{ itemId: chair.id, uomId: chair.baseUomId, quantity: '3', unitPrice: '0', discountPercent: null }];
    const { orgUnitId, docDate } = common;
    quotation = `/api/quotations/${
      (
        await sell<Made>('POST', '/api/quotations', {
          customerId: customer.id,
          orgUnitId,
          docDate,
          validUntil: docDate,
          description: 'Báo giá ghế',
          lines: sold,
        })
      ).id
    }`;
    salesOrder = `/api/sales-orders/${
      (
        await sell<Made>('POST', '/api/sales-orders', {
          ...common,
          customerId: customer.id,
          deliveryDate: null,
          description: 'Bán ghế',
          lines: sold,
        })
      ).id
    }`;
    await settle(sell, manage, salesOrder);
  });

  const buyer = await signIn(browser, company.buyer, '/inventory');
  const keeper = await signIn(browser, company.keeper, '/inventory/balances');
  const director = await signIn(browser, company.director, '/inventory');
  const confirmMove = async (by: Page, from: Page, name: RegExp) => {
    await by.goto(new URL(from.url()).pathname);
    await confirm(by, 'Xác nhận');
    await expect(heading(by)).toHaveText(name);
  };

  await test.step('Chuyển kho: quét hai lần, lấy đúng ô đang có hàng; thủ kho xác nhận', async () => {
    await buyer.goto('/inventory/moves/new?moveType=TRANSFER');
    await pick(buyer, 'Kho đi', company.warehouse);
    await pick(buyer, 'Kho đến', SECOND);
    await scan(buyer, OIL);
    await expect(answer(buyer)).toContainText('Dầu bôi trơn: 1');
    await scan(buyer, `L|${OIL}|L1`);
    await expect(answer(buyer)).toContainText(': 2');
    await expect(buyer.getByLabel('Số lượng, dòng 1')).toHaveValue('2');
    await expect(buyer.getByLabel('Số lượng, dòng 2')).toHaveCount(0);
    await scan(buyer, 'KHONG-CO');
    await expect(answer(buyer)).toContainText('Không có gì khớp “KHONG-CO”');
    await buyer.getByRole('button', { name: 'Lưu nháp' }).click();
    await confirm(buyer, 'Gửi duyệt');
    await confirmMove(keeper, buyer, /^Phiếu chuyển kho PCK-\d{4}-\d{6}$/);
  });

  await test.step('Xuất dùng chung: thủ kho lập, thành phẩm bị từ chối khi quét; Giám đốc xác nhận', async () => {
    await keeper.goto('/inventory/moves/new?moveType=OVERHEAD');
    await pick(keeper, 'Kho xuất', company.warehouse);
    await scan(keeper, company.chair);
    await expect(answer(keeper)).toContainText('Chỉ xuất dùng chung được nguyên vật liệu');
    await scan(keeper, OIL);
    await expect(answer(keeper)).toContainText('Dầu bôi trơn: 1');
    await keeper.getByLabel('Số lượng, dòng 1').fill('3');
    await pick(keeper, 'Ghi vào tài khoản, dòng 1', '6272');
    await pick(keeper, 'Bộ phận dùng, dòng 1', 'Chi nhánh A');
    await keeper.getByRole('button', { name: 'Lưu nháp' }).click();
    await confirm(keeper, 'Gửi duyệt');
    await confirmMove(director, keeper, /^Phiếu xuất kho PXK-\d{4}-\d{6}$/);
  });

  await test.step('Tồn kho: quét tem ô thì thấy đúng hàng trong ô', async () => {
    await keeper.goto('/inventory/balances');
    await scan(keeper, `V|${company.warehouse}|A-01`);
    await expect(keeper.getByTestId('balance-scanned')).toContainText('A-01');
    await expect(keeper.locator('tbody tr')).toHaveCount(1);
    await expect(keeper.locator('tbody tr')).toContainText('25');
  });

  await test.step('Kiểm kê: ghế thừa một, dầu thiếu hai; đếm bằng máy quét rồi gửi duyệt', async () => {
    await keeper.goto('/inventory/counts/new');
    await pick(keeper, 'Kho', company.warehouse);
    await keeper.getByRole('button', { name: 'Lập biên bản' }).click();
    await keeper.getByRole('button', { name: 'Nhập số đếm' }).click();
    const counted = (item: string) =>
      keeper.getByRole('row').filter({ hasText: item }).locator('td[data-field="countedQuantity"] input');
    await scan(keeper, company.chair);
    await expect(answer(keeper)).toContainText('đã đếm 1.');
    await counted('Ghế gỗ').fill('12');
    await scan(keeper, company.chair);
    await expect(counted('Ghế gỗ')).toHaveValue('13');
    await counted('Dầu bôi trơn').fill('23');
    await keeper.getByRole('button', { name: 'Lưu số đếm' }).click();
    await confirm(keeper, 'Gửi duyệt');
    await expect(keeper.locator('mep-document-status')).toContainText('Chờ duyệt');
    await expect(keeper.getByRole('button', { name: 'Duyệt', exact: true })).toHaveCount(0);
  });

  await test.step('Kế toán trưởng rồi Giám đốc duyệt; tồn theo số đếm', async () => {
    const path = new URL(keeper.url()).pathname;
    const chief = await signIn(browser, company.chief, path);
    await confirm(chief, 'Duyệt');
    await expect(chief.locator('mep-document-status')).toContainText('Chờ duyệt');
    await director.goto(path);
    await confirm(director, 'Duyệt');
    await expect(heading(director)).toContainText(/KK-\d{4}-\d{6}/);
    await keeper.goto(`/inventory/balances?q=${company.chair}`);
    await expect(keeper.locator('tbody tr')).toContainText('13');
    await keeper.goto(`/inventory/balances?q=${OIL}`);
    await expect(keeper.locator('tbody tr').filter({ hasText: 'Kho chi nhánh A' })).toContainText('23');
  });

  await test.step('Dán 20 dòng vào đơn mua: 18 dòng vào bảng, hai dòng lỗi nằm lại', async () => {
    await buyer.goto('/purchasing/orders/new');
    await buyer.getByRole('button', { name: 'Dán từ Excel' }).click();
    const rows = Array.from({ length: 18 }, (_, at) => `VT${String(at + 1).padStart(2, '0')}-${run}\tCái\t10\t1.250,5`);
    rows.splice(4, 0, `LA-${run}\tCái\t1\t100`);
    rows.push(`VT01-${run}\tThùng\t1\t100`);
    await buyer.getByLabel('Dán vùng đã chép').fill(`Mã hàng\tĐVT\tSố lượng\tĐơn giá\n${rows.join('\n')}`);
    await expect(buyer.getByTestId('paste-summary')).toHaveText('18 dòng dùng được, 2 dòng cần sửa.');
    await buyer.getByRole('button', { name: 'Thêm 18 dòng' }).click();
    await expect(buyer.getByLabel('Số lượng, dòng 18')).toHaveValue('10');
    await expect(buyer.getByLabel('Đơn giá, dòng 18')).toHaveValue('1.250,5');
    await expect(buyer.getByLabel('Số lượng, dòng 19')).toHaveCount(0);
    await expect(buyer.getByLabel('Dán vùng đã chép')).toHaveValue(`${rows[4]!}\n${rows[19]!}`);
  });

  await test.step('Phiếu xuất bán: quét hai ghế, số điền sẵn bị thay; năm bản in tải được', async () => {
    const seller = await signIn(browser, company.seller, salesOrder.replace('/api/sales-orders', '/sales/orders'));
    await seller.getByRole('link', { name: 'Lập phiếu xuất' }).click();
    await expect(seller.getByLabel('Số lượng, dòng 1')).toHaveValue('3');
    await scan(seller, company.chair);
    await expect(answer(seller)).toContainText('Ghế gỗ: 1');
    await scan(seller, company.chair);
    await expect(seller.getByLabel('Số lượng, dòng 1')).toHaveValue('2');
    await seller.getByRole('button', { name: 'Lưu nháp' }).click();
    await expect(heading(seller)).toHaveText('Phiếu xuất kho chưa có số');

    const files = [await download(seller, 'Tải bản in'), await download(seller, 'Biên bản giao hàng')];
    await seller.goto(quotation.replace('/api', '/sales'));
    files.push(await download(seller, 'Tải bản in'));
    await buyer.goto(purchaseOrder.replace('/api/purchase-orders', '/purchasing/orders'));
    // Còn dòng vừa dán chưa lưu: trang hỏi trước khi rời, tải lại trang thì trình duyệt tự hỏi và Playwright nhận.
    await expect(heading(buyer)).toContainText('DMH-');
    files.push(await download(buyer, 'Tải bản in'));
    await keeper.goto(receipt.replace('/api/stock-moves', '/inventory/moves'));
    expect(await title(keeper)).toMatch(/PNK-/);
    files.push(await download(keeper, 'Tải bản in'));
    expect(files.map(({ head }) => head)).toEqual(Array(5).fill('%PDF-'));
    expect(new Set(files.map(({ name }) => name)).size).toBe(5);
  });
});
