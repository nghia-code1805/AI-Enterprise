import { isCoreApiUrl } from './core-api-url';

const BASE = 'http://localhost:8180';

describe('isCoreApiUrl', () => {
  it.each([
    'http://localhost:8180/api/me',
    'http://localhost:8180/api/updates?since=3',
    'http://localhost:8180/api/orders/123#x',
    'HTTP://LOCALHOST:8180/api/me',
    'http://localhost:8180/api/a/../b',
  ])('%s là URL lõi', (url) => {
    expect(isCoreApiUrl(url, BASE)).toBe(true);
  });

  it.each([
    ['host giả có tiền tố trùng', 'http://localhost:8180.evil.test/api/me'],
    ['origin khác', 'https://evil.test/api/x'],
    ['cổng khác', 'http://localhost:8181/api/me'],
    ['khác giao thức', 'https://localhost:8180/api/me'],
    ['token endpoint của Keycloak', 'http://localhost:8280/realms/mep/protocol/openid-connect/token'],
    ['well-known của Keycloak', 'http://localhost:8280/realms/mep/.well-known/openid-configuration'],
    ['actuator của lõi', 'http://localhost:8180/actuator/health'],
    ['gốc của lõi', 'http://localhost:8180/'],
    ['/api không có dấu / sau', 'http://localhost:8180/api'],
    ['tiền tố giống /api', 'http://localhost:8180/apis/me'],
    ['chữ hoa khác /api', 'http://localhost:8180/API/me'],
    ['thoát khỏi /api bằng ..', 'http://localhost:8180/api/../actuator/health'],
    ['thoát khỏi /api bằng %2e%2e', 'http://localhost:8180/api/%2e%2e/actuator/health'],
    ['URL cùng protocol //host', '//evil.test/api/x'],
    ['userinfo đánh lạc hướng', 'http://localhost:8180@evil.test/api/me'],
    ['userinfo có mật khẩu', 'http://localhost:8180:pw@evil.test/api/me'],
    ['dấu \\ thay /', 'http://evil.test\\@localhost:8180/api/me'],
    ['đường dẫn tương đối so với origin của giao diện', 'api/me'],
    ['đường dẫn tuyệt đối trên origin của giao diện', '/api/me'],
    ['javascript:', 'javascript:alert(1)'],
    ['data:', 'data:text/plain,/api/'],
    ['chuỗi rỗng', ''],
  ])('%s không phải URL lõi', (_name, url) => {
    expect(isCoreApiUrl(url, BASE)).toBe(false);
  });

  it('apiBaseUrl có cổng và host chữ hoa vẫn so đúng origin', () => {
    expect(isCoreApiUrl('http://core.example.vn:8443/api/me', 'http://CORE.example.vn:8443')).toBe(true);
    expect(isCoreApiUrl('http://core.example.vn/api/me', 'http://core.example.vn:8443')).toBe(false);
  });

  it('cùng origin với giao diện (apiBaseUrl trùng origin trang): đường dẫn tương đối /api/ là URL lõi', () => {
    const origin = document.baseURI;
    expect(isCoreApiUrl('/api/me', new URL(origin).origin)).toBe(true);
    expect(isCoreApiUrl('/assets/logo.svg', new URL(origin).origin)).toBe(false);
  });

  it('apiBaseUrl sai: không bao giờ khớp (đóng theo mặc định)', () => {
    expect(isCoreApiUrl('http://localhost:8180/api/me', '')).toBe(false);
    expect(isCoreApiUrl('http://localhost:8180/api/me', 'not a url')).toBe(false);
    expect(isCoreApiUrl('/api/me', '/core')).toBe(false);
  });
});
