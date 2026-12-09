import { requestJson } from '../../shared/lib/http'
import { adminHeaders, type StaffRole } from '../product-admin'

// Quản lý nhân viên (T-58.6): khớp com.omniai.staff.StaffController. Chỉ ADMIN.
const BASE = '/api/admin/staff'

export interface StaffView {
  id: number
  username: string
  role: StaffRole
  active: boolean
  createdAt: string
}

export function listStaff(token: string): Promise<StaffView[]> {
  return requestJson(BASE, { headers: adminHeaders(token) })
}

export function createStaff(token: string, username: string, password: string, role: StaffRole): Promise<StaffView> {
  return requestJson(BASE, { method: 'POST', headers: adminHeaders(token), body: { username, password, role } })
}

export function updateStaff(token: string, id: number, change: { active?: boolean; role?: StaffRole }): Promise<StaffView> {
  return requestJson(`${BASE}/${id}`, { method: 'PATCH', headers: adminHeaders(token), body: change })
}

export function resetStaffPassword(token: string, id: number, password: string): Promise<void> {
  return requestJson(`${BASE}/${id}/password`, { method: 'POST', headers: adminHeaders(token), body: { password } })
}
