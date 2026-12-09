import './admin.css'

export { ProductAdminPage } from './ProductAdminPage'
// Đăng nhập admin dùng chung cho các màn /admin/* khác (vd. inbox hội thoại, T-14.1).
export { LoginForm } from './LoginForm'
export { adminHeaders, loadToken, saveToken, staffSession } from './auth'
export type { StaffRole, StaffSession } from './auth'
