# Build 1 module bất kỳ: docker build --build-arg MODULE=services/catalog-service -t microinvent/catalog-service .
FROM maven:3.9-eclipse-temurin-21 AS build
ARG MODULE
WORKDIR /src
COPY . .
RUN --mount=type=cache,target=/root/.m2 mvn -B -q -pl ${MODULE} -am package -DskipTests

FROM eclipse-temurin:21-jre
ARG MODULE
# Gói hệ thống thêm cho riêng service cần (vd report-service cần mysql-client để chạy mysqldump backup)
ARG APT_PACKAGES=""
RUN if [ -n "$APT_PACKAGES" ]; then \
      apt-get update && apt-get install -y --no-install-recommends $APT_PACKAGES && rm -rf /var/lib/apt/lists/*; \
    fi
WORKDIR /app
COPY --from=build /src/${MODULE}/target/*.jar app.jar
EXPOSE 8080
# Giờ hệ thống của app là giờ Việt Nam (như máy dev và MySQL): image mặc định UTC → giờ client gửi lên
# (hạn giữ hàng, ngày thanh toán…) bị hiểu là UTC, lưu lệch 7 tiếng; ngày trả về cũng lệch 7 tiếng.
ENV TZ=Asia/Ho_Chi_Minh
ENTRYPOINT ["java", "-Duser.timezone=Asia/Ho_Chi_Minh", "-jar", "/app/app.jar"]
