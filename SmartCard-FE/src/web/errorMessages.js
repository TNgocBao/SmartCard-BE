import messages from './errors.json' with { type: 'json' };

const browserMessages = {
  NotAllowedError: 'Xác thực Passkey đã bị hủy hoặc hết thời gian.',
  AbortError: 'Đã hủy xác thực Passkey.',
  InvalidStateError: 'Passkey này có thể đã được đăng ký.',
  SecurityError: 'Địa chỉ web không khớp cấu hình Passkey.',
  NotSupportedError: 'Thiết bị không hỗ trợ phương thức xác thực này.',
  TimeoutError: 'Thiết bị xác thực không phản hồi.',
};

const labels = {
  username: 'Tên đăng nhập',
  displayName: 'Họ và tên',
  email: 'Email',
  password: 'Mật khẩu',
  confirmPassword: 'Mật khẩu xác nhận',
  enrollmentToken: 'Phiên thiết lập mật khẩu',
  token: 'Token',
  code: 'Mã xác thực',
  reason: 'Lý do',
  cardIdentifier: 'Mã thẻ',
  publicKeySpki: 'Khóa công khai',
  transactionToken: 'Phiên xác thực',
  challengeId: 'Mã challenge',
  refreshToken: 'Token làm mới phiên',
};

const reasons = {
  REQUIRED: 'cần nhập',
  FORMAT: 'sai định dạng',
  LENGTH: 'sai độ dài',
  RANGE: 'ngoài phạm vi cho phép',
  INVALID: 'không hợp lệ',
};

const statuses = {
  400: 'Kiểm tra lại dữ liệu đã nhập.',
  401: 'Yêu cầu xác thực hoặc đăng nhập lại.',
  403: 'Bạn không có quyền thực hiện thao tác này.',
  404: 'Không tìm thấy dữ liệu yêu cầu.',
  409: 'Dữ liệu đã thay đổi. Hãy tải lại rồi thử tiếp.',
  410: 'Yêu cầu đã hết hạn hoặc đã được dùng.',
  423: 'Tài khoản hoặc phương thức xác thực đã bị khóa.',
  429: 'Bạn thao tác quá nhanh. Hãy chờ rồi thử lại.',
  405: 'Thao tác không phù hợp với phiên bản máy chủ. Hãy tải lại giao diện.',
  406: 'Máy chủ không hỗ trợ định dạng phản hồi được yêu cầu.',
  413: 'Dữ liệu gửi đi quá lớn. Hãy giảm dung lượng rồi thử lại.',
  415: 'Định dạng dữ liệu gửi đi không được hỗ trợ.',
  500: 'Máy chủ chưa xử lý được yêu cầu. Hãy dùng mã tra cứu để kiểm tra.',
  502: 'Dịch vụ trả phản hồi không hợp lệ. Hãy kiểm tra kết nối dịch vụ.',
  503: 'Dịch vụ tạm thời chưa sẵn sàng. Hãy thử lại sau.',
};

function lookup(dictionary, key) {
  return Object.hasOwn(dictionary, key) ? dictionary[key] : undefined;
}

export function formatError(error = {}, formFields = []) {
  const { name, code, status, requestId, fields, fieldReasons, remainingTries } = error ?? {};
  const browserMessage = !code && lookup(browserMessages, name);
  if (browserMessage) return browserMessage;

  if (code === 'PIN_INVALID' || code === 'PUK_INVALID') {
    const credential = code === 'PUK_INVALID' ? 'PUK' : 'PIN';
    const tries =
      Number.isInteger(remainingTries) && remainingTries >= 0 && remainingTries <= 15
        ? ` Còn ${remainingTries} lần thử.`
        : '';
    return `${credential} không đúng.${tries}`;
  }

  if (code === 'VALIDATION_ERROR' && Array.isArray(fields) && fields.length) {
    return fields
      .map((field) => {
        const label =
          (Array.isArray(formFields) ? formFields : []).find((spec) => spec.name === field)?.label ||
          lookup(labels, field) ||
          'Trường dữ liệu';
        const reason = lookup(reasons, fieldReasons?.[field]) || reasons.INVALID;
        return `${label} ${reason}.`;
      })
      .join(' ');
  }

  const known = lookup(messages, code);
  const fallback = lookup(statuses, status) || 'Không hoàn tất được thao tác. Hãy thử lại.';
  const showReference = requestId && (status >= 500 || !known || code === 'VALIDATION_ERROR');
  return showReference ? `${known || fallback} Mã tra cứu: ${requestId}` : known || fallback;
}
