const $ = (id) => document.getElementById(id);
const workspace = document.body.dataset.page === 'workspace';
const messages = {
  IDP_UNAVAILABLE: 'Chưa kết nối được SmartCard. Hãy kiểm tra hệ thống đăng nhập rồi thử lại.',
  INVALID_SSO_CONFIG: 'Cấu hình kết nối SmartCard chưa khớp. Hãy kiểm tra issuer và ứng dụng đã đăng ký.',
  INVALID_ID_TOKEN: 'Không xác minh được kết quả đăng nhập. Hãy bắt đầu đăng nhập lại.',
  LOGIN_INVALID: 'Phiên chuyển hướng không hợp lệ hoặc đã hết hạn. Hãy bắt đầu đăng nhập lại.',
  LOGIN_REJECTED: 'SmartCard chưa chấp nhận yêu cầu đăng nhập. Hãy kiểm tra quyền ứng dụng và thử lại.',
  SESSION_ENDED: 'Phiên đăng nhập đã hết hạn hoặc bị thu hồi. Hãy đăng nhập lại.',
  SESSION_UNCERTAIN: 'Không xác nhận được kết quả gia hạn phiên. Hãy đăng nhập lại để tiếp tục an toàn.',
  ACCESS_DENIED: 'Không thực hiện được thao tác. Hãy tải lại trang để kiểm tra phiên.',
};
let csrf,
  busy = false;
function alert(code) {
  $('alert').textContent = messages[code] || 'Chưa hoàn tất được thao tác. Hãy thử lại.';
  $('alert').hidden = false;
}
async function load() {
  $('retry').hidden = true;
  try {
    const response = await fetch('/api/me', { cache: 'no-store' });
    const data = await response.json();
    if (!response.ok) throw new Error(data.error);
    if (!workspace && data.authenticated) {
      window.location.replace('/workspace');
      return;
    }
    if (workspace && !data.authenticated) {
      window.location.replace(data.error ? '/?error=' + encodeURIComponent(data.error) : '/');
      return;
    }
    $('loading').hidden = true;
    if (workspace) $('member').hidden = false;
    else $('guest').hidden = false;
    $('issuer').textContent = data.issuer;
    csrf = data.csrf;
    if (data.error) alert(data.error);
    if (data.authenticated) {
      $('welcome').textContent = `Xin chào, ${data.profile.name || data.profile.preferred_username || 'bạn'}`;
      for (const [id, value] of Object.entries({
        username: data.profile.preferred_username,
        email: data.profile.email,
        subject: data.profile.sub,
      }))
        $(id).textContent = value || 'Chưa được chia sẻ';
    }
  } catch (error) {
    $('loading').hidden = true;
    if (workspace) $('member').hidden = true;
    else $('guest').hidden = false;
    alert(error.message);
    $('retry').hidden = false;
  }
}
async function logout(path) {
  if (busy) return;
  busy = true;
  $('logout').disabled = true;
  $('logout-all').disabled = true;
  try {
    const response = await fetch(path, { method: 'POST', headers: { 'X-CSRF-Token': csrf } });
    const data = await response.json();
    if (!response.ok) throw new Error(data.error);
    window.location.assign(data.redirect);
  } catch (error) {
    alert(error.message);
  } finally {
    busy = false;
    $('logout').disabled = false;
    $('logout-all').disabled = false;
  }
}
if (workspace) {
  $('logout').addEventListener('click', () => logout('/logout'));
  $('logout-all').addEventListener('click', () => logout('/logout-all'));
}
$('retry').addEventListener('click', () => {
  $('alert').hidden = true;
  load();
});
const initialError = new URLSearchParams(window.location.search).get('error');
if (initialError) {
  alert(initialError);
  history.replaceState(null, '', '/');
}
load();
setInterval(() => {
  if (workspace && !busy && !document.hidden) load();
}, 20000);
