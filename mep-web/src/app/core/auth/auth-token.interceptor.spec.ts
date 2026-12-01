import { HttpClient, provideHttpClient, withInterceptors } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { API_BASE_URL } from '@api/api-base-url';
import { of } from 'rxjs';
import { authTokenInterceptor } from './auth-token.interceptor';
import { AuthService } from './auth.service';

const BASE = 'http://localhost:8180';
const TOKEN = 'eyJ.fake.token';

describe('authTokenInterceptor', () => {
  let http: HttpClient;
  let controller: HttpTestingController;
  let accessToken: ReturnType<typeof vi.fn>;

  function setup(apiBaseUrl: string, token: string = TOKEN): void {
    accessToken = vi.fn(() => of(token));
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(withInterceptors([authTokenInterceptor])),
        provideHttpClientTesting(),
        { provide: API_BASE_URL, useValue: apiBaseUrl },
        { provide: AuthService, useValue: { accessToken } },
      ],
    });
    http = TestBed.inject(HttpClient);
    controller = TestBed.inject(HttpTestingController);
  }

  afterEach(() => controller.verify());

  /** Gửi GET và trả header Authorization mà request thật mang theo (null nếu không có). */
  function authorizationOf(url: string): string | null {
    http.get(url).subscribe();
    const req = controller.expectOne(url);
    const header = req.request.headers.get('Authorization');
    req.flush({});
    return header;
  }

  it('gắn Bearer cho request tới lõi', () => {
    setup(BASE);
    expect(authorizationOf(`${BASE}/api/me`)).toBe(`Bearer ${TOKEN}`);
  });

  it('gắn Bearer khi apiBaseUrl có cổng khác mặc định và host chữ hoa', () => {
    setup('https://CORE.example.vn:8443');
    expect(authorizationOf('https://core.example.vn:8443/api/updates?since=1')).toBe(`Bearer ${TOKEN}`);
  });

  it.each([
    'http://localhost:8180.evil.test/api/me',
    'https://evil.test/api/x',
    'http://localhost:8280/realms/mep/protocol/openid-connect/token',
    'http://localhost:8280/realms/mep/.well-known/openid-configuration',
    'http://localhost:8180/actuator/health',
    '//evil.test/api/x',
    'http://localhost:8180@evil.test/api/me',
    'http://localhost:8180:pw@evil.test/api/me',
  ])('không gắn token cho %s', (url) => {
    setup(BASE);
    http.get(url).subscribe();
    const req = controller.expectOne((r) => r.url === url);
    expect(req.request.headers.has('Authorization')).toBe(false);
    req.flush({});
    expect(accessToken).not.toHaveBeenCalled();
  });

  it('không gắn token cho đường dẫn tương đối khi lõi ở origin khác giao diện', () => {
    setup(BASE);
    expect(authorizationOf('/api/me')).toBeNull();
    expect(authorizationOf('api/me')).toBeNull();
    expect(accessToken).not.toHaveBeenCalled();
  });

  it('không gắn token cho request tới Keycloak kể cả khi là POST (token endpoint của chính thư viện OIDC)', () => {
    setup(BASE);
    const url = 'http://localhost:8280/realms/mep/protocol/openid-connect/token';
    http.post(url, 'grant_type=authorization_code').subscribe();
    const req = controller.expectOne(url);
    expect(req.request.headers.has('Authorization')).toBe(false);
    req.flush({});
  });

  it('chưa có access token (chuỗi rỗng): gửi request không có Authorization, không gắn "Bearer " rỗng', () => {
    setup(BASE, '');
    expect(authorizationOf(`${BASE}/api/me`)).toBeNull();
  });

  it('mỗi request hỏi token mới (request thử lại dùng token vừa làm mới)', () => {
    setup(BASE);
    authorizationOf(`${BASE}/api/me`);
    authorizationOf(`${BASE}/api/me`);
    expect(accessToken).toHaveBeenCalledTimes(2);
  });

  it('apiBaseUrl sai: không gắn token cho request nào', () => {
    setup('không phải url');
    expect(authorizationOf(`${BASE}/api/me`)).toBeNull();
  });
});
