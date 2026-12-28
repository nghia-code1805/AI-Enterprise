import type { CustomerView, DocumentStatus as WireStatus, PageQuery, PageResultCustomerView } from '@api/generated';
import type { DocumentStatus } from '@shared/document';
import type { ListQuery, PageResult } from './paging';

/** Các kiểu viết tay phải khớp kiểu sinh ra từ `openapi.json`; lệch thì bản test không biên dịch được. */
describe('khớp hợp đồng của lõi', () => {
  it('trang danh sách, truy vấn và trạng thái chứng từ', () => {
    expectTypeOf<PageResultCustomerView>().toEqualTypeOf<PageResult<CustomerView>>();
    expectTypeOf<WireStatus>().toEqualTypeOf<DocumentStatus>();
    expectTypeOf<keyof Omit<ListQuery<object>, 'filter'>>().toEqualTypeOf<keyof PageQuery>();
  });
});
