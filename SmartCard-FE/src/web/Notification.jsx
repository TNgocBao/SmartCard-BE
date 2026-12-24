import React from 'react';
import { AlertCircle, CheckCircle2, X } from 'lucide-react';

export function Notification({ notice, dismiss }) {
  if (!notice) return null;
  const error = notice.type === 'error';
  return (
    <div className={`toast ${notice.type}`} role={error ? 'alert' : 'status'}>
      {error ? <AlertCircle size={21} /> : <CheckCircle2 size={21} />}
      <div>
        <strong>{error ? 'Cần kiểm tra lại' : 'Đã hoàn tất'}</strong>
        <p>{notice.text}</p>
      </div>
      <button type="button" aria-label="Đóng thông báo" onClick={dismiss}>
        <X size={17} />
      </button>
    </div>
  );
}
