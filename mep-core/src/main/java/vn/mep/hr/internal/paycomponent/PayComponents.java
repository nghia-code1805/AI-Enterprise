package vn.mep.hr.internal.paycomponent;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Khoản lương tự khai cho hợp đồng và bảng lương; không kiểm quyền, người gọi đã kiểm quyền của mình. */
@Component
public class PayComponents {

    private final PayComponentRepository components;
    private final PayComponentVersionRepository versions;

    PayComponents(PayComponentRepository components, PayComponentVersionRepository versions) {
        this.components = components;
        this.versions = versions;
    }

    /** Khoản hiệu lực ở {@code date}, khoản được gọi đứng trước khoản gọi nó. */
    @Transactional(propagation = Propagation.MANDATORY)
    public List<PayRule> effective(LocalDate date) {
        Map<UUID, PayComponentVersion> versionOf = effectiveVersions(date);
        List<PayRule> rules = new ArrayList<>();
        for (PayComponent component : components.findAllById(versionOf.keySet())) {
            PayComponentVersion version = versionOf.get(component.requireId());
            if (version != null) {
                rules.add(version.rule(component));
            }
        }
        return FormulaGraph.ordered(rules);
    }

    /** Id các khoản ghi được trên hợp đồng: loại {@code CONTRACT}, có phiên bản hiệu lực ở {@code date}. */
    @Transactional(propagation = Propagation.MANDATORY)
    public Set<UUID> allowedOnContract(LocalDate date) {
        return components.findAllById(effectiveVersions(date).keySet()).stream()
                .filter(component -> component.getAppliesTo() == PayAppliesTo.CONTRACT)
                .map(PayComponent::requireId)
                .collect(Collectors.toSet());
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<UUID> idByCode(String code) {
        return components.findByCode(code).map(PayComponent::requireId);
    }

    private Map<UUID, PayComponentVersion> effectiveVersions(LocalDate date) {
        Map<UUID, PayComponentVersion> latest = new HashMap<>();
        versions.active().stream()
                .filter(version -> !version.content().effectiveFrom().isAfter(date))
                .forEach(version -> latest.merge(
                        version.getComponentId(),
                        version,
                        (first, second) -> first.content()
                                        .effectiveFrom()
                                        .isAfter(second.content().effectiveFrom())
                                ? first
                                : second));
        return latest;
    }
}
