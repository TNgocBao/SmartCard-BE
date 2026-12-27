const permissions = {
  'sso.client.read': ['Xem ứng dụng SSO', 'Xem các ứng dụng kết nối với đăng nhập tập trung.'],
  'sso.client.manage': [
    'Quản lý ứng dụng SSO',
    'Đăng ký, cấu hình, đổi secret và vô hiệu hóa ứng dụng tin cậy; cần xác thực bổ sung.',
  ],
  'card.inventory.read': ['Xem và đọc toàn bộ thẻ', 'Xem kho, chọn và đọc thông tin cùng hồ sơ của mọi thẻ.'],
  'card.manage': [
    'Quản lý cấp phát thẻ',
    'Cấp, gỡ, nạp hồ sơ và reset thẻ. Dùng kèm quyền xem toàn bộ thẻ để quản lý kho.',
  ],
  'idp.manage': [
    'Quản trị toàn hệ thống',
    'Truy cập toàn bộ chức năng quản trị, bao gồm quản lý tài khoản và dữ liệu hệ thống.',
  ],
  'role.read': ['Xem vai trò', 'Xem danh sách vai trò và các quyền đã cấp cho từng vai trò.'],
  'role.create': ['Tạo vai trò', 'Tạo vai trò mới để gom các quyền theo công việc.'],
  'role.update': [
    'Chỉnh sửa vai trò và quyền',
    'Thay đổi thông tin và tập quyền của vai trò được phép chỉnh sửa.',
  ],
  'role.assign': ['Cấp hoặc thu hồi vai trò', 'Gán vai trò cho tài khoản hoặc thu hồi vai trò đã cấp.'],
  'permission.read': ['Xem danh mục quyền', 'Xem các quyền có thể cấp cho vai trò.'],
  'account.read': ['Xem tài khoản', 'Xem thông tin tài khoản. Chỉ có hiệu lực nếu máy chủ hỗ trợ quyền này.'],
  'account.create': ['Tạo tài khoản', 'Tạo tài khoản người dùng mới.'],
  'account.lock': ['Khóa tài khoản', 'Ngăn tài khoản đăng nhập và sử dụng hệ thống.'],
  'account.unlock': ['Mở khóa tài khoản', 'Mở lại tài khoản đang bị khóa.'],
  'account.activate_invite': [
    'Gửi lời mời kích hoạt',
    'Gửi hướng dẫn để người dùng kích hoạt tài khoản và thiết lập xác thực.',
  ],
  'account.mfa.reset': [
    'Đặt lại xác thực hai bước',
    'Hỗ trợ người dùng thiết lập lại xác thực hai bước khi mất thiết bị.',
  ],
  'credential.manage': [
    'Quản lý phương thức xác thực và thẻ',
    'Quản lý phương thức xác thực. Cấp phát thẻ dùng quyền card.manage.',
  ],
  'session.revoke': [
    'Thu hồi phiên đăng nhập',
    'Kết thúc phiên đăng nhập theo phạm vi được máy chủ cho phép.',
  ],
  'key.read': ['Xem khóa ký', 'Xem thông tin và trạng thái các khóa ký của hệ thống.'],
  'key.rotate': [
    'Quản lý vòng đời khóa ký',
    'Chuẩn bị, kích hoạt hoặc thu hồi khóa ký; cần đáp ứng yêu cầu xác thực của máy chủ.',
  ],
};

export function permissionDetails(permission) {
  const item = typeof permission === 'string' ? { permission_code: permission } : permission;
  const code = item.permission_code || '';
  const translated = permissions[code];
  return {
    ...item,
    permission_name: translated?.[0] || item.permission_name || 'Quyền tùy chỉnh',
    description:
      translated?.[1] || item.description || 'Quyền do hệ thống bổ sung; xem mã kỹ thuật để đối chiếu.',
  };
}
