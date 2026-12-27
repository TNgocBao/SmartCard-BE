package vn.kma.idp.sso;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import vn.kma.idp.security.*;

@RestController
public class SsoManagementController {
    private final SsoClientService clients;
    private final SsoService sso;
    private final AccessService access;

    public SsoManagementController(SsoClientService clients, SsoService sso, AccessService access) {
        this.clients = clients;
        this.sso = sso;
        this.access = access;
    }

    @GetMapping("/api/v1/sso/clients")
    public Object list(@AuthenticationPrincipal UserPrincipal actor) {
        access.require(actor, "sso.client.read");
        return clients.list();
    }

    @GetMapping("/api/v1/sso/clients/{id}")
    public Object detail(@AuthenticationPrincipal UserPrincipal actor, @PathVariable String id) {
        access.require(actor, "sso.client.read");
        return clients.detail(id);
    }

    @PostMapping("/api/v1/sso/clients")
    public Object create(@AuthenticationPrincipal UserPrincipal actor, @RequestBody SsoClientService.Input input) {
        manage(actor);
        return clients.save(actor, null, input);
    }

    @PatchMapping("/api/v1/sso/clients/{id}")
    public Object update(@AuthenticationPrincipal UserPrincipal actor, @PathVariable String id,
            @RequestBody SsoClientService.Input input) {
        manage(actor);
        return clients.save(actor, id, input);
    }

    @PostMapping("/api/v1/sso/clients/{id}/rotate-secret")
    public Object rotate(@AuthenticationPrincipal UserPrincipal actor, @PathVariable String id) {
        manage(actor);
        return clients.rotate(actor, id);
    }

    @DeleteMapping("/api/v1/sso/clients/{id}")
    public void disable(@AuthenticationPrincipal UserPrincipal actor, @PathVariable String id) {
        manage(actor);
        clients.disable(actor, id);
    }

    @GetMapping("/api/v1/me/consents")
    public Object consents(@AuthenticationPrincipal UserPrincipal actor) {
        return sso.consents(actor.accountId());
    }

    @DeleteMapping("/api/v1/me/consents/{applicationId}")
    public void revoke(@AuthenticationPrincipal UserPrincipal actor, @PathVariable String applicationId) {
        sso.revokeConsent(actor.accountId(), applicationId);
    }

    private void manage(UserPrincipal actor) {
        access.require(actor, "sso.client.manage");
        access.recentAal2(actor, "sso.client.manage");
    }
}
