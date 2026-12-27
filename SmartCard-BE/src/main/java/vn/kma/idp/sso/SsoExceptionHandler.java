package vn.kma.idp.sso;

import java.util.Map;
import java.util.Set;
import java.nio.charset.StandardCharsets;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.core.annotation.Order;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;

@Order(-1)
@RestControllerAdvice
public class SsoExceptionHandler {
    @ExceptionHandler(SsoException.class)
    public ResponseEntity<Object> handle(SsoException error, HttpServletRequest request) {
        var headers = new HttpHeaders();
        headers.setCacheControl("no-store");
        headers.setPragma("no-cache");
        headers.setContentType(MediaType.APPLICATION_JSON);
        String path = request.getRequestURI().substring(request.getContextPath().length());
        boolean browserFlow = Set.of("/oauth2/authorize", "/oauth2/logout").contains(path);
        // Basic authentication belongs to back-channel client endpoints. Challenging
        // authorize opens the browser's native credential dialog instead of the IdP UI.
        if (error.status == 401 && !browserFlow)
            headers.set("WWW-Authenticate", error.error.equals("invalid_client") ? "Basic realm=\"SmartCard OIDC\""
                    : "Bearer error=\"invalid_token\"");
        String accept = request.getHeader(HttpHeaders.ACCEPT);
        if (browserFlow && accept != null && accept.toLowerCase(java.util.Locale.ROOT).contains("text/html")) {
            headers.setContentType(new MediaType("text", "html", StandardCharsets.UTF_8));
            headers.setVary(java.util.List.of(HttpHeaders.ACCEPT));
            headers.set("X-Content-Type-Options", "nosniff");
            headers.set("Content-Security-Policy",
                    "default-src 'none'; style-src 'unsafe-inline'; base-uri 'none'; frame-ancestors 'none'");
            String message = switch (error.error) {
            case "invalid_client" ->
                "Ứng dụng chưa được đăng ký, chưa cấu hình OIDC hoặc đang bị vô hiệu hóa. Quản trị viên cần kiểm tra ứng dụng SSO trên SmartCard.";
            case "invalid_redirect_uri" ->
                "Địa chỉ quay về ứng dụng chưa khớp cấu hình đã đăng ký. Quản trị viên cần kiểm tra Redirect URI.";
            case "invalid_scope" ->
                "Ứng dụng đang yêu cầu thông tin chưa được cấp quyền. Quản trị viên cần kiểm tra scope đã đăng ký.";
            default -> "Yêu cầu đăng nhập không hợp lệ hoặc đã hết hạn. Hãy quay về ứng dụng và bắt đầu đăng nhập lại.";
            };
            // Only fixed server messages are inserted. Never reflect client_id,
            // redirect_uri, tokens or exception details into this document.
            String html = """
                    <!doctype html><html lang="vi"><head><meta charset="utf-8">
                    <meta name="viewport" content="width=device-width,initial-scale=1">
                    <title>Không thể tiếp tục · SmartCard</title>
                    <style>body{margin:0;background:#f3f5f1;color:#244335;font:16px/1.7 "Segoe UI",sans-serif}
                    main{max-width:600px;margin:12vh auto;padding:32px;background:white;border:1px solid #dde5db;border-radius:20px}
                    h1{font-size:27px}a{color:#244d3a}small{color:#687e70}@media(max-width:700px){main{margin:8vh 18px;padding:24px}}</style>
                    </head><body><main><small>SMARTCARD · ĐĂNG NHẬP TẬP TRUNG</small>
                    <h1>Không thể tiếp tục đăng nhập</h1><p>%s</p>
                    <p><a href="/">Mở SmartCard để kiểm tra cấu hình</a></p>
                    <small>Không nhập mật khẩu hoặc PIN vào hộp thoại xác thực HTTP của trình duyệt.</small>
                    </main></body></html>
                    """
                    .formatted(message);
            return new ResponseEntity<>(html, headers, HttpStatusCode.valueOf(error.status));
        }
        return new ResponseEntity<>(Map.of("error", error.error), headers, HttpStatusCode.valueOf(error.status));
    }
}
