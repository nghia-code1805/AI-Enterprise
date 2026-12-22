package vn.mep.testsupport.sample;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.boot.test.context.TestComponent;
import vn.mep.masterdata.MasterDataKind;
import vn.mep.masterdata.MasterDataUsage;

/**
 * Cài đặt {@link MasterDataUsage} của test: test đánh dấu một bản ghi "đang được dùng" theo id rồi thử ngừng dùng hoặc đổi nhóm
 * hạch toán. Nạp sẵn ở {@code MepTestDatabaseConfiguration} (thêm {@code @Import} ở từng test sẽ tách context). Khóa theo id ngẫu
 * nhiên nên các test không đụng nhau; bản ghi không được đánh dấu thì không có lý do nào, như khi chưa có module nào dùng.
 */
@TestComponent
public class MasterDataUsageProbe implements MasterDataUsage {

    private final Map<Key, List<String>> marks = new ConcurrentHashMap<>();

    /** Bản ghi {@code id} đang được dùng với lý do {@code reasons} cho phép kiểm {@code check}. */
    public void mark(MasterDataKind kind, UUID id, UsageCheck check, String... reasons) {
        marks.put(new Key(kind, id, check), List.of(reasons));
    }

    public void clear(MasterDataKind kind, UUID id, UsageCheck check) {
        marks.remove(new Key(kind, id, check));
    }

    @Override
    public List<String> usages(MasterDataKind kind, UUID id, UsageCheck check) {
        return marks.getOrDefault(new Key(kind, id, check), List.of());
    }

    private record Key(MasterDataKind kind, UUID id, UsageCheck check) {}
}
