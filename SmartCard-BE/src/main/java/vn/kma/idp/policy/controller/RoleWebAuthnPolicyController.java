package vn.kma.idp.policy.controller;

import jakarta.validation.Valid;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import vn.kma.idp.policy.dto.RoleWebAuthnPolicyUpdate;
import vn.kma.idp.policy.service.RoleWebAuthnPolicyService;
import vn.kma.idp.security.AccessService;
import vn.kma.idp.security.UserPrincipal;

@RestController
@RequestMapping("/api/v1/roles/{roleId}/webauthn-policy")
public class RoleWebAuthnPolicyController {
    private final RoleWebAuthnPolicyService service;
    private final AccessService access;

    public RoleWebAuthnPolicyController(RoleWebAuthnPolicyService service, AccessService access) {
        this.service = service;
        this.access = access;
    }

    @GetMapping
    public Object get(@AuthenticationPrincipal UserPrincipal user, @PathVariable String roleId) {
        access.require(user, "idp.manage");
        access.recentAal2(user, "idp.manage");
        return service.get(roleId);
    }

    @PutMapping
    public Object update(
            @AuthenticationPrincipal UserPrincipal user,
            @PathVariable String roleId,
            @Valid @RequestBody RoleWebAuthnPolicyUpdate request) {
        access.require(user, "idp.manage");
        access.recentAal2(user, "idp.manage");
        return service.update(user.accountId(), roleId, request);
    }
}
