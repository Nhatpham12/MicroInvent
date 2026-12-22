# Image "web" cho deploy demo (Backend/docker-compose.prod.yml): build FE rồi phục vụ bằng Caddy (HTTPS tự động).
# Caddyfile được mount từ Backend/deploy/Caddyfile. Thử riêng: docker build -t microinvent/web Frontend
FROM node:22-alpine AS build
WORKDIR /app
COPY package.json package-lock.json ./
RUN npm ci --no-audit --no-fund
COPY . .
# Đăng nhập và danh mục luôn gọi API thật qua BFF. "api" (mặc định) = màn Nhật ký / Backup cũng gọi backend thật;
# "mock" = 2 màn này dùng dữ liệu mẫu (vd khi chưa có report-service).
ARG VITE_API_MODE=api
ENV VITE_API_MODE=$VITE_API_MODE
RUN npm run build

FROM caddy:2-alpine
COPY --from=build /app/dist /srv
