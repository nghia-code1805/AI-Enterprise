# Ảnh chạy mep-integration (integration-gateway), M6, ADR 0019. Cùng cách dựng với mep-core/Dockerfile (xem chú thích ở đó):
#   ./mvnw -B package -DskipTests
#   docker build -f mep-integration/Dockerfile -t mep-integration:dev .
# Hướng dẫn chạy, cổng, biến môi trường: infra/docker/README.md.

ARG TEMURIN_TAG=21.0.13.1_2-jre

FROM eclipse-temurin:${TEMURIN_TAG} AS extract
WORKDIR /build
COPY mep-integration/target/mep-integration-*.jar app.jar
RUN java -Djarmode=tools -jar app.jar extract --layers --launcher --destination extracted

FROM eclipse-temurin:${TEMURIN_TAG}

ENV TZ=Asia/Ho_Chi_Minh \
    JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=75 -XX:+ExitOnOutOfMemoryError"

RUN useradd --system --uid 10001 --user-group --no-create-home --shell /usr/sbin/nologin mep
WORKDIR /app

COPY --from=extract /build/extracted/dependencies/ ./
COPY --from=extract /build/extracted/spring-boot-loader/ ./
COPY --from=extract /build/extracted/snapshot-dependencies/ ./
COPY --from=extract /build/extracted/application/ ./

USER 10001:10001

# 8190 cổng ứng dụng; 8191 cổng quản lý (health, probe, Prometheus, KHÔNG xác thực, không mở ra ngoài mạng nội bộ).
EXPOSE 8190 8191

# Readiness của gateway chỉ là trạng thái tiến trình (không phụ thuộc lõi hay Keycloak), trên cổng quản lý.
HEALTHCHECK --interval=10s --timeout=5s --start-period=60s --retries=6 \
  CMD curl --fail --silent --show-error --max-time 4 "http://127.0.0.1:${MEP_GATEWAY_MANAGEMENT_PORT:-8191}/actuator/health/readiness" > /dev/null || exit 1

ENTRYPOINT ["java", "org.springframework.boot.loader.launch.JarLauncher"]
