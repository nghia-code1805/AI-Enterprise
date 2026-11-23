package vn.mep.testsupport.web;

import java.util.UUID;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

/**
 * Request mẫu đúng quy ước REST của lõi (ADR 0014) cho MockMvc. Mọi {@code POST} của test đi qua
 * {@link #postJson(String, String)}: body JSON kèm một {@code Idempotency-Key} mới, như giao diện sinh cho mỗi lần
 * người dùng bấm gửi, để test không hỏng khi lõi bắt buộc khóa chống gửi trùng.
 */
public final class ApiRequests {

    /** Header khóa chống gửi trùng của {@code POST}. */
    public static final String IDEMPOTENCY_KEY = "Idempotency-Key";

    private ApiRequests() {}

    /** {@code POST} body JSON tới {@code uri}, kèm {@code Idempotency-Key} ngẫu nhiên. */
    public static MockHttpServletRequestBuilder postJson(String uri, String json) {
        return postJson(uri, json, newIdempotencyKey());
    }

    /**
     * {@code POST} body JSON tới {@code uri} với khóa chống gửi trùng cho trước, cho test gửi lại cùng một khóa. Không
     * thêm {@code .header(IDEMPOTENCY_KEY, …)} sau {@link #postJson(String, String)}: request sẽ có hai giá trị khóa và
     * bị từ chối 400.
     */
    public static MockHttpServletRequestBuilder postJson(String uri, String json, String idempotencyKey) {
        return MockMvcRequestBuilders.post(uri)
                .contentType(MediaType.APPLICATION_JSON)
                .header(IDEMPOTENCY_KEY, idempotencyKey)
                .content(json);
    }

    /** Khóa chống gửi trùng mới: UUID, nằm trong dạng hợp lệ 1–128 ký tự {@code [A-Za-z0-9._:-]}. */
    public static String newIdempotencyKey() {
        return UUID.randomUUID().toString();
    }
}
