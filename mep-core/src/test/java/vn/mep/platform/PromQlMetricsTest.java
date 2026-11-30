package vn.mep.platform;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;
import vn.mep.platform.PromQlMetrics.LabelMatcher;

/** Bộ trích tên metric của {@link PromQlMetrics} trên các dạng biểu thức dùng ở luật cảnh báo và dashboard. */
class PromQlMetricsTest {

    @Test
    void plainSelectorWithComparison() {
        assertThat(PromQlMetrics.metricNames("mep_outbox_events{status=\"failed\"} > 0"))
                .containsExactly("mep_outbox_events");
    }

    @Test
    void rateOverRange() {
        assertThat(PromQlMetrics.metricNames("rate(x_total[5m])")).containsExactly("x_total");
        assertThat(PromQlMetrics.metricNames("increase(mep_job_runs_total{result=\"failure\"}[1h]) > 0"))
                .containsExactly("mep_job_runs_total");
    }

    @Test
    void aggregationWithByClause() {
        assertThat(PromQlMetrics.metricNames("sum by (application, role) (x)")).containsExactly("x");
        assertThat(PromQlMetrics.metricNames("sum(rate(x[5m])) by (le)")).containsExactly("x");
    }

    @Test
    void histogramQuantile() {
        assertThat(
                        PromQlMetrics.metricNames(
                                "histogram_quantile(0.95, sum by (le, uri) (rate(x_bucket{application=~\"$application\"}[$__rate_interval])))"))
                .containsExactly("x_bucket");
    }

    @Test
    void binaryOperationBetweenTwoMetrics() {
        assertThat(PromQlMetrics.metricNames("hikaricp_connections_active / hikaricp_connections_max >= 0.9"))
                .containsExactly("hikaricp_connections_active", "hikaricp_connections_max");
        assertThat(PromQlMetrics.metricNames(
                        "sum by (a) (rate(e{status=~\"5..\"}[10m])) / sum by (a) (rate(t[10m])) > 0.01"))
                .containsExactly("e", "t");
    }

    @Test
    void keywordsOffsetAndBareUp() {
        assertThat(PromQlMetrics.metricNames("up == 0")).containsExactly("up");
        assertThat(PromQlMetrics.metricNames("a offset 5m and on (x) b unless c"))
                .containsExactly("a", "b", "c");
        assertThat(PromQlMetrics.metricNames("max(m) > bool 3")).containsExactly("m");
    }

    @Test
    void labelNamesAndStringsAreNotMetrics() {
        assertThat(PromQlMetrics.metricNames("m{label=\"value_with_underscore\", other!=\"x\"}"))
                .containsExactly("m");
    }

    @Test
    void selectorsAreExtracted() {
        List<LabelMatcher> matchers =
                PromQlMetrics.matchers("m{a=\"1\", b=~\"x|y\", c!=\"z\", d=\"$var\"} + n{e=\"2\"} + o");
        assertThat(matchers)
                .containsExactly(
                        new LabelMatcher("m", "a", "=", "1"),
                        new LabelMatcher("m", "b", "=~", "x|y"),
                        new LabelMatcher("m", "c", "!=", "z"),
                        new LabelMatcher("m", "d", "=", "VARIABLE"),
                        new LabelMatcher("n", "e", "=", "2"));
    }
}
