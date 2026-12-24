package vn.kma.idp.credential.controller;

import java.util.*;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.web.bind.annotation.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Transactional;
import vn.kma.idp.shared.*;
import vn.kma.idp.security.*;
import vn.kma.idp.account.service.AccountService;
import vn.kma.idp.auth.service.AuthService;

@RestController
public class CardAgentController {
    private final Database db;
    private final AccessService access;
    private final AccountService accounts;
    private final AuthService auth;

    public CardAgentController(Database db, AccessService access, AccountService accounts, AuthService auth) {
        this.db = db;
        this.access = access;
        this.accounts = accounts;
        this.auth = auth;
    }

    @GetMapping("/api/v1/smart-cards/agent-view")
    public Map<String, String> view(@AuthenticationPrincipal UserPrincipal user) {
        boolean admin = access.has(user, "card.inventory.read");
        var result = new LinkedHashMap<String, String>();
        result.put("accountId", user.accountId());
        result.put("inventoryRead", Boolean.toString(admin));
        result.put("cardManage", Boolean.toString(access.has(user, "card.manage")));
        String sql = "SELECT s.card_identifier,c.account_id,c.status,s.revoke_reason,a.username FROM smart_card_credential s JOIN credential c ON c.id=s.credential_id JOIN account a ON a.id=c.account_id";
        var rows = admin ? db.jdbc.queryForList(sql)
                : db.jdbc.queryForList(sql + " WHERE c.account_id=? AND c.status='ACTIVE' AND s.status='ACTIVE'",
                        user.accountId());
        for (var row : rows) {
            String id = row.get("card_identifier").toString();
            String state = "ACTIVE".equals(row.get("status")) ? "ASSIGNED"
                    : "RETURN_TO_POOL".equals(row.get("revoke_reason")) ? "RETURNED" : "REVOKED";
            result.put("state_" + id, state);
            result.put("owner_" + id, row.get("account_id").toString());
            result.put("userCode_" + id, row.get("username").toString());
        }
        return result;
    }

    @GetMapping("/api/v1/smart-cards/assignable-accounts")
    public Map<String, Object> accounts(@AuthenticationPrincipal UserPrincipal user,
            @RequestParam(defaultValue = "0") int page) {
        access.require(user, "card.manage");
        if (page < 0 || page > 10000)
            throw new ApiException(400, "INVALID_PAGE");
        return Map.of("data", db.jdbc.queryForList(
                "SELECT a.id,a.username,a.status,EXISTS(SELECT 1 FROM credential c WHERE c.account_id=a.id AND c.credential_type='SMART_CARD' AND c.status='ACTIVE') AS has_active_card FROM account a ORDER BY a.username,a.id LIMIT 100 OFFSET ?",
                page * 100), "totalElements", db.jdbc.queryForObject("SELECT COUNT(*) FROM account", Long.class));
    }

    public record LoginStart(@NotBlank @Size(max = 128) String username) {
    }

    @PostMapping("/api/v1/auth/smart-card/start")
    public Map<String, Object> start(@Valid @RequestBody LoginStart request) {
        var rows = db.jdbc.queryForList(
                "SELECT s.card_identifier FROM smart_card_credential s JOIN credential c ON c.id=s.credential_id JOIN account a ON a.id=c.account_id WHERE a.username=? AND c.status='ACTIVE' AND s.status='ACTIVE'",
                request.username());
        if (rows.size() != 1)
            throw new ApiException(401, "AUTHENTICATION_FAILED");
        String id = rows.getFirst().get("card_identifier").toString();
        var result = new LinkedHashMap<String, Object>(auth.challenge(request.username(), id));
        result.put("cardSelector", AuthService.hash(id));
        return result;
    }

    @PostMapping("/api/v1/smart-cards/{cardIdentifier}/return")
    @Transactional
    public Map<String, Object> returnCard(@AuthenticationPrincipal UserPrincipal user,
            @PathVariable String cardIdentifier) {
        access.require(user, "card.manage");
        var card = db.one(
                "SELECT c.id,c.account_id,c.status,s.revoke_reason FROM credential c JOIN smart_card_credential s ON s.credential_id=c.id WHERE s.card_identifier=?",
                cardIdentifier);
        if (!"ACTIVE".equals(card.get("status"))) {
            if ("RETURN_TO_POOL".equals(card.get("revoke_reason")))
                return Map.of("status", "RETURNED");
            throw new ApiException(409, "CARD_IDENTIFIER_RETIRED");
        }
        accounts.revokeCredential(user.accountId(), card.get("id").toString());
        db.jdbc.update("UPDATE smart_card_credential SET revoke_reason='RETURN_TO_POOL' WHERE credential_id=?",
                card.get("id"));
        return Map.of("status", "RETURNED");
    }
}
