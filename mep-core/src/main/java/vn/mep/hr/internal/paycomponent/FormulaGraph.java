package vn.mep.hr.internal.paycomponent;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/** Phụ thuộc giữa các khoản lương qua công thức; thuần Java. */
public final class FormulaGraph {

    /** Tên dùng được mà không phải khoản lương tự khai: biến và khoản thu nhập hệ thống. */
    static final Set<String> BUILT_IN = builtIn();

    private FormulaGraph() {}

    /** Một phiên bản đang dùng của một khoản. */
    record Version(String code, LocalDate effectiveFrom, Formula formula) {}

    private static Set<String> builtIn() {
        Set<String> names = Arrays.stream(PayVariable.values()).map(Enum::name).collect(Collectors.toSet());
        Arrays.stream(SystemPayComponent.values())
                .filter(SystemPayComponent::readable)
                .forEach(component -> names.add(component.name()));
        return Set.copyOf(names);
    }

    /** Tên không đặt được cho khoản lương tự khai. */
    static boolean reserved(String code) {
        return Formula.KEYWORDS.contains(code)
                || BUILT_IN.contains(code)
                || Arrays.stream(SystemPayComponent.values())
                        .anyMatch(component -> component.name().equals(code));
    }

    /**
     * Lỗi đầu tiên của các phiên bản đang dùng: ở một ngày nào đó công thức gọi khoản chưa có hiệu lực, hoặc gọi vòng. Tập phiên bản hiệu lực chỉ đổi ở
     * ngày bắt đầu của một phiên bản nên xét đủ các ngày đó.
     */
    static Optional<String> problem(Collection<Version> active) {
        List<LocalDate> dates =
                active.stream().map(Version::effectiveFrom).distinct().sorted().toList();
        for (LocalDate date : dates) {
            Map<String, Formula> formulas = new LinkedHashMap<>();
            active.stream()
                    .filter(version -> !version.effectiveFrom().isAfter(date))
                    .sorted(Comparator.comparing(Version::effectiveFrom))
                    .forEach(version -> formulas.put(version.code(), version.formula()));
            for (Map.Entry<String, Formula> entry : formulas.entrySet()) {
                for (String name : entry.getValue().names()) {
                    if (!BUILT_IN.contains(name) && !formulas.containsKey(name)) {
                        return Optional.of("Công thức của " + entry.getKey() + " gọi " + name
                                + " nhưng không có khoản hay biến này hiệu lực ở ngày " + date + ".");
                    }
                }
            }
            try {
                order(formulas);
            } catch (FormulaException e) {
                return Optional.of(e.problem());
            }
        }
        return Optional.empty();
    }

    /** Sắp các khoản để khoản được gọi đứng trước. @throws FormulaException khi có vòng */
    public static List<PayRule> ordered(Collection<PayRule> rules) {
        Map<String, PayRule> byCode = rules.stream()
                .sorted(Comparator.comparing(PayRule::code))
                .collect(Collectors.toMap(PayRule::code, rule -> rule, (first, second) -> first, LinkedHashMap::new));
        Map<String, Formula> formulas = new LinkedHashMap<>();
        byCode.forEach((code, rule) -> formulas.put(code, rule.formula()));
        List<PayRule> ordered = new ArrayList<>();
        for (String code : order(formulas)) {
            PayRule rule = byCode.get(code);
            if (rule != null) {
                ordered.add(rule);
            }
        }
        return List.copyOf(ordered);
    }

    /** Gỡ dần khoản không còn phụ thuộc khoản nào chưa xếp; không đệ quy nên chuỗi dài không tràn ngăn xếp. */
    private static List<String> order(Map<String, Formula> formulas) {
        Map<String, Set<String>> waiting = new LinkedHashMap<>();
        Map<String, List<String>> callers = new HashMap<>();
        formulas.forEach((code, formula) -> {
            Set<String> needs = new LinkedHashSet<>(formula.names());
            needs.retainAll(formulas.keySet());
            waiting.put(code, needs);
            needs.forEach(name ->
                    callers.computeIfAbsent(name, key -> new ArrayList<>()).add(code));
        });
        List<String> ordered = new ArrayList<>();
        waiting.forEach((code, needs) -> {
            if (needs.isEmpty()) {
                ordered.add(code);
            }
        });
        for (int i = 0; i < ordered.size(); i++) {
            String done = ordered.get(i);
            for (String caller : callers.getOrDefault(done, List.of())) {
                Set<String> needs = waiting.getOrDefault(caller, Set.of());
                if (needs.remove(done) && needs.isEmpty()) {
                    ordered.add(caller);
                }
            }
        }
        if (ordered.size() < formulas.size()) {
            Set<String> stuck = new LinkedHashSet<>(formulas.keySet());
            ordered.forEach(stuck::remove);
            throw new FormulaException("Các khoản gọi vòng lẫn nhau: " + String.join(", ", stuck) + ".");
        }
        return ordered;
    }
}
