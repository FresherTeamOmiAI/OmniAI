import { BrowserRouter, Link, Route, Routes } from 'react-router'
import { LinkAccountPage, LoginPage, PersonalDataPage, ReminderPage, SkinProfilePage } from '../features/account'
import { ConversationInboxPage } from '../features/conversation-inbox'
import { IdentityAdminPage } from '../features/identity-admin'
import { MetricsAdminPage } from '../features/metrics-admin'
import { ShopeeProductPage, TiktokProductPage } from '../features/marketplace'
import { PolicyPlaygroundPage } from '../features/policy-playground'
import { ProductAdminPage } from '../features/product-admin'
import { PromotionAdminPage } from '../features/promotion-admin'
import { OrderAdminPage } from '../features/order-admin'
import { ProductDetailPage, StorePage } from '../features/store'
import { ShopLayout } from './ShopLayout'
import { StaffAdminPage } from '../features/staff-admin'

function NotFoundPage() {
  return (
    <main id="main" tabIndex={-1} className="page page-empty">
      <h1>Không tìm thấy trang.</h1>
      <p className="muted">Đường dẫn này không có trong cửa hàng thử nghiệm.</p>
      <Link to="/" className="btn btn-primary">Về cửa hàng</Link>
    </main>
  )
}

export default function App() {
  return (
    <BrowserRouter>
      <Routes>
        <Route path="mo-phong/shopee/:sku" element={<ShopeeProductPage />} />
        <Route path="mo-phong/tiktok/:sku" element={<TiktokProductPage />} />
        <Route element={<ShopLayout />}>
          <Route index element={<StorePage />} />
          <Route path="products/:id" element={<ProductDetailPage />} />
          <Route path="login" element={<LoginPage />} />
          <Route path="account/profile" element={<SkinProfilePage />} />
          <Route path="account/link" element={<LinkAccountPage />} />
          <Route path="account/reminders" element={<ReminderPage />} />
          <Route path="account/data" element={<PersonalDataPage />} />
          <Route path="admin/products" element={<ProductAdminPage />} />
          <Route path="admin/promotions" element={<PromotionAdminPage />} />
          <Route path="admin/orders" element={<OrderAdminPage />} />
          <Route path="admin/conversations" element={<ConversationInboxPage />} />
          <Route path="admin/identities" element={<IdentityAdminPage />} />
          <Route path="admin/metrics" element={<MetricsAdminPage />} />
          <Route path="admin/policy" element={<PolicyPlaygroundPage />} />
          <Route path="admin/staff" element={<StaffAdminPage />} />
          <Route path="*" element={<NotFoundPage />} />
        </Route>
      </Routes>
    </BrowserRouter>
  )
}
