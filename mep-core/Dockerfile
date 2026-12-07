# Ảnh chạy mep-core (một ảnh cho cả hai vai trò, chọn bằng SPRING_PROFILES_ACTIVE=api hoặc worker), M6, ADR 0019.
# Dùng JAR đã dựng sẵn (./mvnw -B package -DskipTests), không dựng lại trong Docker; ngữ cảnh dựng là thư mục gốc repo:
#   docker build -f mep-core/Dockerfile -t mep-core:dev .
# Hướng dẫn chạy, cổng, biến môi trường: infra/docker/README.md.

# Ghim phiên bản cụ thể (không dùng 21-jre trôi theo bản vá); đổi bằng --build-arg TEMURIN_TAG=… khi nâng JDK.
ARG TEMURIN_TAG=21.0.13.1_2-jre

# Giai đoạn 1: tách JAR thành các lớp (dependencies, spring-boot-loader, snapshot-dependencies, application) bằng chế độ công
# cụ của Spring Boot, để lớp thư viện (to, ít đổi) được cache và chỉ lớp application dựng lại khi mã đổi.
# Mẫu *.jar không khớp mep-core-*.jar.original; nếu có hơn một JAR khớp thì COPY báo lỗi thay vì chọn bừa.
FROM eclipse-temurin:${TEMURIN_TAG} AS extract
WORKDIR /build
COPY mep-core/target/mep-core-*.jar app.jar
RUN java -Djarmode=tools -jar app.jar extract --layers --launcher --destination extracted

FROM eclipse-temurin:${TEMURIN_TAG}

# Múi giờ nghiệp vụ (cron của job và ngày kế toán theo giờ Việt Nam); thời điểm lưu ở database vẫn là UTC/timestamptz.
ENV TZ=Asia/Ho_Chi_Minh \
    JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=75 -XX:+ExitOnOutOfMemoryError"

# Người dùng không phải root, UID cố định (để quyền volume/bản triển khai Kubernetes khai runAsUser được).
RUN useradd --system --uid 10001 --user-group --no-create-home --shell /usr/sbin/nologin mep
WORKDIR /app

# Thứ tự từ ít đổi tới hay đổi: lớp nào đổi thì các lớp sau dựng lại.
COPY --from=extract /build/extracted/dependencies/ ./
COPY --from=extract /build/extracted/spring-boot-loader/ ./
COPY --from=extract /build/extracted/snapshot-dependencies/ ./
COPY --from=extract /build/extracted/application/ ./

USER 10001:10001

# 8180 api, 8181 worker (cổng ứng dụng); 8182 api, 8183 worker (cổng quản lý: health, probe, Prometheus, KHÔNG xác thực,
# không được mở ra ngoài mạng nội bộ). Mỗi bản chỉ lắng nghe cổng của vai trò đang chạy.
EXPOSE 8180 8181 8182 8183

# Sẵn sàng (readiness) trên cổng quản lý của đúng vai trò: worker khi SPRING_PROFILES_ACTIVE có `worker`, còn lại là api. Cùng tên
# biến với ứng dụng (MEP_API_MANAGEMENT_PORT, MEP_WORKER_MANAGEMENT_PORT). curl có sẵn trong ảnh nền (Ubuntu); không cài thêm gì.
HEALTHCHECK --interval=10s --timeout=5s --start-period=90s --retries=6 \
  CMD case ",${SPRING_PROFILES_ACTIVE}," in *,worker,*) port="${MEP_WORKER_MANAGEMENT_PORT:-8183}";; *) port="${MEP_API_MANAGEMENT_PORT:-8182}";; esac; \
      curl --fail --silent --show-error --max-time 4 "http://127.0.0.1:${port}/actuator/health/readiness" > /dev/null || exit 1

# Dạng exec: java là PID 1 nhận SIGTERM trực tiếp để tắt êm (chờ request/job đang chạy tối đa 30 giây,
# nên stop_grace_period/terminationGracePeriod phải lớn hơn 30 giây).
ENTRYPOINT ["java", "org.springframework.boot.loader.launch.JarLauncher"]
