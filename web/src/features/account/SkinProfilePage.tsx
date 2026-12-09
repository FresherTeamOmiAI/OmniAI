import { useCallback, useEffect, useState, type FormEvent, type KeyboardEvent } from 'react'
import { Link } from 'react-router'
import { ApiError } from '../../shared/lib/http'
import { SKIN_CONCERNS, SKIN_TYPES } from '../../shared/vocabulary'
import { deleteSkinProfile, fetchSkinProfile, saveSkinProfile } from './api'
import { logout, useCustomerSession, type CustomerSession } from './session'
import type { SkinProfile } from './types'

// Khai hồ sơ da trên web (US-19, T-19.4, SRS UC-13). 1 hồ sơ dùng chung mọi kênh đã liên kết, bot đọc khi tư vấn.
// Dữ liệu sức khoẻ: mỗi lần lưu phải tick đồng ý (decisions #48). Xoá hồ sơ = rút đồng ý.

const MAX_ALLERGIES = 10
const MAX_ALLERGY_LENGTH = 60

type FieldErrors = Record<string, string>

const dateTime = (iso: string) =>
  new Date(iso).toLocaleString('vi-VN', { dateStyle: 'short', timeStyle: 'short' })

/** Lỗi 400 của backend: `allergies[2]` gom về ô `allergies`, `skinConcerns[0]` về `skinConcerns`. */
function toFieldErrors(err: ApiError): FieldErrors {
  const fields: FieldErrors = {}
  for (const v of err.problem?.errors ?? []) {
    const key = v.field.replace(/\[\d+\]$/, '')
    fields[key] ??= v.message
  }
  return fields
}

/** Trang /account/profile. Chưa đăng nhập thì mời đăng nhập rồi quay lại. */
export function SkinProfilePage() {
  const session = useCustomerSession()
  return (
    <main id="main" tabIndex={-1} className="account">
      {session
        ? <ProfilePanel key={session.customer.id} session={session} />
        : (
          <div className="login-form">
            <h1>Hồ sơ da</h1>
            <p className="muted">Khai loại da, vấn đề da, dị ứng để được tư vấn đúng trên web và các sàn đã liên kết.</p>
            <Link to={`/login?next=${encodeURIComponent('/account/profile')}`} className="btn btn-primary">
              Đăng nhập để khai
            </Link>
          </div>
        )}
    </main>
  )
}

function ProfilePanel({ session }: { session: CustomerSession }) {
  const customerId = session.customer.id
  const [loaded, setLoaded] = useState(false)
  const [saved, setSaved] = useState<SkinProfile | null>(null)
  const [skinType, setSkinType] = useState('')
  const [concerns, setConcerns] = useState<string[]>([])
  const [allergies, setAllergies] = useState<string[]>([])
  const [allergyDraft, setAllergyDraft] = useState('')
  const [pregnant, setPregnant] = useState(false)
  const [consent, setConsent] = useState(false)
  const [errors, setErrors] = useState<FieldErrors>({})
  const [error, setError] = useState<string | null>(null)
  const [notice, setNotice] = useState<string | null>(null)
  const [busy, setBusy] = useState(false)
  const [confirmDelete, setConfirmDelete] = useState(false)

  const fill = useCallback((p: SkinProfile | null) => {
    setSaved(p)
    setSkinType(p?.skinType ?? '')
    setConcerns(p?.skinConcerns ?? [])
    setAllergies(p?.allergies ?? [])
    setPregnant(p?.pregnant ?? false)
    // Đã đồng ý trước đó thì tick sẵn; khách bỏ tick thì không lưu được.
    setConsent(p !== null)
    setAllergyDraft('')
    setErrors({})
  }, [])

  /** 401: phiên hết hạn hoặc tài khoản đã bị xoá. */
  const fail = useCallback((err: unknown) => {
    if (err instanceof ApiError && err.status === 401) {
      logout()
      return
    }
    if (err instanceof ApiError && err.status === 400 && err.problem?.errors?.length) {
      setErrors(toFieldErrors(err))
      setError('Có ô chưa hợp lệ, bạn xem lại giúp shop nhé.')
      return
    }
    setError(err instanceof ApiError ? err.message : 'Không kết nối được máy chủ, bạn thử lại sau nhé.')
  }, [])

  useEffect(() => {
    let alive = true
    fetchSkinProfile()
      .then((p) => {
        if (!alive) return
        fill(p)
        setLoaded(true)
      })
      .catch((err: unknown) => alive && fail(err))
    return () => {
      alive = false
    }
  }, [customerId, fill, fail])

  function toggleConcern(code: string) {
    setConcerns((cs) => (cs.includes(code) ? cs.filter((c) => c !== code) : [...cs, code]))
  }

  /** Thêm 1 dị ứng từ ô nhập. Kiểm trước ở client; backend vẫn kiểm lại. */
  function addAllergy() {
    const value = allergyDraft.trim().replace(/\s+/g, ' ')
    if (!value) return
    let message: string | null = null
    if (value.length > MAX_ALLERGY_LENGTH) message = `Mỗi dị ứng tối đa ${MAX_ALLERGY_LENGTH} ký tự.`
    else if (allergies.some((a) => a.toLowerCase() === value.toLowerCase())) message = `"${value}" đã có trong danh sách.`
    else if (allergies.length >= MAX_ALLERGIES) message = `Tối đa ${MAX_ALLERGIES} dị ứng.`
    if (message) {
      setErrors((e) => ({ ...e, allergies: message }))
      return
    }
    setAllergies((as) => [...as, value])
    setAllergyDraft('')
    setErrors(({ allergies: _drop, ...rest }) => rest)
  }

  function onAllergyKey(e: KeyboardEvent<HTMLInputElement>) {
    if (e.key === 'Enter') {
      e.preventDefault()
      addAllergy()
    }
  }

  async function submit(e: FormEvent) {
    e.preventDefault()
    if (!consent) {
      setErrors({ consent: 'Cần đồng ý để shop lưu hồ sơ da.' })
      return
    }
    setBusy(true)
    setError(null)
    setNotice(null)
    setErrors({})
    try {
      const p = await saveSkinProfile({ skinType: skinType || null, skinConcerns: concerns, allergies, pregnant, consent: true })
      fill(p)
      setNotice('Đã lưu hồ sơ da. Bot dùng hồ sơ này khi tư vấn trên web và các sàn đã liên kết.')
    } catch (err) {
      fail(err)
    } finally {
      setBusy(false)
    }
  }

  async function remove() {
    setBusy(true)
    setError(null)
    setNotice(null)
    try {
      await deleteSkinProfile()
      fill(null)
      setConfirmDelete(false)
      setNotice('Đã xoá hồ sơ da và rút đồng ý lưu dữ liệu sức khoẻ.')
    } catch (err) {
      fail(err)
    } finally {
      setBusy(false)
    }
  }

  if (!loaded) {
    return (
      <div className="link-page">
        <h1>Hồ sơ da</h1>
        {error ? <p className="error" role="alert">{error}</p> : <p className="muted">Đang tải…</p>}
      </div>
    )
  }

  return (
    <div className="link-page">
      <header className="link-head">
        <h1>Hồ sơ da</h1>
        <p className="muted">
          Khai một lần, bot nhớ khi bạn hỏi trên web và trên Shopee, TikTok Shop đã <Link to="/account/link">liên kết</Link>.
          Không bắt buộc ô nào, chỉ cần đồng ý lưu.
        </p>
      </header>

      {notice && <p className="notice" role="status">{notice}</p>}
      {error && <p className="error" role="alert">{error}</p>}

      <form className="link-card profile-form" onSubmit={submit} noValidate>
        {saved && (
          <p className="muted small">
            Cập nhật lần cuối {dateTime(saved.updatedAt)} · {saved.source === 'CHAT' ? 'ghi nhận từ chat' : 'bạn khai trên web'}
          </p>
        )}

        <fieldset className="profile-group" aria-invalid={errors.skinType ? true : undefined}
          aria-describedby={errors.skinType ? 'err-skinType' : undefined}>
          <legend>Loại da</legend>
          <div className="profile-options">
            {[{ value: '', label: 'Chưa rõ' }, ...SKIN_TYPES].map((o) => (
              <label key={o.value || 'none'} className="profile-option">
                <input type="radio" name="skinType" value={o.value} checked={skinType === o.value}
                  onChange={() => setSkinType(o.value)} />
                {o.label}
              </label>
            ))}
          </div>
          {errors.skinType && <small id="err-skinType" className="profile-error">{errors.skinType}</small>}
        </fieldset>

        <fieldset className="profile-group" aria-invalid={errors.skinConcerns ? true : undefined}
          aria-describedby={errors.skinConcerns ? 'err-skinConcerns' : undefined}>
          <legend>Vấn đề da đang gặp</legend>
          <div className="profile-options">
            {SKIN_CONCERNS.map((o) => (
              <label key={o.value} className="profile-option">
                <input type="checkbox" checked={concerns.includes(o.value)} onChange={() => toggleConcern(o.value)} />
                {o.label}
              </label>
            ))}
          </div>
          {errors.skinConcerns && <small id="err-skinConcerns" className="profile-error">{errors.skinConcerns}</small>}
        </fieldset>

        <div className="profile-group">
          <label htmlFor="allergy-input" className="profile-label">Dị ứng, thành phần cần tránh</label>
          <p className="muted small" id="allergy-hint">
            Ví dụ: hương liệu, cồn, niacinamide. Tối đa {MAX_ALLERGIES} mục, mỗi mục {MAX_ALLERGY_LENGTH} ký tự.
          </p>
          {allergies.length > 0 && (
            <ul className="allergy-chips" aria-label="Dị ứng đã thêm">
              {allergies.map((a) => (
                <li key={a} className="allergy-chip">
                  <span>{a}</span>
                  <button type="button" className="allergy-remove" aria-label={`Xoá ${a}`}
                    onClick={() => setAllergies((as) => as.filter((x) => x !== a))}>
                    ×
                  </button>
                </li>
              ))}
            </ul>
          )}
          <div className="profile-add">
            <input id="allergy-input" type="text" value={allergyDraft} maxLength={MAX_ALLERGY_LENGTH + 20}
              onChange={(e) => setAllergyDraft(e.target.value)} onKeyDown={onAllergyKey}
              disabled={allergies.length >= MAX_ALLERGIES}
              aria-invalid={errors.allergies ? true : undefined}
              aria-describedby={errors.allergies ? 'allergy-hint err-allergies' : 'allergy-hint'} />
            <button type="button" className="btn btn-ghost" onClick={addAllergy}
              disabled={!allergyDraft.trim() || allergies.length >= MAX_ALLERGIES}>
              Thêm
            </button>
          </div>
          {errors.allergies && <small id="err-allergies" className="profile-error" role="alert">{errors.allergies}</small>}
        </div>

        <label className="profile-option profile-pregnant">
          <input type="checkbox" checked={pregnant} onChange={(e) => setPregnant(e.target.checked)} />
          Đang mang thai hoặc cho con bú
        </label>

        <label className="login-consent profile-consent">
          <input type="checkbox" checked={consent} onChange={(e) => setConsent(e.target.checked)}
            aria-invalid={errors.consent ? true : undefined} aria-describedby={errors.consent ? 'err-consent' : undefined} />
          <span>
            Tôi đồng ý cho shop lưu thông tin da và sức khoẻ này để tư vấn trên mọi kênh đã liên kết. Có thể xoá bất cứ lúc nào.
            Khi tư vấn, shop gửi cho dịch vụ AI Google Gemini (máy chủ ở nước ngoài) loại da, vấn đề da và thành phần cần
            tránh; tình trạng mang thai / cho con bú trong hồ sơ chỉ dùng trong hệ thống của shop để lọc sản phẩm, không gửi đi.
            {saved && <span className="muted small"> Đã đồng ý lần đầu lúc {dateTime(saved.healthConsentAt)}.</span>}
          </span>
        </label>
        {errors.consent && <small id="err-consent" className="profile-error" role="alert">{errors.consent}</small>}

        <div className="login-actions">
          <button type="submit" className="btn btn-primary" disabled={busy || !consent}>
            {busy ? 'Đang lưu…' : 'Lưu hồ sơ'}
          </button>
        </div>
      </form>

      {saved && (
        <section className="link-card" aria-labelledby="profile-delete">
          <h2 id="profile-delete">Xoá hồ sơ da</h2>
          <p className="muted">Rút đồng ý thì shop xoá loại da, vấn đề da, dị ứng, mang thai. Bot sẽ hỏi lại khi cần.</p>
          {confirmDelete
            ? (
              <span className="login-actions">
                <button type="button" className="btn btn-danger" disabled={busy} onClick={() => void remove()}>
                  Xoá hồ sơ da
                </button>
                <button type="button" className="btn btn-ghost" onClick={() => setConfirmDelete(false)}>Huỷ</button>
              </span>
            )
            : (
              <button type="button" className="btn btn-ghost" onClick={() => setConfirmDelete(true)}>
                Rút đồng ý, xoá hồ sơ da
              </button>
            )}
        </section>
      )}
    </div>
  )
}
