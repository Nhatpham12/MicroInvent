# MicroInvent

## Kiến trúc

```
Frontend (React/Vite :5173) ─/api─▶ Bff (Node :3000) ─▶ api-gateway (:8080) ─▶ các service
```

Frontend chỉ gọi BFF (`Bff/`, xem `Bff/README.md`): BFF giữ token đăng nhập ở server, ghép dữ liệu cho màn hình và chuẩn hóa lỗi.

## Frontend

The React/Vite frontend is in `Frontend/`. Run the backend (`Backend/`) and the BFF (`Bff/`) first; Vite proxies `/api` to the BFF.

```powershell
cd Frontend
npm ci
npm run dev
```

Authentication screens are available at `/login` and `/forgot-password`. Catalog screens
are available at `/catalog/products`, `/catalog/groups`, `/catalog/suppliers`, and
`/catalog/customers`. They follow the Hi-fi scripts and design tokens; catalog data is
loaded from the BFF.
Validate the frontend with `npm run build` and `npm run lint`.
