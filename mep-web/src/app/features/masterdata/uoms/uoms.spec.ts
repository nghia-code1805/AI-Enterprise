import { TestBed } from '@angular/core/testing';
import { Router } from '@angular/router';
import type { UomView } from '@api/generated';
import { Screen } from '@core/testing/screen';
import { masterdataScreen, pageOf, select } from '../common/testing';

const uom = (extra: Partial<UomView> = {}): UomView => ({
  id: 'u1',
  code: 'KG',
  name: 'Kilôgam',
  decimals: 3,
  status: 'ACTIVE',
  ...extra,
});

/** Khung dùng chung của các danh mục không có bước duyệt, thử trên danh mục đơn giản nhất. */
describe('màn hình đơn vị tính', () => {
  let screen: Screen;
  const start = (...actions: string[]) => {
    screen = masterdataScreen(...actions.map((action) => `masterdata.uom:${action}`));
  };
  const url = () => TestBed.inject(Router).url;

  beforeEach(() => vi.spyOn(console, 'warn').mockImplementation(() => undefined));
  afterEach(() => {
    screen.dispose();
    vi.restoreAllMocks();
  });

  it('danh sách: lọc theo địa chỉ trang, dòng mở trang chi tiết, thiếu quyền tạo thì không có nút Thêm', async () => {
    start('read');
    await screen.open('/masterdata/uoms?status=ACTIVE&q=ki');
    const list = screen.request('GET', '/api/uoms');
    expect(list.request.params.get('q')).toBe('ki');
    expect(list.request.params.get('status')).toBe('ACTIVE');
    await screen.reply(list, pageOf([uom()]));
    expect(screen.root().querySelector('tbody a')?.getAttribute('href')).toBe('/masterdata/uoms/u1');
    expect(screen.text()).not.toContain('Thêm đơn vị tính');
    await screen.click('Bỏ lọc');
    expect(screen.request('GET', '/api/uoms').request.params.has('q')).toBe(false);
    expect(url()).toBe('/masterdata/uoms');
  });

  it('thêm mới: gửi đúng thân, về danh sách mà không hỏi bỏ thay đổi', async () => {
    start('read', 'create');
    await screen.open('/masterdata/uoms/new');
    await screen.click('Lưu');
    expect(screen.pending('/api/uoms')).toHaveLength(0);
    expect(screen.field('Mã đơn vị tính').getAttribute('aria-invalid')).toBe('true');
    await screen.type(screen.field('Mã đơn vị tính'), 'KG');
    await screen.type(screen.field('Tên'), ' Kilôgam ');
    await select(screen, 'Số chữ số lẻ', '3');
    await screen.click('Lưu');
    const post = screen.request('POST', '/api/uoms');
    expect(post.request.body).toEqual({ code: 'KG', name: 'Kilôgam', decimals: 3 });
    await screen.reply(post, uom(), 0, 201);
    expect(url()).toBe('/masterdata/uoms');
    expect(screen.notifier.questions).toHaveLength(0);
  });

  it('mã đã dùng: lỗi hiện ở đúng ô, chữ đã gõ còn nguyên; rời trang thì hỏi', async () => {
    start('read', 'create');
    await screen.open('/masterdata/uoms/new');
    await screen.type(screen.field('Mã đơn vị tính'), 'KG');
    await screen.type(screen.field('Tên'), 'Kilôgam');
    await screen.click('Lưu');
    await screen.problem(screen.request('POST', '/api/uoms'), 409, 'MEP-MD-CODE-TAKEN');
    expect(screen.field('Mã đơn vị tính').getAttribute('aria-invalid')).toBe('true');
    expect(screen.field('Mã đơn vị tính').value).toBe('KG');
    screen.notifier.answer = null;
    await screen.click('Hủy bỏ');
    expect(url()).toBe('/masterdata/uoms/new');
    expect(screen.notifier.questions).toHaveLength(1);
  });

  it('sửa: gửi If-Match và giữ nguyên trạng thái; lưu xong đóng form', async () => {
    start('read', 'update');
    await screen.open('/masterdata/uoms/u1');
    await screen.reply(screen.request('GET', '/api/uoms/u1'), uom({ status: 'INACTIVE' }), 4);
    await screen.click('Sửa');
    expect(screen.field('Tên').value).toBe('Kilôgam');
    await screen.type(screen.field('Tên'), 'Ki-lô-gam');
    await screen.click('Lưu');
    const put = screen.request('PUT', '/api/uoms/u1');
    expect(put.request.headers.get('If-Match')).toBe('"4"');
    expect(put.request.body).toEqual({ name: 'Ki-lô-gam', decimals: 3, status: 'INACTIVE' });
    await screen.reply(put, uom({ name: 'Ki-lô-gam', status: 'INACTIVE' }), 5);
    expect(screen.text('h1')).toBe('KG · Ki-lô-gam');
    expect(screen.buttons()).toContain('Sửa');
  });

  it('ngừng dùng: hỏi rồi gửi bản ghi giữ nguyên; lõi từ chối thì hiện đúng lý do trên trang', async () => {
    start('read', 'update');
    await screen.open('/masterdata/uoms/u1');
    await screen.reply(screen.request('GET', '/api/uoms/u1'), uom());
    screen.notifier.answer = null;
    await screen.click('Ngừng dùng');
    expect(screen.pending('/api/uoms/u1')).toHaveLength(0);
    screen.notifier.answer = { comment: null };
    await screen.click('Ngừng dùng');
    const put = screen.request('PUT', '/api/uoms/u1');
    expect(put.request.body).toEqual({ name: 'Kilôgam', decimals: 3, status: 'INACTIVE' });
    await screen.problem(put, 409, 'MEP-MD-IN-USE', [{ field: 'usage', message: 'Mặt hàng GO-01 đang dùng.' }]);
    expect(screen.text('[role=alert]')).toContain('Chi tiết lỗi');
    expect(screen.text('[role=alert]')).toContain('Mặt hàng GO-01 đang dùng.');
    expect(screen.text()).toContain('Đang dùng');
  });

  it('bản ghi vừa đổi trong lúc hộp thoại còn mở thì không gửi, mời xem lại', async () => {
    start('read', 'update');
    await screen.open('/masterdata/uoms/u1');
    await screen.reply(screen.request('GET', '/api/uoms/u1'), uom());
    screen.notifier.whileAsking = () => {
      screen.change('md.uom', ['u1']);
      screen.request('GET', '/api/uoms/u1').flush(uom({ name: 'Khác' }), { headers: { ETag: '"9"' } });
    };
    await screen.click('Ngừng dùng');
    expect(screen.pending('/api/uoms/u1')).toHaveLength(0);
    expect(screen.notifier.infos).toContain('Thông tin vừa được cập nhật');
  });

  it('không mở được thì nói lý do và cho thử lại', async () => {
    start('read');
    await screen.open('/masterdata/uoms/u1');
    await screen.problem(screen.request('GET', '/api/uoms/u1'), 404, 'MEP-API-NOT-FOUND');
    expect(screen.text()).toContain('Không mở được đơn vị tính này.');
    await screen.click('Thử lại');
    await screen.reply(screen.request('GET', '/api/uoms/u1'), uom());
    expect(screen.text('h1')).toBe('KG · Kilôgam');
    expect(screen.buttons()).not.toContain('Sửa');
  });
});
