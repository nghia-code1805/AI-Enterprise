package vn.mep.sales.internal.pricelist;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.masterdata.ItemInfo;
import vn.mep.masterdata.MasterDataApi;
import vn.mep.platform.PlatformApi;
import vn.mep.platform.kernel.Amounts;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.ETags;
import vn.mep.platform.kernel.FieldViolation;
import vn.mep.platform.kernel.TextSearch;
import vn.mep.sales.internal.SalesErrorCode;
import vn.mep.sales.internal.SalesLocks;

/**
 * Bảng giá bán (thiết kế GĐ 2 mục 6.1): xem và tra giá gợi ý ({@code sales.price-list:read}), lập ({@code :create}), sửa, ngừng
 * dùng và dùng lại ({@code :update}). Mã không đổi sau khi tạo, không trùng trong tenant (không phân biệt hoa thường). Khách hàng
 * của bảng riêng phải đang dùng; mặt hàng đang dùng, đơn vị tính quy đổi được, đơn giá không âm, mỗi cặp mặt hàng – đơn vị
 * một dòng.
 */
@Service
public class PriceListService {

    static final String TOPIC = "sal.price_list";

    private final PriceListRepository priceLists;
    private final PriceLookup lookup;
    private final MasterDataApi masterData;
    private final SalesLocks locks;
    private final PlatformApi platform;

    PriceListService(
            PriceListRepository priceLists,
            PriceLookup lookup,
            MasterDataApi masterData,
            SalesLocks locks,
            PlatformApi platform) {
        this.priceLists = priceLists;
        this.lookup = lookup;
        this.masterData = masterData;
        this.locks = locks;
        this.platform = platform;
    }

    /** Một dòng khi lập hoặc sửa. */
    public record LineInput(UUID itemId, UUID uomId, BigDecimal unitPrice) {

        public LineInput {
            Objects.requireNonNull(itemId, "itemId");
            Objects.requireNonNull(uomId, "uomId");
            Objects.requireNonNull(unitPrice, "unitPrice");
        }
    }

    /** Nội dung bảng giá khi lập hoặc sửa. */
    public record Content(
            String name,
            @Nullable UUID customerId,
            LocalDate validFrom,
            @Nullable LocalDate validTo,
            List<LineInput> lines) {

        public Content {
            Objects.requireNonNull(name, "name");
            Objects.requireNonNull(validFrom, "validFrom");
            lines = List.copyOf(lines);
        }
    }

    @PreAuthorize("hasAuthority('sales.price-list:read')")
    @Transactional(readOnly = true)
    public Page<PriceList> page(
            @Nullable String q, @Nullable PriceListStatus status, @Nullable UUID customerId, Pageable pageable) {
        Specification<PriceList> filter = TextSearch.equal("status", status);
        return priceLists.findAll(
                filter.and(TextSearch.equal("customerId", customerId))
                        .and(TextSearch.of(q).in("code", "name")),
                pageable);
    }

    @PreAuthorize("hasAuthority('sales.price-list:read')")
    @Transactional(readOnly = true)
    public PriceList get(UUID id) {
        return loaded(find(id));
    }

    /** Giá gợi ý cho một mặt hàng – đơn vị ở một ngày (bảng của khách hàng trước, rồi bảng chung). */
    @PreAuthorize("hasAuthority('sales.price-list:read')")
    @Transactional(readOnly = true)
    public Optional<PriceLookup.SuggestedPrice> suggestedPrice(
            @Nullable UUID customerId, UUID itemId, UUID uomId, LocalDate date) {
        return lookup.suggested(customerId, itemId, uomId, date);
    }

    /** @throws BusinessException {@code PRICE_LIST_INVALID}, {@code PRICE_LIST_CODE_TAKEN} */
    @PreAuthorize("hasAuthority('sales.price-list:create')")
    @Transactional
    public PriceList create(String code, Content content) {
        String stripped = code.strip();
        List<PriceListLine.Content> lines = checked(content);
        if (stripped.isEmpty() || stripped.length() > 30) {
            throw new BusinessException(
                    SalesErrorCode.PRICE_LIST_INVALID,
                    "Bảng giá không hợp lệ.",
                    List.of(new FieldViolation("code", "Mã từ 1 đến 30 ký tự.")));
        }
        locks.lock(TOPIC);
        if (priceLists.existsByCodeIgnoreCase(stripped)) {
            throw new BusinessException(SalesErrorCode.PRICE_LIST_CODE_TAKEN, "Mã bảng giá " + stripped + " đã có.");
        }
        PriceList saved = priceLists.saveAndFlush(new PriceList(stripped, header(content), lines));
        platform.notifyChange(TOPIC, saved.requireId());
        return loaded(saved);
    }

    /** Sửa tên, khách hàng, hiệu lực và thay cả bộ dòng. @throws BusinessException {@code PRICE_LIST_INVALID}, {@code CONFLICT} */
    @PreAuthorize("hasAuthority('sales.price-list:update')")
    @Transactional
    public PriceList update(UUID id, long expectedVersion, Content content) {
        PriceList priceList = priceLists.findForLineEdit(id).orElseThrow(() -> notFound(id));
        ETags.requireVersion(priceList, expectedVersion + 1);
        List<PriceListLine.Content> lines = checked(content);
        priceList.change(header(content));
        priceList.replaceLines(lines);
        PriceList saved = priceLists.saveAndFlush(priceList);
        platform.notifyChange(TOPIC, id);
        return loaded(saved);
    }

    /** Ngừng dùng ({@code INACTIVE}) hoặc dùng lại ({@code ACTIVE}) bảng giá. */
    @PreAuthorize("hasAuthority('sales.price-list:update')")
    @Transactional
    public PriceList changeStatus(UUID id, long expectedVersion, PriceListStatus status) {
        PriceList priceList = priceLists.findForUpdate(id).orElseThrow(() -> notFound(id));
        ETags.requireVersion(priceList, expectedVersion);
        if (status == PriceListStatus.ACTIVE
                && priceList.getCustomerId() != null
                && !masterData.customerUsable(Objects.requireNonNull(priceList.getCustomerId(), "customerId"))) {
            throw new BusinessException(
                    SalesErrorCode.PRICE_LIST_INVALID,
                    "Bảng giá không hợp lệ.",
                    List.of(new FieldViolation("customerId", "Khách hàng của bảng giá đã ngừng dùng.")));
        }
        priceList.changeStatus(status);
        PriceList saved = priceLists.saveAndFlush(priceList);
        platform.notifyChange(TOPIC, id);
        return loaded(saved);
    }

    private List<PriceListLine.Content> checked(Content content) {
        List<FieldViolation> violations = new ArrayList<>();
        String name = content.name().strip();
        if (name.isEmpty() || name.length() > 200) {
            violations.add(new FieldViolation("name", "Tên từ 1 đến 200 ký tự."));
        }
        if (content.validTo() != null && content.validTo().isBefore(content.validFrom())) {
            violations.add(new FieldViolation("validTo", "Ngày hết hiệu lực không trước ngày bắt đầu."));
        }
        if (content.customerId() != null
                && !masterData.customerUsable(Objects.requireNonNull(content.customerId(), "customerId"))) {
            violations.add(
                    new FieldViolation("customerId", "Khách hàng chưa được duyệt, đã ngừng dùng hoặc không có."));
        }
        if (content.lines().isEmpty()) {
            violations.add(new FieldViolation("lines", "Bảng giá cần ít nhất một dòng."));
        }
        Set<String> seen = new HashSet<>();
        List<PriceListLine.Content> lines = new ArrayList<>();
        for (int i = 0; i < content.lines().size(); i++) {
            LineInput line = content.lines().get(i);
            String path = "lines[" + i + "].";
            int before = violations.size();
            ItemInfo item = masterData.item(line.itemId()).orElse(null);
            if (item == null) {
                violations.add(new FieldViolation(path + "itemId", "Không có mặt hàng này."));
            } else if (!item.active()) {
                violations.add(new FieldViolation(path + "itemId", "Mặt hàng " + item.code() + " đã ngừng dùng."));
            }
            if (item != null
                    && masterData.uomFactor(line.itemId(), line.uomId()).isEmpty()) {
                violations.add(new FieldViolation(
                        path + "uomId", "Đơn vị tính không quy đổi được về đơn vị cơ sở của " + item.code() + "."));
            }
            if (line.unitPrice().signum() < 0
                    || line.unitPrice().stripTrailingZeros().scale() > Amounts.UNIT_PRICE_SCALE) {
                violations.add(new FieldViolation(path + "unitPrice", "Đơn giá không âm, tối đa bốn chữ số lẻ."));
            }
            if (!seen.add(line.itemId() + "/" + line.uomId())) {
                violations.add(new FieldViolation(path + "itemId", "Mặt hàng và đơn vị tính này đã có ở dòng khác."));
            }
            if (violations.size() == before) {
                lines.add(new PriceListLine.Content(line.itemId(), line.uomId(), line.unitPrice()));
            }
        }
        if (!violations.isEmpty()) {
            throw new BusinessException(SalesErrorCode.PRICE_LIST_INVALID, "Bảng giá không hợp lệ.", violations);
        }
        return lines;
    }

    private static PriceList.Header header(Content content) {
        return new PriceList.Header(
                content.name().strip(), content.customerId(), content.validFrom(), content.validTo());
    }

    private PriceList find(UUID id) {
        return priceLists.findById(id).orElseThrow(() -> notFound(id));
    }

    private static PriceList loaded(PriceList priceList) {
        priceList.sortedLines();
        return priceList;
    }

    private static BusinessException notFound(UUID id) {
        return new BusinessException(CommonErrorCode.NOT_FOUND, "Không tìm thấy bảng giá " + id);
    }
}
