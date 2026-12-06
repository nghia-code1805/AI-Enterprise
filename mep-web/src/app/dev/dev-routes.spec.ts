import { DEV_ROUTES } from './dev-routes';

describe('DEV_ROUTES (bản dev/test)', () => {
  it('có đúng một route: /dev/showcase, nạp lazy', async () => {
    expect(DEV_ROUTES).toHaveLength(1);
    const [route] = DEV_ROUTES;
    expect(route?.path).toBe('dev/showcase');
    expect(route?.canActivate).toBeUndefined();
    expect(route?.loadComponent).toBeTypeOf('function');
  });
});
