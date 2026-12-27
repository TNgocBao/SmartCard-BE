package vn.kma.idp.sso;

import java.net.URI;
import java.util.*;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.*;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.*;

@RestController
public class OidcController {
    private final SsoService service;
    private final SsoSessionCookieAdvice cookies;

    public OidcController(SsoService service, SsoSessionCookieAdvice cookies) {
        this.service = service;
        this.cookies = cookies;
    }

    @GetMapping("/.well-known/openid-configuration")
    public Object discovery() {
        return service.discovery();
    }

    @GetMapping("/oauth2/authorize")
    public ResponseEntity<Void> authorize(@RequestParam MultiValueMap<String, String> query,
            @CookieValue(name = SsoSessionCookieAdvice.NAME, required = false) String cookie) {
        return redirect(service.authorize(single(query), cookie));
    }

    @PostMapping(value = "/oauth2/token", consumes = MediaType.APPLICATION_FORM_URLENCODED_VALUE)
    public ResponseEntity<Object> token(@RequestParam MultiValueMap<String, String> form,
            @RequestHeader(name = "Authorization", required = false) String header) {
        return json(service.token(single(form), header));
    }

    @RequestMapping(value = "/oauth2/userinfo", method = { RequestMethod.GET, RequestMethod.POST })
    public ResponseEntity<Object> userInfo(@RequestHeader(name = "Authorization", required = false) String header) {
        if (header == null || !header.startsWith("Bearer "))
            throw new SsoException("invalid_token", 401);
        return json(service.userInfo(header.substring(7)));
    }

    @PostMapping(value = "/oauth2/introspect", consumes = MediaType.APPLICATION_FORM_URLENCODED_VALUE)
    public ResponseEntity<Object> introspect(@RequestParam MultiValueMap<String, String> form,
            @RequestHeader(name = "Authorization", required = false) String header) {
        return json(service.introspect(single(form), header));
    }

    @PostMapping(value = "/oauth2/revoke", consumes = MediaType.APPLICATION_FORM_URLENCODED_VALUE)
    public ResponseEntity<Object> revoke(@RequestParam MultiValueMap<String, String> form,
            @RequestHeader(name = "Authorization", required = false) String header) {
        service.revoke(single(form), header);
        return json(Map.of());
    }

    @RequestMapping(value = "/oauth2/logout", method = { RequestMethod.GET, RequestMethod.POST })
    public ResponseEntity<Void> logout(@RequestParam MultiValueMap<String, String> form,
            @CookieValue(name = SsoSessionCookieAdvice.NAME, required = false) String cookie) {
        var response = redirect(service.logout(single(form), cookie));
        return ResponseEntity.status(response.getStatusCode()).headers(response.getHeaders())
                .header(HttpHeaders.SET_COOKIE, cookies.cookie("", 0)).build();
    }

    private static Map<String, String> single(MultiValueMap<String, String> input) {
        if (input.size() > 20)
            throw new SsoException("invalid_request");
        var result = new LinkedHashMap<String, String>();
        input.forEach((key, values) -> {
            if (key.length() > 64 || values.size() != 1 || values.getFirst().length() > 16384)
                throw new SsoException("invalid_request");
            result.put(key, values.getFirst());
        });
        return result;
    }

    private static ResponseEntity<Void> redirect(String location) {
        return ResponseEntity.status(302).location(URI.create(location)).header("Cache-Control", "no-store")
                .header("Pragma", "no-cache").build();
    }

    private static ResponseEntity<Object> json(Object body) {
        return ResponseEntity.ok().header("Cache-Control", "no-store").header("Pragma", "no-cache").body(body);
    }
}
