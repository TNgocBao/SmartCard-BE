package vn.kma.idp.sso;

import java.util.*;
import org.springframework.core.MethodParameter;
import org.springframework.core.env.Environment;
import org.springframework.http.*;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.http.server.*;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.mvc.method.annotation.ResponseBodyAdvice;

@RestControllerAdvice
public class SsoSessionCookieAdvice implements ResponseBodyAdvice<Object> {
    public static final String NAME = "kma_sso";
    private final boolean secure;

    public SsoSessionCookieAdvice(Environment env) {
        secure = env.getProperty("app.sso.cookie-secure", Boolean.class, true);
    }

    public String cookie(String value, long seconds) {
        return ResponseCookie.from(NAME, value).path("/").httpOnly(true).sameSite("Lax").secure(secure).maxAge(seconds)
                .build().toString();
    }

    public boolean supports(MethodParameter method, Class<? extends HttpMessageConverter<?>> converter) {
        return true;
    }

    public Object beforeBodyWrite(Object body, MethodParameter method, MediaType type,
            Class<? extends HttpMessageConverter<?>> converter, ServerHttpRequest request,
            ServerHttpResponse response) {
        if (body instanceof Map<?, ?> map && map.get("ssoToken") instanceof String token) {
            var clean = new LinkedHashMap<>(map);
            clean.remove("ssoToken");
            response.getHeaders().add(HttpHeaders.SET_COOKIE, cookie(token, 28800));
            return clean;
        }
        return body;
    }
}
