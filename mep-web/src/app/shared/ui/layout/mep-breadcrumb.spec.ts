import { Component, signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { MepBreadcrumb, MepBreadcrumbItem } from './mep-breadcrumb';

@Component({ selector: 'mep-test-page', template: 'trang' })
class Page {}

@Component({ selector: 'mep-bc-host', imports: [MepBreadcrumb], template: `<mep-breadcrumb [items]="items()" />` })
class Host {
  readonly items = signal<MepBreadcrumbItem[]>([]);
}

async function render(items: MepBreadcrumbItem[]) {
  TestBed.configureTestingModule({ providers: [provideRouter([{ path: '**', component: Page }])] });
  const fixture = TestBed.createComponent(Host);
  fixture.componentInstance.items.set(items);
  await fixture.whenStable();
  const host = fixture.nativeElement as HTMLElement;
  return {
    fixture,
    host,
    set: async (next: MepBreadcrumbItem[]) => {
      fixture.componentInstance.items.set(next);
      await fixture.whenStable();
    },
  };
}

describe('mep-breadcrumb', () => {
  afterEach(() => {
    TestBed.resetTestingModule();
    document.body.replaceChildren();
  });

  it('các mục đầu là liên kết, mục cuối là chữ có aria-current="page" (không phải liên kết)', async () => {
    const { host } = await render([
      { label: 'Trang chủ', routerLink: '/' },
      { label: 'Bán hàng', routerLink: '/sales' },
      { label: 'Đơn bán SO-001', routerLink: '/sales/orders/1' },
    ]);
    const links = Array.from(host.querySelectorAll('a'));
    expect(links.map((a) => [a.textContent?.trim(), a.getAttribute('href')])).toEqual([
      ['Trang chủ', '/'],
      ['Bán hàng', '/sales'],
    ]);
    const current = host.querySelector('[aria-current="page"]');
    expect(current?.tagName).toBe('SPAN');
    expect(current?.textContent?.trim()).toBe('Đơn bán SO-001');
    expect(host.querySelectorAll('[aria-current]')).toHaveLength(1);
  });

  it('mục giữa không có routerLink hiện là chữ thường, không phải liên kết', async () => {
    const { host } = await render([{ label: 'Trang chủ', routerLink: '/' }, { label: 'Nhóm' }, { label: 'Cuối' }]);
    expect(host.querySelectorAll('a')).toHaveLength(1);
    expect(host.textContent).toContain('Nhóm');
  });

  it('một mục duy nhất là mục hiện tại', async () => {
    const { host } = await render([{ label: 'Trang chủ', routerLink: '/' }]);
    expect(host.querySelector('a')).toBeNull();
    expect(host.querySelector('[aria-current="page"]')?.textContent?.trim()).toBe('Trang chủ');
  });

  it('là <nav> có nhãn tiếng Việt và danh sách có thứ tự', async () => {
    const { host } = await render([{ label: 'A', routerLink: '/' }, { label: 'B' }]);
    expect(host.querySelector('nav')?.getAttribute('aria-label')).toBe('Đường dẫn');
    expect(host.querySelectorAll('ol > li')).toHaveLength(2);
  });

  it('rỗng thì không dựng gì', async () => {
    const { host } = await render([]);
    expect(host.querySelector('nav')).toBeNull();
  });

  it('đổi mục thì cập nhật; mục cuối mới nhận aria-current', async () => {
    const { host, set } = await render([{ label: 'A', routerLink: '/' }, { label: 'B' }]);
    await set([{ label: 'A', routerLink: '/' }, { label: 'B', routerLink: '/b' }, { label: 'C' }]);
    expect(host.querySelector('[aria-current="page"]')?.textContent?.trim()).toBe('C');
    expect(host.querySelectorAll('a')).toHaveLength(2);
  });

  it('nhãn là văn bản thuần', async () => {
    const { host } = await render([{ label: '<img src=x onerror=alert(1)>' }]);
    expect(host.querySelector('img')).toBeNull();
    expect(host.textContent).toContain('<img src=x onerror=alert(1)>');
  });
});
