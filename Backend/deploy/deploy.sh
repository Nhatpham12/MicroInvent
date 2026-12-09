#!/usr/bin/env bash
# Tiện ích deploy demo (T52). Chạy trong thư mục Backend trên VPS Linux có Docker + Compose >= 2.24.
#   ./deploy/deploy.sh init [DOMAIN EMAIL]   tạo .env từ deploy/.env.prod.example, sinh khóa + mật khẩu ngẫu nhiên
#   ./deploy/deploy.sh up       build + chạy toàn bộ (lần đầu ~10–15 phút do build Maven)
#   ./deploy/deploy.sh seed     nạp dữ liệu demo 3 kho (chạy lại an toàn)
#   ./deploy/deploy.sh ps|logs [service]|down|pull
set -euo pipefail
cd "$(dirname "$0")/.."

# Project riêng "microinvent-prod": không đụng container / volume của môi trường dev (project "microinvent")
# khi thử bản prod trên máy dev. Ghi đè bằng biến COMPOSE_PROJECT nếu cần.
COMPOSE=(docker compose -p "${COMPOSE_PROJECT:-microinvent-prod}" -f docker-compose.yml -f docker-compose.prod.yml)

rand() { openssl rand -base64 "$1" | tr -d '\n'; }
# Mật khẩu chữ + số (đạt chính sách mật khẩu, không có ký tự đặc biệt gây lỗi trong .env)
randpw() { printf '%s1a' "$(openssl rand -base64 18 | tr -dc 'A-Za-z0-9' | head -c 16)"; }

set_env() { # set_env KEY VALUE – chỉ điền khi dòng đang trống hoặc còn giá trị mẫu "doi-..."
  local key=$1 value=$2
  if grep -qE "^${key}=(|.*doi-.*)$" .env; then
    local escaped
    escaped=$(printf '%s' "$value" | sed -e 's/[\/&|]/\\&/g')
    sed -i "s|^${key}=.*|${key}=${escaped}|" .env
    echo "  đã sinh ${key}"
  fi
}

case "${1:-}" in
  init)
    if [[ -f .env ]]; then
      echo ".env đã có – chỉ điền các khóa còn trống."
    else
      cp deploy/.env.prod.example .env
    fi
    db_pw=$(randpw)
    set_env MYSQL_ROOT_PASSWORD "$db_pw"
    set_env DB_PASSWORD "$(grep -E '^MYSQL_ROOT_PASSWORD=' .env | cut -d= -f2-)"
    set_env RABBITMQ_PASSWORD "$(randpw)"
    set_env JWT_SECRET "$(rand 48)"
    set_env INTERNAL_API_KEY "$(rand 48)"
    set_env CATALOG_ENCRYPTION_KEY "$(rand 32)"
    set_env BOOTSTRAP_ADMIN_PASSWORD "$(randpw)"
    set_env MAILPIT_UI_AUTH "demo:$(randpw)"
    set_env DEMO_PASSWORD "$(randpw)"
    if [[ -n "${2:-}" ]]; then
      sed -i -e "s|^DOMAIN=.*|DOMAIN=$2|" -e "s|^CORS_ORIGINS=.*|CORS_ORIGINS=https://$2|" \
        -e "s|^MAIL_FROM=.*|MAIL_FROM=no-reply@$2|" -e "s|^BOOTSTRAP_ADMIN_EMAIL=.*|BOOTSTRAP_ADMIN_EMAIL=admin@$2|" .env
      echo "  DOMAIN=$2"
    fi
    if [[ -n "${3:-}" ]]; then
      sed -i "s|^ACME_EMAIL=.*|ACME_EMAIL=$3|" .env
    fi
    echo
    echo "Kiểm lại trong .env: DOMAIN, ACME_EMAIL, CORS_ORIGINS (= https://DOMAIN), MAIL_FROM, BOOTSTRAP_ADMIN_EMAIL."
    echo "Mật khẩu admin: $(grep -E '^BOOTSTRAP_ADMIN_PASSWORD=' .env | cut -d= -f2-)  (lưu lại, đổi sau khi đăng nhập)"
    echo "Mật khẩu chung tài khoản demo (quanly, ketoan, thukho.*, banhang.*): $(grep -E '^DEMO_PASSWORD=' .env | cut -d= -f2-)"
    ;;
  up)
    mkdir -p backups
    # Build lần lượt 2 image một lúc: build song song cả 13 image dễ làm hết RAM trên VPS / máy 8 GB.
    COMPOSE_PARALLEL_LIMIT="${COMPOSE_PARALLEL_LIMIT:-2}" "${COMPOSE[@]}" build
    "${COMPOSE[@]}" up -d
    "${COMPOSE[@]}" ps
    echo "Đợi 1–3 phút cho service đăng ký Eureka, rồi mở https://$(grep -E '^DOMAIN=' .env | cut -d= -f2-)"
    ;;
  seed)
    "${COMPOSE[@]}" --profile seed run --rm seed
    ;;
  ps)   "${COMPOSE[@]}" ps ;;
  logs) shift; "${COMPOSE[@]}" logs -f --tail=200 "$@" ;;
  down) "${COMPOSE[@]}" down ;;
  pull) git pull --ff-only && COMPOSE_PARALLEL_LIMIT="${COMPOSE_PARALLEL_LIMIT:-2}" "${COMPOSE[@]}" build \
          && "${COMPOSE[@]}" up -d ;;
  *)
    sed -n '2,7p' "$0"
    exit 1
    ;;
esac
