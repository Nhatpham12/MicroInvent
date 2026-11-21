import type { CatalogKind, CatalogRow } from '../features/catalog/catalogData'
import { request } from './http'

export type PageData<T> = { content: T[]; page: number; size: number; totalElements: number; totalPages: number }
export type GroupOption = { id: number; code: string; name: string }
export type ListParams = Record<string, string | number | undefined>

// Đường dẫn của BFF theo từng loại danh mục.
const paths: Record<CatalogKind, string> = {
  products: '/catalog/products',
  groups: '/catalog/product-groups',
  suppliers: '/catalog/suppliers',
  customers: '/catalog/customers',
}

export async function listRows(kind: CatalogKind, params: ListParams) {
  const { data, meta } = await request<PageData<CatalogRow>>({ method: 'GET', url: paths[kind], params })
  return { page: data, truncated: meta?.truncated === true }
}

export async function getRow(kind: CatalogKind, id: number) {
  return (await request<CatalogRow>({ method: 'GET', url: `${paths[kind]}/${id}` })).data
}

/** Tạo (id undefined) hoặc sửa một bản ghi. */
export async function saveRow(kind: CatalogKind, id: number | undefined, body: Record<string, unknown>) {
  const url = id === undefined ? paths[kind] : `${paths[kind]}/${id}`
  return (await request<CatalogRow>({ method: id === undefined ? 'POST' : 'PUT', url, data: body })).data
}

export const deleteRow = (kind: CatalogKind, id: number) => request({ method: 'DELETE', url: `${paths[kind]}/${id}` })

export async function fetchGroups() {
  return (await request<{ groups: GroupOption[] }>({ method: 'GET', url: '/catalog/lookups' })).data.groups
}
