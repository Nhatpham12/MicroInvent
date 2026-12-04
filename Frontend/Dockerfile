# Image "web" cho deploy demo (Backend/docker-compose.prod.yml): build FE rồi phục vụ bằng Caddy (HTTPS tự động).
# Caddyfile được mount từ Backend/deploy/Caddyfile. Thử riêng: docker build -t microinvent/web Frontend
FROM node:22-alpine AS build
WORKDIR /app
COPY package.json package-lock.json ./
RUN npm ci --no-audit --no-fund
COPY . .
RUN npm run build

FROM caddy:2-alpine
COPY --from=build /app/dist /srv
