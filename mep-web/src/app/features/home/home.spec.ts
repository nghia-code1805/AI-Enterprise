import { TestBed } from '@angular/core/testing';
import { Router } from '@angular/router';
import type { ApprovalInboxItem, MyDocument } from '@api/generated';
import { InboxCount } from '@core/approvals';
import { Screen } from '@core/testing/screen';
import { provideMepUi } from '@ui';
import { ApprovalsPage } from './approvals-page';
import { HomePage } from './home-page';

const INBOX = '/api/approvals/inbox';
const COUNT = '/api/approvals/inbox/count';
const MINE = '/api/documents/mine';

const job = (extra: Partial<ApprovalInboxItem> = {}): ApprovalInboxItem => ({
  type: 'SALES_ORDER',
  id: 'd1',
  summary: 'Bán ghế',
  party: { kind: 'CUSTOMER', id: 'k1' },
  orgUnitId: 'cn-a',
  docDate: '2026-12-20',
  amount: '1100000',
  requestedBy: 'u2',
  requestedAt: '2026-12-28T01:00:00Z',
  currentLevel: 1,
  totalLevels: 2,
  ...extra,
});

const mine = (extra: Partial<MyDocument> = {}): MyDocument => ({
  type: 'SALES_ORDER',
  id: 'd2',
  summary: 'Bán bàn',
  party: null,
  docDate: '2026-12-21',
  orgUnitId: 'cn-a',
  amount: null,
  returnComment: null,
  returnedAt: null,
  returnedBy: null,
  submittedAt: null,
  updatedAt: '2026-12-28T01:00:00Z',
  ...extra,
});

const pageOf = (items: unknown[], totalItems = items.length) => ({
  items,
  page: 0,
  size: 5,
  totalItems,
  totalPages: 1,
});

describe('trang chủ và hàng chờ duyệt', () => {
  let screen: Screen;
  const start = (permissions: string[]) => {
    screen = new Screen(
      [
        { path: '', pathMatch: 'full', component: HomePage },
        { path: 'approvals', component: ApprovalsPage },
      ],
      permissions,
      [provideMepUi()],
    );
  };
  /** Chờ các bước gộp 300 ms. */
  const settled = async () => {
    await new Promise((resolve) => setTimeout(resolve, 320));
    await screen.settle();
  };
  async function answerMine(lists: Partial<Record<string, object>> = {}): Promise<void> {
    for (const target of screen.pending(MINE)) {
      await screen.reply(target, lists[target.request.params.get('state') ?? ''] ?? pageOf([]));
    }
    await screen.nameLabels();
  }

  afterEach(() => {
    screen.dispose();
  });

  describe('trang chủ', () => {
    it('người không giữ quyền duyệt nào: không có mục chờ duyệt, không hỏi hàng chờ', async () => {
      start(['sales.order:read', 'sales.order:create']);
      await screen.open('/');
      await answerMine();
      await settled();
      expect(screen.text()).not.toContain('Chờ bạn duyệt');
      expect(screen.pending(INBOX)).toHaveLength(0);
      expect(screen.pending(COUNT)).toHaveLength(0);
      expect(screen.text()).toContain('Bạn không có bản nháp nào.');
    });

    it('việc chờ duyệt: tên loại, đối tượng, số tiền, người gửi, cấp; còn nữa thì có lối xem tất cả', async () => {
      start(['sales.order:approve']);
      await screen.open('/');
      const inbox = screen.request('GET', INBOX);
      expect(inbox.request.params.get('limit')).toBe('5');
      await screen.reply(inbox, { items: [job()], total: 9, more: false });
      await answerMine();
      await settled();
      await screen.reply(screen.request('GET', COUNT), { count: 9, more: false });
      const section = screen.text('[data-testid="home-inbox"]');
      expect(section).toContain('Chờ bạn duyệt (9)');
      expect(section).toContain('Đơn bán');
      expect(section).toContain('tên-k1');
      expect(section).toContain('1.100.000');
      expect(section).toContain('tên-u2');
      expect(section).toContain('Cấp 1/2');
      expect(screen.root().querySelector('tbody a')?.getAttribute('href')).toBe('/sales/orders/d1');
      expect(section).toContain('Xem tất cả việc chờ duyệt');
    });

    it('bị trả về: hiện ý kiến và người trả; loại chưa có màn hình thì không có liên kết', async () => {
      start([]);
      await screen.open('/');
      await answerMine({
        RETURNED: pageOf([mine({ returnComment: 'Sai giá', returnedBy: 'u3', returnedAt: '2026-12-28T02:00:00Z' })]),
        DRAFT: pageOf([mine({ type: 'JOURNAL_VOUCHER', id: 'p1', summary: '<b>chi</b>' })]),
      });
      expect(screen.text('[data-testid="mine-RETURNED"]')).toContain('Sai giá');
      expect(screen.text('[data-testid="mine-RETURNED"]')).toContain('tên-u3');
      const drafts = screen.root().querySelector('[data-testid="mine-DRAFT"]');
      expect(drafts?.querySelector('a')).toBeNull();
      expect(drafts?.textContent).toContain('chưa có màn hình');
      expect(drafts?.querySelector('b')).toBeNull();
    });

    it('nhiều hơn năm dòng thì xem thêm; có gì đổi thì tải lại đủ số dòng đang xem', async () => {
      start([]);
      await screen.open('/');
      await answerMine({ DRAFT: pageOf([mine()], 30) });
      await screen.click('Xem thêm');
      const more = screen.request('GET', MINE);
      expect(more.request.params.get('size')).toBe('25');
      await screen.reply(more, pageOf([mine()], 1));
      screen.change('sal.sales_order', ['d2']);
      screen.change('sal.sales_order', ['d3']);
      await settled();
      const again = screen.pending(MINE);
      expect(again.map((r) => [r.request.params.get('state'), r.request.params.get('size')])).toEqual([
        ['RETURNED', '5'],
        ['DRAFT', '25'],
        ['PENDING', '5'],
      ]);
    });

    it('tải lỗi một mục thì các mục khác vẫn hiện, và thử lại được', async () => {
      start([]);
      await screen.open('/');
      const [first] = screen.pending(MINE);
      await screen.problem(first!, 500, 'MEP-API-INTERNAL');
      expect(screen.text('[data-testid="mine-RETURNED"]')).toContain('Không tải được. Chi tiết lỗi');
      await screen.click('Thử lại');
      await answerMine();
      expect(screen.text('[data-testid="mine-RETURNED"]')).toContain('Không có chứng từ nào của bạn bị trả về.');
    });
  });

  describe('hàng chờ duyệt', () => {
    beforeEach(() => start(['sales.order:approve', 'masterdata.customer:approve']));

    it('lọc theo loại nằm trên địa chỉ trang, có số việc của từng loại', async () => {
      await screen.open('/approvals?type=CUSTOMER');
      await screen.reply(screen.request('GET', INBOX), {
        items: [
          job(),
          job({ id: 'd9' }),
          job({ type: 'CUSTOMER', id: 'k7', party: { kind: 'CUSTOMER', id: 'k7' }, amount: null }),
        ],
        total: 3,
        more: true,
      });
      const select = screen.root().querySelector('select')!;
      expect(Array.from(select.options).map((o) => o.textContent.trim())).toEqual([
        'Mọi loại việc',
        'Đơn bán (2)',
        'Khách hàng mới (1)',
      ]);
      expect(screen.root().querySelectorAll('tbody tr')).toHaveLength(1);
      expect(screen.text()).toContain('Còn việc nữa');
      select.value = '';
      select.dispatchEvent(new Event('change'));
      await screen.settle();
      expect(TestBed.inject(Router).url).toBe('/approvals');
      expect(screen.root().querySelectorAll('tbody tr')).toHaveLength(3);
    });

    it('không có việc nào thì nói vậy', async () => {
      await screen.open('/approvals');
      await screen.reply(screen.request('GET', INBOX), { items: [], total: 0, more: false });
      expect(screen.text()).toContain('Không có việc nào chờ bạn duyệt.');
    });
  });

  describe('số đếm ở menu', () => {
    it('hỏi lại khi có gì đổi và khi được gọi; lỗi thì giữ số cũ; mất quyền thì hết số', async () => {
      start(['sales.order:approve']);
      const count = TestBed.inject(InboxCount);
      await screen.open('/khong-co');
      await settled();
      await screen.reply(screen.request('GET', COUNT), { count: 3, more: true });
      expect(count.text()).toBe('3+');
      screen.change('x', ['1']);
      count.refresh();
      await settled();
      await screen.problem(screen.request('GET', COUNT), 503, 'MEP-API-BUSY');
      expect(count.text()).toBe('3+');
      count.refresh();
      await settled();
      await screen.reply(screen.request('GET', COUNT), { count: 0, more: false });
      expect(count.text()).toBeNull();
      screen.permissions.set([]);
      await screen.settle();
      await settled();
      expect(count.isApprover()).toBe(false);
      expect(screen.pending(COUNT)).toHaveLength(0);
    });
  });

  describe('nhắc giao vai trò', () => {
    const ASSIGNER = ['platform.user:read', 'platform.user-role:read', 'platform.user-role:create'];

    it('quản trị thấy số người chưa có vai trò, liên kết mở đúng bộ lọc', async () => {
      start(ASSIGNER);
      await screen.open('/');
      const target = screen.request('GET', '/api/users');
      expect(target.request.params.get('withoutRole')).toBe('true');
      await screen.reply(target, pageOf([], 3));
      expect(screen.text('[data-testid="people-waiting"]')).toContain('Có 3 người chưa có vai trò');
      expect(screen.root().querySelector('[data-testid="people-waiting"] a')?.getAttribute('href')).toBe(
        '/platform/users?status=ACTIVE&withoutRole=true',
      );
    });

    it('không còn ai, hoặc không đếm được, thì không hiện gì', async () => {
      start(ASSIGNER);
      await screen.open('/');
      await screen.problem(screen.request('GET', '/api/users'), 503, 'MEP-API-BUSY');
      expect(screen.root().querySelector('[data-testid="people-waiting"]')).toBeNull();
      expect(screen.text('h1')).toBe('Việc của bạn');
    });

    it('người không giao vai trò thì không hỏi lõi', async () => {
      start(['platform.user:read']);
      await screen.open('/');
      expect(screen.pending('/api/users')).toHaveLength(0);
    });
  });
});
