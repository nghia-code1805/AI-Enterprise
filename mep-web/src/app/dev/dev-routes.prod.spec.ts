import { DEV_ROUTES } from './dev-routes.prod';

describe('DEV_ROUTES (bản production)', () => {
  it('rỗng: bản production không có đường nào tới showcase', () => {
    expect(DEV_ROUTES).toEqual([]);
  });
});
