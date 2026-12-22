export type Page<T> = { content: T[]; page: number; size: number; totalElements: number; totalPages: number }

/** Số lần gọi song song tới gateway cho một request (gateway giới hạn 20 request/giây/người dùng). */
const CONCURRENCY = 5

export function paginate<T>(list: T[], page: number, size: number): Page<T> {
  const totalPages = Math.max(1, Math.ceil(list.length / size))
  return { content: list.slice(page * size, (page + 1) * size), page, size, totalElements: list.length, totalPages }
}

/** map song song nhưng tối đa CONCURRENCY tác vụ cùng lúc, giữ nguyên thứ tự kết quả. */
export async function mapLimit<T, R>(items: T[], fn: (item: T) => Promise<R>): Promise<R[]> {
  const results = new Array<R>(items.length)
  let next = 0
  const worker = async () => {
    while (next < items.length) {
      const index = next++
      results[index] = await fn(items[index] as T)
    }
  }
  await Promise.all(Array.from({ length: Math.min(CONCURRENCY, items.length) }, worker))
  return results
}
