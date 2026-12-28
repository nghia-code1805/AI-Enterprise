import { Component, signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { RouterTestingHarness } from '@angular/router/testing';
import { MepMenuItem, MepNavMenu } from './mep-nav-menu';

@Component({ selector: 'mep-test-page', template: 'trang' })
class Page {}

@Component({ selector: 'mep-nav-host', imports: [MepNavMenu], template: `<mep-nav-menu [items]="items()" />` })
class Host {
  readonly items = signal<MepMenuItem[]>([]);
}

const ROUTES = [
  { path: '', component: Page },
  { path: 'sales', component: Page },
  { path: 'sales/orders', component: Page },
  { path: 'accounting', component: Page },
];

async function render(items: MepMenuItem[]) {
  TestBed.configureTestingModule({ providers: [provideRouter(ROUTES)] });
  const harness = await RouterTestingHarness.create();
  const fixture = TestBed.createComponent(Host);
  fixture.componentInstance.items.set(items);
  await fixture.whenStable();
  const host = fixture.nativeElement as HTMLElement;
  return {
    fixture,
    host,
    harness,
    links: () => Array.from(host.querySelectorAll('a')),
    texts: () => Array.from(host.querySelectorAll('a, button')).map((e) => (e.textContent ?? '').trim()),
    set: async (next: MepMenuItem[]) => {
      fixture.componentInstance.items.set(next);
      await fixture.whenStable();
    },
  };
}

describe('mep-nav-menu', () => {
  afterEach(() => {
    TestBed.resetTestingModule();
    document.body.replaceChildren();
  });

  it('hiện mục có routerLink dạng liên kết với href đúng', async () => {
    const { links } = await render([
      { label: 'Bán hàng', routerLink: '/sales' },
      { label: 'Kế toán', routerLink: ['/accounting'] },
    ]);
    expect(links().map((a) => [a.textContent?.trim(), a.getAttribute('href')])).toEqual([
      ['Bán hàng', '/sales'],
      ['Kế toán', '/accounting'],
    ]);
  });

  it('ẩn mục không có routerLink và không có mục con', async () => {
    const { texts } = await render([
      { label: 'Bán hàng', routerLink: '/sales' },
      { label: 'Không đích' },
      { label: 'Rỗng', routerLink: [] },
      { label: 'Con rỗng', children: [] },
      { label: 'Con cũng không đích', children: [{ label: 'x' }] },
    ]);
    expect(texts()).toEqual(['Bán hàng']);
  });

  it('nhóm có mục con hợp lệ: hiện nhóm và chỉ các con có đích', async () => {
    const { texts } = await render([
      {
        label: 'Bán hàng',
        children: [{ label: 'Đơn bán', routerLink: '/sales/orders' }, { label: 'Không đích' }],
      },
    ]);
    expect(texts()).toEqual(['Bán hàng', 'Đơn bán']);
  });

  it('nhóm có nút bật tắt với aria-expanded; bấm thì ẩn các mục con', async () => {
    const { host, fixture } = await render([
      { label: 'Bán hàng', children: [{ label: 'Đơn bán', routerLink: '/sales/orders' }] },
    ]);
    const toggle = host.querySelector('button') as HTMLButtonElement;
    expect(toggle.getAttribute('aria-expanded')).toBe('true');
    toggle.click();
    await fixture.whenStable();
    expect(toggle.getAttribute('aria-expanded')).toBe('false');
    expect(host.querySelector('a')).toBeNull();
    toggle.click();
    await fixture.whenStable();
    expect(host.querySelector('a')?.textContent?.trim()).toBe('Đơn bán');
  });

  it('mục đang ở đúng route được đánh dấu aria-current="page" và class mep-active', async () => {
    const { harness, links, fixture } = await render([
      { label: 'Bán hàng', routerLink: '/sales' },
      { label: 'Kế toán', routerLink: '/accounting' },
    ]);
    await harness.navigateByUrl('/accounting');
    await fixture.whenStable();
    const [sales, accounting] = links();
    expect(accounting?.getAttribute('aria-current')).toBe('page');
    expect(accounting?.classList.contains('mep-active')).toBe(true);
    expect(sales?.hasAttribute('aria-current')).toBe(false);
    expect(sales?.classList.contains('mep-active')).toBe(false);
  });

  it('route con vẫn làm sáng mục cha (khớp tiền tố) trừ khi exact', async () => {
    const { harness, links, fixture } = await render([
      { label: 'Trang chủ', routerLink: '/', exact: true },
      { label: 'Bán hàng', routerLink: '/sales' },
    ]);
    await harness.navigateByUrl('/sales/orders');
    await fixture.whenStable();
    const [home, sales] = links();
    expect(sales?.classList.contains('mep-active')).toBe(true);
    expect(home?.classList.contains('mep-active')).toBe(false);
    await harness.navigateByUrl('/');
    await fixture.whenStable();
    expect(home?.classList.contains('mep-active')).toBe(true);
  });

  it('có icon thì hiện biểu tượng ẩn với trình đọc màn hình', async () => {
    const { host } = await render([{ label: 'Bán hàng', routerLink: '/sales', icon: 'pi pi-shopping-cart' }]);
    const icon = host.querySelector('i');
    expect(icon?.className).toContain('pi-shopping-cart');
    expect(icon?.getAttribute('aria-hidden')).toBe('true');
  });

  it('là <nav> có nhãn tiếng Việt, mục trong danh sách', async () => {
    const { host } = await render([{ label: 'Bán hàng', routerLink: '/sales' }]);
    expect(host.querySelector('nav')?.getAttribute('aria-label')).toBe('Menu chính');
    expect(host.querySelectorAll('ul li')).toHaveLength(1);
  });

  it('mục có số việc đang chờ thì hiện số kèm chữ cho trình đọc màn hình; hết việc thì số mất', async () => {
    const item = { label: 'Hàng chờ duyệt', routerLink: '/sales' };
    const { host, set } = await render([{ ...item, badge: { text: '3', label: 'việc đang chờ' } }]);
    const badge = host.querySelector('a [data-testid="nav-badge"]');
    expect(badge?.textContent?.trim()).toBe('3 việc đang chờ');
    expect(badge?.querySelector('.mep-visually-hidden')?.textContent?.trim()).toBe('việc đang chờ');
    await set([item]);
    expect(host.querySelector('[data-testid="nav-badge"]')).toBeNull();
  });

  it('nhãn là văn bản thuần', async () => {
    const { host } = await render([{ label: '<img src=x onerror=alert(1)>', routerLink: '/sales' }]);
    expect(host.querySelector('img')).toBeNull();
    expect(host.textContent).toContain('<img src=x onerror=alert(1)>');
  });

  it('đổi danh sách mục thì menu cập nhật; rỗng thì không dựng gì thừa', async () => {
    const { host, set, texts } = await render([{ label: 'Bán hàng', routerLink: '/sales' }]);
    await set([{ label: 'Kế toán', routerLink: '/accounting' }]);
    expect(texts()).toEqual(['Kế toán']);
    await set([]);
    expect(host.querySelector('li')).toBeNull();
  });

  it('bàn phím: mọi mục là liên kết hoặc nút gốc (Tab và Enter dùng được, không tabindex lạ)', async () => {
    const { host } = await render([
      { label: 'Bán hàng', children: [{ label: 'Đơn bán', routerLink: '/sales/orders' }] },
      { label: 'Kế toán', routerLink: '/accounting' },
    ]);
    for (const el of Array.from(host.querySelectorAll('a, button'))) {
      expect(el.getAttribute('tabindex')).toBeNull();
    }
    expect(host.querySelector('button')?.getAttribute('type')).toBe('button');
  });
});
