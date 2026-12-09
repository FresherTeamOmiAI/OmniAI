import { Link, NavLink, Outlet, useLocation } from 'react-router'
import { AccountMenu, useCustomerSession } from '../features/account'
import { ChatWidget } from '../features/chat'
import { loadToken, staffSession } from '../features/product-admin'
import { DemoBanner } from '../shared/ui/DemoBanner'

const tabClass = ({ isActive }: { isActive: boolean }) => (isActive ? 'tab tab-active' : 'tab')

// Khung chung: link bỏ qua, banner thử nghiệm, header (tên shop + nav khách + nav admin tách riêng), chat widget.
// Mỗi trang tự render <main id="main" tabIndex={-1}> để link "Bỏ qua" tới được.
export function ShopLayout() {
  const isAdmin = useLocation().pathname.startsWith('/admin')
  const session = useCustomerSession()
  const agent = staffSession(loadToken())?.role === 'AGENT'
  return (
    <>
      <a className="skip-link" href="#main">Bỏ qua, tới nội dung chính</a>
      <DemoBanner />
      <header className="site-header">
        <div className="site-header-inner">
          <Link to="/" className="brand" aria-label="Lumi, về trang cửa hàng">
            <span className="brand-name">Lumi</span>
            <span className="brand-tag">cửa hàng thử nghiệm của OmniAI</span>
          </Link>
          <nav className="site-nav" aria-label="Cửa hàng">
            <NavLink to="/" end className={tabClass}>Cửa hàng</NavLink>
            {!isAdmin && <AccountMenu />}
          </nav>
          <nav className="admin-nav" aria-label="Quản trị">
            {/* AGENT (T-58.6) chỉ vào được Hội thoại: ẩn các mục khác cho gọn; backend vẫn chặn 403 nếu gõ URL. */}
            {!agent && <NavLink to="/admin/products" className={tabClass}>Admin · Sản phẩm</NavLink>}
            {!agent && <NavLink to="/admin/promotions" className={tabClass}>Admin · Khuyến mãi</NavLink>}
            {!agent && <NavLink to="/admin/orders" className={tabClass}>Admin · Đơn sàn</NavLink>}
            <NavLink to="/admin/conversations" className={tabClass}>Admin · Hội thoại</NavLink>
            {!agent && <NavLink to="/admin/identities" className={tabClass}>Admin · Danh tính</NavLink>}
            {!agent && <NavLink to="/admin/metrics" className={tabClass}>Admin · Độ trễ & chi phí</NavLink>}
            {!agent && <NavLink to="/admin/policy" className={tabClass}>Admin · Thử luật kênh</NavLink>}
            {!agent && <NavLink to="/admin/staff" className={tabClass}>Admin · Nhân viên</NavLink>}
          </nav>
        </div>
      </header>
      <Outlet />
      {/* Đổi tài khoản thì dựng lại widget: xoá tin của người trước, nối lại WebSocket với token mới. */}
      {!isAdmin && <ChatWidget key={session?.customer.id ?? 'guest'} />}
    </>
  )
}
