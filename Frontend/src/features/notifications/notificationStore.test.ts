import { afterEach, beforeEach, describe, expect, it } from 'vitest'
import { notificationSeed, useNotificationStore } from './notificationStore'

function resetNotifications() {
  useNotificationStore.setState({
    notifications: notificationSeed.map((notification) => ({ ...notification })),
  })
}

describe('notification store', () => {
  beforeEach(resetNotifications)
  afterEach(resetNotifications)

  it('marks one notification as read without changing the others', () => {
    const [first, second] = useNotificationStore.getState().notifications
    expect(first.read).toBe(false)
    expect(second.read).toBe(false)

    useNotificationStore.getState().markRead(first.id)

    const notifications = useNotificationStore.getState().notifications
    expect(notifications.find((notification) => notification.id === first.id)?.read).toBe(true)
    expect(notifications.find((notification) => notification.id === second.id)?.read).toBe(false)
  })

  it('marks every notification as read', () => {
    useNotificationStore.getState().markAllRead()

    expect(useNotificationStore.getState().notifications.every((notification) => notification.read)).toBe(true)
  })
})
