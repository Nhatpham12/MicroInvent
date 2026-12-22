import { create } from 'zustand'

export type NotificationCategory = 'RECEIPT' | 'EXPORT' | 'TRANSFER' | 'RENTAL' | 'HOLD'

export type AppNotification = {
  id: string
  category: NotificationCategory
  title: string
  message: string
  createdAt: string
  href: string
  read: boolean
}

const initialNotifications: AppNotification[] = [
  {
    id: 'transfer-arrival-2',
    category: 'TRANSFER',
    title: 'Chuyển kho dự kiến đến hôm nay',
    message: 'PCK-2026-0002 đang trên đường từ kho Hồ Chí Minh đến kho Hà Nội.',
    createdAt: '2026-12-01T08:30:00',
    href: '/transfers',
    read: false,
  },
  {
    id: 'receipt-draft-1',
    category: 'RECEIPT',
    title: 'Phiếu nhập vẫn ở trạng thái nháp',
    message: 'PNK-2026-0001 cần được kiểm tra và xác nhận.',
    createdAt: '2026-12-01T08:05:00',
    href: '/receipts/1',
    read: false,
  },
  {
    id: 'export-pending-1',
    category: 'EXPORT',
    title: 'Phiếu xuất đang chờ xác nhận',
    message: 'PXK-2026-0001 chưa được xác nhận xuất kho.',
    createdAt: '2026-11-30T16:20:00',
    href: '/exports/1',
    read: false,
  },
  {
    id: 'transfer-discrepancy-3',
    category: 'TRANSFER',
    title: 'Chuyển kho có sai lệch khi nhận',
    message: 'PCK-2026-0003 cần được đối soát tại kho đích.',
    createdAt: '2026-11-29T14:10:00',
    href: '/transfers',
    read: true,
  },
  {
    id: 'rental-overdue-3',
    category: 'RENTAL',
    title: 'Hợp đồng thuê / mượn đã quá hạn',
    message: 'PCT-2026-0003 còn sản phẩm chưa trả; hạn trả là 25/11/2026.',
    createdAt: '2026-11-28T09:00:00',
    href: '/rentals',
    read: true,
  },
  {
    id: 'hold-expiry-1',
    category: 'HOLD',
    title: 'Lượt giữ hàng sắp hết hạn',
    message: 'Kiểm tra tình trạng giữ hàng và liên hệ khách hàng nếu cần.',
    createdAt: '2026-11-27T11:00:00',
    href: '/holds',
    read: true,
  },
]

type NotificationStore = {
  notifications: AppNotification[]
  markRead: (id: string) => void
  markAllRead: () => void
}

export const notificationSeed = initialNotifications

export const useNotificationStore = create<NotificationStore>((set) => ({
  notifications: initialNotifications,
  markRead: (id) => set((state) => ({
    notifications: state.notifications.map((notification) =>
      notification.id === id ? { ...notification, read: true } : notification,
    ),
  })),
  markAllRead: () => set((state) => ({
    notifications: state.notifications.map((notification) => ({ ...notification, read: true })),
  })),
}))
