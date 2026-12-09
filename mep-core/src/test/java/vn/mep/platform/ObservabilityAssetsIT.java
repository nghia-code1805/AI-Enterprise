package vn.mep.platform;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalManagementPort;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import vn.mep.platform.PromQlMetrics.LabelMatcher;
import vn.mep.platform.internal.job.JobRunner;
import vn.mep.testsupport.MepWebServerIntegrationTest;
import vn.mep.testsupport.MutableClock;
import vn.mep.testsupport.TenantFixtures;
import vn.mep.testsupport.security.LocalJwtIssuer;

/**
 * Chống lệch giữa ngăn xếp quan sát ({@code infra/observability}: luật cảnh báo và dashboard Grafana) và số liệu mà ứng dụng
 * thật sự xuất ra (M6, ADR 0019). Test đọc thân {@code /actuator/prometheus} đúng như Prometheus đọc (cổng quản lý, không token,
 * máy chủ thật, profile {@code api,worker} nên có cả số liệu worker), rồi kiểm:
 * <ul>
 *   <li>mọi tên metric trong mọi {@code expr} của {@code alerts.yml} và của dashboard đều có trong thân scrape (trừ {@code up}
 *       do chính Prometheus sinh); chuỗi chỉ xuất hiện sau một sự kiện (lỗi API, lần chạy job) thì test tự tạo sự kiện đó,
 *       không thêm ngoại lệ;</li>
 *   <li>giá trị nhãn so khớp chính xác ({@code status="failed"}, {@code result="failure"}…) có thật trong thân scrape, và nhãn
 *       dùng với {@code =~} tồn tại trên metric đó;</li>
 *   <li>các luật bắt buộc có mặt, ba biểu thức trọng yếu giữ nguyên văn;</li>
 *   <li>dashboard là JSON hợp lệ, {@code uid} không trùng, mọi panel có {@code title}, mọi tham chiếu nguồn dữ liệu trỏ đúng
 *       uid đã provisioning.</li>
 * </ul>
 * Không phụ thuộc Prometheus hay Grafana đang chạy (đó là việc của {@code promtool} và compose, xem
 * {@code infra/observability/README.md}). Dùng chung context với {@code ManagementPortIT} nên không thêm context mới.
 * <p>
 * Nhãn {@code job}: scrape job của Prometheus cũng gắn nhãn {@code job}, trùng nhãn {@code job} của {@code mep_job_*}; mặc định
 * (không {@code honor_labels}) Prometheus đổi nhãn của số liệu thành {@code exported_job}. Test này không thấy được quá trình đó nên
 * giữ hai điều: {@code prometheus.yml} không bật {@code honor_labels}, và mọi biểu thức về {@code mep_job_*} không dùng nhãn
 * {@code job} (dùng {@code exported_job}).
 */
@MepWebServerIntegrationTest
class ObservabilityAssetsIT {

    /** Tên do chính Prometheus sinh (không có trong thân scrape của ứng dụng): lý do duy nhất để miễn kiểm. */
    private static final Set<String> GENERATED_BY_PROMETHEUS = Set.of("up", "ALERTS", "ALERTS_FOR_STATE");

    /** Nhãn do Prometheus gắn lúc scrape (không có trong thân scrape của ứng dụng). */
    private static final Set<String> LABELS_ADDED_BY_PROMETHEUS = Set.of("instance");

    /** uid cố định của nguồn dữ liệu Prometheus ở provisioning của Grafana. */
    private static final String DATASOURCE_UID = "mep-prometheus";

    private static final Pattern LABEL_NAME_IN_LINE = Pattern.compile("([a-zA-Z_][a-zA-Z0-9_]*)=\"");
    private static final Pattern LABEL_VALUES = Pattern.compile("^[^{ ]+\\{(.*)}\\s");
    private static final Pattern LABEL_VALUES_FUNCTION =
            Pattern.compile("label_values\\((.*),\\s*[a-zA-Z_][a-zA-Z0-9_]*\\s*\\)");

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @LocalServerPort
    int appPort;

    @LocalManagementPort
    int managementPort;

    @Autowired
    MutableClock clock;

    @Autowired
    JobRunner jobRunner;

    private final HttpClient http =
            HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();

    private static Path observability;

    @BeforeAll
    static void locateAssets() {
        Path directory = Path.of(System.getProperty("user.dir")).toAbsolutePath();
        for (Path candidate = directory; candidate != null; candidate = candidate.getParent()) {
            Path found = candidate.resolve("infra").resolve("observability");
            if (Files.isDirectory(found)) {
                observability = found;
                return;
            }
        }
        throw new AssertionError("Không tìm thấy infra/observability khi đi ngược từ " + directory);
    }

    // ---- luật cảnh báo ----

    @Test
    void alertRulesAreCompleteAndKeepTheAgreedExpressions() throws IOException {
        Map<String, Map<String, Object>> rules = alertRules();

        assertThat(rules.keySet())
                .contains(
                        "OutboxOldestPendingTooOld",
                        "OutboxFailedEvents",
                        "OutboxScanFailing",
                        "JobFailing",
                        "TargetDown",
                        "ApiHighErrorRate",
                        "HikariPoolSaturated");
        // Nguyên văn các biểu thức trọng yếu (nhãn đã đối chiếu với thân scrape thật ở test dưới).
        assertThat(expr(rules, "OutboxFailedEvents")).isEqualTo("mep_outbox_events{status=\"failed\"} > 0");
        assertThat(expr(rules, "OutboxScanFailing")).isEqualTo("increase(mep_outbox_scan_errors_total[5m]) > 0");
        assertThat(expr(rules, "JobFailing")).isEqualTo("increase(mep_job_runs_total{result=\"failure\"}[1h]) > 0");
        assertThat(expr(rules, "TargetDown")).isEqualTo("up == 0");
        // Tuổi chờ cũ nhất quá 5 phút, kéo dài 5 phút.
        assertThat(expr(rules, "OutboxOldestPendingTooOld")).contains("mep_outbox_pending_oldest_age_seconds");
        assertThat(expr(rules, "OutboxOldestPendingTooOld")).contains("300");
        assertThat(rules.get("OutboxOldestPendingTooOld")).containsEntry("for", "5m");
        // Tỉ lệ 5xx trên tổng quá 1% trong 10 phút; pool dùng từ 90% trở lên trong 5 phút.
        assertThat(expr(rules, "ApiHighErrorRate"))
                .contains("[10m]")
                .contains("0.01")
                .contains("status=~\"5..\"");
        assertThat(expr(rules, "HikariPoolSaturated"))
                .contains("hikaricp_connections_active")
                .contains("hikaricp_connections_max")
                .contains("0.9");
        assertThat(rules.get("HikariPoolSaturated")).containsEntry("for", "5m");

        for (var entry : rules.entrySet()) {
            Map<String, Object> rule = entry.getValue();
            assertThat(rule.get("for")).as(entry.getKey() + ".for").isNotNull();
            assertThat(labels(rule)).as(entry.getKey() + ".labels").containsKey("severity");
            Map<String, Object> annotations = map(rule.get("annotations"));
            assertThat(String.valueOf(annotations.get("summary")))
                    .as(entry.getKey() + ".summary")
                    .isNotBlank();
            assertThat(String.valueOf(annotations.get("description")))
                    .as(entry.getKey() + ".description")
                    .isNotBlank();
        }
    }

    // ---- chống lệch với số liệu thật ----

    @Test
    void everyMetricNameAndLabelValueInAlertsAndDashboardsExistsInTheScrape() throws Exception {
        Scrape scrape = scrapeAfterProducingTheSituations();

        List<String> expressions = new ArrayList<>();
        alertRules().forEach((name, rule) -> expressions.add(String.valueOf(rule.get("expr"))));
        for (Path dashboard : dashboardFiles()) {
            expressions.addAll(dashboardExpressions(JSON.readTree(Files.readString(dashboard))));
        }
        assertThat(expressions).as("số biểu thức của luật và dashboard").hasSizeGreaterThan(20);

        Set<String> missing = new TreeSet<>();
        Set<String> missingLabels = new TreeSet<>();
        Set<String> used = new TreeSet<>();
        for (String expression : expressions) {
            Set<String> names = PromQlMetrics.metricNames(expression);
            // Biểu thức không ra tên metric nào nghĩa là bộ trích hỏng hoặc biểu thức vô nghĩa: phải đỏ.
            assertThat(names).as("tên metric trong \"" + expression + "\"").isNotEmpty();
            for (String name : names) {
                used.add(name);
                if (!GENERATED_BY_PROMETHEUS.contains(name) && !scrape.names().contains(name)) {
                    missing.add(name + "   <-   " + expression);
                }
            }
            for (LabelMatcher matcher : PromQlMetrics.matchers(expression)) {
                if (GENERATED_BY_PROMETHEUS.contains(matcher.metric())
                        || !scrape.names().contains(matcher.metric())) {
                    continue; // thiếu tên metric đã báo ở trên
                }
                if (LABELS_ADDED_BY_PROMETHEUS.contains(matcher.label())) {
                    continue;
                }
                if (matcher.op().equals("=") && !matcher.value().equals("VARIABLE")) {
                    if (!scrape.hasLabelValue(matcher.metric(), matcher.label(), matcher.value())) {
                        missingLabels.add(matcher + "   <-   " + expression);
                    }
                } else if (matcher.op().equals("=~") && !scrape.hasLabel(matcher.metric(), matcher.label())) {
                    missingLabels.add(matcher + "   <-   " + expression);
                }
            }
        }
        assertThat(missing)
                .as("metric có trong luật hoặc dashboard nhưng không có trong thân /actuator/prometheus")
                .isEmpty();
        assertThat(missingLabels)
                .as(
                        "nhãn hoặc giá trị nhãn có trong luật hoặc dashboard nhưng không có trong thân /actuator/prometheus")
                .isEmpty();
        assertThat(used)
                .as("các chuỗi cốt lõi mà ngăn xếp phải dùng")
                .contains(
                        "mep_job_runs_total",
                        "mep_outbox_events",
                        "mep_outbox_pending_oldest_age_seconds",
                        "mep_outbox_scan_errors_total",
                        "mep_api_errors_total",
                        "http_server_requests_seconds_bucket",
                        "hikaricp_connections_active",
                        "up");
    }

    /**
     * Nhãn {@code job} của scrape job và nhãn {@code job} của {@code mep_job_*} trùng nhau: Prometheus đổi nhãn của số liệu thành
     * {@code exported_job} trừ khi {@code honor_labels: true}. Test không thấy phép đổi tên đó nên giữ hai điều thay cho nó.
     */
    @Test
    void jobLabelCollisionIsHandledByExportedJob() throws IOException {
        for (String file : List.of("prometheus.yml", "prometheus.compose.yml")) {
            Map<String, Object> config =
                    yaml(observability.resolve("prometheus").resolve(file));
            for (Object job : list(config.get("scrape_configs"))) {
                Map<String, Object> scrapeConfig = map(job);
                assertThat(scrapeConfig.get("honor_labels"))
                        .as("honor_labels của " + file + "/" + scrapeConfig.get("job_name"))
                        .isNotEqualTo(Boolean.TRUE);
            }
        }
        List<String> expressions = new ArrayList<>();
        alertRules().forEach((name, rule) -> expressions.add(String.valueOf(rule.get("expr"))));
        for (Path dashboard : dashboardFiles()) {
            expressions.addAll(dashboardExpressions(JSON.readTree(Files.readString(dashboard))));
        }
        Pattern bareJobLabel = Pattern.compile("\\bjob\\b");
        for (String expression : expressions) {
            if (expression.contains("mep_job_")) {
                assertThat(bareJobLabel.matcher(expression).find())
                        .as("nhãn job (đã bị đổi thành exported_job) trong \"" + expression + "\"")
                        .isFalse();
            }
        }
    }

    // ---- Prometheus ----

    @Test
    void prometheusConfigsScrapeTheManagementPortsOfTheThreeApplications() throws IOException {
        // Hai cấu hình cho hai cách chạy: ứng dụng ngoài compose (host.docker.internal) và trong compose (tên service).
        assertScrapeConfig(
                "prometheus.yml",
                "host.docker.internal:8182",
                "host.docker.internal:8183",
                "host.docker.internal:8191");
        assertScrapeConfig("prometheus.compose.yml", "core-api:8182", "core-worker:8183", "integration-gateway:8191");
    }

    private static void assertScrapeConfig(String file, String api, String worker, String gateway) throws IOException {
        Map<String, Object> config = yaml(observability.resolve("prometheus").resolve(file));
        assertThat(map(config.get("global"))).as(file).containsEntry("scrape_interval", "15s");
        assertThat(list(config.get("rule_files"))).as(file).containsExactly("/etc/prometheus/alerts.yml");
        assertThat(config).as(file).doesNotContainKey("alerting");

        Map<String, String> targetOfJob = new LinkedHashMap<>();
        for (Object job : list(config.get("scrape_configs"))) {
            Map<String, Object> scrapeConfig = map(job);
            assertThat(String.valueOf(scrapeConfig.get("metrics_path"))).isEqualTo("/actuator/prometheus");
            List<Object> groups = list(scrapeConfig.get("static_configs"));
            assertThat(groups).hasSize(1);
            List<Object> targets = list(map(groups.get(0)).get("targets"));
            assertThat(targets).as(file + " " + scrapeConfig.get("job_name")).hasSize(1);
            targetOfJob.put(String.valueOf(scrapeConfig.get("job_name")), String.valueOf(targets.get(0)));
        }
        // Cổng quản lý (không phải cổng ứng dụng 8180/8181/8190).
        assertThat(targetOfJob)
                .as(file)
                .containsExactly(
                        Map.entry("mep-core-api", api),
                        Map.entry("mep-core-worker", worker),
                        Map.entry("mep-gateway", gateway));
    }

    // ---- Grafana ----

    @Test
    void dashboardsAreValidJsonWithUniqueUidsAndTitledPanels() throws IOException {
        List<Path> files = dashboardFiles();
        assertThat(files)
                .extracting(path -> path.getFileName().toString())
                .containsExactlyInAnyOrder("mep-overview.json", "mep-outbox-jobs.json");

        Set<String> uids = new HashSet<>();
        for (Path file : files) {
            JsonNode dashboard = JSON.readTree(Files.readString(file));
            String name = file.getFileName().toString();
            assertThat(dashboard.path("uid").asString("")).as(name + " uid").isNotBlank();
            assertThat(uids.add(dashboard.path("uid").asString()))
                    .as(name + " uid trùng")
                    .isTrue();
            assertThat(dashboard.path("title").asString("")).as(name + " title").isNotBlank();
            assertThat(dashboard.path("schemaVersion").asInt(0))
                    .as(name + " schemaVersion")
                    .isPositive();
            assertThat(dashboard.has("id") && !dashboard.get("id").isNull())
                    .as(name + ": id phải null để provisioning tự cấp")
                    .isFalse();

            List<JsonNode> panels = new ArrayList<>();
            collectPanels(dashboard.path("panels"), panels);
            assertThat(panels).as(name + " panels").isNotEmpty();
            Set<Integer> panelIds = new HashSet<>();
            for (JsonNode panel : panels) {
                assertThat(panel.path("title").asString(""))
                        .as(name + ": panel thiếu title: " + panel)
                        .isNotBlank();
                assertThat(panelIds.add(panel.path("id").asInt(-1)))
                        .as(name + ": id panel trùng hoặc thiếu: " + panel.path("title"))
                        .isTrue();
                if (!panel.path("type").asString().equals("row")) {
                    assertThat(panel.path("targets").size())
                            .as(name + ": panel không có truy vấn: " + panel.path("title"))
                            .isPositive();
                    assertThat(panel.path("datasource").path("uid").asString(""))
                            .as(name + ": datasource của panel " + panel.path("title"))
                            .isEqualTo(DATASOURCE_UID);
                    for (JsonNode target : panel.path("targets")) {
                        assertThat(target.path("expr").asString(""))
                                .as(panel.path("title").asString())
                                .isNotBlank();
                        assertThat(target.path("datasource").path("uid").asString(DATASOURCE_UID))
                                .isEqualTo(DATASOURCE_UID);
                    }
                }
            }
            for (JsonNode variable : dashboard.path("templating").path("list")) {
                assertThat(variable.path("datasource").path("uid").asString(""))
                        .as(name + ": datasource của biến " + variable.path("name"))
                        .isEqualTo(DATASOURCE_UID);
            }
        }
    }

    @Test
    void grafanaProvisioningPointsAtTheDefaultPrometheusDatasourceAndTheDashboardFolder() throws IOException {
        Path provisioning = observability.resolve("grafana").resolve("provisioning");
        Map<String, Object> datasources =
                yaml(provisioning.resolve("datasources").resolve("prometheus.yml"));
        Map<String, Object> datasource =
                map(list(datasources.get("datasources")).get(0));
        assertThat(datasource)
                .containsEntry("uid", DATASOURCE_UID)
                .containsEntry("type", "prometheus")
                .containsEntry("isDefault", true);
        assertThat(String.valueOf(datasource.get("url"))).isEqualTo("http://prometheus:9090");

        Map<String, Object> providers = yaml(provisioning.resolve("dashboards").resolve("dashboards.yml"));
        Map<String, Object> provider = map(list(providers.get("providers")).get(0));
        assertThat(map(provider.get("options"))).containsKey("path");
    }

    // ---- công cụ ----

    /** Gọi một request lỗi API, chạy một job, rồi scrape: các chuỗi chỉ có sau sự kiện thì có mặt mà không cần ngoại lệ. */
    private Scrape scrapeAfterProducingTheSituations() throws Exception {
        // Lỗi API có mã (401 không có token) cùng vài request thành công để có http_server_requests với nhiều
        // uri/status.
        assertThat(get(appPort, "/api/me", null).statusCode()).isEqualTo(401);
        String token = LocalJwtIssuer.sign(LocalJwtIssuer.validClaims(
                        clock.instant(),
                        UUID.randomUUID().toString(),
                        TenantFixtures.newTenant().toString())
                .build());
        assertThat(get(appPort, "/api/me", token).statusCode()).isEqualTo(200);
        assertThat(get(appPort, "/api/khong-co-duong-nay", token).statusCode()).isEqualTo(404);
        // Một lần chạy job của worker (job mẫu của test; bốn job thật đã có chuỗi ở 0 từ lúc khởi động).
        jobRunner.run("observability-probe", Set.of(), () -> 1L);

        // Micrometer chỉ đăng ký timer jvm.gc.pause khi nhận thông báo của một lần GC xảy ra SAU lúc registry
        // của context này được dựng. Máy CI nhiều RAM (heap lớn) có thể chưa GC lần nào trước điểm này nên
        // chuỗi jvm_gc_pause_* vắng mặt dù dashboard dùng nó; máy dev heap nhỏ thì GC liên tục nên không thấy.
        // Ép một lần GC rồi đợi thông báo (đến ở luồng riêng) để chuỗi có thật trong thân scrape.
        System.gc();
        HttpResponse<String> response = get(managementPort, "/actuator/prometheus", null);
        for (int attempt = 0; attempt < 50 && !response.body().contains("jvm_gc_pause_seconds_sum"); attempt++) {
            Thread.sleep(100);
            response = get(managementPort, "/actuator/prometheus", null);
        }
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body())
                .as("thân scrape phải có jvm_gc_pause_seconds_sum sau khi ép một lần GC")
                .contains("jvm_gc_pause_seconds_sum");
        Path copy = Path.of(System.getProperty("user.dir"), "target", "observability", "scrape.txt");
        Files.createDirectories(copy.getParent());
        Files.writeString(copy, response.body(), StandardCharsets.UTF_8);
        return Scrape.parse(response.body());
    }

    private HttpResponse<String> get(int port, String path, String token) throws IOException, InterruptedException {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .GET();
        if (token != null) {
            request.header("Authorization", "Bearer " + token);
        }
        return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private static Map<String, Map<String, Object>> alertRules() throws IOException {
        Map<String, Object> file = yaml(observability.resolve("prometheus").resolve("alerts.yml"));
        Map<String, Map<String, Object>> rules = new LinkedHashMap<>();
        for (Object group : list(file.get("groups"))) {
            for (Object rule : list(map(group).get("rules"))) {
                Map<String, Object> value = map(rule);
                String name = String.valueOf(value.get("alert"));
                assertThat(rules.put(name, value)).as("luật trùng tên " + name).isNull();
            }
        }
        return rules;
    }

    private static String expr(Map<String, Map<String, Object>> rules, String name) {
        return String.valueOf(rules.get(name).get("expr")).trim().replaceAll("\\s+", " ");
    }

    private static List<Path> dashboardFiles() throws IOException {
        try (Stream<Path> files = Files.list(observability.resolve("grafana").resolve("dashboards"))) {
            return files.filter(path -> path.toString().endsWith(".json"))
                    .sorted()
                    .toList();
        }
    }

    /** Mọi {@code expr} của {@code targets} trong panel (kể cả panel lồng trong hàng) và truy vấn {@code label_values} của biến. */
    private static List<String> dashboardExpressions(JsonNode dashboard) {
        List<String> expressions = new ArrayList<>();
        List<JsonNode> panels = new ArrayList<>();
        collectPanels(dashboard.path("panels"), panels);
        for (JsonNode panel : panels) {
            for (JsonNode target : panel.path("targets")) {
                if (target.hasNonNull("expr")) {
                    expressions.add(target.get("expr").asString());
                }
            }
        }
        for (JsonNode variable : dashboard.path("templating").path("list")) {
            String query = variable.path("query").isObject()
                    ? variable.path("query").path("query").asString("")
                    : variable.path("query").asString("");
            Matcher labelValues = LABEL_VALUES_FUNCTION.matcher(query);
            if (labelValues.matches()) {
                expressions.add(labelValues.group(1));
            }
        }
        return expressions;
    }

    private static void collectPanels(JsonNode panels, List<JsonNode> into) {
        for (JsonNode panel : panels) {
            into.add(panel);
            collectPanels(panel.path("panels"), into);
        }
    }

    private static Map<String, Object> yaml(Path file) throws IOException {
        LoaderOptions options = new LoaderOptions();
        Object loaded = new Yaml(new SafeConstructor(options)).load(Files.readString(file, StandardCharsets.UTF_8));
        return map(loaded);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> map(Object value) {
        assertThat(value).isInstanceOf(Map.class);
        return (Map<String, Object>) value;
    }

    @SuppressWarnings("unchecked")
    private static List<Object> list(Object value) {
        assertThat(value).isInstanceOf(List.class);
        return (List<Object>) value;
    }

    private static Map<String, Object> labels(Map<String, Object> rule) {
        return map(rule.get("labels"));
    }

    /** Thân scrape đã đọc: tên metric (mỗi dòng mẫu một tên) và phần nhãn của từng dòng. */
    private record Scrape(Map<String, List<String>> linesByName) {

        static Scrape parse(String body) {
            Map<String, List<String>> byName = new LinkedHashMap<>();
            for (String line : body.split("\n")) {
                if (line.isBlank() || line.startsWith("#")) {
                    continue;
                }
                int end = 0;
                while (end < line.length() && line.charAt(end) != '{' && line.charAt(end) != ' ') {
                    end++;
                }
                byName.computeIfAbsent(line.substring(0, end), k -> new ArrayList<>())
                        .add(line);
            }
            return new Scrape(byName);
        }

        Set<String> names() {
            return linesByName.keySet();
        }

        boolean hasLabel(String metric, String label) {
            return linesByName.getOrDefault(metric, List.of()).stream()
                    .anyMatch(line -> labelsOf(line).contains(label + "=\""));
        }

        boolean hasLabelValue(String metric, String label, String value) {
            String wanted = label + "=\"" + value + "\"";
            return linesByName.getOrDefault(metric, List.of()).stream().anyMatch(line -> {
                Matcher labels = LABEL_VALUES.matcher(line + " ");
                return labels.find() && ("," + labels.group(1)).contains("," + wanted);
            });
        }

        private static String labelsOf(String line) {
            Matcher labels = LABEL_VALUES.matcher(line + " ");
            if (!labels.find()) {
                return "";
            }
            Matcher name = LABEL_NAME_IN_LINE.matcher(labels.group(1));
            StringBuilder names = new StringBuilder();
            while (name.find()) {
                names.append(name.group()).append(' ');
            }
            return names.toString();
        }
    }
}
