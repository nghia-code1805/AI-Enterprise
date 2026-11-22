# Base M1 · Nền build và rào chắn chất lượng — Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Mọi quy ước code bắt buộc của MEP (null, định dạng, tiền/số lượng, `Clock`, profile api/worker, tenant, cô lập module Maven) được `mvnw verify` kiểm tra tự động; test tách unit/IT; có báo cáo coverage.

**Architecture:** Kiểm tra tĩnh gắn vào pom cha (Spotless, Error Prone + NullAway, enforcer) nên áp cho cả ba module Maven. Quy tắc kiến trúc viết bằng ArchUnit thuần trong test của `mep-core` (dùng ArchUnit có sẵn qua Spring Modulith, không thêm test engine). Test cần Docker đặt tên `*IT`, chạy bằng failsafe.

**Tech Stack:** Maven 3.9 (wrapper), JDK 21, Spring Boot 4.1.3, Spring Modulith 2.1.3, Spotless + palantir-java-format, Error Prone + NullAway + JSpecify, ArchUnit 1.4.2, JaCoCo, GitHub Actions, Dependabot.

**Spec:** [docs/superpowers/specs/2026-11-22-base-be-fe-design.md](../specs/2026-11-22-base-be-fe-design.md) — mốc M1 và dòng ADR "Rào chắn chất lượng".

## Global Constraints

- Build bằng JDK 21: `$env:JAVA_HOME = 'C:\Program Files\Java\jdk-21.0.12.1'; $env:Path = "$env:JAVA_HOME\bin;$env:Path"`. Lệnh chạy bằng PowerShell ở thư mục gốc repo.
- Spring Boot 4.1.3 và Spring Modulith 2.1.3 đã là bản 4.1.x / 2.1.x mới nhất (tra Maven Central ngày 2026-11-22): giữ nguyên, không nâng nhánh.
- Phiên bản cố định: `spotless-maven-plugin` 3.12.0, `palantir-java-format` 2.103.0, `error_prone_core` 2.53.0, `nullaway` 0.14.4, `jacoco-maven-plugin` 0.8.16. `org.jspecify:jspecify` do Boot quản lý (1.0.1), khai báo không ghi phiên bản. ArchUnit dùng bản 1.4.2 đi kèm `spring-modulith-core`, không khai báo phiên bản riêng.
- Comment, Javadoc, thông điệp lỗi của quy tắc (`because(...)`, `<message>`) bằng tiếng Việt; tên lớp, phương thức, test bằng tiếng Anh.
- Không sửa migration Flyway.
- Bước "Commit" chỉ làm khi người dùng đã cho phép commit; chưa cho phép thì bỏ qua bước đó.
- ADR đánh số tiếp theo thứ tự viết: ADR của mốc này là **0009**. Số ADR trong bảng của design chỉ là nhãn.

## Review Focus

1. Lambda trả `double` để đưa vào thư viện (gauge Micrometer ở M6) không bị quy tắc cấm số thực chặn, vì method sinh ra từ lambda là synthetic → test `floatingPointRuleIgnoresSyntheticLambdaMethods` (Task 5).
2. `@Profile("!worker")` không được tính là chạy ở api; `@Profile({"api","dev"})` và annotation gộp có `@Profile("api")` được tính → các test `controllerWith…` (Task 5).
3. `-DskipITs` vẫn chạy `ModularityTests` và `ArchitectureRulesTest`; `-DskipUTs` vẫn chạy `SchemaMigrationIT` → Task 2, Step 4.
4. Trên Windows (`core.autocrlf=true`), Spotless không báo sai vì xuống dòng: `.gitattributes` đã đặt `* text=auto eol=lf` và Spotless đọc theo gitattributes → Task 3, Step 3 chạy `spotless:check` trên máy Windows.
5. Biên dịch test không bị NullAway chặn (field `@Autowired`, mock), nhưng Error Prone vẫn chạy trên test → Task 4, Step 6.

---

### Task 1: Theo dõi tiến độ base và ADR 0009

**Files:**
- Create: `docs/phases/base/README.md`
- Create: `docs/adr/0009-rao-chan-chat-luong-tu-dong.md`
- Modify: `docs/README.md` (bảng ADR, mục giai đoạn)
- Modify: `.claude/hooks/session-context.mjs:42-45`
- Modify: `CLAUDE.md:11`, `.claude/commands/phase-status.md`, `.claude/skills/mep-phase/SKILL.md`, `.claude/rules/docs.md` (chỗ nhắc `docs/phases/gdN`)

**Interfaces:**
- Produces: thư mục giai đoạn `docs/phases/base/` với mục "Việc chính" gồm 8 dòng `- [ ] M1 · …` … `- [ ] M8 · …`; Task 7 và các mốc sau đánh dấu ở đây.

- [ ] **Step 1: Viết `docs/phases/base/README.md`** theo đúng khung của `docs/phases/gd0/README.md` (hook đọc các tiêu đề `## Việc chính`, `## Cổng kiểm tra` và dòng `**Trạng thái:**`):
  - Tiêu đề `# Base · Nền tảng kỹ thuật BE + FE (trước GĐ 0)`; trạng thái `Đang làm — M1`; dòng **Đặc tả** trỏ design doc.
  - Việc chính: 8 dòng, tên mốc chép đúng design (M1 Nền build và chất lượng … M8 Tài liệu và đồng bộ).
  - Cổng kiểm tra: `- [ ] Cố ý vi phạm từng loại quy tắc → CI đỏ đúng chỗ` và `- [ ] k6: p95 < 300 ms, lỗi < 0,1% với 500 người dùng hỏi /api/updates mỗi 15 giây`.
  - Bảng Nhật ký, dòng đầu `2026-11-22 | Duyệt kế hoạch base (design doc) | Keycloak, PrimeNG, NgRx SignalStore`.

- [ ] **Step 2: Sửa hook** `session-context.mjs` để nhận cả thư mục `base` và xếp nó trước `gd0`: lọc `d === 'base' || /^gd\d+$/.test(d)`, sắp xếp theo khóa `d === 'base' ? -1 : Number(d.slice(2))`.

- [ ] **Step 3: Chạy hook**

Run: `'{}' | node .claude/hooks/session-context.mjs`
Expected: JSON có `Giai đoạn đang làm: Base · Nền tảng kỹ thuật BE + FE (trước GĐ 0) — việc chính 0/8, cổng kiểm tra 0/2`.

- [ ] **Step 4: Viết ADR 0009** từ `docs/adr/0000-template.md`, tên "Rào chắn chất lượng tự động trong build":
  - Bối cảnh: hook `.claude` chỉ báo lúc sửa file, CI chưa chặn được gì ngoài ranh giới module và migration.
  - Quyết định: Spotless (palantir); Error Prone + NullAway với `AnnotatedPackages=vn.mep`, `@NullMarked` ở mọi package; ArchUnit (`MepArchitectureRules`); enforcer cấm Spring trong `mep-contracts` và cấm `mep-core` trong `mep-integration`; test Testcontainers tên `*IT` chạy bằng failsafe; JaCoCo chỉ báo cáo, chưa đặt ngưỡng ở M1.
  - Hệ quả: build chậm hơn; IDE không chạy Error Prone nên lỗi null chỉ hiện khi build Maven; toàn bộ code đổi định dạng một lần; hook vẫn giữ để báo sớm.
  - Thêm dòng ADR 0009 vào bảng ADR trong `docs/README.md`; thêm `phases/base` vào mục giai đoạn.

- [ ] **Step 5: Cập nhật chỗ nhắc giai đoạn:** `CLAUDE.md:11` thành "`docs/phases/base/README.md` (nền tảng kỹ thuật, làm trước GĐ 0) và `docs/phases/gd0..gd5/README.md`"; `phase-status.md` đổi `argument-hint` thành `"[base|gdN]  (trống = mọi giai đoạn)"`; `mep-phase/SKILL.md` và `rules/docs.md` ghi `docs/phases/<base|gdN>/README.md`.

- [ ] **Step 6: Kiểm tra liên kết tài liệu**

Run: `node C:\Users\ADMIN\AppData\Local\Temp\claude\a6a442c9dd260ccc\603f7831-44ec-4f17-b464-2831a7e33483\scratchpad\check-docs.mjs C:\Users\ADMIN\Documents\java\claude\Enterprise`
Expected: dòng `… 0 liên kết hỏng`. Script không còn thì mở từng liên kết mới thêm và kiểm tra bằng tay.

- [ ] **Step 7: Commit** — `docs: theo dõi tiến độ base, ADR 0009 rào chắn chất lượng`

---

### Task 2: Tách unit / IT và báo cáo coverage

**Files:**
- Modify: `pom.xml` (properties, plugin surefire, jacoco)
- Modify: `mep-core/pom.xml` (plugin failsafe)
- Rename: `mep-core/src/test/java/vn/mep/SchemaMigrationTests.java` → `SchemaMigrationIT.java` (đổi cả tên lớp)
- Modify: các chỗ nhắc `SchemaMigrationTests`: `CLAUDE.md`, `.claude/commands/verify.md`, `.claude/agents/mep-test-engineer.md`, `.claude/skills/mep-feature/SKILL.md`, `.claude/skills/mep-migration/SKILL.md`, `.claude/rules/testing.md`

**Interfaces:**
- Produces: property `skipUTs` (mặc định `false`) bỏ qua surefire; `skipITs` (sẵn có của failsafe) bỏ qua IT. Quy ước tên: test cần Docker/Testcontainers là `*IT`; unit, module, kiến trúc là `*Test` / `*Tests`. Task 6 (CI) dùng hai cờ này.

- [ ] **Step 1: Đổi tên `SchemaMigrationTests` → `SchemaMigrationIT`** rồi chạy

Run: `.\mvnw.cmd -B -pl mep-core -am verify`
Expected: BUILD SUCCESS nhưng log **không có** `SchemaMigrationIT` — IT đang bị bỏ qua âm thầm, đây là lỗi cần sửa.

- [ ] **Step 2: Cấu hình pom cha**: property `skipUTs=false`, `jacoco.version=0.8.16`; trong `<build><plugins>`: surefire với `<skipTests>${skipUTs}</skipTests>`; jacoco với 4 execution `prepare-agent`, `prepare-agent-integration`, `report` và `report-integration` (hai report gắn phase `verify`). Trong `mep-core/pom.xml` khai báo `maven-failsafe-plugin` không cấu hình (Boot parent đã có execution `integration-test` + `verify` và `classesDirectory`); nếu `.\mvnw.cmd -pl mep-core help:effective-pom` cho thấy thiếu execution thì thêm hai goal đó.

- [ ] **Step 3: Chạy toàn bộ**

Run: `.\mvnw.cmd -B verify` (Docker đang chạy)
Expected: BUILD SUCCESS; surefire chạy `ModularityTests` (4 test) và `IntegrationGatewayApplicationTests` (1); failsafe in `Running vn.mep.SchemaMigrationIT` với `Tests run: 2, Failures: 0`; có `mep-core/target/site/jacoco/index.html` và `mep-core/target/site/jacoco-it/index.html`.

- [ ] **Step 4: Kiểm tra hai cờ bỏ qua**

Run: `.\mvnw.cmd -B verify -DskipITs` → có `ModularityTests`, không có `SchemaMigrationIT`.
Run: `.\mvnw.cmd -B verify -DskipUTs` → có `SchemaMigrationIT`, không có `ModularityTests`.

- [ ] **Step 5: Cập nhật tài liệu**: đổi mọi chỗ nhắc `SchemaMigrationTests` thành `SchemaMigrationIT`. Thêm vào bảng Lệnh của `CLAUDE.md`: "Unit + kiểm tra tĩnh, không cần Docker: `.\mvnw.cmd -B verify -DskipITs`" và "Chỉ test tích hợp: `.\mvnw.cmd -B verify -DskipUTs`". Thêm vào `rules/testing.md`: test Testcontainers đặt tên `*IT` (failsafe), còn lại `*Test`/`*Tests` (surefire); báo cáo coverage ở `target/site/jacoco` và `jacoco-it`.

- [ ] **Step 6: Commit** — `build: tách unit/IT (surefire/failsafe), báo cáo JaCoCo`

---

### Task 3: Định dạng code bằng Spotless

**Files:**
- Modify: `pom.xml` (plugin Spotless trong `<build><plugins>`)
- Modify: toàn bộ file `.java` hiện có (chỉ đổi định dạng)
- Modify: `CLAUDE.md` (bảng Lệnh)

**Interfaces:**
- Produces: `.\mvnw.cmd spotless:apply` định dạng code; `spotless:check` chạy ở phase `verify` (mặc định của goal) và làm hỏng build khi sai định dạng.

- [ ] **Step 1: Thêm plugin** `com.diffplug.spotless:spotless-maven-plugin:3.12.0` với `<java>`: `<palantirJavaFormat><version>2.103.0</version></palantirJavaFormat>` và `<removeUnusedImports/>`; một execution goal `check`. Không định dạng Javadoc (mặc định của palantir), để nguyên Javadoc tiếng Việt.

- [ ] **Step 2: Chạy check trên code hiện tại**

Run: `.\mvnw.cmd -B spotless:check`
Expected: FAIL, liệt kê các file chưa theo định dạng palantir.

- [ ] **Step 3: Định dạng rồi kiểm lại**

Run: `.\mvnw.cmd -B spotless:apply; .\mvnw.cmd -B spotless:check`
Expected: lần check thứ hai BUILD SUCCESS, chạy trên Windows không báo lỗi xuống dòng.

- [ ] **Step 4: Build lại**

Run: `.\mvnw.cmd -B verify -DskipITs`
Expected: BUILD SUCCESS (định dạng không đổi hành vi).

- [ ] **Step 5: Thêm vào bảng Lệnh của `CLAUDE.md`**: "Định dạng code trước khi commit: `.\mvnw.cmd spotless:apply` (CI chạy `spotless:check`)".

- [ ] **Step 6: Commit** — `build: định dạng code bằng Spotless (palantir-java-format)`

---

### Task 4: An toàn null: Error Prone + NullAway + JSpecify

**Files:**
- Create: `.mvn/jvm.config`
- Modify: `pom.xml` (properties `error-prone.version`, `nullaway.version`; cấu hình `maven-compiler-plugin` trong `<pluginManagement>`)
- Modify: `mep-core/pom.xml`, `mep-integration/pom.xml`, `mep-contracts/pom.xml` (dependency `org.jspecify:jspecify`, không ghi phiên bản)
- Modify: mọi `package-info.java` trong ba module (thêm `@NullMarked`)
- Create: `mep-core/src/main/java/vn/mep/package-info.java`, `mep-integration/src/main/java/vn/mep/integration/package-info.java`
- Modify: `.claude/rules/java-backend.md`

**Interfaces:**
- Produces: code main của `vn.mep..` mặc định không null; giá trị có thể null đánh dấu `@org.jspecify.annotations.Nullable`. NullAway tắt trên code test, Error Prone vẫn bật.
- Lưu ý cho các mốc sau: khai báo `annotationProcessorPaths` làm javac **không tự tìm** annotation processor trên classpath. MapStruct, Hibernate hay processor khác (M4, M5) phải thêm vào danh sách này.

- [ ] **Step 1: Tạo file thử** `mep-core/src/main/java/vn/mep/platform/internal/NullProbe.java`: lớp package-private có `String name() { return null; }`.

Run: `.\mvnw.cmd -B -q -pl mep-core -am compile`
Expected: BUILD SUCCESS — hiện chưa có gì chặn trả `null` từ method không-null.

- [ ] **Step 2: Tạo `.mvn/jvm.config`**, mỗi dòng một cờ (javac chạy trong JVM của Maven nên cần mở các gói này cho Error Prone):

```text
--add-exports jdk.compiler/com.sun.tools.javac.api=ALL-UNNAMED
--add-exports jdk.compiler/com.sun.tools.javac.file=ALL-UNNAMED
--add-exports jdk.compiler/com.sun.tools.javac.main=ALL-UNNAMED
--add-exports jdk.compiler/com.sun.tools.javac.model=ALL-UNNAMED
--add-exports jdk.compiler/com.sun.tools.javac.parser=ALL-UNNAMED
--add-exports jdk.compiler/com.sun.tools.javac.processing=ALL-UNNAMED
--add-exports jdk.compiler/com.sun.tools.javac.tree=ALL-UNNAMED
--add-exports jdk.compiler/com.sun.tools.javac.util=ALL-UNNAMED
--add-opens jdk.compiler/com.sun.tools.javac.code=ALL-UNNAMED
--add-opens jdk.compiler/com.sun.tools.javac.comp=ALL-UNNAMED
```

- [ ] **Step 3: Cấu hình compiler trong pom cha** (`<pluginManagement>`, giữ `parameters=true` của Boot). Cấu hình chung:

```xml
<compilerArgs>
  <arg>-XDcompilePolicy=simple</arg>
  <arg>--should-stop=ifError=FLOW</arg>
  <arg>-Xplugin:ErrorProne -XepDisableWarningsInGeneratedCode -Xep:NullAway:ERROR -XepOpt:NullAway:AnnotatedPackages=vn.mep</arg>
</compilerArgs>
<annotationProcessorPaths>
  <path><groupId>com.google.errorprone</groupId><artifactId>error_prone_core</artifactId><version>${error-prone.version}</version></path>
  <path><groupId>com.uber.nullaway</groupId><artifactId>nullaway</artifactId><version>${nullaway.version}</version></path>
</annotationProcessorPaths>
```

Execution `default-testCompile` ghi đè `<compilerArgs combine.self="override">` với cùng hai cờ đầu và `-Xplugin:ErrorProne -XepDisableWarningsInGeneratedCode -Xep:NullAway:OFF`.

- [ ] **Step 4: Biên dịch lại file thử**

Run: `.\mvnw.cmd -B -q -pl mep-core -am compile`
Expected: FAIL với `[NullAway] returning @Nullable expression from method with @NonNull return type` tại `NullProbe.java`.

- [ ] **Step 5: Xóa `NullProbe.java`; thêm `@NullMarked`**: thêm dependency jspecify vào ba pom module. Thêm `@NullMarked` (`org.jspecify.annotations.NullMarked`) vào mọi `package-info.java`, đặt cạnh annotation có sẵn, ví dụ `@ApplicationModule(displayName = "Bán hàng") @NullMarked package vn.mep.sales;`. Tạo package-info cho `vn.mep` và `vn.mep.integration`, mỗi file có một câu Javadoc tiếng Việt.

- [ ] **Step 6: Build**

Run: `.\mvnw.cmd -B verify -DskipITs`
Expected: BUILD SUCCESS. Test có field `@Autowired` (như `SchemaMigrationIT.jdbc`) vẫn biên dịch được; `ModularityTests` vẫn qua.

- [ ] **Step 7: Thêm mục "Null" vào `rules/java-backend.md`**:
  - Mọi package có `@NullMarked`; NullAway chặn lúc build.
  - Giá trị có thể null phải ghi `@Nullable` của JSpecify.
  - Package mới phải có `package-info.java` gắn `@NullMarked`; `ArchitectureRulesTest` kiểm tra.
  - Thêm annotation processor mới vào `annotationProcessorPaths` ở pom cha.

- [ ] **Step 8: Commit** — `build: Error Prone + NullAway, @NullMarked cho mọi package`

---

### Task 5: Quy tắc kiến trúc bằng ArchUnit

**Files:**
- Create: `mep-core/src/test/java/vn/mep/MepArchitectureRules.java`
- Create: `mep-core/src/test/java/vn/mep/ArchitectureRulesTest.java`
- Create: `mep-core/src/test/java/archfixtures/ArchFixtures.java` (các lớp mẫu vi phạm/hợp lệ, viết dạng nested static class)
- Create: `mep-core/src/test/java/archfixtures/marked/package-info.java` (`@NullMarked`), `archfixtures/marked/MarkedClass.java`, `archfixtures/unmarked/UnmarkedClass.java`
- Modify: `.claude/hooks/check-conventions.mjs` (comment đầu file), `.claude/rules/java-backend.md`

Fixture đặt ngoài `vn.mep` để `@SpringBootTest` không quét thành bean.

**Interfaces:**
- Consumes: `@NullMarked` ở mọi package main (Task 4).
- Produces: `final class MepArchitectureRules` gồm các hằng `public static final ArchRule` sau, cộng `public static final List<ArchRule> ALL` chứa cả 10 hằng. Mỗi quy tắc có `.because("…")` tiếng Việt dẫn mục/ADR và `.allowEmptyShould(true)`: hiện chưa có controller hay job nào, mà ArchUnit 1.x mặc định báo lỗi khi quy tắc không kiểm được lớp nào. Các mốc sau thêm quy tắc mới vào lớp này.

| Hằng | Chặn |
|---|---|
| `NO_FLOATING_POINT` | field kiểu `double/float/Double/Float`; method/constructor **không synthetic** có tham số hoặc kiểu trả về đó; gọi `BigDecimal.doubleValue()`/`floatValue()` |
| `NO_BIGDECIMAL_FROM_DOUBLE` | `new BigDecimal(double)`, `BigDecimal.valueOf(double)` |
| `NO_DIVIDE_WITHOUT_SCALE` | `BigDecimal.divide` với tham số `(BigDecimal)`, `(BigDecimal, RoundingMode)`, `(BigDecimal, int)`, `(BigDecimal, MathContext)`; chỉ cho phép `(BigDecimal, int, RoundingMode)` |
| `NO_SYSTEM_CLOCK` | gọi `now(...)` của `LocalDate, LocalDateTime, LocalTime, Instant, ZonedDateTime, OffsetDateTime, OffsetTime, Year, YearMonth, MonthDay` mà không có tham số `java.time.Clock` |
| `CONTROLLERS_ONLY_IN_API_PROFILE` | lớp meta-annotated `@Controller` mà `AnnotatedElementUtils.findMergedAnnotation(cls, Profile.class)` không có phần tử đúng bằng `"api"` |
| `SCHEDULED_ONLY_IN_WORKER_PROFILE` | lớp có method meta-annotated `@Scheduled` mà profile gộp không có phần tử `"worker"` |
| `CONTROLLERS_DO_NOT_USE_REPOSITORIES` | lớp meta-annotated `@Controller` phụ thuộc kiểu gán được cho `org.springframework.data.repository.Repository` |
| `NO_FIELD_INJECTION` | field gắn `@Autowired` |
| `TENANT_NOT_FROM_REQUEST` | tham số gắn `@RequestParam/@PathVariable/@RequestHeader/@CookieValue` có thuộc tính `value` hoặc `name` chứa "tenant" (không phân biệt hoa thường) |
| `EVERY_PACKAGE_NULL_MARKED` | lớp nằm trong package mà `package-info` không gắn `@NullMarked` |

- [ ] **Step 1: Viết fixture và test.** Mỗi lớp trong `ArchFixtures` vi phạm đúng một quy tắc hoặc là bản hợp lệ tương ứng:
  - `MoneyWithDouble`, `MoneyWithBigDecimal`, `LambdaReturningDouble` (field `ToDoubleFunction<List<String>> size = list -> list.size();`)
  - `BigDecimalFromDouble` (`new BigDecimal(0.1)`), `BigDecimalFromString`
  - `DivideWithoutScale`, `DivideWithScale` (`a.divide(b, 0, RoundingMode.HALF_UP)`)
  - `SystemClockUser` (`LocalDate.now()`), `InjectedClockUser` (`LocalDate.now(clock)`)
  - `ControllerWithoutProfile`, `ControllerNotInWorker` (`@Profile("!worker")`), `ControllerInApiAndDev` (`@Profile({"api","dev"})`), annotation `@ApiController` (meta `@RestController @Profile("api")`) cùng `ComposedApiController`
  - `JobWithoutProfile`, `JobInWorker`
  - `ControllerUsingRepository` (`@RestController @Profile("api")`, constructor nhận `FixtureRepository extends Repository<Object, UUID>`)
  - `FieldInjected`, `ConstructorInjected`
  - `TenantFromRequestParam` (`@RequestParam("tenantId")`), `TenantFromHeader` (`@RequestHeader(name = "X-Tenant-Id")`)

```java
class ArchitectureRulesTest {

    private static final JavaClasses PRODUCTION = new ClassFileImporter()
            .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
            .importPackages("vn.mep");

    @TestFactory
    Stream<DynamicTest> productionCodeFollowsEveryRule() {
        return MepArchitectureRules.ALL.stream()
                .map(rule -> DynamicTest.dynamicTest(rule.getDescription(), () -> rule.check(PRODUCTION)));
    }

    @Test void floatingPointFieldIsRejected() { assertThat(violates(NO_FLOATING_POINT, MoneyWithDouble.class)).isTrue(); }
    @Test void bigDecimalFieldIsAccepted() { assertThat(violates(NO_FLOATING_POINT, MoneyWithBigDecimal.class)).isFalse(); }
    @Test void floatingPointRuleIgnoresSyntheticLambdaMethods() { assertThat(violates(NO_FLOATING_POINT, LambdaReturningDouble.class)).isFalse(); }
    @Test void bigDecimalFromDoubleIsRejected() { assertThat(violates(NO_BIGDECIMAL_FROM_DOUBLE, BigDecimalFromDouble.class)).isTrue(); }
    @Test void bigDecimalFromStringIsAccepted() { assertThat(violates(NO_BIGDECIMAL_FROM_DOUBLE, BigDecimalFromString.class)).isFalse(); }
    @Test void divideWithoutScaleIsRejected() { assertThat(violates(NO_DIVIDE_WITHOUT_SCALE, DivideWithoutScale.class)).isTrue(); }
    @Test void divideWithScaleAndRoundingIsAccepted() { assertThat(violates(NO_DIVIDE_WITHOUT_SCALE, DivideWithScale.class)).isFalse(); }
    @Test void systemClockIsRejected() { assertThat(violates(NO_SYSTEM_CLOCK, SystemClockUser.class)).isTrue(); }
    @Test void injectedClockIsAccepted() { assertThat(violates(NO_SYSTEM_CLOCK, InjectedClockUser.class)).isFalse(); }
    @Test void controllerWithoutProfileIsRejected() { assertThat(violates(CONTROLLERS_ONLY_IN_API_PROFILE, ControllerWithoutProfile.class)).isTrue(); }
    @Test void controllerWithNegatedWorkerProfileIsRejected() { assertThat(violates(CONTROLLERS_ONLY_IN_API_PROFILE, ControllerNotInWorker.class)).isTrue(); }
    @Test void controllerWithApiAmongProfilesIsAccepted() { assertThat(violates(CONTROLLERS_ONLY_IN_API_PROFILE, ControllerInApiAndDev.class)).isFalse(); }
    @Test void controllerWithComposedApiAnnotationIsAccepted() { assertThat(violates(CONTROLLERS_ONLY_IN_API_PROFILE, ComposedApiController.class)).isFalse(); }
    @Test void scheduledJobWithoutWorkerProfileIsRejected() { assertThat(violates(SCHEDULED_ONLY_IN_WORKER_PROFILE, JobWithoutProfile.class)).isTrue(); }
    @Test void scheduledJobInWorkerProfileIsAccepted() { assertThat(violates(SCHEDULED_ONLY_IN_WORKER_PROFILE, JobInWorker.class)).isFalse(); }
    @Test void controllerUsingRepositoryIsRejected() { assertThat(violates(CONTROLLERS_DO_NOT_USE_REPOSITORIES, ControllerUsingRepository.class)).isTrue(); }
    @Test void fieldInjectionIsRejected() { assertThat(violates(NO_FIELD_INJECTION, FieldInjected.class)).isTrue(); }
    @Test void constructorInjectionIsAccepted() { assertThat(violates(NO_FIELD_INJECTION, ConstructorInjected.class)).isFalse(); }
    @Test void tenantRequestParamIsRejected() { assertThat(violates(TENANT_NOT_FROM_REQUEST, TenantFromRequestParam.class)).isTrue(); }
    @Test void tenantRequestHeaderIsRejected() { assertThat(violates(TENANT_NOT_FROM_REQUEST, TenantFromHeader.class)).isTrue(); }
    @Test void classInUnmarkedPackageIsRejected() { assertThat(violates(EVERY_PACKAGE_NULL_MARKED, UnmarkedClass.class)).isTrue(); }
    @Test void classInNullMarkedPackageIsAccepted() { assertThat(violates(EVERY_PACKAGE_NULL_MARKED, MarkedClass.class)).isFalse(); }

    private static boolean violates(ArchRule rule, Class<?>... classes) {
        return rule.evaluate(new ClassFileImporter().importClasses(classes)).hasViolation();
    }
}
```

Javadoc của lớp test (tiếng Việt) nói rõ: mỗi quy tắc có một mẫu vi phạm và một mẫu hợp lệ, nên quy tắc viết sai sẽ lộ ra ở đây.

- [ ] **Step 2: Chạy test để thấy lỗi**

Run: `.\mvnw.cmd -B -pl mep-core -am test "-Dtest=ArchitectureRulesTest" "-Dsurefire.failIfNoSpecifiedTests=false"`
Expected: FAIL biên dịch, `cannot find symbol: class MepArchitectureRules`.

- [ ] **Step 3: Cài đặt `MepArchitectureRules`** theo bảng ở Interfaces:
  - Quy tắc nhiều vế (`NO_FLOATING_POINT`) ghép bằng `CompositeArchRule`.
  - `NO_SYSTEM_CLOCK` dùng `callMethodWhere(...)` với predicate trên chủ sở hữu, tên `now` và danh sách kiểu tham số.
  - Hai quy tắc profile dùng một `ArchCondition<JavaClass>` chung, nhận tên profile, đọc `findMergedAnnotation(javaClass.reflect(), Profile.class)`.
  - `TENANT_NOT_FROM_REQUEST` duyệt `JavaCodeUnit.getParameters()`, đọc annotation qua `JavaAnnotation.get("value")` / `get("name")`.
  - `EVERY_PACKAGE_NULL_MARKED` dùng `javaClass.getPackage().isAnnotatedWith(NullMarked.class)`.

- [ ] **Step 4: Chạy lại**

Run: lệnh ở Step 2
Expected: PASS — 22 test fixture và 10 dynamic test trên code thật.

- [ ] **Step 5: Thử phá trên code thật**: tạo `mep-core/src/main/java/vn/mep/platform/internal/ArchProbe.java` có field `java.math.BigDecimal rate = new java.math.BigDecimal(0.5);`.

Run: lệnh ở Step 2
Expected: FAIL ở dynamic test của `NO_BIGDECIMAL_FROM_DOUBLE`, thông điệp có câu `because` tiếng Việt. Xóa `ArchProbe.java`, chạy lại thấy PASS.

- [ ] **Step 6: Cập nhật tài liệu**:
  - Comment đầu `check-conventions.mjs`: nguồn sự thật gồm cả `ArchitectureRulesTest`; hook chỉ để báo sớm.
  - `rules/java-backend.md`: các quy tắc trên do `ArchitectureRulesTest` chặn; muốn thêm quy tắc thì thêm hằng vào `MepArchitectureRules`, kèm một mẫu vi phạm và một mẫu hợp lệ.

- [ ] **Step 7: Commit** — `test: quy tắc kiến trúc ArchUnit cho tiền, Clock, profile, tenant, null`

---

### Task 6: Cô lập module Maven, CI hai job, Dependabot

**Files:**
- Modify: `mep-contracts/pom.xml`, `mep-integration/pom.xml` (enforcer `bannedDependencies`)
- Modify: `.github/workflows/ci.yml`
- Create: `.github/dependabot.yml`

**Interfaces:**
- Consumes: cờ `skipUTs` / `skipITs` (Task 2).

- [ ] **Step 1: Chứng minh chưa có chặn**: tạm thêm dependency `org.springframework:spring-core` (không ghi phiên bản) vào `mep-contracts/pom.xml`.

Run: `.\mvnw.cmd -B -q -pl mep-contracts validate`
Expected: BUILD SUCCESS.

- [ ] **Step 2: Thêm execution enforcer**:
  - `mep-contracts`: execution `contracts-java-thuan`, rule `bannedDependencies` cấm `org.springframework:*` và `org.springframework.boot:*`, message "mep-contracts là Java thuần, dùng chung lõi ↔ gateway: không phụ thuộc Spring".
  - `mep-integration`: execution `gateway-khong-dung-loi`, cấm `vn.mep:mep-core`, message "integration-gateway chỉ dùng mep-contracts và gọi REST của lõi".

- [ ] **Step 3: Kiểm tra chặn**

Run: lệnh ở Step 1 → FAIL với message của rule. Gỡ dependency tạm, chạy lại → BUILD SUCCESS.
Run: tạm thêm `vn.mep:mep-core` vào `mep-integration/pom.xml`, rồi `.\mvnw.cmd -B verify -DskipTests` → FAIL ở enforcer của mep-integration. Gỡ ra, chạy lại → BUILD SUCCESS.

- [ ] **Step 4: Viết lại `ci.yml` thành hai job** (giữ `permissions: contents: read`, thêm `concurrency` để hủy lần chạy cũ của cùng nhánh/PR):
  - `static-and-unit`: checkout@v5, setup-java@v5 (temurin 21, cache maven), `sh ./mvnw -B -ntp verify -DskipITs`. Tải lên `mep-core/target/spring-modulith-docs` và `**/target/site/jacoco` (`if: always()`).
  - `integration` (`needs: static-and-unit`): cùng phần chuẩn bị, `sh ./mvnw -B -ntp verify -DskipUTs`. Tải lên `**/target/site/jacoco-it` và `**/target/failsafe-reports` (`if: always()`).

- [ ] **Step 5: Viết `.github/dependabot.yml`** (`version: 2`, lịch hằng tuần):
  - `maven` ở `/`, gom nhóm `spring` (`org.springframework*`), `static-analysis` (`com.google.errorprone*`, `com.uber.nullaway*`, `com.diffplug.spotless*`, `com.palantir.javaformat*`) và `testing` (`org.testcontainers*`, `org.jacoco*`). Bỏ qua bản minor/major của `org.springframework.boot:*` và `org.springframework.modulith:*`, vì CLAUDE.md giữ nhánh 4.1 và nâng nhánh có kế hoạch mỗi năm.
  - `github-actions` ở `/`.
  - Comment ghi: `npm` thêm ở M7, `docker` thêm ở M6 (khi có `mep-web` và `Dockerfile`).

- [ ] **Step 6: Soát cú pháp workflow**

Run: `docker run --rm -v "${PWD}:/repo" -w /repo rhysd/actionlint:1.7.7`
Expected: không in lỗi, exit code 0.

- [ ] **Step 7: Commit** — `ci: tách job unit/IT, enforcer cô lập module, Dependabot`

---

### Task 7: Qua cổng M1 và ghi tiến độ

**Files:**
- Modify: `docs/phases/base/README.md`, `.claude/CLAUDE.md` (bảng Lịch sử thay đổi), `.claude/README.md` (nếu có liệt kê hook/lệnh vừa đổi)

- [ ] **Step 1: Build sạch toàn bộ**

Run: `.\mvnw.cmd -B clean verify` (Docker đang chạy)
Expected: BUILD SUCCESS. Ghi lại số test của surefire và failsafe; báo rõ test bị bỏ qua nếu có.

- [ ] **Step 2: Cổng "phá từng rào chắn"**: làm lần lượt từng thay đổi tạm, chạy `.\mvnw.cmd -B verify -DskipITs`, xác nhận đỏ đúng chỗ, rồi hoàn tác:

| Thay đổi tạm | Phải đỏ ở |
|---|---|
| Thêm 3 dấu cách thừa đầu một dòng trong `MepApplication.java` | `spotless:check` |
| `NullProbe` như Task 4, Step 1 | biên dịch (NullAway) |
| Field `double rate;` trong `vn.mep.platform.internal` | `ArchitectureRulesTest` (`NO_FLOATING_POINT`) |
| `@RestController` không `@Profile` trong `vn.mep.platform.internal` | `ArchitectureRulesTest` (`CONTROLLERS_ONLY_IN_API_PROFILE`) |
| `vn.mep.masterdata.internal` import `vn.mep.sales.SalesApi` | `ModularityTests` |
| Dependency `spring-core` trong `mep-contracts` | enforcer |

Sau khi hoàn tác hết, chạy lại → BUILD SUCCESS.

- [ ] **Step 3: Ghi tiến độ**:
  - `docs/phases/base/README.md`: đánh dấu `- [x] M1 · …`, trạng thái `Đang làm — M2`; thêm dòng nhật ký (ngày, số test, các rào chắn đã thử phá).
  - `.claude/CLAUDE.md`: thêm dòng vào bảng Lịch sử thay đổi (hook `session-context` nhận giai đoạn base; `check-conventions` không còn là nguồn sự thật duy nhất).

- [ ] **Step 4: Commit** — `docs: hoàn thành base M1`
