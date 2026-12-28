import { TestBed } from '@angular/core/testing';
import { Router } from '@angular/router';
import type { CustomerSupplierLinkSuggestionView, CustomerSupplierLinkView } from '@api/generated';
import { ME, Screen } from '@core/testing/screen';
import { vietnamToday } from '@shared/dates';
import { masterdataScreen, pageOf } from '../common/testing';

const LINK = 'masterdata.customer-supplier-link';
const LINKS = '/api/customer-supplier-links';
const SUGGESTIONS = `${LINKS}/suggestions`;

const pair: CustomerSupplierLinkSuggestionView = {
  customerId: 'k1',
  customerCode: 'KH-01',
  customerName: 'Cơ khí A',
  supplierId: 'n1',
  supplierCode: 'NCC-01',
  supplierName: 'Cơ khí A',
  taxCode: '0100000001',
};
const link = (extra: Partial<CustomerSupplierLinkView> = {}): CustomerSupplierLinkView => ({
  id: 'l1',
  customerId: 'k1',
  supplierId: 'n1',
  taxCode: '0100000001',
  effectiveFrom: '2026-12-01',
  note: 'Biên bản 05',
  status: 'PENDING',
  createdBy: 'u-khac',
  updatedBy: 'u-khac',
  approvedBy: null,
  approvedAt: null,
  ...extra,
});

describe('màn hình liên kết bù trừ', () => {
  let screen: Screen;
  const start = (...actions: string[]) => {
    screen = masterdataScreen(...['read', ...actions].map((action) => `${LINK}:${action}`));
  };
  const openLink = async (view: CustomerSupplierLinkView) => {
    await screen.open('/masterdata/partner-links/l1');
    await screen.reply(screen.request('GET', `${LINKS}/l1`), view, 2);
  };

  beforeEach(() => {
    vi.spyOn(console, 'warn').mockImplementation(() => undefined);
  });
  afterEach(() => {
    screen.dispose();
    vi.restoreAllMocks();
  });

  describe('người lập đề nghị', () => {
    beforeEach(async () => {
      start('create', 'cancel');
      await screen.open('/masterdata/partner-links');
      await screen.reply(screen.request('GET', SUGGESTIONS), pageOf([pair]));
      await screen.reply(screen.request('GET', LINKS), pageOf([]));
    });

    it('chọn cặp gợi ý, gửi đề nghị từ hôm nay, rồi cả hai danh sách tải lại', async () => {
      expect(screen.text('[aria-label="Cặp được gợi ý"]')).toContain('KH-01 · Cơ khí A Nhà cung cấp NCC-01');
      await screen.click('Đề nghị liên kết');
      await screen.type(screen.field('Ghi chú'), '  Biên bản 05 ');
      await screen.click('Gửi đề nghị');
      const post = screen.request('POST', LINKS);
      expect(post.request.body).toEqual({
        customerId: 'k1',
        supplierId: 'n1',
        effectiveFrom: vietnamToday(),
        note: 'Biên bản 05',
      });
      await screen.reply(post, link({ createdBy: ME }), 0, 201);
      expect(screen.notifier.infos).toEqual(['Đã gửi đề nghị liên kết']);
      expect(screen.root().querySelector('form')).toBeNull();
      await screen.reply(screen.request('GET', SUGGESTIONS), pageOf([]));
      expect(screen.text('[aria-label="Cặp được gợi ý"]')).toContain('Không còn cặp nào');
      await screen.reply(screen.request('GET', LINKS), pageOf([link({ createdBy: ME })]));
      expect(screen.text('tbody')).toContain('0100000001');
      expect(screen.text('tbody')).toContain('Chờ duyệt');
    });

    it('xóa ngày thì không gửi', async () => {
      await screen.click('Đề nghị liên kết');
      await screen.type(screen.field('Bù trừ được từ ngày'), '');
      await screen.click('Gửi đề nghị');
      screen.http.expectNone((r) => r.method === 'POST');
      expect(screen.field('Bù trừ được từ ngày').getAttribute('aria-invalid')).toBe('true');
    });

    it('lõi từ chối thì form còn nguyên để thử lại', async () => {
      await screen.click('Đề nghị liên kết');
      await screen.type(screen.field('Ghi chú'), 'Biên bản 05');
      await screen.click('Gửi đề nghị');
      await screen.problem(screen.request('POST', LINKS), 409, 'MEP-MD-LINK-EXISTS');
      expect(screen.field('Ghi chú').value).toBe('Biên bản 05');
      expect(screen.buttons()).toContain('Gửi đề nghị');
    });

    it('đang gõ dở mà rời trang thì hỏi', async () => {
      await screen.click('Đề nghị liên kết');
      await screen.type(screen.field('Ghi chú'), 'Biên bản 05');
      screen.notifier.answer = null;
      await screen.go('/masterdata/uoms');
      expect(screen.notifier.questions).toHaveLength(1);
      expect(TestBed.inject(Router).url).toBe('/masterdata/partner-links');
    });

    it('còn cặp chưa hiện hết thì nói rõ', async () => {
      screen.change('md.customer_supplier_link', ['l9']);
      await new Promise((resolve) => setTimeout(resolve, 320));
      await screen.reply(screen.request('GET', SUGGESTIONS), pageOf([pair], 45));
      expect(screen.text('mep-link-suggestions')).toContain('Đang hiện 1 trên 45 cặp');
    });
  });

  it('người duyệt không thấy phần gợi ý; lọc trạng thái nằm trên địa chỉ trang', async () => {
    start('approve');
    await screen.open('/masterdata/partner-links?status=PENDING');
    const list = screen.request('GET', LINKS);
    expect(list.request.params.get('status')).toBe('PENDING');
    await screen.reply(list, pageOf([link()]));
    expect(screen.root().querySelector('mep-link-suggestions')).toBeNull();
    expect(screen.root().querySelector('tbody a')?.getAttribute('href')).toBe('/masterdata/partner-links/l1');
  });

  it('duyệt gửi đúng phiên bản; xong thì ngừng được', async () => {
    start('approve', 'update', 'cancel');
    await openLink(link());
    expect(screen.text('dl')).toContain('Biên bản 05');
    expect(screen.buttons()).not.toContain('Ngừng liên kết');
    await screen.click('Duyệt');
    const approve = screen.request('POST', `${LINKS}/l1/approve`);
    expect(approve.request.headers.get('If-Match')).toBe('"2"');
    await screen.reply(approve, link({ status: 'ACTIVE' }), 3);
    expect(screen.notifier.infos).toEqual(['Đã duyệt liên kết']);
    expect(screen.buttons()).not.toContain('Hủy đề nghị');
    await screen.click('Ngừng liên kết');
    expect(screen.request('POST', `${LINKS}/l1/deactivate`).request.headers.get('If-Match')).toBe('"3"');
  });

  it('người đề nghị không tự duyệt được nhưng hủy được', async () => {
    start('approve', 'cancel');
    await openLink(link({ createdBy: ME }));
    expect(screen.buttons()).not.toContain('Duyệt');
    expect(screen.text()).toContain('cần một người khác duyệt');
    await screen.click('Hủy đề nghị');
    await screen.reply(screen.request('POST', `${LINKS}/l1/cancel`), link({ status: 'CANCELLED' }), 3);
    expect(screen.text()).toContain('Đã hủy');
    expect(screen.text()).not.toContain('cần một người khác duyệt');
  });

  it('không mở được thì nói lý do và cho thử lại', async () => {
    start();
    await screen.open('/masterdata/partner-links/l1');
    await screen.problem(screen.request('GET', `${LINKS}/l1`), 404, 'MEP-API-NOT-FOUND');
    expect(screen.root().querySelector('[role=alert]')).not.toBeNull();
    await screen.click('Thử lại');
    screen.request('GET', `${LINKS}/l1`);
  });
});
