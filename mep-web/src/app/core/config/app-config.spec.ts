import { TestBed } from '@angular/core/testing';
import { API_BASE_URL } from '@api/api-base-url';
import { APP_CONFIG, AppConfig, loadAppConfig, parseAppConfig, provideAppConfig } from './app-config';

const VALID: AppConfig = {
  apiBaseUrl: 'http://localhost:8180',
  oidc: { authority: 'http://localhost:8280/realms/mep', clientId: 'mep-web', scope: 'openid profile email' },
};

/** Bản sao có sửa một vài khóa của `oidc`, để mỗi ca chỉ làm hỏng đúng một chỗ. */
function withOidc(patch: Record<string, unknown>): unknown {
  return { ...VALID, oidc: { ...VALID.oidc, ...patch } };
}

function fetchReturning(body: string, init: ResponseInit = { status: 200 }): typeof fetch {
  return vi.fn(() => Promise.resolve(new Response(body, init))) as unknown as typeof fetch;
}

async function errorOf(promise: Promise<unknown>): Promise<Error | null> {
  return promise.then(
    () => null,
    (error: unknown) => error as Error,
  );
}

describe('parseAppConfig', () => {
  it('nhận cấu hình hợp lệ', () => {
    expect(parseAppConfig(VALID)).toEqual(VALID);
  });

  it.each([
    ['null', null],
    ['chuỗi', 'x'],
    ['mảng', []],
    ['thiếu apiBaseUrl', { oidc: VALID.oidc }],
    ['thiếu oidc', { apiBaseUrl: VALID.apiBaseUrl }],
    ['oidc không phải đối tượng', { apiBaseUrl: VALID.apiBaseUrl, oidc: 'x' }],
    ['thiếu authority', withOidc({ authority: undefined })],
    ['thiếu clientId', withOidc({ clientId: undefined })],
    ['clientId rỗng', withOidc({ clientId: '' })],
    ['thiếu scope', withOidc({ scope: undefined })],
    ['apiBaseUrl không phải chuỗi', { ...VALID, apiBaseUrl: 8180 }],
  ])('từ chối %s', (_name, raw) => {
    expect(() => parseAppConfig(raw)).toThrowError(/cấu hình/i);
  });

  it.each([
    ['URL tương đối', 'localhost:8180'],
    ['đường dẫn tương đối', '/core'],
    ['không phải http(s)', 'ftp://localhost:8180'],
    ['javascript:', 'javascript:alert(1)'],
    ['dấu / ở cuối', 'http://localhost:8180/'],
    ['có query', 'http://localhost:8180?x=1'],
    ['có fragment', 'http://localhost:8180#x'],
    ['có userinfo', 'http://user:pw@localhost:8180'],
  ])('apiBaseUrl: từ chối %s', (_name, value) => {
    expect(() => parseAppConfig({ ...VALID, apiBaseUrl: value })).toThrowError(/apiBaseUrl/);
  });

  it.each([
    ['URL tương đối', '/realms/mep'],
    ['dấu / ở cuối', 'http://localhost:8280/realms/mep/'],
    ['không phải http(s)', 'file:///etc/passwd'],
    ['có userinfo', 'http://a@localhost:8280/realms/mep'],
  ])('oidc.authority: từ chối %s', (_name, value) => {
    expect(() => parseAppConfig(withOidc({ authority: value }))).toThrowError(/authority/);
  });

  it('apiBaseUrl có tên miền hoặc cổng thì hợp lệ', () => {
    expect(parseAppConfig({ ...VALID, apiBaseUrl: 'https://erp.example.vn' }).apiBaseUrl).toBe(
      'https://erp.example.vn',
    );
    expect(parseAppConfig({ ...VALID, apiBaseUrl: 'https://erp.example.vn:8443' }).apiBaseUrl).toBe(
      'https://erp.example.vn:8443',
    );
  });

  it.each(['http://localhost:8180/core', 'https://erp.example.vn/api', 'http://localhost:8180/a/b'])(
    'apiBaseUrl: từ chối đường dẫn %s (isCoreApiUrl chỉ nhận /api/ ở gốc origin)',
    (value) => {
      expect(() => parseAppConfig({ ...VALID, apiBaseUrl: value })).toThrowError(/apiBaseUrl.*đường dẫn/);
    },
  );

  it('oidc.authority vẫn được có đường dẫn (realm)', () => {
    expect(parseAppConfig(VALID).oidc.authority).toBe('http://localhost:8280/realms/mep');
  });

  it.each([' http://localhost:8180', 'http://localhost:8180 ', '\thttp://localhost:8180'])(
    'apiBaseUrl: từ chối khoảng trắng đầu/cuối %j',
    (value) => {
      expect(() => parseAppConfig({ ...VALID, apiBaseUrl: value })).toThrowError(/khoảng trắng/);
    },
  );

  it.each([
    ['authority', ' http://localhost:8280/realms/mep'],
    ['clientId', ' mep-web'],
    ['clientId', 'mep-web '],
    ['scope', ' openid profile'],
    ['scope', 'openid profile '],
  ])('oidc.%s: từ chối khoảng trắng đầu/cuối %j', (key, value) => {
    expect(() => parseAppConfig(withOidc({ [key]: value }))).toThrowError(/khoảng trắng/);
  });

  it('scope phải có openid', () => {
    expect(() => parseAppConfig(withOidc({ scope: 'profile email' }))).toThrowError(/openid/);
  });

  it.each(['openid offline_access', 'openid profile offline_access email', 'offline_access openid'])(
    'scope "%s" có offline_access bị từ chối',
    (scope) => {
      expect(() => parseAppConfig(withOidc({ scope }))).toThrowError(/offline_access/);
    },
  );

  it('chỉ giữ ba khóa đã biết của oidc (khóa lạ bị bỏ, không lọt xuống thư viện)', () => {
    const parsed = parseAppConfig(withOidc({ logLevel: 1, secureRoutes: ['*'] }));
    expect(Object.keys(parsed.oidc).sort()).toEqual(['authority', 'clientId', 'scope']);
    expect(Object.keys(parsed).sort()).toEqual(['apiBaseUrl', 'oidc']);
  });
});

describe('parseAppConfig: primeLicenseKey (tùy chọn)', () => {
  it('không có khóa thì kết quả không có trường primeLicenseKey', () => {
    expect(Object.keys(parseAppConfig(VALID))).not.toContain('primeLicenseKey');
  });

  it('khóa là chuỗi không rỗng thì được giữ nguyên', () => {
    expect(parseAppConfig({ ...VALID, primeLicenseKey: 'abc.DEF_123-xyz' }).primeLicenseKey).toBe('abc.DEF_123-xyz');
  });

  it.each([
    ['rỗng', ''],
    ['chỉ khoảng trắng', '   '],
    ['khoảng trắng đầu', ' abc'],
    ['khoảng trắng cuối', 'abc\n'],
    ['số', 123],
    ['null', null],
    ['đối tượng', { key: 'x' }],
  ])('từ chối khóa %s bằng Error tiếng Việt không lộ giá trị', (_name, value) => {
    let thrown: Error | null = null;
    try {
      parseAppConfig({ ...VALID, primeLicenseKey: value });
    } catch (error) {
      thrown = error as Error;
    }
    expect(thrown).toBeInstanceOf(Error);
    expect(thrown?.message).toMatch(/primeLicenseKey/);
    if (typeof value === 'string' && value.trim() !== '') {
      expect(thrown?.message).not.toContain(value.trim());
    }
  });
});

describe('loadAppConfig', () => {
  it('gọi /config.json với cache no-store và trả cấu hình đã kiểm', async () => {
    const fetchFn = fetchReturning(JSON.stringify(VALID));
    await expect(loadAppConfig(fetchFn)).resolves.toEqual(VALID);
    expect(fetchFn).toHaveBeenCalledTimes(2); // config.json rồi config.local.json (tùy chọn)
    const [url, init] = (fetchFn as unknown as ReturnType<typeof vi.fn>).mock.calls[0] as [string, RequestInit];
    expect(url).toBe('/config.json');
    expect(init.cache).toBe('no-store');
  });

  it('lỗi mạng: Error tiếng Việt, không lộ thông điệp gốc', async () => {
    const fetchFn = vi.fn(() =>
      Promise.reject(new TypeError('Failed to fetch http://secret')),
    ) as unknown as typeof fetch;
    const error = await errorOf(loadAppConfig(fetchFn));
    expect(error).toBeInstanceOf(Error);
    expect(error?.message).toMatch(/Không tải được cấu hình/);
    expect(error?.message).not.toContain('secret');
  });

  it.each([404, 500, 503])('mã HTTP %i: Error tiếng Việt có mã trạng thái, không kèm thân phản hồi', async (status) => {
    const fetchFn = fetchReturning('<html>máy chủ nội bộ: mật khẩu</html>', { status });
    const error = await errorOf(loadAppConfig(fetchFn));
    expect(error?.message).toMatch(/Không tải được cấu hình/);
    expect(error?.message).toContain(String(status));
    expect(error?.message).not.toContain('mật khẩu');
  });

  it('JSON sai cú pháp (ví dụ trả về trang HTML mã 200): Error tiếng Việt', async () => {
    const error = await errorOf(loadAppConfig(fetchReturning('<!doctype html><html></html>')));
    expect(error?.message).toMatch(/không phải JSON hợp lệ/);
  });

  it('JSON hợp lệ nhưng sai nội dung: Error tiếng Việt', async () => {
    await expect(loadAppConfig(fetchReturning(JSON.stringify({ apiBaseUrl: 'x' })))).rejects.toThrowError(/cấu hình/i);
    await expect(
      loadAppConfig(fetchReturning(JSON.stringify(withOidc({ scope: 'openid offline_access' })))),
    ).rejects.toThrowError(/offline_access/);
  });
});

/** Máy chủ giả theo đường dẫn; đường dẫn không khai thì 404. Ghi lại các đường dẫn đã gọi. */
function routedFetch(routes: Record<string, () => Response | Promise<Response>>) {
  const calls: { url: string; init: RequestInit | undefined }[] = [];
  const fn = vi.fn((url: string, init?: RequestInit) => {
    calls.push({ url, init });
    const route = routes[url];
    return Promise.resolve(route === undefined ? new Response('không có', { status: 404 }) : route());
  }) as unknown as typeof fetch;
  return { fn, calls };
}

const MAIN = (): Response => new Response(JSON.stringify(VALID), { status: 200 });
const LOCAL_KEY = 'khoa-cuc-bo-gia-de-kiem-tra';

describe('loadAppConfig: /config.local.json (ghi đè cục bộ, tùy chọn)', () => {
  it('đọc /config.json trước rồi /config.local.json, cả hai no-store', async () => {
    const { fn, calls } = routedFetch({ '/config.json': MAIN });
    await loadAppConfig(fn);
    expect(calls.map((call) => call.url)).toEqual(['/config.json', '/config.local.json']);
    expect(calls.every((call) => call.init?.cache === 'no-store')).toBe(true);
  });

  it('không có file cục bộ (404): bỏ qua, cấu hình như cũ và không có khóa', async () => {
    const { fn } = routedFetch({ '/config.json': MAIN });
    const config = await loadAppConfig(fn);
    expect(config).toEqual(VALID);
    expect(Object.keys(config)).not.toContain('primeLicenseKey');
  });

  it('máy chủ SPA trả index.html mã 200 cho file cục bộ: bỏ qua, không ném, không log', async () => {
    const log = vi.spyOn(console, 'error').mockImplementation(() => undefined);
    const warn = vi.spyOn(console, 'warn').mockImplementation(() => undefined);
    const { fn } = routedFetch({
      '/config.json': MAIN,
      '/config.local.json': () => new Response('<!doctype html><html></html>', { status: 200 }),
    });
    await expect(loadAppConfig(fn)).resolves.toEqual(VALID);
    expect(log).not.toHaveBeenCalled();
    expect(warn).not.toHaveBeenCalled();
    vi.restoreAllMocks();
  });

  it.each([
    ['lỗi mạng', () => Promise.reject(new TypeError('Failed to fetch'))],
    ['mã 500', () => new Response('lỗi', { status: 500 })],
    ['JSON là mảng', () => new Response('[1,2]', { status: 200 })],
    ['JSON là null', () => new Response('null', { status: 200 })],
    ['JSON là chuỗi', () => new Response('"x"', { status: 200 })],
  ])('file cục bộ gặp %s: bỏ qua', async (_name, local) => {
    const { fn } = routedFetch({ '/config.json': MAIN, '/config.local.json': local });
    await expect(loadAppConfig(fn)).resolves.toEqual(VALID);
  });

  it('file cục bộ là JSON object có primeLicenseKey: khóa được hợp vào cấu hình', async () => {
    const { fn } = routedFetch({
      '/config.json': MAIN,
      '/config.local.json': () => new Response(JSON.stringify({ primeLicenseKey: LOCAL_KEY }), { status: 200 }),
    });
    await expect(loadAppConfig(fn)).resolves.toEqual({ ...VALID, primeLicenseKey: LOCAL_KEY });
  });

  it('khóa cục bộ thắng khóa trong config.json', async () => {
    const { fn } = routedFetch({
      '/config.json': () => new Response(JSON.stringify({ ...VALID, primeLicenseKey: 'khoa-cua-moi-truong' })),
      '/config.local.json': () => new Response(JSON.stringify({ primeLicenseKey: LOCAL_KEY })),
    });
    expect((await loadAppConfig(fn)).primeLicenseKey).toBe(LOCAL_KEY);
  });

  it('file cục bộ không có khóa thì khóa của config.json được giữ', async () => {
    const { fn } = routedFetch({
      '/config.json': () => new Response(JSON.stringify({ ...VALID, primeLicenseKey: 'khoa-cua-moi-truong' })),
      '/config.local.json': () => new Response('{}'),
    });
    expect((await loadAppConfig(fn)).primeLicenseKey).toBe('khoa-cua-moi-truong');
  });

  it.each([
    ['số', 123],
    ['chuỗi rỗng', ''],
    ['có khoảng trắng', ' khoa '],
    ['null', null],
  ])('khóa cục bộ sai kiểu (%s): lỗi tiếng Việt, không lộ giá trị', async (_name, value) => {
    const { fn } = routedFetch({
      '/config.json': MAIN,
      '/config.local.json': () => new Response(JSON.stringify({ primeLicenseKey: value })),
    });
    const error = await errorOf(loadAppConfig(fn));
    expect(error?.message).toMatch(/primeLicenseKey/);
    expect(error?.message).not.toContain('khoa');
  });

  it('chỉ nhận primeLicenseKey: apiBaseUrl, oidc và trường lạ trong file cục bộ bị bỏ qua', async () => {
    const { fn } = routedFetch({
      '/config.json': MAIN,
      '/config.local.json': () =>
        new Response(
          JSON.stringify({
            apiBaseUrl: 'https://evil.example',
            oidc: { authority: 'https://evil.example/realms/x', clientId: 'x', scope: 'openid' },
            primeLicenseKey: LOCAL_KEY,
            extra: true,
          }),
        ),
    });
    const config = await loadAppConfig(fn);
    expect(config.apiBaseUrl).toBe(VALID.apiBaseUrl);
    expect(config.oidc).toEqual(VALID.oidc);
    expect(Object.keys(config).sort()).toEqual(['apiBaseUrl', 'oidc', 'primeLicenseKey']);
  });

  it('lần đọc thứ hai không làm hỏng lần đầu: config.json sai vẫn báo lỗi của config.json, không gọi file cục bộ', async () => {
    const { fn, calls } = routedFetch({
      '/config.json': () => new Response('hỏng'),
      '/config.local.json': () => new Response(JSON.stringify({ primeLicenseKey: LOCAL_KEY })),
    });
    const error = await errorOf(loadAppConfig(fn));
    expect(error?.message).toMatch(/không phải JSON hợp lệ/);
    expect(calls.map((call) => call.url)).toEqual(['/config.json']);
  });

  it('config.json hợp lệ + file cục bộ ném đồng bộ khi gọi fetch: vẫn trả cấu hình', async () => {
    let count = 0;
    const fn = vi.fn(() => {
      count += 1;
      if (count === 1) {
        return Promise.resolve(MAIN());
      }
      throw new Error('boom');
    }) as unknown as typeof fetch;
    await expect(loadAppConfig(fn)).resolves.toEqual(VALID);
  });
});

describe('provideAppConfig', () => {
  it('cấp APP_CONFIG và API_BASE_URL từ cùng một cấu hình', () => {
    TestBed.configureTestingModule({ providers: [provideAppConfig(VALID)] });
    expect(TestBed.inject(APP_CONFIG)).toEqual(VALID);
    expect(TestBed.inject(API_BASE_URL)).toBe(VALID.apiBaseUrl);
  });
});
