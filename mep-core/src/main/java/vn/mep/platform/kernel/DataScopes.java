package vn.mep.platform.kernel;

import java.util.Collection;
import java.util.Map;

/**
 * Suy phạm vi đơn vị từ các lần giao quyền của người dùng hiện tại (ADR 0074): quyền giao ở một đơn vị có hiệu lực ở đơn vị đó và mọi
 * cấp dưới, giao không kèm đơn vị thì có hiệu lực ở cả doanh nghiệp. Gọi trong transaction của tenant.
 */
public interface DataScopes {

    /** Phạm vi của một quyền; không giữ quyền thì phạm vi rỗng. */
    DataScope of(String permission);

    /** Phạm vi của nhiều quyền trong một lần đọc cây đơn vị; mỗi quyền hỏi có đúng một khóa. */
    Map<String, DataScope> of(Collection<String> permissions);
}
