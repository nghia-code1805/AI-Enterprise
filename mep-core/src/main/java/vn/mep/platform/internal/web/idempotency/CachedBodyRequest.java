package vn.mep.platform.internal.web.idempotency;

import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.InputStreamReader;
import java.io.UnsupportedEncodingException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;

/**
 * Request mà body đã được đọc hết vào bộ nhớ: phục vụ lại đúng các byte đó qua {@link #getInputStream()} và
 * {@link #getReader()}, mỗi lần gọi là một luồng đọc mới từ đầu. {@code IdempotencyFilter} phải đọc body để kiểm kích
 * thước và tính dấu vân tay trước khi controller chạy; không bọc thì controller chỉ còn body rỗng.
 * <p>
 * {@link #getContentLength()} trả độ dài thật của body (kể cả khi request gốc truyền theo chunk, không khai
 * {@code Content-Length}). {@link #getReader()} giải mã theo bảng mã của request, không có thì UTF-8 (JSON luôn là
 * UTF-8, RFC 8259). Không hỗ trợ đọc bất đồng bộ ({@code setReadListener}): handler bất đồng bộ bị cấm (lệch spec số 4
 * của ADR 0014). Tham số form {@code application/x-www-form-urlencoded} không lấy được từ body đã đọc: API của lõi
 * chỉ nhận JSON.
 * <p>
 * Mảng byte không được sao chép: bộ lọc tạo ra nó và không sửa sau khi bọc.
 */
final class CachedBodyRequest extends HttpServletRequestWrapper {

    private final byte[] body;

    CachedBodyRequest(HttpServletRequest request, byte[] body) {
        super(request);
        this.body = body;
    }

    @Override
    public ServletInputStream getInputStream() {
        return new BodyInputStream(new ByteArrayInputStream(body));
    }

    @Override
    public BufferedReader getReader() throws UnsupportedEncodingException {
        return new BufferedReader(new InputStreamReader(new ByteArrayInputStream(body), charset()));
    }

    @Override
    public int getContentLength() {
        return body.length;
    }

    @Override
    public long getContentLengthLong() {
        return body.length;
    }

    private Charset charset() throws UnsupportedEncodingException {
        String encoding = getCharacterEncoding();
        if (encoding == null) {
            return StandardCharsets.UTF_8;
        }
        try {
            return Charset.forName(encoding);
        } catch (IllegalArgumentException unsupported) {
            // Hợp đồng của Servlet: bảng mã không hỗ trợ thì getReader ném UnsupportedEncodingException.
            UnsupportedEncodingException failure = new UnsupportedEncodingException(encoding);
            failure.initCause(unsupported);
            throw failure;
        }
    }

    /** Luồng đọc đồng bộ trên mảng byte trong bộ nhớ: luôn sẵn sàng, hết dữ liệu là xong. */
    private static final class BodyInputStream extends ServletInputStream {

        private final ByteArrayInputStream in;

        BodyInputStream(ByteArrayInputStream in) {
            this.in = in;
        }

        @Override
        public int read() {
            return in.read();
        }

        @Override
        public int read(byte[] buffer, int offset, int length) {
            return in.read(buffer, offset, length);
        }

        @Override
        public int available() {
            return in.available();
        }

        @Override
        public boolean isFinished() {
            return in.available() == 0;
        }

        @Override
        public boolean isReady() {
            return true;
        }

        @Override
        public void setReadListener(ReadListener listener) {
            throw new UnsupportedOperationException(
                    "Body đã được đọc sẵn vào bộ nhớ; lõi không hỗ trợ đọc body bất đồng bộ (ADR 0014)");
        }
    }
}
