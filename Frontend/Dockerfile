# Image "web" cho deploy demo (Backend/docker-compose.prod.yml): build FE rồi phục vụ bằng Caddy (HTTPS tự động).
# Caddyfile được mount từ Backend/deploy/Caddyfile. Thử riêng: docker build -t microinvent/web Frontend
FROM node:22-alpine AS build
WORKDIR /app
COPY package.json package-lock.json ./
RUN npm ci --no-audit --no-fund
COPY . .
# "api" = gọi backend thật; mặc định "mock" vì hiện chỉ 2 màn admin (Nhật ký, Backup) gọi API, màn đăng nhập /
# danh mục còn dùng dữ liệu mẫu. Bật khi màn đăng nhập đã gọi API: docker compose build --build-arg VITE_API_MODE=api web
ARG VITE_API_MODE=mock
ENV VITE_API_MODE=$VITE_API_MODE
RUN npm run build

FROM caddy:2-alpine
COPY --from=build /app/dist /srv
