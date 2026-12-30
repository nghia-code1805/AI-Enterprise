import { expect, test, type Page } from '@playwright/test';
import { ROLES_WITHIN_MS, userToken } from './company';
import { approvedCustomer, call, processAccountRequests, registerTenant } from './operator';
import { signIn } from './sign-in';

const run = Date.now().toString(36);
const code = (prefix: string) => `${prefix}-${run}`;
const login = { admin: code('quantri'), director: code('giamdoc'), manager: code('truongphong'), seller: code('sale') };
const NAMES = {
  admin: 'Đỗ Thị Quản Trị',
  director: 'Vũ Thị Giám Đốc',
  manager: 'Trần Văn Trưởng Phòng',
  seller: 'Nguyễn Thị Bán Hàng',
};

const heading = (page: Page) => page.getByRole('heading', { level: 1 });
const row = (page: Page, text: string) => page.getByRole('row').filter({ hasText: text });

/** Gõ vào ô tra cứu rồi chọn gợi ý. */
async function pick(page: Page, label: string, text: string): Promise<void> {
  await page.getByRole('combobox', { name: label }).pressSequentially(text);
  await page.locator('[role="option"]').filter({ hasText: text }).first().click();
  await expect(page.locator('[role="option"]')).toHaveCount(0);
}

async function openUser(page: Page, name: string): Promise<void> {
  await page.goto('/platform/users');
  await page.getByRole('link', { name }).click();
  await expect(heading(page)).toHaveText(name);
}

/** Lõi giữ quyền đã nạp tối đa một phút, nên mở lại trang tới khi thấy đổi. */
async function untilHeading(page: Page, path: string, text: string, timeout = 90_000): Promise<void> {
  await expect(async () => {
    await page.goto(path);
    await expect(heading(page)).toHaveText(text, { timeout: 5_000 });
  }).toPass({ timeout });
}

let tenant: string;

test.beforeAll(async () => {
  tenant = await registerTenant(code('dn'), 'Nội thất Hòa Bình', login.admin, NAMES.admin);
});

/** Cổng của C1 lát 3 (thiết kế, mục 7): một doanh nghiệp mới đăng ký tự lập người dùng, vai trò và luồng duyệt. */
test('quản trị: tài khoản, vai trò, ngoại lệ, luồng duyệt, người quản trị cuối cùng, khóa', async ({ browser }) => {
  // Hồ sơ người dùng do core-worker tạo mỗi phút một lần, và quyền có hiệu lực trong vòng một phút.
  test.setTimeout(600_000);
  const admin = await signIn(browser, login.admin, '/');
  // Bài này chạy đầu tiên, có khi core-worker còn đang khởi động.
  await untilHeading(admin, '/platform/users', 'Người dùng', ROLES_WITHIN_MS);

  await test.step('1. Gửi yêu cầu cho một người và một tệp có dòng sai; tạo xong thì hiện "Chưa có vai trò"', async () => {
    await admin.getByRole('link', { name: 'Thêm người dùng' }).click();
    await admin.getByLabel('Họ và tên').fill(NAMES.director);
    await admin.getByLabel('Tên đăng nhập').fill(login.director);
    await admin.getByLabel('Email').fill(`${login.director}@mep.test`);
    await admin.getByRole('button', { name: 'Gửi yêu cầu' }).click();
    // Trang ở lại, sẵn cho người kế tiếp.
    await expect(admin.getByLabel('Họ và tên')).toHaveValue('');
    await admin.getByRole('tab', { name: 'Nhiều người từ tệp' }).click();
    await admin.locator('input[type="file"]').setInputFiles({
      name: 'nguoi-dung.csv',
      mimeType: 'text/csv',
      buffer: Buffer.from(
        [
          'username,email,display_name',
          `${login.manager},${login.manager}@mep.test,${NAMES.manager}`,
          `${code('sai')},khong-phai-email,Người Gõ Sai`,
          `${login.seller},${login.seller}@mep.test,${NAMES.seller}`,
        ].join('\n'),
      ),
    });
    await expect(admin.getByText('Đã nhận 2 người, 1 dòng chưa nhận.')).toBeVisible();
    await expect(admin.getByRole('list', { name: 'Các dòng chưa nhận' })).toContainText('Dòng 3');

    expect((await processAccountRequests(tenant)).sort()).toEqual([login.director, login.manager, login.seller].sort());
    await expect(async () => {
      await admin.goto('/platform/users');
      for (const name of [NAMES.director, NAMES.manager, NAMES.seller]) {
        await expect(row(admin, name)).toContainText('Chưa có vai trò', { timeout: 3_000 });
      }
    }).toPass({ timeout: 90_000 });
  });

  await test.step('2. Sao chép vai trò mẫu, bỏ một quyền, giao ở một chi nhánh; người đó chỉ thấy phần việc của mình', async () => {
    const token = await userToken(browser, login.admin);
    const add = async (path: string, body: object) => (await call<{ id: string }>(token, 'POST', path, body)).data.id;
    const unit = (prefix: string, name: string, unitType: string, parentId: string | null) =>
      add('/api/org-units', { code: code(prefix), name, unitType, parentId, taxCode: null });
    const legalEntity = await unit('PN', 'Hòa Bình', 'LEGAL_ENTITY', null);
    const branch = await unit('CN', 'Chi nhánh Đông Anh', 'BRANCH', legalEntity);
    const piece = await add('/api/uoms', { code: code('CAI'), name: 'Cái', decimals: 0 });
    await add('/api/items', {
      code: code('GHE'),
      name: 'Ghế gỗ',
      itemType: 'FINISHED_GOOD',
      baseUomId: piece,
      accountingGroup: null,
      hasExpiry: null,
      shelfLifeDays: null,
      tracking: null,
      vatCategory: null,
    });
    await add('/api/warehouses', {
      code: code('KHO'),
      name: 'Kho Đông Anh',
      orgUnitId: branch,
      warehouseType: 'STANDARD',
      address: null,
    });

    await admin.goto('/platform/roles');
    await admin.getByRole('link', { name: 'Nhân viên bán hàng' }).click();
    await admin.getByRole('link', { name: 'Sao chép' }).click();
    await admin.getByLabel('Tên vai trò').fill('Bán hàng chi nhánh');
    await admin.getByRole('searchbox', { name: 'Tìm quyền' }).fill('xem co cau to chuc');
    await admin.getByRole('checkbox', { name: 'Xem cơ cấu tổ chức' }).uncheck();
    await admin.getByRole('button', { name: 'Lưu', exact: true }).click();
    await expect(heading(admin)).toHaveText('Bán hàng chi nhánh');

    await openUser(admin, NAMES.seller);
    await admin.getByRole('button', { name: 'Giao vai trò' }).click();
    await pick(admin, 'Vai trò', 'Bán hàng chi nhánh');
    await admin.getByRole('radio', { name: /Một đơn vị/ }).check();
    const units = admin.getByRole('combobox', { name: 'Đơn vị' });
    const branchOption = await units.locator('option', { hasText: 'Chi nhánh Đông Anh' }).getAttribute('value');
    await units.selectOption(branchOption);
    await admin.getByRole('button', { name: 'Giao vai trò' }).click();
    await expect(admin.getByRole('list', { name: 'Vai trò đang giữ' })).toContainText('Chi nhánh Đông Anh');

    await openUser(admin, NAMES.director);
    await admin.getByRole('button', { name: 'Giao vai trò' }).click();
    await pick(admin, 'Vai trò', 'Giám đốc');
    await admin.getByRole('radio', { name: 'Toàn doanh nghiệp' }).check();
    await admin.getByRole('button', { name: 'Giao vai trò' }).click();
    await expect(admin.getByRole('list', { name: 'Vai trò đang giữ' })).toContainText('Toàn doanh nghiệp');

    await openUser(admin, NAMES.manager);
    await admin.getByRole('button', { name: 'Giao vai trò' }).click();
    await pick(admin, 'Vai trò', 'Trưởng phòng kinh doanh');
    await admin.getByRole('radio', { name: 'Toàn doanh nghiệp' }).check();
    await admin.getByRole('button', { name: 'Giao vai trò' }).click();
    await expect(admin.getByRole('list', { name: 'Vai trò đang giữ' })).toContainText('Trưởng phòng kinh doanh');

    const seller = await signIn(browser, login.seller, '/masterdata');
    const menu = seller.getByRole('navigation');
    await expect(menu.getByText('Đơn vị tính')).toBeVisible();
    await expect(menu.getByText('Cơ cấu tổ chức')).toHaveCount(0);
    await expect(menu.getByText('Quản trị')).toHaveCount(0);
    await seller.goto('/masterdata/org-units');
    await expect(heading(seller)).toHaveText('Không có quyền truy cập');
    await seller.context().close();
  });

  const director = await signIn(browser, login.director, '/');

  await test.step('3. Vai trò gây xung đột bị chặn; Giám đốc mở liên kết, cho phép kèm lý do; hiện ở trang ngoại lệ', async () => {
    await openUser(admin, NAMES.seller);
    await admin.getByRole('button', { name: 'Giao vai trò' }).click();
    await pick(admin, 'Vai trò', 'Kế toán viên');
    await admin.getByRole('radio', { name: 'Toàn doanh nghiệp' }).check();
    await admin.getByRole('button', { name: 'Giao vai trò' }).click();
    const note = admin.locator('.mep-note[role="alert"]');
    await expect(note).toContainText('Giữ kho và ghi sổ kế toán');
    const link = await admin.getByLabel('Liên kết cho Giám đốc').inputValue();

    await director.goto(link);
    await expect(heading(director)).toHaveText(NAMES.seller);
    // Liên kết điền sẵn vai trò và nơi có hiệu lực, Giám đốc chỉ nhập lý do.
    await expect(director.getByRole('radio', { name: 'Toàn doanh nghiệp' })).toBeChecked();
    await director.getByLabel('Lý do cho phép ngoại lệ').fill('Chi nhánh mới, chưa tuyển được kế toán');
    await director.getByRole('button', { name: 'Giao và cho phép ngoại lệ' }).click();
    await expect(director.getByRole('list', { name: 'Vai trò đang giữ' })).toContainText('Kế toán viên');

    await director.goto('/platform/exceptions');
    await director.getByRole('tab', { name: 'Lúc giao vai trò' }).click();
    const exception = row(director, 'Giữ kho và ghi sổ kế toán');
    await expect(exception).toContainText(NAMES.seller);
    await expect(exception).toContainText(NAMES.director);
    await expect(exception).toContainText('Chi nhánh mới, chưa tuyển được kế toán');
    await expect(exception).toContainText('Còn hiệu lực');
  });

  await test.step('4. Thêm ngưỡng làm hở khoảng giá trị, thấy cảnh báo, lập luồng hai cấp cho hết; đơn bán đi đủ hai cấp', async () => {
    const orders = admin.locator('[data-type="SALES_ORDER"]');
    await admin.goto('/platform/approval-flows');
    await orders.getByRole('link', { name: 'Đơn bán', exact: true }).click();
    await admin.getByRole('button', { name: 'Sửa' }).click();
    await admin.getByLabel('Đến dưới').fill('50.000.000');
    await admin.getByRole('button', { name: 'Lưu', exact: true }).click();
    await expect(admin.locator('mep-flow-warnings')).toContainText(
      'Giá trị từ 50.000.000 đ trở lên chưa có luồng nào nhận',
    );

    await admin.getByRole('link', { name: 'Luồng duyệt' }).first().click();
    await expect(admin.getByRole('region', { name: 'Cần xem lại' })).toContainText('50.000.000 đ');
    await orders.getByRole('link', { name: /^Thêm luồng/ }).click();
    await expect(heading(admin)).toHaveText('Thêm luồng duyệt');
    await admin.getByRole('textbox', { name: 'Tên luồng', exact: true }).fill('Đơn bán lớn');
    await admin.getByLabel('Giá trị từ').fill('50.000.000');
    await pick(admin, 'Cấp 1', 'Trưởng phòng kinh doanh');
    await admin.getByRole('button', { name: 'Thêm cấp duyệt' }).click();
    await pick(admin, 'Cấp 2', 'Giám đốc');
    await admin.getByRole('button', { name: 'Lưu', exact: true }).click();
    await expect(heading(admin)).toContainText('Đơn bán lớn');
    await admin.goto('/platform/approval-flows');
    await expect(orders.locator('li')).toHaveCount(2);
    await expect(orders.locator('mep-flow-warnings')).toHaveCount(0);

    await approvedCustomer(browser, login, { code: code('KH'), name: 'Khách sạn Sông Hồng', creditLimit: '500000000' });
    const seller = await signIn(browser, login.seller, '/sales/orders/new');
    await pick(seller, 'Khách hàng', code('KH'));
    await pick(seller, 'Kho xuất', code('KHO'));
    await seller.getByLabel('Diễn giải').fill('Ghế cho khách sạn');
    await pick(seller, 'Mặt hàng, dòng 1', code('GHE'));
    await seller.getByLabel('Số lượng, dòng 1').fill('60');
    await seller.getByLabel('Đơn giá, dòng 1').fill('1.000.000');
    await seller.getByRole('button', { name: 'Lưu nháp' }).click();
    await expect(heading(seller)).toHaveText('Đơn bán chưa có số');
    await seller.getByRole('button', { name: 'Gửi duyệt' }).click();
    await seller.getByRole('dialog').getByRole('button', { name: 'Gửi duyệt' }).click();
    const waiting = seller.locator('mep-approval-note');
    await expect(waiting).toContainText('Trưởng phòng kinh doanh');
    // Đơn nằm trong hạn mức, nên hai cấp là của luồng vừa lập chứ không phải luồng ngoại lệ.
    await expect(seller.getByTestId('order-exception')).toHaveCount(0);
    const path = new URL(seller.url()).pathname;

    const manager = await signIn(browser, login.manager, path);
    for (const [approver, title] of [
      [manager, 'Đơn bán chưa có số'],
      [director, /^Đơn bán DBH-\d{4}-000001$/],
    ] as const) {
      await approver.goto(path);
      await approver.getByRole('button', { name: 'Duyệt', exact: true }).click();
      await approver.getByRole('dialog').getByRole('button', { name: 'Duyệt' }).click();
      await expect(approver.getByRole('button', { name: 'Duyệt', exact: true })).toHaveCount(0);
      await expect(heading(approver)).toHaveText(title);
    }
    await seller.context().close();
    await manager.context().close();
  });

  await test.step('5. Người quản trị cuối cùng tự thu hồi vai trò của mình thì bị từ chối', async () => {
    await openUser(admin, NAMES.admin);
    await admin.getByRole('button', { name: 'Thu hồi vai trò Quản trị doanh nghiệp' }).click();
    await admin.getByRole('dialog').getByRole('button', { name: 'Thu hồi' }).click();
    await expect(admin.getByText('không còn ai xem được người dùng và giao được vai trò')).toBeVisible();
    await admin.reload();
    await expect(admin.getByRole('list', { name: 'Vai trò đang giữ' })).toContainText('Quản trị doanh nghiệp');
  });

  await test.step('6. Khóa một người thì người đó mất quyền; mở lại thì có lại vai trò cũ', async () => {
    const manager = await signIn(browser, login.manager, '/sales/orders');
    await expect(heading(manager)).toHaveText('Đơn bán');
    await openUser(admin, NAMES.manager);
    await admin.getByRole('tab', { name: 'Tài khoản' }).click();
    await admin.getByRole('button', { name: 'Khóa tài khoản' }).click();
    await admin.getByRole('dialog').getByRole('button', { name: 'Khóa tài khoản' }).click();
    await expect(admin.locator('mep-page-header')).toContainText('Đã khóa');
    await untilHeading(manager, '/sales/orders', 'Không có quyền truy cập');

    // Mở lại chỉ gửi được khi đội vận hành đã xử lý xong yêu cầu khóa.
    await processAccountRequests(tenant);
    await admin.getByRole('button', { name: 'Mở lại tài khoản' }).click();
    await admin.getByRole('dialog').getByRole('button', { name: 'Mở lại' }).click();
    await expect(admin.getByRole('button', { name: 'Khóa tài khoản' })).toBeVisible();
    await untilHeading(manager, '/sales/orders', 'Đơn bán');
  });
});
