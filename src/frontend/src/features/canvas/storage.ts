export const GROUPS_KEY = 'coworker_groups'
export const MEMBERSHIP_KEY = 'coworker_memberships'
export const EDGE_HANDLES_KEY = 'coworker_edge_handles'

export function loadJson<T>(key: string, fallback: T): T {
  try {
    return JSON.parse(localStorage.getItem(key) || 'null') ?? fallback
  } catch {
    return fallback
  }
}
