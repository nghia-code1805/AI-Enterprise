package vn.mep.testsupport.security;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import tools.jackson.databind.json.JsonMapper;

/**
 * Đăng nhập bằng luồng trình duyệt (authorization code + PKCE) của client {@code mep-web} mà không cần trình duyệt: đi qua các
 * trang HTML của Keycloak, điền mật khẩu và (khi realm đòi) mã OTP, rồi đổi {@code code} lấy access token. Cần cho ca
 * {@code acr_values=mep-mfa} vì luồng mật khẩu trực tiếp của {@code mep-dev-cli} không bao giờ nâng {@code acr} (ADR 0023). Một
 * đối tượng giữ một phiên trình duyệt (cookie SSO): đăng nhập thường rồi step-up trên cùng đối tượng giống người dùng thật.
 * <p>
 * Chỉ dành cho test; mật khẩu và bí mật OTP là của người dùng mẫu của realm dev.
 */
public final class KeycloakBrowserLogin {

    /** Redirect URI hợp lệ của client {@code mep-web}; không có máy chủ nào nghe ở đó, ta chỉ đọc header {@code Location}. */
    private static final String REDIRECT_URI = "http://localhost:4200/callback";

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Pattern FORM_ACTION = Pattern.compile("<form[^>]*action=\"([^\"]+)\"");

    /** Cửa sổ TOTP đã dùng: Keycloak từ chối dùng lại một mã trong cùng cửa sổ 30 giây. */
    private static long lastOtpWindow = -1;

    private final HttpClient http =
            HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build();

    /**
     * Cookie của phiên Keycloak, giữ tay: {@code CookieManager} của JDK không gửi lại cookie của máy chủ tên không có dấu chấm
     * (như {@code localhost}) nên Keycloak báo "Restart login cookie not found".
     */
    private final Map<String, String> cookies = new LinkedHashMap<>();

    /** Một lần đăng nhập đã xong: access token và các claim mà lõi kiểm. */
    public record Result(String accessToken, String acr, long authTime) {}

    /**
     * Đăng nhập {@code username} (mật khẩu trùng tên); {@code acrValues} null là đăng nhập thường. Khi Keycloak hỏi OTP thì dùng
     * {@code otpSecret} (null mà bị hỏi OTP thì lỗi).
     */
    public Result login(String username, String acrValues, String otpSecret) {
        try {
            String verifier = randomUrlSafe(32);
            Map<String, String> query = new LinkedHashMap<>();
            query.put("client_id", "mep-web");
            query.put("redirect_uri", REDIRECT_URI);
            query.put("response_type", "code");
            query.put("scope", "openid");
            query.put("state", "s");
            query.put("code_challenge", challengeOf(verifier));
            query.put("code_challenge_method", "S256");
            if (acrValues != null) {
                query.put("acr_values", acrValues);
                query.put("max_age", "900");
            }
            URI url = URI.create(MepKeycloak.issuer() + "/protocol/openid-connect/auth?" + encode(query));
            HttpResponse<String> response =
                    send(HttpRequest.newBuilder(url).GET().build());
            for (int step = 0; step < 8; step++) {
                if (response.statusCode() == 302 || response.statusCode() == 303) {
                    String location = response.headers().firstValue("location").orElseThrow();
                    if (location.startsWith(REDIRECT_URI)) {
                        return exchange(location, verifier);
                    }
                    response = send(
                            HttpRequest.newBuilder(url.resolve(location)).GET().build());
                    continue;
                }
                String html = response.body();
                Matcher action = FORM_ACTION.matcher(html);
                if (!action.find()) {
                    throw new IllegalStateException(
                            "Trang của Keycloak không có form: status " + response.statusCode() + " bước " + step + " "
                                    + response.uri() + " "
                                    + html.replaceAll("(?s)<(script|style)[^>]*>.*?</\\1>", " ")
                                            .replaceAll("<[^>]+>", " ")
                                            .replaceAll("[ \\t\\r\\n]+", " ")
                                            .trim());
                }
                URI target = URI.create(action.group(1).replace("&amp;", "&"));
                Map<String, String> form = new LinkedHashMap<>();
                if (html.contains("name=\"otp\"")) {
                    if (otpSecret == null) {
                        throw new IllegalStateException("Keycloak đòi OTP nhưng test không có bí mật OTP");
                    }
                    form.put("otp", nextTotp(otpSecret));
                    form.put("login", "Sign In");
                } else if (html.contains("name=\"password\"")) {
                    form.put("username", username);
                    form.put("password", username);
                    form.put("credentialId", "");
                } else {
                    throw new IllegalStateException("Trang đăng nhập không nhận ra được");
                }
                response = send(HttpRequest.newBuilder(target)
                        .header("Content-Type", "application/x-www-form-urlencoded")
                        .POST(HttpRequest.BodyPublishers.ofString(encode(form)))
                        .build());
            }
            throw new IllegalStateException("Luồng đăng nhập không kết thúc sau 8 bước");
        } catch (java.io.IOException e) {
            throw new IllegalStateException("Không đăng nhập được qua trình duyệt giả lập", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    private Result exchange(String location, String verifier) throws java.io.IOException, InterruptedException {
        String code = null;
        for (String pair : URI.create(location).getRawQuery().split("&")) {
            if (pair.startsWith("code=")) {
                code = pair.substring("code=".length());
            }
        }
        if (code == null) {
            throw new IllegalStateException("Keycloak từ chối đăng nhập: " + location);
        }
        Map<String, String> form = new LinkedHashMap<>();
        form.put("grant_type", "authorization_code");
        form.put("client_id", "mep-web");
        form.put("code", code);
        form.put("redirect_uri", REDIRECT_URI);
        form.put("code_verifier", verifier);
        HttpResponse<String> token =
                send(HttpRequest.newBuilder(URI.create(MepKeycloak.issuer() + "/protocol/openid-connect/token"))
                        .header("Content-Type", "application/x-www-form-urlencoded")
                        .POST(HttpRequest.BodyPublishers.ofString(encode(form)))
                        .build());
        String accessToken = JSON.readTree(token.body()).path("access_token").asString();
        var claims = JSON.readTree(Base64.getUrlDecoder().decode(accessToken.split("\\.")[1]));
        return new Result(
                accessToken,
                claims.path("acr").asString(),
                claims.path("auth_time").asLong());
    }

    private HttpResponse<String> send(HttpRequest request) throws java.io.IOException, InterruptedException {
        HttpRequest.Builder builder = HttpRequest.newBuilder(request.uri())
                .method(request.method(), request.bodyPublisher().orElse(HttpRequest.BodyPublishers.noBody()));
        request.headers().map().forEach((name, values) -> values.forEach(value -> builder.header(name, value)));
        if (!cookies.isEmpty()) {
            builder.header(
                    "Cookie",
                    cookies.entrySet().stream()
                            .map(e -> e.getKey() + "=" + e.getValue())
                            .collect(Collectors.joining("; ")));
        }
        HttpResponse<String> response =
                http.send(builder.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        for (String setCookie : response.headers().allValues("set-cookie")) {
            String pair = setCookie.split(";", 2)[0];
            int eq = pair.indexOf('=');
            String name = pair.substring(0, eq);
            String value = pair.substring(eq + 1);
            if (value.isEmpty() || setCookie.toLowerCase().contains("max-age=0")) {
                cookies.remove(name);
            } else {
                cookies.put(name, value);
            }
        }
        return response;
    }

    /**
     * Mã TOTP (RFC 6238, HMAC-SHA1, 6 chữ số, 30 giây) của cửa sổ hiện tại; nếu cửa sổ này đã dùng cho lần đăng nhập trước thì chờ
     * sang cửa sổ kế (Keycloak không cho dùng lại mã).
     */
    static synchronized String nextTotp(String secret) throws InterruptedException {
        long window = Instant.now().getEpochSecond() / 30;
        while (window <= lastOtpWindow) {
            Thread.sleep(1000);
            window = Instant.now().getEpochSecond() / 30;
        }
        lastOtpWindow = window;
        return totp(secret, window);
    }

    static String totp(String secret, long window) {
        try {
            Mac mac = Mac.getInstance("HmacSHA1");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA1"));
            byte[] counter = java.nio.ByteBuffer.allocate(8).putLong(window).array();
            byte[] hash = mac.doFinal(counter);
            int offset = hash[hash.length - 1] & 0x0f;
            int binary = ((hash[offset] & 0x7f) << 24)
                    | ((hash[offset + 1] & 0xff) << 16)
                    | ((hash[offset + 2] & 0xff) << 8)
                    | (hash[offset + 3] & 0xff);
            return String.format("%06d", binary % 1_000_000);
        } catch (java.security.GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String randomUrlSafe(int bytes) {
        byte[] data = new byte[bytes];
        new SecureRandom().nextBytes(data);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(data);
    }

    private static String challengeOf(String verifier) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(StandardCharsets.US_ASCII));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(digest);
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String encode(Map<String, String> params) {
        return params.entrySet().stream()
                .map(e -> URLEncoder.encode(e.getKey(), StandardCharsets.UTF_8) + "="
                        + URLEncoder.encode(e.getValue(), StandardCharsets.UTF_8))
                .collect(Collectors.joining("&"));
    }
}
