import messages from './errors.json' with { type: 'json' };

const browserMessages = {
  NotAllowedError: 'Xác thực Passkey đã bị hủy hoặc hết thời gian.',
  AbortError: 'Đã hủy xác thực Passkey.',
  InvalidStateError: 'Passkey này có thể đã được đăng ký.',
  SecurityError: 'Địa chỉ web không khớp cấu hình Passkey.',
  NotSupportedError: 'Thiết bị không hỗ trợ phương thức xác thực này.',
  TimeoutError: 'Thiết bị xác thực không phản hồi.'
};

const labels = {
  username: 'Tên đăng nhập', displayName: 'Họ và tên', email: 'Email',
  password: 'Mật khẩu', confirmPassword: 'Mật khẩu xác nhận',
  enrollmentToken: 'Phiên thiết lập mật khẩu', token: 'Token',
  code: 'Mã xác thực', reason: 'Lý do', cardIdentifier: 'Mã thẻ',
  publicKeySpki: 'Khóa công khai', transactionToken: 'Phiên xác thực',
  challengeId: 'Mã challenge', refreshToken: 'Token làm mới phiên'
};

const reasons = {
  REQUIRED: 'cần nhập', FORMAT: 'sai định dạng', LENGTH: 'sai độ dài',
  RANGE: 'ngoài phạm vi cho phép', INVALID: 'không hợp lệ'
};

const statuses = {
  400: 'Kiểm tra lại dữ liệu đã nhập.', 401: 'Yêu cầu xác thực hoặc đăng nhập lại.',
  403: 'Bạn không có quyền thực hiện thao tác này.', 404: 'Không tìm thấy dữ liệu yêu cầu.',
  409: 'Dữ liệu đã thay đổi. Hãy tải lại rồi thử tiếp.',
  410: 'Yêu cầu đã hết hạn hoặc đã được dùng.', 423: 'Tài khoản hoặc phương thức xác thực đã bị khóa.',
  429: 'Bạn thao tác quá nhanh. Hãy chờ rồi thử lại.'
};

function lookup(dictionary, key) {
  return Object.hasOwn(dictionary, key) ? dictionary[key] : undefined;
}

function withAgentDiagnostics(message, error) {
  if (error?.source !== 'agent') return message;
  const diagnostics = [
    error.code || 'CARD_AGENT_ERROR',
    Number.isInteger(error.status) && error.status ? `HTTP ${error.status}` : null,
    error.statusWord ? `SW ${error.statusWord}` : null
  ].filter(Boolean);
  return `${message} (${diagnostics.join('; ')})`;
}

export function formatError(error = {}, formFields = []) {
  const { name, code, status, requestId, fields, fieldReasons, remainingTries } = error ?? {};
  const browserMessage = lookup(browserMessages, name);
  if (browserMessage) return browserMessage;

  if (code === 'PIN_INVALID' || code === 'PUK_INVALID') {
    const credential = code === 'PUK_INVALID' ? 'PUK' : 'PIN';
    const tries = Number.isInteger(remainingTries) ? ` Còn ${remainingTries} lần thử.` : '';
    return withAgentDiagnostics(`${credential} không đúng.${tries}`, error);
  }

  if (code === 'VALIDATION_ERROR' && Array.isArray(fields) && fields.length) {
    return withAgentDiagnostics(fields.map(field => {
      const label = formFields.find(spec => spec.name === field)?.label || lookup(labels, field) || field;
      const reason = lookup(reasons, fieldReasons?.[field]) || reasons.INVALID;
      return `${label} ${reason}.`;
    }).join(' '), error);
  }

  const known = lookup(messages, code);
  const fallback = lookup(statuses, status) || 'Không hoàn tất được thao tác. Hãy thử lại.';
  const showReference = requestId && (status >= 500 || !known || code === 'VALIDATION_ERROR');
  return withAgentDiagnostics(showReference ? `${known || fallback} Mã tra cứu: ${requestId}` : known || fallback, error);
}
