package vn.kma.idp.sso;

import java.time.Instant;
import java.util.*;
import com.nimbusds.jose.*;
import com.nimbusds.jose.crypto.*;
import com.nimbusds.jwt.*;
import org.springframework.stereotype.Service;
import vn.kma.idp.security.Keys;
import vn.kma.idp.security.JwtService;

/**
 * OIDC tokens deliberately have a different audience and verifier from API
 * tokens.
 */
@Service
public class OidcTokens {
    private final Keys keys;

    public OidcTokens(Keys keys) {
        this.keys = keys;
    }

    public String issuer() {
        return keys.issuer;
    }

    String issue(String type, Map<String, Object> session, String client, Set<String> scopes, String nonce,
            String accessToken, Map<String, Object> profile) {
        try {
            Instant now = Instant.now();
            var builder = new JWTClaimsSet.Builder().issuer(issuer()).subject(session.get("account_id").toString())
                    .audience(client).issueTime(Date.from(now)).notBeforeTime(Date.from(now.minusSeconds(1)))
                    .expirationTime(Date.from(now.plusSeconds(300))).jwtID(UUID.randomUUID().toString())
                    .claim("client_id", client).claim("token_use", type).claim("sid", session.get("id"))
                    .claim("scope", String.join(" ", scopes)).claim("scid", session.get("_client_link"))
                    .claim("acr", session.get("authentication_level"))
                    .claim("amr", List.of(session.get("amr").toString().split("\\+")))
                    .claim("auth_time", Instant.parse(session.get("authenticated_at").toString()).getEpochSecond());
            if (type.equals("id")) {
                profile.forEach(builder::claim);
                if (nonce != null && !nonce.isBlank())
                    builder.claim("nonce", nonce);
                builder.claim("at_hash", Base64.getUrlEncoder().withoutPadding()
                        .encodeToString(Arrays.copyOf(SsoService.digest(accessToken), 16)));
            }
            var key = keys.active();
            var jwt = new SignedJWT(
                    new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(key.getKeyID()).type(JOSEObjectType.JWT).build(),
                    builder.build());
            jwt.sign(new RSASSASigner(key));
            return jwt.serialize();
        } catch (JOSEException e) {
            throw new IllegalStateException("OIDC signing unavailable", e);
        }
    }

    JWTClaimsSet verify(String raw, String type, boolean allowExpired) {
        try {
            JwtService.validateStructure(raw);
            if (raw == null || raw.length() > 16384)
                throw new SsoException("invalid_token", 401);
            var jwt = SignedJWT.parse(raw);
            if (!JWSAlgorithm.RS256.equals(jwt.getHeader().getAlgorithm()) || jwt.getHeader().getKeyID() == null
                    || !jwt.verify(new RSASSAVerifier(keys.verification(jwt.getHeader().getKeyID()).toRSAPublicKey())))
                throw new SsoException("invalid_token", 401);
            var c = jwt.getJWTClaimsSet();
            String client = c.getStringClaim("client_id");
            if (!issuer().equals(c.getIssuer()) || !type.equals(c.getStringClaim("token_use")) || client == null
                    || c.getAudience().size() != 1 || !c.getAudience().contains(client) || client.equals("kma-idp-api")
                    || c.getSubject() == null || c.getStringClaim("sid") == null || c.getExpirationTime() == null
                    || c.getNotBeforeTime() == null || c.getNotBeforeTime().after(new Date())
                    || c.getIssueTime() == null || c.getIssueTime().after(new Date())
                    || (!allowExpired && !c.getExpirationTime().after(new Date())))
                throw new SsoException("invalid_token", 401);
            return c;
        } catch (org.springframework.dao.DataAccessException e) {
            throw e;
        } catch (Exception e) {
            throw new SsoException("invalid_token", 401);
        }
    }
}
