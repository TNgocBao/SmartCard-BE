import React, { useState, useEffect, useRef } from 'react';
import { createRoot } from 'react-dom/client';
import {
  ShieldCheck,
  LayoutDashboard,
  Users,
  CreditCard,
  KeyRound,
  Monitor,
  Layers,
  LockKeyhole,
  Database,
  BookOpen,
  Search,
  Plus,
  RefreshCw,
  ArrowRight,
  ArrowUpRight,
  Check,
  CheckCircle2,
  X,
  LogOut,
  ChevronLeft,
  ChevronRight,
  Menu,
  Eye,
  EyeOff,
  Mail,
  Copy,
  Fingerprint,
  LoaderCircle,
  CircleHelp,
} from 'lucide-react';
import QRCode from 'qrcode';
import { api, endpoint } from './api.js';
import { assertionOptions, assertionPayload, creationOptions, registrationPayload } from './webauthn.js';
import { formatError } from './errorMessages.js';
import { agent } from './localCardAgent.js';
import { permissionDetails } from './permissionLabels.js';
import PortraitPicker from './PortraitPicker.jsx';
import './styles.css';
import { Notification } from './Notification.jsx';
import { authorizationReturn } from './sso.js';
import { sessionForDisplay } from './sessions.js';
import { missingCardBindings } from './cardBindings.js';

const labels = {
  id: 'Mã định danh',
  username: 'Tên đăng nhập',
  display_name: 'Họ và tên',
  email: 'Email',
  status: 'Trạng thái',
  created_at: 'Ngày tạo',
  updated_at: 'Cập nhật',
  last_used_at: 'Dùng gần nhất',
  expires_at: 'Hết hạn',
  credential_type: 'Phương thức',
  authenticator_class: 'Loại bộ xác thực',
  credential_name: 'Tên phương thức',
  registered_at: 'Ngày đăng ký',
  stateFile: 'File trạng thái',
  active: 'Đang nạp',
  revoked_at: 'Thu hồi lúc',
  transport: 'Kết nối',
  aaguid: 'AAGUID',
  resident_key: 'Passkey lưu trên thiết bị',
  backup_eligible: 'Cho phép sao lưu',
  backup_state: 'Đã sao lưu',
  role_code: 'Mã vai trò',
  role_name: 'Tên vai trò',
  permission_code: 'Mã quyền',
  permission_name: 'Tên quyền',
  description: 'Mô tả',
  is_active: 'Hoạt động',
  is_system: 'Vai trò hệ thống',
  account: 'Tài khoản',
  person: 'Hồ sơ',
  identity: 'Định danh',
  credential: 'Phương thức xác thực',
  application: 'Ứng dụng',
  idp_session: 'Phiên đăng nhập',
  audit_log: 'Sự kiện bảo mật',
  tables: 'Loại dữ liệu',
  algorithm: 'Thuật toán',
  not_before: 'Có hiệu lực từ',
  kid: 'Mã khóa',
  ip_address: 'Địa chỉ IP',
  user_agent: 'Thiết bị',
  authenticated_at: 'Xác thực lúc',
  amr: 'Phương thức xác thực',
  aal: 'Mức xác thực',
  role_id: 'Vai trò',
  account_id: 'Tài khoản',
  organization_id: 'Tổ chức',
  application_id: 'Ứng dụng',
  assigned_at: 'Ngày cấp',
  valid_from: 'Hiệu lực từ',
  valid_until: 'Hiệu lực đến',
  session_id: 'Phiên',
  client_id: 'Mã ứng dụng',
  client_name: 'Tên ứng dụng',
  client_type: 'Loại ứng dụng',
  granted_at: 'Cấp quyền lúc',
  scopes: 'Thông tin được chia sẻ',
  last_seen_at: 'Hoạt động gần nhất',
};
const statuses = {
  FREE: 'Trống',
  UPGRADE_REQUIRED: 'Cần cập nhật applet',
  ASSIGNED: 'Đã cấp',
  RETURNED: 'Chờ làm sạch',
  ACTIVE: 'Đang hoạt động',
  LOCKED: 'Đã khóa',
  PENDING_ACTIVATION: 'Chờ kích hoạt',
  REVOKED: 'Đã thu hồi',
  EXPIRED: 'Hết hạn',
  NEXT: 'Sẵn sàng',
  RETIRED: 'Ngừng ký',
  INACTIVE: 'Ngừng hoạt động',
  DISABLED: 'Vô hiệu hóa',
  PUBLIC: 'Ứng dụng dùng PKCE',
  CONFIDENTIAL: 'Ứng dụng có secret',
};
const credentialClasses = {
  PASSWORD: 'Mật khẩu',
  TOTP: 'Authenticator',
  SMART_CARD: 'Thẻ thông minh',
  WEBAUTHN: 'Passkey / Security Key',
  PLATFORM: 'Passkey trên thiết bị',
  'CROSS-PLATFORM': 'Security Key',
};
const nav = [
  ['overview', 'Tổng quan', LayoutDashboard],
  ['accounts', 'Tài khoản', Users, 'idp.manage'],
  ['card', 'Thẻ thông minh', CreditCard],
  ['credentials', 'Bảo mật của tôi', Fingerprint],
  ['sessions', 'Phiên đăng nhập', Monitor],
  ['roles', 'Vai trò & quyền', Layers, 'role.read'],
  ['keys', 'Khóa ký', LockKeyhole, 'key.read'],
  ['sso', 'Ứng dụng SSO', Layers, 'sso.client.read'],
  ['consents', 'Ứng dụng của tôi', ShieldCheck],
  ['resources', 'Dữ liệu hệ thống', Database, 'idp.manage'],
  ['guide', 'Hướng dẫn', BookOpen],
];
function freshPuk() {
  const bytes = crypto.getRandomValues(new Uint8Array(12));
  return btoa(String.fromCharCode(...bytes));
}

function pretty(key) {
  return labels[key] || key.replaceAll('_', ' ');
}
function cell(value) {
  if (value === null || value === undefined || value === '') return <span className="muted">—</span>;
  if (typeof value === 'boolean') return value ? 'Có' : 'Không';
  if (statuses[value])
    return (
      <span
        className={`badge ${['ACTIVE', 'NEXT'].includes(value) ? 'green' : ['LOCKED', 'REVOKED'].includes(value) ? 'red' : 'amber'}`}
      >
        <i />
        {statuses[value]}
      </span>
    );
  if (credentialClasses[value]) return credentialClasses[value];
  if (typeof value === 'object') return JSON.stringify(value);
  if (/^\d{4}-\d\d-\d\d[T ]/.test(String(value))) {
    const date = new Date(value);
    if (!isNaN(date)) return date.toLocaleString('vi-VN');
  }
  return String(value);
}
function Btn({ children, icon: Icon, kind = '', ...props }) {
  return (
    <button type="button" className={`btn ${kind}`} {...props}>
      {Icon && <Icon size={16} />}
      <span>{children}</span>
    </button>
  );
}
function positionMenu(event) {
  const element = event.currentTarget;
  if (!element.open) return;
  const menu = element.lastElementChild,
    rect = element.firstElementChild.getBoundingClientRect();
  menu.style.position = 'fixed';
  menu.style.left = Math.max(10, Math.min(rect.left, window.innerWidth - 220)) + 'px';
  menu.style.right = 'auto';
  menu.style.top =
    Math.max(10, Math.min(rect.bottom + 5, window.innerHeight - menu.offsetHeight - 10)) + 'px';
}
function Empty({ text = 'Chưa có dữ liệu', detail = 'Dữ liệu sẽ xuất hiện tại đây khi có bản ghi.' }) {
  return (
    <div className="empty">
      <Database size={29} />
      <h3>{text}</h3>
      <p>{detail}</p>
    </div>
  );
}
function DataTable({ rows = [], columns, actions, busy, filter = true }) {
  const [search, setSearch] = useState('');
  const keys = columns || [...new Set(rows.flatMap(Object.keys))];
  const filtered = rows.filter((r) =>
    Object.values(r).some((v) =>
      String(v ?? '')
        .toLowerCase()
        .includes(search.toLowerCase()),
    ),
  );
  return (
    <div className="table-panel">
      {filter && (
        <div className="table-tools">
          <div className="search">
            <Search size={17} />
            <input
              aria-label="Tìm trong trang hiện tại"
              placeholder="Tìm trong trang hiện tại…"
              value={search}
              onChange={(e) => setSearch(e.target.value)}
            />
            {search && (
              <button aria-label="Xóa tìm kiếm" onClick={() => setSearch('')}>
                <X size={14} />
              </button>
            )}
          </div>
          <span className="muted">{filtered.length} bản ghi trên trang</span>
        </div>
      )}
      {busy && rows.length === 0 ? (
        <div className="skeletons">
          {[0, 1, 2, 3].map((i) => (
            <div key={i} />
          ))}
        </div>
      ) : !filtered.length ? (
        <Empty
          text={search ? 'Không tìm thấy kết quả' : 'Chưa có dữ liệu'}
          detail={search ? 'Thử tên hoặc từ khóa khác.' : 'Danh sách hiện tại chưa có bản ghi.'}
        />
      ) : (
        <div className="table-scroll">
          <table>
            <thead>
              <tr>
                {keys.map((k) => (
                  <th key={k}>{pretty(k)}</th>
                ))}
                {actions && <th className="action-col">Thao tác</th>}
              </tr>
            </thead>
            <tbody>
              {filtered.map((r, i) => (
                <tr key={r.id || i}>
                  {keys.map((k) => (
                    <td
                      key={k}
                      title={typeof r[k] === 'string' ? r[k] : undefined}
                      className={k === 'id' ? 'identifier' : ''}
                    >
                      {cell(r[k])}
                    </td>
                  ))}
                  {actions && (
                    <td>
                      <div className="row-actions">{actions(r)}</div>
                    </td>
                  )}
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}
    </div>
  );
}
function Pager({ page, setPage, total, count, busy }) {
  return (
    <div className="pager">
      <span>
        {total !== undefined ? `${total} bản ghi · ` : ''}Trang {page + 1}
      </span>
      <Btn icon={ChevronLeft} disabled={!page || busy} onClick={() => setPage(page - 1)}>
        Trước
      </Btn>
      <Btn
        icon={ChevronRight}
        disabled={busy || (total !== undefined ? (page + 1) * 50 >= total : count < 50)}
        onClick={() => setPage(page + 1)}
      >
        Sau
      </Btn>
    </div>
  );
}
function Field({ spec, value, onChange, disabled }) {
  const [visible, setVisible] = useState(false);
  if (spec.type === 'portrait')
    return <PortraitPicker value={value} onChange={onChange} disabled={disabled} />;
  return (
    <label className="field">
      <span>
        {spec.label}
        {spec.required !== false && <b> *</b>}
      </span>
      {spec.options ? (
        <select
          required={spec.required !== false}
          value={value ?? ''}
          onChange={(e) => onChange(e.target.value)}
        >
          <option value="">Chọn {spec.label.toLowerCase()}</option>
          {spec.options.map((o) => (
            <option key={o.value} value={o.value}>
              {o.label}
            </option>
          ))}
        </select>
      ) : spec.type === 'textarea' ? (
        <textarea
          value={value ?? ''}
          required={spec.required !== false}
          maxLength={spec.maxLength || 4096}
          onChange={(e) => onChange(e.target.value)}
        />
      ) : (
        <div className="input-wrap">
          <input
            type={spec.type === 'password' && visible ? 'text' : spec.type || 'text'}
            value={value ?? ''}
            required={spec.required !== false}
            autoComplete={spec.autoComplete || 'off'}
            placeholder={spec.placeholder}
            pattern={spec.pattern}
            minLength={spec.minLength}
            maxLength={spec.maxLength || 4096}
            inputMode={spec.inputMode}
            onChange={(e) => onChange(e.target.value)}
          />
          {spec.type === 'password' && (
            <button
              type="button"
              className="reveal"
              aria-label={visible ? 'Ẩn nội dung' : 'Hiện nội dung'}
              onClick={() => setVisible(!visible)}
            >
              {visible ? <EyeOff size={17} /> : <Eye size={17} />}
            </button>
          )}
        </div>
      )}
      {spec.hint && <small>{spec.hint}</small>}
    </label>
  );
}
function Dialog({ modal, close, run, busy, notice, dismissNotice, progress }) {
  const [values, setValues] = useState(modal.initial || {});
  const ref = useRef(null);
  const opener = useRef(document.activeElement);
  useEffect(() => {
    ref.current.showModal();
    ref.current.querySelector('input,select,textarea')?.focus();
    return () => opener.current?.focus();
  }, []);
  return (
    <dialog
      ref={ref}
      aria-labelledby={`modal-title-${modal.key}`}
      className={`dialog ${modal.wide ? 'wide' : ''}`}
      onCancel={(e) => {
        e.preventDefault();
        if (!busy) close();
      }}
    >
      <form
        onSubmit={(e) => {
          e.preventDefault();
          if (values.portrait?.pending || values.portrait?.invalid) return;
          run(async () => {
            await modal.submit?.(values);
            close(modal);
          });
        }}
      >
        <div className="dialog-head">
          <div>
            <span className="eyebrow">KMA IDENTITY</span>
            <h2 id={`modal-title-${modal.key}`}>{modal.title}</h2>
          </div>
          <button
            type="button"
            aria-label="Đóng"
            disabled={busy}
            className="icon-btn"
            onClick={() => close()}
          >
            <X size={20} />
          </button>
        </div>
        {modal.description && <p className="dialog-description">{modal.description}</p>}
        {modal.content}
        {modal.qr && (
          <div className="qr-setup">
            <img src={modal.qr} alt="Mã QR thiết lập Authenticator" />
            <div>
              <h3>Quét bằng ứng dụng Authenticator</h3>
              <p>Hoặc nhập khóa thiết lập thủ công:</p>
              <code className="secret">{modal.secret}</code>
            </div>
          </div>
        )}
        {modal.secretText && <pre className="secret-block">{modal.secretText}</pre>}
        {modal.fields?.map((spec) => (
          <Field
            key={spec.name}
            spec={spec}
            disabled={busy}
            value={values[spec.name]}
            onChange={(value) => setValues((v) => ({ ...v, [spec.name]: value }))}
          />
        ))}
        {busy && progress !== null && (
          <div className="portrait-progress" role="status">
            <progress max="100" value={progress} />
            <span>Đang nạp hồ sơ và ảnh: {progress}%</span>
          </div>
        )}
        <div className="dialog-footer">
          <Btn type="button" disabled={busy} onClick={() => close()}>
            {modal.submit ? 'Hủy' : 'Đóng'}
          </Btn>
          {modal.secretText && (
            <Btn
              type="button"
              icon={Copy}
              onClick={() =>
                run(async () => {
                  await navigator.clipboard.writeText(modal.secretText);
                }, 'Đã sao chép. Hãy lưu ở nơi an toàn.')
              }
            >
              Sao chép
            </Btn>
          )}
          {modal.submit && (
            <Btn
              kind={modal.danger ? 'danger' : 'primary'}
              type="submit"
              disabled={busy || values.portrait?.pending || values.portrait?.invalid}
              icon={busy ? LoaderCircle : Check}
            >
              {busy ? 'Đang xử lý…' : modal.button || 'Xác nhận'}
            </Btn>
          )}
        </div>
      </form>
      <Notification notice={notice} dismiss={dismissNotice} />
    </dialog>
  );
}
const textField = (name, label, extra = {}) => ({ name, label, ...extra });
const codeField = textField('code', 'Mã xác thực 6 số', {
  pattern: '[0-9]{6}',
  inputMode: 'numeric',
  maxLength: 6,
  autoComplete: 'one-time-code',
});
const pinField = (name, label) =>
  textField(name, label, {
    type: 'password',
    pattern: '[0-9]{6,12}',
    inputMode: 'numeric',
    maxLength: 12,
    hint: 'Từ 6 đến 12 chữ số.',
  });
function App() {
  const [me, setMe] = useState(null),
    [page, setPage] = useState('overview'),
    [mobile, setMobile] = useState(false),
    [busy, setBusy] = useState(false),
    [notice, setNotice] = useState(null),
    [modal, setModal] = useState(null),
    [loginMode, setLoginMode] = useState('password'),
    [connection, setConnection] = useState('checking');
  const [rows, setRows] = useState([]),
    [metrics, setMetrics] = useState({}),
    [catalog, setCatalog] = useState([]),
    [resource, setResource] = useState('organization'),
    [pagination, setPagination] = useState(0),
    [total, setTotal] = useState(undefined),
    [transport, setTransport] = useState('SIMULATOR'),
    [card, setCard] = useState(null),
    [pendingReprovision, setPendingReprovision] = useState(null);
  const [photoProgress, setPhotoProgress] = useState(null);
  const [cardProfile, setCardProfile] = useState(null),
    [cardRecords, setCardRecords] = useState(null);
  const [virtualCards, setVirtualCards] = useState([]),
    [selectedCardId, setSelectedCardId] = useState('');
  const [missingBindings, setMissingBindings] = useState([]);
  const active = useRef(false),
    loadId = useRef(0),
    noticeTimer = useRef(null);
  const allowed = (p) => me?.permissions?.includes('idp.manage') || me?.permissions?.includes(p);
  function toast(text, type = 'success') {
    clearTimeout(noticeTimer.current);
    setNotice({ text, type });
    if (type === 'success') noticeTimer.current = setTimeout(() => setNotice(null), 6500);
  }
  function assertWebAuthnAvailable() {
    if (!window.isSecureContext) throw { code: 'WEBAUTHN_SECURE_CONTEXT_REQUIRED' };
    if (!navigator.credentials || !window.PublicKeyCredential) throw { code: 'WEBAUTHN_UNSUPPORTED' };
  }
  function webAuthnSignal(timeout = 120000) {
    return typeof AbortSignal !== 'undefined' && typeof AbortSignal.timeout === 'function'
      ? AbortSignal.timeout(timeout)
      : undefined;
  }
  async function run(action, success) {
    if (active.current) return;
    active.current = true;
    setBusy(true);
    setNotice(null);
    try {
      await action();
      if (success) toast(success);
    } catch (error) {
      if (error?.code !== 'SESSION_CHANGED') toast(formatError(error, modal?.fields), 'error');
    } finally {
      active.current = false;
      setBusy(false);
    }
  }
  function show(config) {
    setNotice(null);
    setModal({ ...config, key: crypto.randomUUID() });
  }
  function close(expected) {
    setModal((current) => (!expected || current === expected ? null : current));
  }
  function secret(title, value) {
    show({
      title,
      description: 'Thông tin này chỉ hiển thị trong lần này. Hãy lưu ở nơi an toàn trước khi đóng.',
      secretText: typeof value === 'string' ? value : JSON.stringify(value, null, 2),
    });
  }
  function confirm(title, description, action, danger = true) {
    show({
      title,
      description,
      danger,
      button: title,
      submit: async () => {
        await action();
        toast(`${title}: đã hoàn tất.`);
      },
    });
  }
  async function checkConnection() {
    await api.call('GET', '/api/v1/health');
    setConnection('up');
  }
  useEffect(() => {
    const dismiss = (e) => {
      document.querySelectorAll('details.row-menu[open]').forEach((el) => {
        if (!el.contains(e.target) || e.target.closest('button')) el.open = false;
      });
    };
    const onScroll = () =>
      document.querySelectorAll('details.row-menu[open]').forEach((el) => (el.open = false));
    document.addEventListener('click', dismiss);
    document.addEventListener('scroll', onScroll, true);
    return () => {
      document.removeEventListener('click', dismiss);
      document.removeEventListener('scroll', onScroll, true);
    };
  }, []);
  useEffect(() => {
    checkConnection().catch(() => setConnection('down'));
    api.onExpired = () => {
      setMe(null);
      setRows([]);
      setModal(null);
      setCardProfile(null);
      setCardRecords(null);
      setPendingReprovision(null);
      setVirtualCards([]);
      setSelectedCardId('');
      agent.select(null);
      setCard(null);
      toast('Phiên đã hết hạn. Hãy đăng nhập lại.', 'error');
    };
    return () => {
      api.onExpired = () => {};
      clearTimeout(noticeTimer.current);
    };
  }, []);
  async function enrollment(token) {
    show({
      title: 'Tạo mật khẩu lần đầu',
      description: 'Bước 2/3 · Nhập mật khẩu mới có ít nhất 6 ký tự.',
      fields: [
        textField('password', 'Mật khẩu mới', {
          type: 'password',
          autoComplete: 'new-password',
          placeholder: 'Ít nhất 6 ký tự',
        }),
        textField('confirmPassword', 'Nhập lại mật khẩu', { type: 'password', autoComplete: 'new-password' }),
      ],
      button: 'Tiếp tục',
      submit: async (v) => {
        if (!v.password?.trim()) throw { code: 'PASSWORD_REQUIRED' };
        if ([...v.password].length < 6) throw { code: 'PASSWORD_TOO_SHORT' };
        if (new TextEncoder().encode(v.password).length > 72) throw { code: 'PASSWORD_TOO_LONG' };
        if (v.password !== v.confirmPassword) throw { code: 'PASSWORD_CONFIRMATION_MISMATCH' };
        await api.call('POST', '/api/v1/auth/enrollment/password/set', {
          enrollmentToken: token,
          password: v.password,
          confirmPassword: v.confirmPassword,
        });
        const setup = await api.call('POST', '/api/v1/auth/enrollment/totp/setup', { token });
        show({
          title: 'Thiết lập xác thực hai bước',
          description:
            'Bước 3/3 · Thêm tài khoản vào Authenticator, sau đó nhập mã đang hiển thị để hoàn tất.',
          qr: await QRCode.toDataURL(setup.otpauthUri),
          secret: setup.secret,
          fields: [codeField],
          button: 'Xác nhận & hoàn tất',
          submit: async (value) =>
            accept(
              await api.call('POST', '/api/v1/auth/enrollment/totp/verify', {
                enrollmentToken: token,
                code: value.code,
              }),
            ),
        });
      },
    });
  }
  async function accept(result) {
    if (result.requiresEnrollment) {
      await enrollment(result.enrollmentToken);
      return;
    }
    if (result.requiresMfa) {
      show({
        title: 'Xác thực hai bước',
        description: 'Bước 2/2 · Mở ứng dụng Authenticator và nhập mã của tài khoản.',
        fields: [codeField],
        button: 'Xác thực & đăng nhập',
        submit: async (v) =>
          accept(
            await api.call('POST', '/api/v1/auth/mfa/totp/verify', {
              transactionToken: result.transactionToken,
              code: v.code,
            }),
          ),
      });
      return;
    }
    api.session(result);
    try {
      const profile = await api.call('GET', '/api/v1/me');
      setMe(profile);
      setPage('overview');
      setModal(null);
      setCard(null);
      toast('Đăng nhập thành công.');
      const destination = authorizationReturn(window.location.search, window.location.origin);
      if (result.oneTimeRecoveryCodes) {
        if (destination)
          show({
            title: 'Lưu mã khôi phục trước khi tiếp tục',
            secretText: JSON.stringify(result.oneTimeRecoveryCodes, null, 2),
            description: 'Lưu các mã này ở nơi an toàn. Sau đó tiếp tục đăng nhập ứng dụng.',
            button: 'Đã lưu, tiếp tục',
            submit: async () => window.location.assign(destination),
          });
        else secret('Lưu mã khôi phục', result.oneTimeRecoveryCodes);
      } else if (destination) window.location.assign(destination);
    } catch (e) {
      api.clear();
      throw e;
    }
  }
  async function logout() {
    try {
      await api.call('POST', '/api/v1/logout', {});
    } finally {
      api.clear();
      setMe(null);
      setRows([]);
      setModal(null);
      setCardProfile(null);
      setCardRecords(null);
      setPendingReprovision(null);
      setCard(null);
      setVirtualCards([]);
      setSelectedCardId('');
      agent.select(null);
      setPage('overview');
    }
  }
  function resetIdentity() {
    api.clear();
    setMe(null);
    setCard(null);
    setModal(null);
    setCardProfile(null);
    setCardRecords(null);
    setPendingReprovision(null);
    setVirtualCards([]);
    setSelectedCardId('');
    agent.select(null);
  }
  async function cardSignIn(v) {
    const signed = await agent.login(v.username, v.pin);
    await accept(
      await api.call('POST', '/api/v1/auth/smart-card/verify', {
        challengeId: signed.challengeId,
        signature: signed.signature,
      }),
    );
  }
  async function registerPasskey(authenticatorAttachment, residentKey = 'preferred') {
    assertWebAuthnAvailable();
    const options = await api.call('POST', '/api/v1/me/webauthn/registration/options', { residentKey });
    const timeout = options.publicKey.timeout || 120000;
    const signal = webAuthnSignal(timeout);
    const credential = await navigator.credentials.create({
      publicKey: creationOptions(options.publicKey, authenticatorAttachment),
      ...(signal ? { signal } : {}),
    });
    if (!credential) throw { code: 'WEBAUTHN_NO_CREDENTIAL' };
    const result = await api.call(
      'POST',
      '/api/v1/me/webauthn/registration/verify',
      registrationPayload(credential, options.transactionToken),
    );
    await load();
    toast(`Đã thêm ${result.credentialName || 'Passkey'}.`);
  }
  async function passkeySignIn(values) {
    assertWebAuthnAvailable();
    const options = await api.call('POST', '/api/v1/auth/webauthn/options', { username: values.username });
    const timeout = options.publicKey.timeout || 120000;
    const signal = webAuthnSignal(timeout);
    const credential = await navigator.credentials.get({
      publicKey: assertionOptions(options.publicKey),
      ...(signal ? { signal } : {}),
    });
    if (!credential) throw { code: 'WEBAUTHN_NO_CREDENTIAL' };
    await accept(
      await api.call(
        'POST',
        '/api/v1/auth/webauthn/verify',
        assertionPayload(credential, options.transactionToken),
      ),
    );
  }
  async function discoverablePasskeySignIn() {
    assertWebAuthnAvailable();
    api.clear();
    const options = await api.call('POST', '/api/v1/auth/webauthn/discoverable/options', {});
    const timeout = options.publicKey.timeout || 120000;
    const signal = webAuthnSignal(timeout);
    const credential = await navigator.credentials.get({
      publicKey: assertionOptions(options.publicKey),
      ...(signal ? { signal } : {}),
    });
    if (!credential) throw { code: 'WEBAUTHN_NO_CREDENTIAL' };
    await accept(
      await api.call(
        'POST',
        '/api/v1/auth/webauthn/discoverable/verify',
        assertionPayload(credential, options.transactionToken),
      ),
    );
  }
  async function login(v) {
    v = { ...v, username: v.username.trim() };
    api.clear();
    if (loginMode === 'password') await accept(await api.call('POST', '/api/v1/auth/password', v));
    if (loginMode === 'card') await cardSignIn(v);
    if (loginMode === 'otp') {
      const pending = await api.call('POST', '/api/v1/auth/otp/request', v);
      show({
        title: 'Kiểm tra email của bạn',
        description: 'Nhập mã OTP đã gửi đến email đã xác minh. Mã chỉ sử dụng một lần.',
        fields: [codeField],
        button: 'Xác minh & tiếp tục',
        submit: async (value) =>
          accept(
            await api.call('POST', '/api/v1/auth/otp/verify', {
              transactionToken: pending.transactionToken,
              code: value.code,
            }),
          ),
      });
    }
    if (loginMode === 'passkey') await passkeySignIn(v);
  }
  function activate() {
    show({
      title: 'Kích hoạt tài khoản',
      description: 'Bước 1/3 · Nhập token trong lời mời do quản trị viên gửi.',
      fields: [textField('token', 'Token kích hoạt', { type: 'password' })],
      button: 'Tiếp tục thiết lập',
      submit: async (v) => {
        const result = await api.call('POST', '/api/v1/auth/activate', v);
        await enrollment(result.enrollmentToken);
      },
    });
  }
  function recover() {
    show({
      title: 'Khôi phục tài khoản',
      description: 'Sử dụng mã khôi phục đã lưu khi bạn không còn truy cập thiết bị xác thực.',
      fields: [
        textField('username', 'Tên đăng nhập'),
        textField('recoveryCode', 'Mã khôi phục', { type: 'password' }),
      ],
      button: 'Khôi phục & thiết lập lại',
      submit: async (v) => {
        const result = await api.call('POST', '/api/v1/auth/recovery/verify', v);
        await enrollment(result.enrollmentToken);
      },
    });
  }
  function move(next) {
    if (busy) return;
    setPage(next);
    setPagination(0);
    setRows([]);
    setTotal(undefined);
    setMobile(false);
  }
  async function load() {
    const id = ++loadId.current;
    let result;
    if (page === 'overview' && allowed('idp.manage')) {
      result = await api.call('GET', '/api/v1/management/overview');
      if (id === loadId.current) setMetrics(result.data);
      return;
    }
    if (page === 'accounts')
      result = await api.call('GET', `/api/v1/management/resources/account?page=${pagination}&size=50`);
    if (page === 'card') {
      await refreshVirtualCards();
      return;
    }
    if (page === 'sessions') result = await api.call('GET', '/api/v1/me/sessions');
    if (page === 'credentials') result = await api.call('GET', '/api/v1/me/credentials');
    if (page === 'roles') result = await api.call('GET', `/api/v1/roles?page=${pagination}&size=50`);
    if (page === 'keys') result = await api.call('GET', '/api/v1/signing-keys');
    if (page === 'sso') result = await api.call('GET', '/api/v1/sso/clients');
    if (page === 'consents') result = await api.call('GET', '/api/v1/me/consents');
    if (page === 'resources') {
      if (!catalog.length) {
        const c = await api.call('GET', '/api/v1/management/catalog');
        if (id === loadId.current) setCatalog(c.data);
      }
      result = await api.call(
        'GET',
        `/api/v1/management/resources/${endpoint(resource)}?page=${pagination}&size=50`,
      );
    }
    if (result && id === loadId.current) {
      setRows(
        page === 'sessions' ? (result.data || []).map((row) => sessionForDisplay(row)) : result.data || [],
      );
      setTotal(result.totalElements);
    }
  }
  useEffect(() => {
    if (me) run(load);
    return () => {
      loadId.current++;
    };
  }, [page, pagination, resource, me, transport]);
  async function ssoClientForm(row) {
    const existing = row ? await api.call('GET', `/api/v1/sso/clients/${endpoint(row.id)}`) : null;
    show({
      title: existing ? 'Cập nhật ứng dụng SSO' : 'Đăng ký ứng dụng SSO',
      description:
        'Chỉ đăng ký ứng dụng nội bộ tin cậy. Các thông tin trong phạm vi được chọn sẽ được chia sẻ khi người dùng đăng nhập ứng dụng.',
      wide: true,
      initial: existing
        ? {
            clientId: existing.client_id,
            clientName: existing.client_name,
            clientType: existing.client_type,
            redirectUris: existing.redirectUris.join('\n'),
            postLogoutRedirectUris: existing.postLogoutRedirectUris.join('\n'),
            scopes: existing.scopes.join(' '),
            status: existing.status,
          }
        : {
            clientId: 'sso-demo',
            clientName: 'Cổng dịch vụ KMA',
            clientType: 'PUBLIC',
            redirectUris: 'http://localhost:3001/auth/callback',
            postLogoutRedirectUris: 'http://localhost:3001/auth/logged-out',
            scopes: 'openid profile email offline_access',
            status: 'ACTIVE',
          },
      fields: [
        textField('clientId', 'Mã ứng dụng'),
        textField('clientName', 'Tên ứng dụng'),
        textField('clientType', 'Loại ứng dụng', {
          options: [
            { value: 'PUBLIC', label: 'Public — dùng PKCE' },
            { value: 'CONFIDENTIAL', label: 'Confidential — có secret tại máy chủ' },
          ],
        }),
        textField('redirectUris', 'Địa chỉ nhận kết quả đăng nhập — mỗi dòng một địa chỉ', {
          type: 'textarea',
        }),
        textField('postLogoutRedirectUris', 'Địa chỉ sau đăng xuất — mỗi dòng một địa chỉ', {
          type: 'textarea',
          required: false,
        }),
        textField(
          'scopes',
          'Phạm vi: openid, profile, email, phone, offline_access — cách nhau bằng dấu cách',
        ),
        textField('status', 'Trạng thái', {
          options: [
            { value: 'ACTIVE', label: 'Hoạt động' },
            { value: 'DISABLED', label: 'Vô hiệu hóa' },
          ],
        }),
      ],
      button: 'Lưu ứng dụng',
      submit: async (values) => {
        const list = (value) =>
          (value || '')
            .split(/\r?\n/)
            .map((item) => item.trim())
            .filter(Boolean);
        const result = await api.call(
          existing ? 'PATCH' : 'POST',
          existing ? `/api/v1/sso/clients/${endpoint(existing.id)}` : '/api/v1/sso/clients',
          {
            ...values,
            requirePkce: true,
            scopes: values.scopes.trim().split(/\s+/),
            redirectUris: list(values.redirectUris),
            postLogoutRedirectUris: list(values.postLogoutRedirectUris),
          },
        );
        await load();
        if (result.clientSecret) secret('Lưu secret ứng dụng — chỉ hiển thị một lần', result.clientSecret);
        else toast('Đã lưu cấu hình ứng dụng SSO.');
      },
    });
  }
  async function accountForm() {
    show({
      title: 'Tạo tài khoản mới',
      description:
        'Thông tin cơ bản để tạo hồ sơ. Sau khi tạo, gửi lời mời kích hoạt hoặc gán thẻ cho người dùng.',
      fields: [
        textField('username', 'Tên đăng nhập'),
        textField('displayName', 'Họ và tên'),
        textField('email', 'Email', { type: 'email' }),
      ],
      button: 'Tạo tài khoản',
      submit: async (v) => {
        await api.call('POST', '/api/v1/accounts', v);
        await load();
        toast('Đã tạo tài khoản. Hãy gửi lời mời kích hoạt.');
      },
    });
  }
  function accountAction(row, action, method = 'POST') {
    const titles = { lock: 'Khóa tài khoản', unlock: 'Mở khóa tài khoản', sessions: 'Thu hồi mọi phiên' };
    confirm(
      titles[action],
      `Áp dụng cho ${row.username}. ${action === 'lock' ? 'Người dùng sẽ không thể đăng nhập.' : action === 'sessions' ? 'Người dùng phải đăng nhập lại trên mọi thiết bị.' : ''}`,
      async () => {
        await api.call(method, `/api/v1/accounts/${endpoint(row.id)}/${action}`, {});
        await load();
      },
      action !== 'unlock',
    );
  }
  async function invite(row, reset = false) {
    if (reset) {
      show({
        title: `Thiết lập lại MFA · ${row.username}`,
        description: 'Thu hồi các phương thức xác thực và phiên hiện tại. Sau đó gửi lời mời thiết lập lại.',
        danger: true,
        fields: [textField('reason', 'Lý do', { minLength: 5, maxLength: 500, type: 'textarea' })],
        submit: async (v) => {
          const r = await api.call('POST', `/api/v1/accounts/${endpoint(row.id)}/mfa/reset`, v);
          if (r.oneTimeActivationToken) secret('Token thiết lập lại', r.oneTimeActivationToken);
          else toast('Đã xếp hàng email thiết lập lại.');
          await load();
        },
      });
      return;
    }
    const r = await api.call('POST', `/api/v1/accounts/${endpoint(row.id)}/activation-invite`, {});
    if (r.oneTimeActivationToken) secret('Token kích hoạt cho môi trường lab', r.oneTimeActivationToken);
    else toast('Đã xếp hàng email kích hoạt.');
  }
  async function refreshVirtualCards() {
    if (transport !== 'SIMULATOR') return;
    setMissingBindings([]);
    const result = await agent.cards();
    setVirtualCards(result.data);
    if (allowed('card.inventory.read') && allowed('card.manage')) {
      const view = await api.call('GET', '/api/v1/smart-cards/agent-view');
      setMissingBindings(missingCardBindings(view, result.data));
    }
    const selected =
      result.data.find((item) => item.cardIdentifier === selectedCardId) ||
      result.data.find((item) => item.status === 'FREE') ||
      result.data[0];
    const id = selected?.cardIdentifier || '';
    setSelectedCardId(id);
    agent.select(id || null);
    if (!selected || card?.cardIdentifier !== id) {
      setCard(null);
      setCardProfile(null);
    }
  }
  function chooseVirtualCard(id) {
    setSelectedCardId(id);
    agent.select(id);
    setCard(null);
    setCardProfile(null);
  }
  function returnVirtualCard(item) {
    confirm(
      'Gỡ và trả thẻ về kho',
      'Thu hồi liên kết và kết thúc các phiên của người nhận. Thẻ sẽ chờ quản trị viên làm sạch bằng PUK trước khi cấp lại.',
      async () => {
        await api.call('POST', `/api/v1/smart-cards/${endpoint(item.cardIdentifier)}/return`, {});
        await refreshVirtualCards();
      },
    );
  }
  async function readCard() {
    setCard(null);
    setCardProfile(null);
    if (transport === 'SIMULATOR' && !selectedCardId) throw { code: 'CARD_NOT_ASSIGNED' };
    const result = await agent.identity(transport);
    setCard(result);
    setVirtualCards((items) =>
      items.map((item) =>
        Object.hasOwn(item, 'active')
          ? { ...item, active: item.cardIdentifier === result.cardIdentifier }
          : item,
      ),
    );
    toast('Đã đọc thẻ. Hãy đối chiếu fingerprint trước khi gán.');
  }
  async function requireCurrentCard(identity, mode = transport) {
    const current = await agent.identity(mode);
    if (
      current.cardIdentifier !== identity.cardIdentifier ||
      current.publicKeySpki !== identity.publicKeySpki
    )
      throw { code: 'CARD_CHANGED' };
  }
  function readCardProfile() {
    const identity = card;
    show({
      title: 'Đọc hồ sơ trên thẻ',
      description: 'Nhập PIN của thẻ để mở khóa dữ liệu hồ sơ và ảnh.',
      fields: [pinField('pin', 'PIN thẻ')],
      button: 'Đọc hồ sơ',
      submit: async (values) => {
        await requireCurrentCard(identity);
        setCardProfile(await agent.profile(values.pin));
      },
    });
  }

  function recoverCardPin() {
    const identity = card;
    show({
      title: 'Đặt lại PIN bằng PUK',
      description: 'Mở khóa PIN và đặt PIN mới. Giữ nguyên hồ sơ, ảnh, định danh và khóa RSA.',
      fields: [
        textField('adminPuk', 'PUK hiện tại', { type: 'password' }),
        pinField('newPin', 'PIN mới'),
        pinField('confirmPin', 'Nhập lại PIN mới'),
      ],
      button: 'Đặt lại PIN',
      submit: async (values) => {
        if (values.newPin !== values.confirmPin) throw { code: 'PIN_CONFIRMATION_MISMATCH' };
        await requireCurrentCard(identity);
        await agent.recoverPin(values.adminPuk, values.newPin);
        toast('Đã mở khóa và đặt lại PIN. Dữ liệu được giữ nguyên.');
      },
    });
  }

  function changeCardPuk() {
    const identity = card;
    show({
      title: 'Đổi PUK phục hồi',
      description: 'Lưu PUK mới ở nơi an toàn. PUK dùng để khôi phục PIN và quản trị dữ liệu thẻ.',
      initial: { newPuk: freshPuk() },
      fields: [
        textField('adminPuk', 'PUK hiện tại', { type: 'password' }),
        textField('newPuk', 'PUK mới — hãy lưu lại', { minLength: 16, maxLength: 16 }),
      ],
      button: 'Đổi PUK',
      submit: async (values) => {
        await requireCurrentCard(identity);
        await agent.changePuk(values.adminPuk, values.newPuk);
        toast('Đã đổi PUK. PIN và dữ liệu được giữ nguyên.');
      },
    });
  }

  function provisionCardProfile() {
    const identity = card;
    show({
      title: 'Nạp hồ sơ lên thẻ',
      initial: {
        userCode: cardProfile?.userCode || '',
        fullName: cardProfile?.fullName || '',
        orgUnit: cardProfile?.orgUnit || '',
      },
      description:
        'Dành cho vai trò có quyền Quản lý cấp phát thẻ hoặc Quản trị toàn hệ thống. Thẻ mã hóa hồ sơ trước khi lưu; cần PUK quản trị của thẻ để xác nhận.',
      fields: [
        textField('userCode', 'Mã người dùng (tên đăng nhập)'),
        textField('fullName', 'Họ và tên'),
        textField('orgUnit', 'Đơn vị', { required: false }),
        textField('portrait', 'Ảnh chân dung', { type: 'portrait', required: false }),
        textField('adminPuk', 'Admin PUK', { type: 'password' }),
      ],
      button: 'Nạp hồ sơ',
      submit: async (v) => {
        await requireCurrentCard(identity);
        const { adminPuk, userCode, fullName, orgUnit } = v;
        setPhotoProgress(0);
        try {
          setCardProfile(
            await agent.provision(
              adminPuk,
              {
                userCode,
                fullName,
                orgUnit: orgUnit || '',
                issuedAt: new Date().toISOString(),
                ...(v.portrait?.photoBase64 ? { photoBase64: v.portrait.photoBase64 } : {}),
              },
              setPhotoProgress,
            ),
          );
        } finally {
          setPhotoProgress(null);
        }
        toast('Đã nạp và đọc lại hồ sơ trên thẻ.');
      },
    });
  }
  async function loadCardRecords() {
    const [cards, history] = await Promise.all([
      api.call('GET', '/api/v1/me/smart-cards'),
      api.call('GET', '/api/v1/me/smart-cards/history'),
    ]);
    setCardRecords({ cards: cards.data, history: history.data });
  }
  async function enrollCard() {
    const slot = virtualCards.find((item) => item.cardIdentifier === card.cardIdentifier);
    if (slot && slot.status !== 'FREE')
      throw { code: slot.status === 'ASSIGNED' ? 'CARD_ALREADY_ASSIGNED' : 'CARD_IDENTIFIER_RETIRED' };
    const existing = await api.call(
      'GET',
      `/api/v1/smart-cards/lookup?cardIdentifier=${encodeURIComponent(card.cardIdentifier)}`,
    );
    if (existing.assigned) throw { code: 'CARD_ALREADY_ASSIGNED' };
    const accounts = [];
    let page = 0;
    while (true) {
      const result = await api.call('GET', `/api/v1/smart-cards/assignable-accounts?page=${page++}`);
      accounts.push(...result.data);
      if (accounts.length >= result.totalElements || result.data.length < 100) break;
    }
    const identity = card;
    show({
      title: 'Gán thẻ cho tài khoản',
      description:
        'Nạp hồ sơ với mã người dùng trùng tên đăng nhập trước khi gán. Mỗi tài khoản có tối đa một thẻ hoạt động.',
      initial: { newPuk: freshPuk() },
      fields: [
        textField('account', 'Tài khoản', {
          options: accounts.map((account) => ({
            value: account.id,
            label: `${account.username} · ${statuses[account.status] || account.status}`,
          })),
        }),
        pinField('pin', 'PIN hiện tại của thẻ'),
        textField('adminPuk', 'PUK hiện tại', { type: 'password' }),
        textField('newPuk', 'PUK riêng cho lần cấp mới — hãy lưu lại', { minLength: 16, maxLength: 16 }),
      ],
      button: 'Xác nhận gán thẻ',
      submit: async (values) => {
        const target = accounts.find((account) => account.id === values.account);
        if (!target || target.has_active_card) throw { code: 'ACCOUNT_ALREADY_HAS_ACTIVE_CARD' };
        await requireCurrentCard(identity);
        const profile = await agent.profile(values.pin);
        if (!profile.provisioned || profile.userCode !== target.username)
          throw { code: 'CARD_PROFILE_OWNER_MISMATCH' };
        await agent.changePuk(values.adminPuk, values.newPuk);
        await api.call('POST', `/api/v1/accounts/${endpoint(target.id)}/smart-cards`, {
          cardIdentifier: identity.cardIdentifier,
          publicKeySpki: identity.publicKeySpki,
          transport,
        });
        setCard(null);
        setCardProfile(null);
        await refreshVirtualCards();
        toast('Đã cấp thẻ. PUK của thẻ đã đổi sang giá trị vừa xác nhận.');
      },
    });
  }

  async function doReprovision(accountId, newIdentity, oldCardIdentifier, transport, reason, initialPin) {
    await requireCurrentCard(newIdentity, transport);
    const challenge = await api.call(
      'POST',
      `/api/v1/accounts/${endpoint(accountId)}/smart-cards/enrollment-challenge`,
      { cardIdentifier: newIdentity.cardIdentifier, publicKeySpki: newIdentity.publicKeySpki, transport },
    );
    const signed = await agent.sign(challenge.payload, initialPin, transport);
    return await api.call('POST', `/api/v1/accounts/${endpoint(accountId)}/smart-cards/reprovision`, {
      oldCardIdentifier,
      challengeId: challenge.challengeId,
      cardIdentifier: newIdentity.cardIdentifier,
      publicKeySpki: newIdentity.publicKeySpki,
      transport,
      popSignature: signed.signature,
      reason,
    });
  }
  async function reprovisionCard() {
    const oldIdentity = await agent.identity(transport);
    const lookup = await api.call(
      'GET',
      `/api/v1/smart-cards/lookup?cardIdentifier=${encodeURIComponent(oldIdentity.cardIdentifier)}`,
    );
    const accounts = [];
    let page = 0;
    while (true) {
      const result = await api.call('GET', `/api/v1/smart-cards/assignable-accounts?page=${page++}`);
      accounts.push(...result.data);
      if (accounts.length >= result.totalElements || result.data.length < 100) break;
    }
    show({
      title: 'Xóa và cấp lại thẻ',
      description:
        'Thu hồi liên kết cũ, xóa hồ sơ và ảnh, sinh định danh và khóa mới, rồi cấp cho tài khoản đã chọn. Nếu chỉ quên PIN, hãy dùng Đặt lại PIN bằng PUK.',
      danger: true,
      wide: true,
      initial: { newPuk: freshPuk() },
      fields: [
        textField('account', 'Người nhận', {
          options: accounts
            .filter((account) => !account.has_active_card || account.id === lookup.accountId)
            .map((account) => ({
              value: account.id,
              label: `${account.username} · ${statuses[account.status] || account.status}`,
            })),
        }),
        textField('fullName', 'Họ và tên'),
        textField('orgUnit', 'Đơn vị', { required: false }),
        textField('portrait', 'Ảnh chân dung mới', { type: 'portrait', required: false }),
        textField('adminPuk', 'PUK hiện tại', { type: 'password' }),
        pinField('initialPin', 'PIN cho người nhận mới'),
        textField('newPuk', 'PUK mới — hãy lưu lại', { minLength: 16, maxLength: 16 }),
        textField('reason', 'Lý do cấp lại', { required: false, maxLength: 255 }),
      ],
      button: 'Xóa và cấp lại',
      submit: async (values) => {
        const target = accounts.find((account) => account.id === values.account);
        if (!target) throw { code: 'VALIDATION_ERROR' };
        if (target.has_active_card && target.id !== lookup.accountId)
          throw { code: 'ACCOUNT_ALREADY_HAS_ACTIVE_CARD' };
        await requireCurrentCard(oldIdentity);
        await agent.validateReset(values.adminPuk, values.initialPin, values.newPuk);
        if (lookup.assigned) {
          await api.call('POST', `/api/v1/smart-cards/${endpoint(oldIdentity.cardIdentifier)}/return`, {});
        }
        const newIdentity = await agent.reset(values.adminPuk, values.initialPin, values.newPuk);
        setCard(newIdentity);
        setCardProfile(null);
        setSelectedCardId(newIdentity.cardIdentifier);
        agent.select(newIdentity.cardIdentifier);
        const pending = {
          accountId: target.id,
          newIdentity,
          oldCardIdentifier: oldIdentity.cardIdentifier,
          transport,
          reason: values.reason || '',
          profile: {
            userCode: target.username,
            fullName: values.fullName,
            orgUnit: values.orgUnit || '',
            issuedAt: new Date().toISOString(),
            ...(values.portrait?.photoBase64 ? { photoBase64: values.portrait.photoBase64 } : {}),
          },
        };
        setPendingReprovision(pending);
        setCardProfile(await agent.provision(values.newPuk, pending.profile));
        setPendingReprovision({ ...pending, profile: null });
        await doReprovision(
          target.id,
          newIdentity,
          oldIdentity.cardIdentifier,
          transport,
          pending.reason,
          values.initialPin,
        );
        setPendingReprovision(null);
        await refreshVirtualCards();
        toast('Đã xóa dữ liệu cũ và cấp thẻ cho người nhận mới.');
      },
    });
  }
  function retryReprovision() {
    const pending = pendingReprovision;
    if (!pending) return;
    show({
      title: 'Tiếp tục nạp lại thẻ',
      description: 'Giữ đúng thẻ vừa reset trong đầu đọc. Hệ thống sẽ tiếp tục từ bước chưa hoàn thành.',
      fields: [
        pinField('initialPin', 'PIN mới của thẻ'),
        ...(pending.profile ? [textField('adminPuk', 'Admin PUK', { type: 'password' })] : []),
      ],
      button: 'Tiếp tục',
      submit: async (v) => {
        await requireCurrentCard(pending.newIdentity, pending.transport);
        if (pending.profile) {
          setCardProfile(await agent.provision(v.adminPuk, pending.profile));
          setPendingReprovision({ ...pending, profile: null });
        }
        await doReprovision(
          pending.accountId,
          pending.newIdentity,
          pending.oldCardIdentifier,
          pending.transport,
          pending.reason,
          v.initialPin,
        );
        setPendingReprovision(null);
        toast('Đã hoàn tất cấp lại thẻ và đồng bộ với máy chủ.');
      },
    });
  }
  async function replaceTotp() {
    const setup = await api.call('POST', '/api/v1/me/totp/setup', {});
    show({
      title: 'Thay ứng dụng Authenticator',
      description: 'Quét QR và nhập mã để kích hoạt. Sau khi hoàn tất, bạn cần đăng nhập lại.',
      qr: await QRCode.toDataURL(setup.otpauthUri),
      secret: setup.secret,
      fields: [codeField],
      button: 'Xác nhận thay đổi',
      submit: async (v) => {
        await api.call('POST', '/api/v1/me/totp/verify', { credentialId: setup.credentialId, code: v.code });
        resetIdentity();
        toast('Đã thay TOTP. Hãy đăng nhập lại.');
      },
    });
  }
  function renameCredential(row) {
    show({
      title: 'Đổi tên phương thức',
      description: 'Tên này chỉ giúp bạn phân biệt các phương thức trong tài khoản.',
      initial: { credentialName: row.credential_name || '' },
      fields: [textField('credentialName', 'Tên phương thức', { minLength: 1, maxLength: 80 })],
      button: 'Lưu tên',
      submit: async (v) => {
        await api.call('PATCH', `/api/v1/me/credentials/${endpoint(row.id)}`, {
          credentialName: v.credentialName.trim(),
        });
        await load();
        toast('Đã đổi tên phương thức.');
      },
    });
  }
  function credentialDetails(row) {
    const fields = [
      'id',
      'authenticator_class',
      'transport',
      'aaguid',
      'resident_key',
      'backup_eligible',
      'backup_state',
      'registered_at',
      'last_used_at',
      'expires_at',
      'revoked_at',
    ];
    show({
      title: row.credential_name || 'Chi tiết phương thức',
      content: (
        <dl>
          {fields.map((key) => (
            <React.Fragment key={key}>
              <dt>{pretty(key)}</dt>
              <dd>{cell(row[key])}</dd>
            </React.Fragment>
          ))}
        </dl>
      ),
    });
  }
  async function rolePermissions(row) {
    const [all, current] = await Promise.all([
      api.call('GET', '/api/v1/permissions'),
      api.call('GET', `/api/v1/roles/${endpoint(row.id)}`),
    ]);
    let selected = new Set(current.permissions.map((p) => p.id));
    show({
      title: `Quyền của ${row.role_name}`,
      description:
        'Chọn công việc mà vai trò này được phép thực hiện, rồi cấp vai trò cho tài khoản ở trang Tài khoản. Quản trị toàn hệ thống bao gồm mọi quyền. Nạp hồ sơ thẻ dùng quyền Quản lý phương thức xác thực và thẻ, đồng thời cần PUK.',
      content: <PermissionPicker items={all.data} initial={selected} onChange={(v) => (selected = v)} />,
      button: 'Lưu tập quyền',
      submit: async () => {
        await api.call('PUT', `/api/v1/roles/${endpoint(row.id)}/permissions`, {
          permissionIds: [...selected],
        });
        toast('Đã cập nhật quyền của vai trò.');
      },
    });
  }
  async function assignments(row) {
    const r = await api.call('GET', `/api/v1/accounts/${endpoint(row.id)}/role-assignments`);
    show({
      title: `Vai trò · ${row.username}`,
      wide: true,
      content: (
        <DataTable
          rows={r.data}
          actions={(a) =>
            allowed('role.assign') && (
              <Btn
                kind="text-danger"
                onClick={() =>
                  confirm(
                    'Thu hồi vai trò',
                    `Thu hồi phân quyền ${a.role_name || a.role_code || a.id} của ${row.username}?`,
                    async () => {
                      await api.call('DELETE', `/api/v1/role-assignments/${endpoint(a.id)}`, {});
                    },
                  )
                }
              >
                Thu hồi
              </Btn>
            )
          }
        />
      ),
    });
  }
  async function assignRole(row) {
    const roles = [];
    let p = 0;
    while (true) {
      const r = await api.call('GET', `/api/v1/roles?page=${p++}&size=100`);
      roles.push(...r.data);
      if (r.data.length < 100) break;
    }
    show({
      title: `Cấp vai trò · ${row.username}`,
      description: 'Để trống phạm vi để cấp toàn hệ thống; hoặc nhập một tổ chức / ứng dụng.',
      fields: [
        textField('roleId', 'Vai trò', {
          options: roles.map((r) => ({ value: r.id, label: r.role_name || r.role_code })),
        }),
        textField('organizationId', 'Mã tổ chức', { required: false }),
        textField('applicationId', 'Mã ứng dụng', { required: false }),
      ],
      submit: async (v) => {
        if (v.organizationId && v.applicationId) throw { code: 'AMBIGUOUS_ROLE_SCOPE' };
        await api.call(
          'POST',
          `/api/v1/accounts/${endpoint(row.id)}/role-assignments`,
          Object.fromEntries(Object.entries(v).filter(([, v]) => v)),
        );
        toast('Đã cấp vai trò.');
      },
    });
  }
  function resourceForm(row) {
    const entry = catalog.find((c) => c.table === resource);
    const writable = entry.columns.filter((k) => !['id', 'created_at', 'updated_at'].includes(k));
    show({
      title: row ? 'Cập nhật bản ghi' : 'Thêm bản ghi',
      description: `${pretty(resource)} · Chỉ nhập các trường cần lưu. Giá trị JSON như true, false, số và null sẽ giữ đúng kiểu dữ liệu.`,
      wide: true,
      initial: row
        ? Object.fromEntries(
            writable
              .filter((k) => row[k] != null)
              .map((k) => [k, typeof row[k] === 'string' ? row[k] : JSON.stringify(row[k])]),
          )
        : {},
      fields: writable.map((k) =>
        textField(k, pretty(k), {
          required: !row && entry.required.includes(k),
          hint: k.endsWith('_id') ? 'Mã UUID của bản ghi liên quan.' : undefined,
        }),
      ),
      button: 'Lưu bản ghi',
      submit: async (v) => {
        const payload = {};
        for (const [k, value] of Object.entries(v)) {
          if (row && String(value) === (typeof row[k] === 'string' ? row[k] : JSON.stringify(row[k])))
            continue;
          if (value === '') continue;
          let parsed = value;
          if (/^(true|false|null|-?\d+(\.\d+)?)$/.test(value)) parsed = JSON.parse(value);
          payload[k] = parsed;
        }
        if (!Object.keys(payload).length) throw { code: 'INVALID_FIELDS' };
        await api.call(
          row ? 'PATCH' : 'POST',
          `/api/v1/management/resources/${endpoint(resource)}${row ? '/' + endpoint(row.id) : ''}`,
          payload,
        );
        await load();
        toast('Đã lưu bản ghi.');
      },
    });
  }

  const disabled = busy;
  const currentNav = nav.find((n) => n[0] === page);
  const descriptions = {
    overview: 'Theo dõi định danh và truy cập, trong một không gian rõ ràng.',
    accounts: 'Quản lý tài khoản, kích hoạt và quyền truy cập của người dùng.',
    card: 'Kết nối, xác minh và quản lý thẻ theo từng bước.',
    credentials: 'Quản lý các phương thức giúp bảo vệ tài khoản của bạn.',
    sessions: 'Kiểm tra các thiết bị và chủ động kết thúc phiên truy cập.',
    roles: 'Tổ chức vai trò và kiểm soát quyền trong hệ thống.',
    keys: 'Theo dõi và quản lý vòng đời khóa ký xác thực.',
    sso: 'Kết nối ứng dụng nội bộ với đăng nhập tập trung SmartCard.',
    consents: 'Xem và thu hồi quyền truy cập của các ứng dụng đã đăng nhập.',
    resources: 'Tra cứu và cập nhật các tài nguyên cấu hình nâng cao.',
    guide: 'Bắt đầu nhanh và thực hiện các quy trình thường dùng.',
  };
  return (
    <>
      <div className={`app-shell ${!me ? 'guest' : ''}`}>
        <aside className={`sidebar ${mobile ? 'open' : ''}`}>
          <a
            href="#"
            className="brand"
            onClick={(e) => {
              e.preventDefault();
              if (me) move('overview');
            }}
          >
            <span className="brand-icon">
              <ShieldCheck size={25} />
            </span>
            <span>
              KMA Identity<small>TRUST STARTS HERE</small>
            </span>
          </a>
          <div className="workspace-label">KHÔNG GIAN LÀM VIỆC</div>
          <nav>
            {nav
              .filter((n) => me && (!n[3] || allowed(n[3])))
              .map(([key, label, Icon]) => (
                <button
                  key={key}
                  className={page === key ? 'selected' : ''}
                  onClick={() => move(key)}
                  disabled={busy}
                >
                  <Icon size={19} />
                  <span>{label}</span>
                  {page === key && <i />}
                </button>
              ))}
          </nav>
          <div className="sidebar-bottom">
            <div className="security-note">
              <ShieldCheck size={21} />
              <strong>An toàn từ mỗi lần truy cập</strong>
              <p>Quản lý định danh và xác thực tập trung.</p>
            </div>
            <div className="sidebar-foot">
              <span className="mini-logo">K</span>
              <div>
                Học viện Kỹ thuật Mật mã<small>Identity & Access Management</small>
              </div>
            </div>
          </div>
        </aside>
        {mobile && <div className="scrim" onClick={() => setMobile(false)} />}
        <div className="main-shell">
          <header className="topbar">
            <div className="topbar-left">
              <button
                className="icon-btn mobile-menu"
                aria-label="Mở điều hướng"
                onClick={() => setMobile(!mobile)}
              >
                <Menu size={22} />
              </button>
              <span className="muted">Không gian làm việc</span>
              <ChevronRight size={14} />
              <strong>{me ? currentNav[1] : 'Đăng nhập'}</strong>
            </div>
            <div className="topbar-right">
              <button
                className={`connection ${connection}`}
                onClick={() =>
                  run(async () => {
                    try {
                      await checkConnection();
                      toast('Máy chủ đang sẵn sàng.');
                    } catch (e) {
                      setConnection('down');
                      throw e;
                    }
                  })
                }
                disabled={busy}
              >
                <i />
                {connection === 'up'
                  ? 'Máy chủ sẵn sàng'
                  : connection === 'checking'
                    ? 'Đang kết nối'
                    : 'Mất kết nối'}
              </button>
              {me && (
                <>
                  <span className="avatar">{(me.data?.username || 'U').slice(0, 2).toUpperCase()}</span>
                  <div className="user-name">
                    {me.data?.username}
                    <small>{allowed('idp.manage') ? 'Quản trị viên' : 'Thành viên'}</small>
                  </div>
                  <button
                    aria-label="Đăng xuất"
                    title="Đăng xuất"
                    className="icon-btn"
                    disabled={busy}
                    onClick={() => run(logout, 'Đã đăng xuất.')}
                  >
                    <LogOut size={18} />
                  </button>
                </>
              )}
            </div>
          </header>
          <main>
            {!me ? (
              <div className="login-layout">
                <section className="login-intro">
                  <span className="eyebrow">KMA IDENTITY PLATFORM</span>
                  <h1>
                    Một định danh.
                    <br />
                    Kết nối an toàn.
                  </h1>
                  <p>
                    Truy cập hệ thống của bạn với các phương thức xác thực đáng tin cậy, trong một trải nghiệm
                    đơn giản.
                  </p>
                  <div className="identity-art">
                    <div className="art-orbit one" />
                    <div className="art-orbit two" />
                    <div className="art-shield">
                      <Fingerprint size={85} strokeWidth={1.1} />
                    </div>
                    <div className="art-tag">
                      <CheckCircle2 size={19} /> Danh tính được bảo vệ
                    </div>
                    <div className="art-dot" />
                  </div>
                  <div className="intro-points">
                    <span>
                      <ShieldCheck size={18} /> Xác thực nhiều lớp
                    </span>
                    <span>
                      <KeyRound size={18} /> Kiểm soát truy cập
                    </span>
                  </div>
                </section>
                <section className="login-card">
                  <span className="badge green">
                    <i /> CỔNG TRUY CẬP AN TOÀN
                  </span>
                  <h2>Chào mừng trở lại</h2>
                  <p className="muted">Chọn phương thức và đăng nhập để tiếp tục.</p>
                  <div className="segmented">
                    {[
                      ['password', 'Mật khẩu'],
                      ['otp', 'Email OTP'],
                      ['card', 'Thẻ thông minh'],
                      ['passkey', 'Passkey'],
                    ].map(([key, label]) => (
                      <button
                        key={key}
                        disabled={busy}
                        className={loginMode === key ? 'active' : ''}
                        onClick={() => setLoginMode(key)}
                      >
                        {label}
                      </button>
                    ))}
                  </div>
                  <LoginForm
                    key={loginMode}
                    mode={loginMode}
                    busy={busy}
                    transport={transport}
                    setTransport={setTransport}
                    submit={(v) => run(() => login(v))}
                  />
                  <button
                    type="button"
                    className="text-link discoverable-login"
                    disabled={busy}
                    onClick={() => run(discoverablePasskeySignIn)}
                  >
                    Đăng nhập bằng Passkey không cần tên đăng nhập
                  </button>
                  <div className="login-links">
                    <button disabled={busy} onClick={activate}>
                      Kích hoạt tài khoản <ArrowUpRight size={14} />
                    </button>
                    <button disabled={busy} onClick={recover}>
                      Khôi phục truy cập
                    </button>
                  </div>
                  <div className="login-help">
                    <CircleHelp size={17} />
                    <span>
                      {loginMode === 'card'
                        ? 'Cần đầu đọc thẻ hoặc Oracle Simulator và dịch vụ web cục bộ đang chạy.'
                        : loginMode === 'passkey'
                          ? 'Nhập tên đăng nhập, sau đó xác nhận bằng Passkey hoặc Security Key.'
                          : 'Lần đầu sử dụng? Nhờ quản trị viên tạo tài khoản và gửi lời mời kích hoạt.'}
                    </span>
                  </div>
                </section>
              </div>
            ) : (
              <>
                <div className="page-heading">
                  <div>
                    <span className="eyebrow">QUẢN LÝ ĐỊNH DANH & TRUY CẬP</span>
                    <h1>{currentNav[1]}</h1>
                    <p>{descriptions[page]}</p>
                  </div>
                  {!['card', 'guide'].includes(page) && (
                    <Btn icon={RefreshCw} disabled={disabled} onClick={() => run(load)}>
                      {busy ? 'Đang tải…' : 'Làm mới'}
                    </Btn>
                  )}
                </div>
                {page === 'overview' && (
                  <>
                    <section className="welcome-banner">
                      <div>
                        <span className="eyebrow">CHÀO MỪNG TRỞ LẠI</span>
                        <h2>
                          Xin chào, {me.data?.username} <span className="welcome-dot">✦</span>
                        </h2>
                        <p>Mỗi truy cập an toàn bắt đầu từ một định danh được bảo vệ.</p>
                        <Btn
                          kind="white"
                          icon={ArrowRight}
                          onClick={() => move(allowed('idp.manage') ? 'accounts' : 'credentials')}
                        >
                          {allowed('idp.manage') ? 'Quản lý tài khoản' : 'Bảo vệ tài khoản'}
                        </Btn>
                      </div>
                      <div className="banner-symbol">
                        <ShieldCheck size={110} strokeWidth={1} />
                      </div>
                    </section>
                    {allowed('idp.manage') && (
                      <div className="metric-grid">
                        {['account', 'credential', 'application', 'idp_session'].map((key, i) => {
                          const Icon = [Users, Fingerprint, Layers, Monitor][i];
                          return (
                            <div className="metric" key={key}>
                              <div className="metric-top">
                                <span>{pretty(key)}</span>
                                <Icon size={20} />
                              </div>
                              <strong>{metrics[key] ?? '—'}</strong>
                              <small>Tổng số bản ghi trong hệ thống</small>
                            </div>
                          );
                        })}
                      </div>
                    )}
                    <div className="section-title">
                      <h2>Thao tác nhanh</h2>
                      <span>Những việc thường dùng, ngay trong tầm tay</span>
                    </div>
                    <div className="quick-grid">
                      {[
                        [
                          allowed('idp.manage') ? 'accounts' : 'credentials',
                          Users,
                          allowed('idp.manage') ? 'Quản lý người dùng' : 'Bảo mật tài khoản',
                          'Xem thông tin và cập nhật quyền truy cập.',
                        ],
                        [
                          'card',
                          CreditCard,
                          'Kết nối thẻ thông minh',
                          'Đọc thẻ, gán tài khoản và quản lý PIN.',
                        ],
                        [
                          'sessions',
                          Monitor,
                          'Kiểm tra phiên truy cập',
                          'Xem và thu hồi các phiên đăng nhập.',
                        ],
                      ].map(([key, Icon, title, desc]) => (
                        <button key={key} className="quick-card" onClick={() => move(key)}>
                          <div className="quick-icon">
                            <Icon size={23} />
                          </div>
                          <h3>{title}</h3>
                          <p>{desc}</p>
                          <span>
                            Mở quản lý <ArrowUpRight size={15} />
                          </span>
                        </button>
                      ))}
                    </div>
                    <div className="callout horizontal">
                      <ShieldCheck size={24} />
                      <div>
                        <strong>Bạn đang kiểm soát quyền truy cập của mình</strong>
                        <p>
                          Kiểm tra phương thức xác thực và các phiên đang hoạt động để giữ tài khoản an toàn.
                        </p>
                      </div>
                      <Btn icon={ArrowRight} onClick={() => move('guide')}>
                        Xem hướng dẫn
                      </Btn>
                    </div>
                  </>
                )}
                {page === 'accounts' && (
                  <>
                    <div className="section-title">
                      <h2>
                        Danh sách tài khoản <span className="count">{total ?? rows.length}</span>
                      </h2>
                      {allowed('account.create') && (
                        <Btn kind="primary" icon={Plus} disabled={disabled} onClick={accountForm}>
                          Tạo tài khoản
                        </Btn>
                      )}
                    </div>
                    <DataTable
                      rows={rows}
                      busy={busy}
                      columns={['username', 'status', 'created_at', 'id']}
                      actions={(r) => (
                        <details className="row-menu" onToggle={positionMenu}>
                          <summary aria-label={`Thao tác ${r.username}`}>
                            Thao tác <ChevronRight size={13} />
                          </summary>
                          <div>
                            {allowed('account.lock') && (
                              <button
                                disabled={busy || r.status === 'LOCKED'}
                                onClick={() => accountAction(r, 'lock')}
                              >
                                Khóa tài khoản
                              </button>
                            )}
                            {allowed('account.unlock') && (
                              <button
                                disabled={busy || r.status !== 'LOCKED'}
                                onClick={() => accountAction(r, 'unlock')}
                              >
                                Mở khóa
                              </button>
                            )}
                            <button
                              disabled={busy || !allowed('account.activate_invite')}
                              onClick={() => run(() => invite(r))}
                            >
                              Gửi lời mời kích hoạt
                            </button>
                            <button
                              disabled={busy || !allowed('account.mfa.reset')}
                              onClick={() => run(() => invite(r, true))}
                            >
                              Thiết lập lại MFA
                            </button>
                            {allowed('role.read') && (
                              <button disabled={busy} onClick={() => run(() => assignments(r))}>
                                Xem vai trò
                              </button>
                            )}
                            {allowed('role.assign') && (
                              <button disabled={busy} onClick={() => run(() => assignRole(r))}>
                                Cấp vai trò
                              </button>
                            )}
                            {allowed('session.revoke') && (
                              <button
                                disabled={busy}
                                className="danger-text"
                                onClick={() => accountAction(r, 'sessions', 'DELETE')}
                              >
                                Thu hồi mọi phiên
                              </button>
                            )}
                          </div>
                        </details>
                      )}
                    />
                    <Pager
                      page={pagination}
                      setPage={setPagination}
                      total={total}
                      count={rows.length}
                      busy={busy}
                    />
                  </>
                )}
                {page === 'card' && (
                  <>
                    {transport === 'SIMULATOR' && (
                      <section className="panel card-inventory-panel">
                        <p className="muted">
                          Oracle dùng một cổng: chọn và đọc thẻ để lưu thẻ hiện tại, nạp trạng thái thẻ được
                          chọn. Thẻ chờ làm sạch cần PUK và thao tác Xóa và cấp lại.
                        </p>
                        <div className="section-title">
                          <h2>{allowed('card.inventory.read') ? 'Kho thẻ ảo' : 'Thẻ được cấp cho tôi'}</h2>
                          <Btn disabled={busy} onClick={() => run(refreshVirtualCards)}>
                            Làm mới
                          </Btn>
                        </div>
                        {virtualCards.length ? (
                          <>
                            <label className="field">
                              <span>Thẻ đang chọn</span>
                              <select
                                value={selectedCardId}
                                disabled={busy}
                                onChange={(e) => chooseVirtualCard(e.target.value)}
                              >
                                {virtualCards.map((item) => (
                                  <option key={item.slotId} value={item.cardIdentifier}>
                                    {item.cardIdentifier} ·{' '}
                                    {item.status === 'FREE'
                                      ? 'Trống'
                                      : item.status === 'ASSIGNED'
                                        ? 'Đã cấp'
                                        : item.status === 'UPGRADE_REQUIRED'
                                          ? 'Cần cập nhật applet'
                                          : 'Chờ làm sạch'}
                                  </option>
                                ))}
                              </select>
                            </label>
                            <DataTable
                              rows={virtualCards}
                              columns={['cardIdentifier', 'status', 'accountId', 'stateFile', 'active']}
                              busy={busy}
                              filter={false}
                              actions={(item) =>
                                allowed('card.manage') &&
                                item.status === 'ASSIGNED' && (
                                  <Btn disabled={busy} onClick={() => returnVirtualCard(item)}>
                                    Gỡ và trả kho
                                  </Btn>
                                )
                              }
                            />
                          </>
                        ) : (
                          <p>Bạn chưa được cấp thẻ.</p>
                        )}
                      </section>
                    )}
                    {transport === 'SIMULATOR' && allowed('card.manage') &&
                      allowed('card.inventory.read') && missingBindings.length > 0 && (
                      <section className="panel">
                        <h2>Liên kết thẻ không còn trong kho Oracle</h2>
                        <p className="muted">
                          Các tài khoản này vẫn có thẻ đang hoạt động trong hệ thống, nhưng file thẻ
                          không còn trong kho hiện tại. Gỡ liên kết để cấp thẻ mới; lịch sử vẫn được giữ.
                        </p>
                        <DataTable
                          rows={missingBindings}
                          columns={['username', 'cardIdentifier']}
                          busy={busy}
                          filter={false}
                          actions={(item) => (
                            <Btn disabled={busy} onClick={() => returnVirtualCard(item)}>
                              Gỡ liên kết thẻ cũ
                            </Btn>
                          )}
                        />
                      </section>
                    )}
                    <div className="stepper">
                      {['Kết nối đầu đọc', 'Đọc & đối chiếu thẻ', 'Gán tài khoản / đổi PIN'].map((s, i) => (
                        <div key={s} className={i === 0 || card ? 'done' : ''}>
                          <span>{card && i < 2 ? <Check size={15} /> : i + 1}</span>
                          {s}
                        </div>
                      ))}
                    </div>
                    <div className="two-column">
                      <section className="panel">
                        <div className="panel-title">
                          <CreditCard size={22} />
                          <h2>Kết nối thẻ</h2>
                        </div>
                        <p className="muted">Chọn đúng thiết bị trước khi bắt đầu.</p>
                        <label className="field">
                          <span>Loại đầu đọc</span>
                          <select
                            value={transport}
                            disabled={busy}
                            onChange={(e) => {
                              setTransport(e.target.value);
                              setCard(null);
                              setCardProfile(null);
                              setVirtualCards([]);
                              setSelectedCardId('');
                              agent.select(null);
                            }}
                          >
                            <option value="SIMULATOR">Giả lập · MOCK hoặc Oracle</option>
                            <option value="PCSC">Đầu đọc thẻ vật lý · PC/SC</option>
                          </select>
                        </label>
                        <Btn
                          kind="primary"
                          icon={CreditCard}
                          disabled={busy || (transport === 'SIMULATOR' && !selectedCardId)}
                          onClick={() => run(readCard)}
                        >
                          Đọc thông tin thẻ
                        </Btn>
                        <div className="card-visual">
                          <span>KMA IDENTITY</span>
                          <CreditCard size={38} strokeWidth={1} />
                          <strong>
                            {card ? card.cardIdentifier.match(/.{1,4}/g).join(' ') : '•••• •••• •••• ••••'}
                          </strong>
                          <small>SMART CARD · RSA 2048</small>
                        </div>
                      </section>
                      <section className="panel">
                        <div className="panel-title">
                          <Fingerprint size={22} />
                          <h2>Định danh & thao tác</h2>
                        </div>
                        {card ? (
                          <>
                            <dl>
                              <dt>Định danh thẻ</dt>
                              <dd>
                                <code>{card.cardIdentifier}</code>
                              </dd>
                              <dt>Fingerprint SHA-256</dt>
                              <dd>
                                <code>{card.fingerprintSha256}</code>
                              </dd>
                            </dl>
                            <p className="muted">
                              Đối chiếu fingerprint với thẻ của người nhận trước khi gán.
                            </p>
                            <div className="button-row">
                              {allowed('card.manage') && (
                                <Btn kind="primary" disabled={busy} onClick={() => run(enrollCard)}>
                                  Gán thẻ cho tài khoản
                                </Btn>
                              )}
                              {allowed('card.manage') && (
                                <Btn
                                  disabled={busy || !!pendingReprovision}
                                  onClick={() => run(reprovisionCard)}
                                >
                                  Xóa và cấp lại thẻ
                                </Btn>
                              )}
                              {allowed('card.manage') && (
                                <Btn disabled={busy} onClick={recoverCardPin}>
                                  Đặt lại PIN bằng PUK
                                </Btn>
                              )}
                              {allowed('card.manage') && (
                                <Btn disabled={busy} onClick={changeCardPuk}>
                                  Đổi PUK
                                </Btn>
                              )}
                              <Btn
                                disabled={
                                  busy ||
                                  (!allowed('card.manage') &&
                                    virtualCards.find((item) => item.cardIdentifier === card?.cardIdentifier)
                                      ?.accountId !== me?.data?.id)
                                }
                                onClick={() =>
                                  show({
                                    title: 'Đổi PIN trên thẻ',
                                    description:
                                      'PIN thay đổi trực tiếp trên thẻ đang kết nối. Ghi nhớ PIN mới trước khi hoàn tất.',
                                    fields: [
                                      pinField('pin', 'PIN hiện tại'),
                                      pinField('newPin', 'PIN mới'),
                                      pinField('confirmPin', 'Nhập lại PIN mới'),
                                    ],
                                    button: 'Đổi PIN',
                                    submit: async (v) => {
                                      if (v.newPin !== v.confirmPin)
                                        throw { code: 'PIN_CONFIRMATION_MISMATCH' };
                                      await requireCurrentCard(card);
                                      await agent.changePin(v.pin, v.newPin, transport);
                                      toast('Đã đổi PIN trên thẻ.');
                                    },
                                  })
                                }
                              >
                                Đổi PIN
                              </Btn>
                              {pendingReprovision && (
                                <Btn kind="text-danger" disabled={busy} onClick={retryReprovision}>
                                  Thử đồng bộ lại với Backend
                                </Btn>
                              )}
                            </div>
                          </>
                        ) : (
                          <Empty
                            text="Chưa đọc thẻ"
                            detail="Thông tin thẻ và các thao tác sẽ xuất hiện sau khi đọc thành công."
                          />
                        )}
                      </section>
                    </div>
                    <div className="two-column card-details-grid">
                      <section className="panel">
                        <div className="panel-title">
                          <CreditCard size={22} />
                          <h2>Hồ sơ lưu trên thẻ</h2>
                        </div>
                        <p className="muted">
                          Nạp hồ sơ và ảnh dành cho vai trò có quyền Quản lý cấp phát thẻ hoặc Quản trị toàn
                          hệ thống. Thao tác cần PUK quản trị của thẻ; PUK khác với PIN đăng nhập.
                        </p>
                        <div className="button-row">
                          <Btn disabled={busy || !card} onClick={() => run(readCardProfile)}>
                            Đọc hồ sơ
                          </Btn>
                          {allowed('card.manage') && (
                            <Btn kind="primary" disabled={busy || !card} onClick={provisionCardProfile}>
                              Nạp hồ sơ
                            </Btn>
                          )}
                        </div>
                        {cardProfile?.photoBase64 && (
                          <img
                            className="card-portrait"
                            src={`data:image/jpeg;base64,${cardProfile.photoBase64}`}
                            alt="Ảnh chân dung lưu trên thẻ"
                            width="150"
                            height="200"
                          />
                        )}
                        {cardProfile?.provisioned ? (
                          <dl className="card-profile-data">
                            <dt>Mã người dùng</dt>
                            <dd>{cardProfile.userCode}</dd>
                            <dt>Họ và tên</dt>
                            <dd>{cardProfile.fullName}</dd>
                            <dt>Đơn vị</dt>
                            <dd>{cardProfile.orgUnit || '—'}</dd>
                            <dt>Ngày nạp</dt>
                            <dd>{cardProfile.issuedAt || '—'}</dd>
                          </dl>
                        ) : (
                          <p className="muted card-profile-data">
                            {cardProfile
                              ? 'Thẻ chưa có hồ sơ.'
                              : 'Đọc thẻ, sau đó chọn Đọc hồ sơ để xem dữ liệu.'}
                          </p>
                        )}
                      </section>
                      <section className="panel">
                        <div className="panel-title">
                          <ShieldCheck size={22} />
                          <h2>Thẻ và lịch sử của tôi</h2>
                        </div>
                        <Btn disabled={busy} onClick={() => run(loadCardRecords)}>
                          Tải từ hệ thống
                        </Btn>
                        {cardRecords && (
                          <>
                            <h3 className="card-profile-data">Thẻ đã đăng ký</h3>
                            <DataTable
                              rows={cardRecords.cards}
                              columns={['card_identifier', 'status', 'transport']}
                              filter={false}
                              busy={busy}
                            />
                            <h3 className="card-profile-data">50 sự kiện gần nhất</h3>
                            <DataTable
                              rows={cardRecords.history}
                              columns={['event_type', 'result', 'created_at']}
                              filter={false}
                              busy={busy}
                            />
                          </>
                        )}
                      </section>
                    </div>
                    <div className="callout">
                      <strong>Lưu ý khi dùng thẻ</strong>
                      <p>
                        Giữ thẻ trong đầu đọc trong suốt thao tác. Với applet lab, PIN ban đầu là 123456; hãy
                        đổi trước khi sử dụng. Nhập sai 5 lần sẽ khóa PIN. Simulator phục vụ thử nghiệm và
                        không thay thế phần cứng bảo mật.
                      </p>
                    </div>
                  </>
                )}
                {page === 'sessions' && (
                  <>
                    <div className="callout horizontal">
                      <Monitor size={24} />
                      <div>
                        <strong>Chỉ giữ các phiên bạn nhận biết</strong>
                        <p>
                          Thu hồi phiên trên thiết bị lạ. Nếu thu hồi phiên hiện tại, bạn cần đăng nhập lại.
                        </p>
                      </div>
                    </div>
                    <DataTable
                      rows={rows}
                      busy={busy}
                      actions={(r) => (
                        <Btn
                          kind="text-danger"
                          disabled={busy || r.status === 'REVOKED'}
                          onClick={() =>
                            confirm(
                              'Thu hồi phiên',
                              'Kết thúc phiên truy cập đã chọn? Thiết bị đó cần đăng nhập lại.',
                              async () => {
                                await api.call('DELETE', `/api/v1/me/sessions/${endpoint(r.id)}`, {});
                                await load();
                              },
                            )
                          }
                        >
                          Thu hồi
                        </Btn>
                      )}
                    />
                  </>
                )}
                {page === 'credentials' && (
                  <>
                    <div className="quick-grid compact">
                      <div className="panel">
                        <KeyRound size={25} />
                        <h3>Ứng dụng Authenticator</h3>
                        <p>Thiết lập hoặc thay thế TOTP cho tài khoản.</p>
                        <Btn disabled={busy} onClick={() => run(replaceTotp)}>
                          Thiết lập TOTP
                        </Btn>
                        <button
                          className="text-link danger-text"
                          disabled={busy}
                          onClick={() =>
                            confirm(
                              'Tắt TOTP',
                              'Máy chủ sẽ kiểm tra phương thức dự phòng. Các phiên hiện tại sẽ kết thúc.',
                              async () => {
                                await api.call('DELETE', '/api/v1/me/totp', {});
                                resetIdentity();
                              },
                            )
                          }
                        >
                          Tắt TOTP
                        </button>
                      </div>
                      <div className="panel">
                        <ShieldCheck size={25} />
                        <h3>Mã khôi phục</h3>
                        <p>Tạo bộ mã mới khi cần thay thế các mã đã lưu.</p>
                        <Btn
                          disabled={busy}
                          onClick={() =>
                            confirm(
                              'Tạo mã khôi phục mới',
                              'Bộ mã cũ sẽ không còn sử dụng được. Lưu bộ mã mới ở nơi an toàn.',
                              async () => {
                                const r = await api.call('POST', '/api/v1/me/recovery-codes/regenerate', {});
                                secret('Mã khôi phục mới', r.oneTimeRecoveryCodes);
                              },
                              false,
                            )
                          }
                        >
                          Tạo mã mới
                        </Btn>
                      </div>
                      <div className="panel">
                        <Fingerprint size={25} />
                        <h3>Passkey / Security Key</h3>
                        <p>
                          Đăng ký Passkey trên thiết bị hoặc Security Key USB/NFC. Bảo vệ tài khoản bằng sinh
                          trắc học hoặc PIN của authenticator.
                        </p>
                        <div className="button-row">
                          <Btn
                            kind="primary"
                            disabled={busy}
                            onClick={() => run(() => registerPasskey('cross-platform'))}
                          >
                            Thêm Security Key USB/NFC
                          </Btn>
                          <Btn disabled={busy} onClick={() => run(() => registerPasskey())}>
                            Thêm Passkey
                          </Btn>
                          <Btn
                            disabled={busy}
                            onClick={() => run(() => registerPasskey(undefined, 'required'))}
                          >
                            Thêm Passkey không cần tên đăng nhập
                          </Btn>
                        </div>
                      </div>
                    </div>
                    <div className="callout">
                      <strong>Sử dụng Passkey hoặc Security Key</strong>
                      <p>
                        Hãy dùng cùng hostname HTTPS đã cấu hình cho hệ thống. Với Security Key, cắm USB hoặc
                        chạm NFC khi trình duyệt yêu cầu; PIN được nhập trong giao diện của authenticator/hệ
                        điều hành, không nhập vào trang web. Nếu NFC không được hỗ trợ, hãy dùng USB hoặc
                        Passkey trên điện thoại. Passkey không cần tên đăng nhập yêu cầu authenticator hỗ trợ
                        resident credential. NFC cần thiết bị, hệ điều hành và trình duyệt hỗ trợ WebAuthn qua
                        CTAP.
                      </p>
                    </div>
                    <div className="section-title">
                      <h2>Phương thức của tôi</h2>
                    </div>
                    <DataTable
                      rows={rows}
                      busy={busy}
                      columns={[
                        'credential_name',
                        'authenticator_class',
                        'transport',
                        'status',
                        'last_used_at',
                      ]}
                      actions={(r) => (
                        <>
                          <Btn icon={Eye} disabled={busy} onClick={() => credentialDetails(r)}>
                            Chi tiết
                          </Btn>
                          <Btn disabled={busy || r.status !== 'ACTIVE'} onClick={() => renameCredential(r)}>
                            Đổi tên
                          </Btn>
                          <Btn
                            kind="text-danger"
                            disabled={busy || r.status !== 'ACTIVE'}
                            onClick={() =>
                              confirm(
                                'Thu hồi phương thức',
                                'Thu hồi phương thức này sẽ kết thúc các phiên của tài khoản. Bạn cần đăng nhập lại.',
                                async () => {
                                  await api.call('DELETE', `/api/v1/me/credentials/${endpoint(r.id)}`, {});
                                  resetIdentity();
                                },
                              )
                            }
                          >
                            Thu hồi
                          </Btn>
                        </>
                      )}
                    />
                  </>
                )}
                {page === 'sso' && (
                  <>
                    <div className="section-title">
                      <h2>Ứng dụng đăng nhập tập trung</h2>
                      {allowed('sso.client.manage') && (
                        <Btn disabled={busy} onClick={() => run(() => ssoClientForm())} icon={Plus}>
                          Đăng ký ứng dụng
                        </Btn>
                      )}
                    </div>
                    <DataTable
                      rows={rows}
                      busy={busy}
                      columns={['client_name', 'client_id', 'client_type', 'status']}
                      actions={(row) =>
                        allowed('sso.client.manage') && (
                          <>
                            <Btn kind="text" disabled={busy} onClick={() => run(() => ssoClientForm(row))}>
                              Cấu hình
                            </Btn>
                            {row.client_type === 'CONFIDENTIAL' && (
                              <Btn
                                kind="text"
                                disabled={busy}
                                onClick={() =>
                                  confirm(
                                    'Đổi secret ứng dụng',
                                    'Secret cũ ngừng hiệu lực ngay. Cập nhật secret mới ở ứng dụng sau thao tác này.',
                                    async () => {
                                      const result = await api.call(
                                        'POST',
                                        `/api/v1/sso/clients/${endpoint(row.id)}/rotate-secret`,
                                        {},
                                      );
                                      secret('Lưu secret mới — chỉ hiển thị một lần', result.clientSecret);
                                    },
                                  )
                                }
                              >
                                Đổi secret
                              </Btn>
                            )}
                            <Btn
                              kind="text-danger"
                              disabled={busy}
                              onClick={() =>
                                confirm(
                                  'Vô hiệu hóa ứng dụng',
                                  'Ứng dụng sẽ không thể đăng nhập hoặc làm mới token. Các quyền truy cập đã cấp sẽ bị thu hồi.',
                                  async () => {
                                    await api.call('DELETE', `/api/v1/sso/clients/${endpoint(row.id)}`);
                                    await load();
                                  },
                                )
                              }
                            >
                              Vô hiệu hóa
                            </Btn>
                          </>
                        )
                      }
                    />
                  </>
                )}
                {page === 'consents' && (
                  <>
                    <div className="section-title">
                      <h2>Ứng dụng đã cấp quyền</h2>
                    </div>
                    <DataTable
                      rows={rows}
                      busy={busy}
                      columns={['client_name', 'scopes', 'status', 'granted_at']}
                      actions={(row) =>
                        row.status === 'ACTIVE' && (
                          <Btn
                            kind="text-danger"
                            disabled={busy}
                            onClick={() =>
                              confirm(
                                'Thu hồi quyền ứng dụng',
                                'Kết thúc quyền truy cập hiện tại của ứng dụng này. Không xóa tài khoản hoặc dữ liệu trên thẻ.',
                                async () => {
                                  await api.call(
                                    'DELETE',
                                    `/api/v1/me/consents/${endpoint(row.application_id)}`,
                                  );
                                  await load();
                                },
                              )
                            }
                          >
                            Thu hồi quyền
                          </Btn>
                        )
                      }
                    />
                  </>
                )}
                {page === 'roles' && (
                  <>
                    <div className="section-title">
                      <h2>Vai trò trong hệ thống</h2>
                      <div className="button-row">
                        <Btn
                          disabled={busy || !allowed('permission.read')}
                          onClick={() =>
                            run(async () => {
                              const r = await api.call('GET', '/api/v1/permissions');
                              show({
                                title: 'Danh mục quyền',
                                wide: true,
                                content: (
                                  <DataTable
                                    rows={r.data.map(permissionDetails)}
                                    columns={['permission_name', 'description']}
                                  />
                                ),
                              });
                            })
                          }
                        >
                          Danh mục quyền
                        </Btn>
                        {allowed('role.create') && (
                          <Btn
                            kind="primary"
                            icon={Plus}
                            disabled={busy}
                            onClick={() =>
                              show({
                                title: 'Tạo vai trò',
                                fields: [
                                  textField('code', 'Mã vai trò', {
                                    pattern: '[A-Z][A-Z0-9_]*',
                                    hint: 'Ví dụ: HELPDESK',
                                  }),
                                  textField('name', 'Tên vai trò'),
                                  textField('description', 'Mô tả', { required: false, type: 'textarea' }),
                                ],
                                submit: async (v) => {
                                  await api.call('POST', '/api/v1/roles', v);
                                  await load();
                                  toast('Đã tạo vai trò.');
                                },
                              })
                            }
                          >
                            Tạo vai trò
                          </Btn>
                        )}
                      </div>
                    </div>
                    <DataTable
                      rows={rows}
                      busy={busy}
                      columns={['role_code', 'role_name', 'description', 'is_active', 'is_system']}
                      actions={(r) => (
                        <Btn
                          disabled={busy || !allowed('role.update') || r.is_system}
                          onClick={() => run(() => rolePermissions(r))}
                        >
                          Chỉnh quyền
                        </Btn>
                      )}
                    />
                    <Pager page={pagination} setPage={setPagination} count={rows.length} busy={busy} />
                    <div className="callout">
                      <strong>Cấp vai trò cho người dùng</strong>
                      <p>
                        Vào trang Tài khoản → Thao tác → Cấp vai trò. Chọn vai trò theo tên để tránh nhập nhầm
                        mã định danh.
                      </p>
                    </div>
                  </>
                )}
                {page === 'keys' && (
                  <>
                    <div className="section-title">
                      <h2>Vòng đời khóa ký</h2>
                      <div className="button-row">
                        <Btn
                          disabled={busy}
                          onClick={() =>
                            run(async () => {
                              const r = await api.call('GET', '/oauth2/jwks');
                              show({
                                title: 'JWKS · Khóa công khai',
                                secretText: JSON.stringify(r, null, 2),
                                wide: true,
                              });
                            })
                          }
                        >
                          Xem JWKS
                        </Btn>
                        {allowed('key.rotate') && (
                          <Btn
                            kind="primary"
                            icon={Plus}
                            disabled={busy}
                            onClick={() =>
                              show({
                                title: 'Chuẩn bị khóa kế tiếp',
                                description:
                                  'Nhập alias đã cấu hình trong PKCS12. Trong môi trường local/test, dùng GENERATE để tạo khóa thử nghiệm.',
                                initial: { alias: 'GENERATE' },
                                fields: [
                                  textField('alias', 'Alias khóa', {
                                    pattern: '[A-Za-z0-9_-]{1,64}',
                                    maxLength: 64,
                                  }),
                                ],
                                submit: async (v) => {
                                  await api.call('POST', '/api/v1/signing-keys/prepare', v);
                                  await load();
                                  toast('Khóa kế tiếp đã sẵn sàng.');
                                },
                              })
                            }
                          >
                            Chuẩn bị khóa
                          </Btn>
                        )}
                      </div>
                    </div>
                    <DataTable
                      rows={rows}
                      busy={busy}
                      columns={['kid', 'algorithm', 'status', 'not_before', 'expires_at']}
                      actions={(r) =>
                        allowed('key.rotate') && (
                          <>
                            {r.status === 'NEXT' && (
                              <Btn
                                disabled={busy}
                                onClick={() =>
                                  confirm(
                                    'Kích hoạt khóa',
                                    'Khóa cũ sẽ tiếp tục có mặt trong JWKS trong 600 giây.',
                                    async () => {
                                      await api.call('POST', '/api/v1/signing-keys/rotate', {
                                        nextKeyId: r.id,
                                        overlapSeconds: 600,
                                      });
                                      await load();
                                    },
                                    false,
                                  )
                                }
                              >
                                Kích hoạt
                              </Btn>
                            )}
                            <Btn
                              kind="text-danger"
                              disabled={busy || r.status === 'ACTIVE' || r.status === 'REVOKED'}
                              onClick={() =>
                                confirm(
                                  'Thu hồi khóa',
                                  r.status === 'RETIRED'
                                    ? 'Thu hồi khóa này sẽ kết thúc toàn bộ phiên đang hoạt động.'
                                    : 'Thu hồi khóa đã chọn?',
                                  async () => {
                                    await api.call('DELETE', `/api/v1/signing-keys/${endpoint(r.id)}`, {});
                                    if (r.status === 'RETIRED') resetIdentity();
                                    else await load();
                                  },
                                )
                              }
                            >
                              Thu hồi
                            </Btn>
                          </>
                        )
                      }
                    />
                    <div className="callout">
                      <strong>Thao tác bảo mật nâng cao</strong>
                      <p>
                        Cần xác thực hai yếu tố gần đây để thay đổi khóa. Chuẩn bị khóa kế tiếp, kích hoạt,
                        rồi thu hồi khóa cũ khi phù hợp.
                      </p>
                    </div>
                  </>
                )}
                {page === 'resources' && (
                  <>
                    <div className="resource-toolbar">
                      <label className="field">
                        <span>Loại dữ liệu</span>
                        <select
                          value={resource}
                          disabled={busy}
                          onChange={(e) => {
                            setResource(e.target.value);
                            setPagination(0);
                            setRows([]);
                          }}
                        >
                          {catalog.map((c) => (
                            <option key={c.table} value={c.table}>
                              {pretty(c.table)} · {c.table}
                            </option>
                          ))}
                        </select>
                      </label>
                      {catalog.find((c) => c.table === resource)?.editable ? (
                        <Btn kind="primary" icon={Plus} disabled={busy} onClick={() => resourceForm()}>
                          Thêm bản ghi
                        </Btn>
                      ) : (
                        <span className="badge amber">Chỉ xem</span>
                      )}
                    </div>
                    <DataTable
                      rows={rows}
                      busy={busy}
                      actions={(r) => (
                        <>
                          {catalog.find((c) => c.table === resource)?.editable && (
                            <Btn disabled={busy} onClick={() => resourceForm(r)}>
                              Chỉnh sửa
                            </Btn>
                          )}
                          {resource === 'credential' && (
                            <Btn
                              kind="text-danger"
                              disabled={busy || r.status !== 'ACTIVE'}
                              onClick={() =>
                                confirm(
                                  'Thu hồi phương thức',
                                  'Thu hồi phương thức xác thực và các phiên liên quan?',
                                  async () => {
                                    await api.call(
                                      'DELETE',
                                      `/api/v1/accounts/credentials/${endpoint(r.id)}`,
                                      {},
                                    );
                                    await load();
                                  },
                                )
                              }
                            >
                              Thu hồi
                            </Btn>
                          )}
                        </>
                      )}
                    />
                    <Pager
                      page={pagination}
                      setPage={setPagination}
                      total={total}
                      count={rows.length}
                      busy={busy}
                    />
                  </>
                )}
                {page === 'guide' && (
                  <>
                    <div className="guide-grid">
                      {[
                        [
                          '01',
                          'Tạo & kích hoạt tài khoản',
                          'Vào Tài khoản, chọn Tạo tài khoản và điền thông tin. Gửi lời mời kích hoạt trong menu Thao tác. Người nhận dùng token để thiết lập Authenticator.',
                          'accounts',
                        ],
                        [
                          '02',
                          'Sử dụng thẻ thông minh',
                          'Khởi động simulator hoặc cắm đầu đọc. Vào Thẻ thông minh, đọc thẻ, đối chiếu fingerprint rồi gán tài khoản. Đăng xuất để thử đăng nhập bằng thẻ và PIN.',
                          'card',
                        ],
                        [
                          '03',
                          'Bảo vệ tài khoản cá nhân',
                          'Vào Bảo mật của tôi để thiết lập Passkey/Security Key, thay Authenticator, xem hoặc thu hồi phương thức và tạo mã khôi phục.',
                          'credentials',
                        ],
                        [
                          '04',
                          'Kiểm soát thiết bị truy cập',
                          'Vào Phiên đăng nhập để xem các thiết bị. Thu hồi phiên không nhận biết hoặc không còn sử dụng.',
                          'sessions',
                        ],
                      ].map(([n, title, desc, target]) => (
                        <section className="panel guide-card" key={n}>
                          <span className="guide-number">{n}</span>
                          <h2>{title}</h2>
                          <p>{desc}</p>
                          {(!nav.find((a) => a[0] === target)?.[3] ||
                            allowed(nav.find((a) => a[0] === target)[3])) && (
                            <Btn icon={ArrowRight} onClick={() => move(target)}>
                              Bắt đầu
                            </Btn>
                          )}
                        </section>
                      ))}
                    </div>
                    {allowed('idp.manage') && (
                      <section className="panel">
                        <h2>Hộp thư kiểm thử cục bộ</h2>
                        <p className="muted">
                          Chỉ khả dụng khi backend bật hộp thư lab. Không sử dụng trong môi trường production.
                        </p>
                        <Btn
                          icon={Mail}
                          disabled={busy}
                          onClick={() =>
                            show({
                              title: 'Đọc hộp thư lab',
                              fields: [
                                textField('deliveryId', 'Mã email (Delivery ID)', {
                                  pattern: '[0-9a-fA-F-]{36}',
                                }),
                              ],
                              submit: async (v) => {
                                const r = await api.call(
                                  'GET',
                                  `/api/v1/local-mailbox/${endpoint(v.deliveryId)}`,
                                );
                                secret('Nội dung email kiểm thử', r.data);
                              },
                            })
                          }
                        >
                          Mở hộp thư lab
                        </Btn>
                      </section>
                    )}
                    <div className="callout">
                      <strong>Phạm vi chức năng hiện tại</strong>
                      <p>
                        Passkey hỗ trợ MFA/WebAuthn qua trình duyệt. Ứng dụng nội bộ có thể dùng OIDC/SSO; xem
                        mục Ứng dụng SSO và Ứng dụng của tôi để quản lý kết nối và quyền truy cập.
                      </p>
                    </div>
                  </>
                )}
              </>
            )}
          </main>
          <footer className="footer">
            <span>© {new Date().getFullYear()} KMA Identity</span>
            <span>
              <ShieldCheck size={13} /> Quản lý định danh · Truy cập an toàn
            </span>
          </footer>
        </div>
      </div>
      {!modal && <Notification notice={notice} dismiss={() => setNotice(null)} />}
      {busy && <div className="loading-bar" aria-label="Đang xử lý" />}
      {modal && (
        <Dialog
          key={modal.key}
          modal={modal}
          close={close}
          busy={busy}
          run={run}
          notice={notice}
          dismissNotice={() => setNotice(null)}
          progress={photoProgress}
        />
      )}
    </>
  );
}
function LoginForm({ mode, busy, submit, transport, setTransport }) {
  const [values, setValues] = useState({});
  return (
    <form
      onSubmit={(e) => {
        e.preventDefault();
        const copy = { ...values };
        setValues((v) => ({ username: v.username || '' }));
        submit(copy);
      }}
    >
      {mode === 'card' && (
        <label className="field">
          <span>Đầu đọc</span>
          <select disabled={busy} value={transport} onChange={(e) => setTransport(e.target.value)}>
            <option value="SIMULATOR">Giả lập · MOCK hoặc Oracle</option>
            <option value="PCSC">Thẻ vật lý · PC/SC</option>
          </select>
        </label>
      )}
      {[
        textField('username', 'Tên đăng nhập', {
          autoComplete: 'username',
          placeholder: 'Nhập tên đăng nhập của bạn',
        }),
        ...(mode === 'password'
          ? [
              textField('password', 'Mật khẩu', {
                type: 'password',
                autoComplete: 'current-password',
                placeholder: 'Nhập mật khẩu',
              }),
            ]
          : mode === 'card'
            ? [pinField('pin', 'PIN thẻ')]
            : []),
      ].map((spec) => (
        <Field
          key={spec.name}
          spec={spec}
          value={values[spec.name]}
          onChange={(value) => setValues((v) => ({ ...v, [spec.name]: value }))}
        />
      ))}
      <Btn kind="primary full" type="submit" disabled={busy} icon={busy ? LoaderCircle : ArrowRight}>
        {busy
          ? 'Đang xác thực…'
          : mode === 'otp'
            ? 'Gửi mã xác thực'
            : mode === 'passkey'
              ? 'Đăng nhập bằng Passkey'
              : 'Đăng nhập an toàn'}
      </Btn>
    </form>
  );
}
function PermissionPicker({ items, initial, onChange }) {
  const [selected, setSelected] = useState(initial);
  return (
    <div className="permission-picker">
      {items.map(permissionDetails).map((p) => (
        <label key={p.id}>
          <input
            type="checkbox"
            checked={selected.has(p.id)}
            onChange={(e) => {
              const next = new Set(selected);
              e.target.checked ? next.add(p.id) : next.delete(p.id);
              setSelected(next);
              onChange(next);
            }}
          />
          <span>
            <strong>{p.permission_name}</strong>
            <small>{p.description}</small>
            <details>
              <summary>Mã kỹ thuật</summary>
              <code>{p.permission_code}</code>
            </details>
          </span>
        </label>
      ))}
    </div>
  );
}
createRoot(document.getElementById('root')).render(<App />);
