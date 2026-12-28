import { TestBed } from '@angular/core/testing';
import { Component } from '@angular/core';
import { provideRouter, Router } from '@angular/router';
import { signalStore } from '@ngrx/signals';
import { of } from 'rxjs';
import { ListUrlConfig, readListQuery, writeListQuery } from './list-url';
import type { ListQuery } from './paging';
import { withPagedList } from './with-paged-list';

interface Filter {
  q?: string;
  status?: string;
}

const URL: ListUrlConfig<Filter> = {
  filterKeys: ['q', 'status'],
  sorts: ['code', 'name'],
  readFilter: ({ q, status }) => ({
    ...(q === undefined ? {} : { q }),
    ...(status === 'DRAFT' ? { status } : {}),
  }),
};
const DEFAULTS = { sort: 'code,asc', size: 20 };

describe('readListQuery', () => {
  it('địa chỉ trống: mọi thứ mặc định', () => {
    expect(readListQuery({}, URL, DEFAULTS)).toEqual({ filter: {}, sort: 'code,asc', page: 0, size: 20 });
  });

  it('đọc bộ lọc, trang (đếm từ 1), kích thước, thứ tự', () => {
    const params = { q: 'cơ khí', status: 'DRAFT', page: '3', size: '50', sort: 'name,desc' };
    expect(readListQuery(params, URL, DEFAULTS)).toEqual({
      filter: { q: 'cơ khí', status: 'DRAFT' },
      sort: 'name,desc',
      page: 2,
      size: 50,
    });
  });

  it.each([
    [{ page: '0' }],
    [{ page: '-1' }],
    [{ page: 'abc' }],
    [{ size: '201' }],
    [{ size: '0' }],
    [{ sort: 'creditLimit,asc' }],
    [{ sort: 'code,lên' }],
    [{ status: 'LẠ' }],
    [{ q: ['a', 'b'] }],
  ])('giá trị sai %j thì lấy mặc định, không ném', (params) => {
    expect(readListQuery(params, URL, DEFAULTS)).toEqual({ filter: {}, sort: 'code,asc', page: 0, size: 20 });
  });
});

describe('writeListQuery', () => {
  it('giá trị bằng mặc định thì gỡ khỏi địa chỉ', () => {
    const query: ListQuery<Filter> = { filter: {}, sort: 'code,asc', page: 0, size: 20 };
    expect(writeListQuery(query, URL, DEFAULTS)).toEqual({
      q: null,
      status: null,
      page: null,
      size: null,
      sort: null,
    });
  });

  it('ghi rồi đọc lại ra đúng truy vấn', () => {
    const query: ListQuery<Filter> = { filter: { q: 'a&b' }, sort: 'name,desc', page: 4, size: 100 };
    const written = writeListQuery(query, URL, DEFAULTS);
    expect(written['page']).toBe('5');
    expect(readListQuery(written, URL, DEFAULTS)).toEqual(query);
  });
});

@Component({ template: '' })
class Blank {}

describe('withPagedList gắn với địa chỉ trang', () => {
  const loads: ListQuery<Filter>[] = [];
  const Store = signalStore(
    withPagedList<{ id: string }, Filter>(() => ({
      url: URL,
      defaultSort: DEFAULTS.sort,
      load: (query) => {
        loads.push(query);
        return of({ items: [], page: query.page, size: query.size, totalItems: 0, totalPages: 0 });
      },
    })),
  );

  let router: Router;
  let store: InstanceType<typeof Store>;

  async function open(url: string): Promise<void> {
    loads.length = 0;
    TestBed.configureTestingModule({ providers: [Store, provideRouter([{ path: '**', component: Blank }])] });
    router = TestBed.inject(Router);
    await router.navigateByUrl(url);
    store = TestBed.inject(Store);
    store.load();
    await settle();
  }

  const settle = () => new Promise((resolve) => setTimeout(resolve, 5));

  it('lần tải đầu theo địa chỉ trang', async () => {
    await open('/ds?q=abc&page=2&sort=name,desc');
    expect(loads).toEqual([{ filter: { q: 'abc' }, page: 1, size: 20, sort: 'name,desc' }]);
  });

  it('đổi bộ lọc thì ghi lên địa chỉ, giữ tham số lạ, và chỉ tải một lần', async () => {
    await open('/ds?khac=1&page=2');
    loads.length = 0;
    store.setFilter({ q: 'mới' });
    await settle();
    expect(router.parseUrl(router.url).queryParams).toEqual({ khac: '1', q: 'mới' });
    expect(loads).toHaveLength(1);
  });

  it('địa chỉ đổi từ ngoài (bấm lại mục menu) thì tải theo địa chỉ mới', async () => {
    await open('/ds?q=abc');
    loads.length = 0;
    await router.navigateByUrl('/ds');
    await settle();
    expect(loads).toEqual([{ filter: {}, page: 0, size: 20, sort: 'code,asc' }]);
    expect(store.filter()).toEqual({});
  });

  it('chuyển sang trang khác thì không tải', async () => {
    await open('/ds?q=abc');
    loads.length = 0;
    await router.navigateByUrl('/khac?q=x');
    await settle();
    expect(loads).toHaveLength(0);
  });
});
