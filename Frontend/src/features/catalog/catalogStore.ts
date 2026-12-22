// Kho dữ liệu mẫu danh mục (zustand) cho màn Báo cáo / Bảo hành còn chạy mock.
import { create } from 'zustand'
import { newCatalogRows } from './catalogSeed'
import type { CatalogKind } from './catalogData'
import type { CatalogSeedRow as CatalogRow } from './catalogSeed'

type CatalogStore = {
  rowsByKind: Record<CatalogKind, CatalogRow[]>
  addRow: (kind: CatalogKind, row: CatalogRow) => void
  updateRow: (kind: CatalogKind, row: CatalogRow) => void
}

export const useCatalogStore = create<CatalogStore>((set) => ({
  rowsByKind: newCatalogRows(),
  addRow: (kind, row) =>
    set((state) => ({
      rowsByKind: {
        ...state.rowsByKind,
        [kind]: [row, ...state.rowsByKind[kind]],
      },
    })),
  updateRow: (kind, row) =>
    set((state) => ({
      rowsByKind: {
        ...state.rowsByKind,
        [kind]: state.rowsByKind[kind].map((current) =>
          current.id === row.id ? row : current,
        ),
      },
    })),
}))
