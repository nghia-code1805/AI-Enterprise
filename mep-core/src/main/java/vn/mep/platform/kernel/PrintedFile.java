package vn.mep.platform.kernel;

import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

/** Bản in PDF của một chứng từ, chưa lưu ở đâu (ADR 0075). */
public final class PrintedFile {

    private final String name;
    private final byte[] content;

    public PrintedFile(String name, byte[] content) {
        this.name = name;
        this.content = content.clone();
    }

    /** Cùng tệp, tên có thêm phần đầu: một chứng từ in được nhiều mẫu thì tải về không trùng tên. */
    public PrintedFile prefixed(String prefix) {
        return new PrintedFile(prefix + name, content);
    }

    public ResponseEntity<byte[]> toResponse() {
        return ResponseEntity.ok()
                .header(
                        HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment().filename(name).build().toString())
                .contentType(MediaType.APPLICATION_PDF)
                .body(content.clone());
    }
}
