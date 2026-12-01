import { assertPageAndSize, assertSort, DEFAULT_PAGE_SIZE, ListQuery, MAX_PAGE_SIZE, toListParams } from './paging';

describe('phân trang: kiểm tra và tham số query', () => {
  it('hằng số khớp PageQuery của lõi (mặc định 20, tối đa 200)', () => {
    expect(DEFAULT_PAGE_SIZE).toBe(20);
    expect(MAX_PAGE_SIZE).toBe(200);
  });

  it('chấp nhận trang từ 0 và kích thước 1–200', () => {
    expect(() => assertPageAndSize(0, 1)).not.toThrow();
    expect(() => assertPageAndSize(0, 200)).not.toThrow();
    expect(() => assertPageAndSize(7, 20)).not.toThrow();
  });

  it.each([
    [0, 0],
    [0, 201],
    [-1, 20],
    [1.5, 20],
    [0, 20.5],
    [Number.NaN, 20],
    [0, Number.NaN],
    [0, Number.POSITIVE_INFINITY],
    [11_000_000, 200],
  ])('trang %s, kích thước %s bị từ chối (lõi trả 400, không tự kẹp)', (page, size) => {
    expect(() => assertPageAndSize(page, size)).toThrow(RangeError);
  });

  it('sort đúng dạng <thuộc tính>[,asc|desc], kể cả thuộc tính lồng', () => {
    for (const sort of ['name', 'name,asc', 'createdAt,desc', 'customer.name,asc', '_x1,desc']) {
      expect(() => assertSort(sort)).not.toThrow();
    }
  });

  it.each(['', ',asc', 'name,', 'name,up', 'name,asc,desc', 'na me', 'name;drop', '1name', 'a..b', 'name,ASC'])(
    'sort sai dạng %j bị từ chối',
    (sort) => {
      expect(() => assertSort(sort)).toThrow(RangeError);
    },
  );

  it('tham số query: page, size, sort và các trường lọc; bỏ undefined và null', () => {
    const query: ListQuery<{ q?: string | null; status?: string; minTotal?: string }> = {
      page: 2,
      size: 50,
      sort: 'name,desc',
      filter: { q: 'abc', status: undefined, minTotal: '1000000.50' },
    };
    expect(toListParams(query)).toEqual({ q: 'abc', minTotal: '1000000.50', page: 2, size: 50, sort: 'name,desc' });
    expect(toListParams({ ...query, sort: null, filter: { q: null } })).toEqual({ page: 2, size: 50 });
  });

  it('giữ nguyên chuỗi decimal của bộ lọc, không ép số', () => {
    expect(toListParams({ page: 0, size: 20, sort: null, filter: { minTotal: '9007199254740993.1234' } })).toEqual({
      minTotal: '9007199254740993.1234',
      page: 0,
      size: 20,
    });
  });

  it.each(['page', 'size', 'sort'])('bộ lọc dùng khóa dành cho phân trang "%s" là lỗi lập trình', (key) => {
    expect(() => toListParams({ page: 0, size: 20, sort: null, filter: { [key]: 'x' } })).toThrow(RangeError);
  });
});
