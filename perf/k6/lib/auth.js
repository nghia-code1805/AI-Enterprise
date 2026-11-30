// Lấy và làm mới token người dùng cho k6 (client mep-dev-cli của realm mep, chỉ dev/test).
//
// Vấn đề: 500 người dùng ảo cùng đăng nhập bằng mật khẩu lúc khởi động sẽ đè Keycloak (băm mật khẩu tốn CPU) và k6 không có bộ nhớ
// chung giữa các VU. Realm dev đặt revokeRefreshToken=true và refreshTokenMaxReuse=0: mỗi refresh token chỉ dùng MỘT lần (làm mới xong
// thì token cũ bị thu hồi, phản hồi mang refresh token mới). Vì vậy KHÔNG được cho nhiều VU dùng chung một refresh token: chỉ VU đầu tiên
// làm mới được, các VU còn lại nhận 400 invalid_grant (đều tính vào http_req_failed). Cách làm:
//   1. setup() chạy một lần, đăng nhập bằng mật khẩu một nhóm nhỏ người dùng mẫu (7 người của hai tenant) và trả về ACCESS token (sống
//      300 giây). k6 sao dữ liệu đó cho mọi VU: không VU nào đăng nhập lúc khởi động. Refresh token của setup() không được dùng.
//   2. Mỗi VU giữ bản sao riêng trong bộ nhớ module và làm mới khi token còn dưới 60 giây CỘNG một độ lệch ngẫu nhiên 0-120 giây của riêng
//      nó, tức tại 120-240 giây kể từ lúc cấp. Lần làm mới ĐẦU của VU là đăng nhập mật khẩu (VU chưa có refresh token của riêng nó), nên
//      ~500 lần đăng nhập mật khẩu rải trong hai phút (chừng 4 lần mỗi giây). Lần đó cho VU refresh token RIÊNG; từ đó mọi lần làm mới
//      dùng refresh token của VU (rẻ hơn đăng nhập mật khẩu: không băm), nhận refresh token mới rồi thay vào. Làm mới hỏng thì VU
//      đăng nhập mật khẩu lại.
//   3. Mọi lần gọi Keycloak gắn nhãn name:token để tách khỏi số liệu của API. Lỗi token vẫn tính vào http_req_failed toàn cục (cố ý: token
//      lỗi dẫn tới 401 ở API, nên đó là lỗi thật của bài đo).
import http from 'k6/http';
import { check } from 'k6';
import { KEYCLOAK_URL, REALM, CLIENT_ID } from './config.js';

const TOKEN_URL = `${KEYCLOAK_URL}/realms/${REALM}/protocol/openid-connect/token`;

// Người dùng mẫu của realm (infra/keycloak/realm-mep.json); mật khẩu trùng tên đăng nhập, chỉ dành cho dev/test.
// creator lập chứng từ, approver duyệt (người lập không tự duyệt được); pollers là những người hỏi /api/updates.
export const TENANT_USERS = {
  A: {
    creator: 'sales.a',
    approver: 'salesmgr.a',
    pollers: ['admin.a', 'sales.a', 'salesmgr.a', 'accountant.a', 'chief.a'],
  },
  B: {
    creator: 'sales.b',
    approver: 'admin.b',
    pollers: ['admin.b', 'sales.b'],
  },
};

const MIN_SECONDS_LEFT = 60; // làm mới khi còn dưới ngần này giây (cộng độ lệch của VU)
const MAX_REFRESH_JITTER_SECONDS = 120;

function tokenRequest(form) {
  return http.post(TOKEN_URL, form, { tags: { name: 'token' } });
}

function toEntry(response) {
  const body = response.json();
  const now = Date.now();
  const expiresAt = now + body.expires_in * 1000;
  return {
    accessToken: body.access_token,
    refreshToken: body.refresh_token,
    expiresAt,
    // Mỗi lần có token mới, VU bốc lại độ lệch riêng để các lần làm mới không dồn về cùng lúc.
    refreshAt: expiresAt - (MIN_SECONDS_LEFT + Math.random() * MAX_REFRESH_JITTER_SECONDS) * 1000,
  };
}

function passwordLogin(username) {
  const response = tokenRequest({
    grant_type: 'password',
    client_id: CLIENT_ID,
    username,
    password: username,
  });
  if (!check(response, { [`đăng nhập ${username}: 200`]: (r) => r.status === 200 })) {
    return null;
  }
  return toEntry(response);
}

/** Dùng trong setup(): đăng nhập mật khẩu từng người trong danh sách, trả về { tên: mục token }. */
export function acquireTokens(usernames) {
  const tokens = {};
  for (const username of [...new Set(usernames)]) {
    const entry = passwordLogin(username);
    if (entry === null) {
      throw new Error(`Không lấy được token của ${username} từ ${TOKEN_URL}: kiểm tra KEYCLOAK_URL và người dùng mẫu của realm`);
    }
    tokens[username] = entry;
  }
  return tokens;
}

// Bản sao của VU: tên đăng nhập -> mục token. Bộ nhớ module là riêng cho từng VU của k6.
const cache = {};

/**
 * Access token còn hạn của một người dùng, cho VU hiện tại. `seed` là kết quả của setup() (chỉ dùng ở lần đầu của VU cho người này).
 * Làm mới (refresh token, rồi mật khẩu nếu hỏng) khi còn dưới 60 giây cộng độ lệch riêng; nếu cả hai cách đều hỏng thì trả token cũ
 * (API sẽ trả 401 và hiện ở http_req_failed thay vì k6 dừng).
 */
export function tokenFor(username, seed) {
  let entry = cache[username];
  if (entry === undefined) {
    const initial = seed[username];
    if (initial === undefined) {
      throw new Error(`setup() không cấp token cho ${username}`);
    }
    // Độ lệch của setup() là một con số chung cho mọi VU; mỗi VU bốc lại độ lệch riêng ngay từ lần dùng đầu. Bỏ refresh token của setup():
    // nó dùng một lần, chia cho nhiều VU thì chỉ một VU làm mới được (xem chú thích đầu file); lần làm mới đầu là đăng nhập mật khẩu.
    entry = {
      accessToken: initial.accessToken,
      refreshToken: undefined,
      expiresAt: initial.expiresAt,
      refreshAt: initial.expiresAt - (MIN_SECONDS_LEFT + Math.random() * MAX_REFRESH_JITTER_SECONDS) * 1000,
    };
    cache[username] = entry;
  }
  if (Date.now() >= entry.refreshAt) {
    let renewed = null;
    if (entry.refreshToken) {
      const response = tokenRequest({
        grant_type: 'refresh_token',
        client_id: CLIENT_ID,
        refresh_token: entry.refreshToken,
      });
      if (response.status === 200) {
        renewed = toEntry(response);
      }
    }
    if (renewed === null) {
      renewed = passwordLogin(username);
    }
    if (renewed !== null) {
      entry = renewed;
      cache[username] = entry;
    }
  }
  return entry.accessToken;
}
