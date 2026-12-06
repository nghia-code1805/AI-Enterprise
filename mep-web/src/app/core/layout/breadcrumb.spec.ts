import { Component } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { provideRouter, Router } from '@angular/router';
import { RouterTestingHarness } from '@angular/router/testing';
import { buildBreadcrumbs } from './breadcrumb';

@Component({ template: '' })
class Blank {}

describe('buildBreadcrumbs', () => {
  const routes = [
    {
      path: '',
      component: Blank,
      data: { breadcrumb: 'Trang chủ' },
      children: [
        { path: '', pathMatch: 'full' as const, component: Blank },
        {
          path: 'sales',
          data: { menu: 'sales', breadcrumb: 'Bán hàng' },
          children: [
            { path: '', component: Blank },
            { path: 'orders/:id', component: Blank, data: { breadcrumb: 'Đơn hàng' } },
            { path: 'khong-nhan', component: Blank },
          ],
        },
      ],
    },
  ];

  let harness: RouterTestingHarness;
  let router: Router;

  beforeEach(async () => {
    TestBed.configureTestingModule({ providers: [provideRouter(routes)] });
    harness = await RouterTestingHarness.create();
    router = TestBed.inject(Router);
  });

  const crumbs = () => buildBreadcrumbs(router.routerState.snapshot.root);

  it('trang chủ: một mục "Trang chủ" trỏ về "/" (không lặp lại do route con rỗng kế thừa data)', async () => {
    await harness.navigateByUrl('/');
    expect(crumbs()).toEqual([{ label: 'Trang chủ', routerLink: '/' }]);
  });

  it('phân hệ: Trang chủ rồi Bán hàng, liên kết là đường dẫn tích lũy', async () => {
    await harness.navigateByUrl('/sales');
    expect(crumbs()).toEqual([
      { label: 'Trang chủ', routerLink: '/' },
      { label: 'Bán hàng', routerLink: '/sales' },
    ]);
  });

  it('route sâu hơn: mục cuối mang đường dẫn đầy đủ (kể cả tham số)', async () => {
    await harness.navigateByUrl('/sales/orders/42');
    expect(crumbs()).toEqual([
      { label: 'Trang chủ', routerLink: '/' },
      { label: 'Bán hàng', routerLink: '/sales' },
      { label: 'Đơn hàng', routerLink: '/sales/orders/42' },
    ]);
  });

  it('route không khai breadcrumb thì bị bỏ qua, không kế thừa của cha', async () => {
    await harness.navigateByUrl('/sales/khong-nhan');
    expect(crumbs().map((item) => item.label)).toEqual(['Trang chủ', 'Bán hàng']);
  });

  it('data.breadcrumb không phải chuỗi hoặc rỗng bị bỏ qua', () => {
    const root = { routeConfig: { data: { breadcrumb: 42 } }, url: [], firstChild: null } as never;
    expect(buildBreadcrumbs(root)).toEqual([]);
    const blank = { routeConfig: { data: { breadcrumb: '' } }, url: [], firstChild: null } as never;
    expect(buildBreadcrumbs(blank)).toEqual([]);
  });
});
