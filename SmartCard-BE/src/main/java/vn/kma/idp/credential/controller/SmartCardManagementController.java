package vn.kma.idp.credential.controller;

import jakarta.validation.Valid;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import vn.kma.idp.credential.dto.EnrollmentChallengeRequest;
import vn.kma.idp.credential.dto.ReprovisionRequest;
import vn.kma.idp.credential.service.SmartCardReprovisionService;
import vn.kma.idp.security.AccessService;
import vn.kma.idp.security.UserPrincipal;

/** Admin smart card lifecycle. Uses the existing `credential.manage` permission (same gate as card enrollment). */
@RestController
public class SmartCardManagementController {
    private final SmartCardReprovisionService service;
    private final AccessService access;

    public SmartCardManagementController(SmartCardReprovisionService service, AccessService access) {
        this.service = service;
        this.access = access;
    }

    @GetMapping("/api/v1/smart-cards/lookup")
    public Object lookup(@AuthenticationPrincipal UserPrincipal user, @RequestParam String cardIdentifier) {
        access.require(user, "card.inventory.read");
        return service.lookup(cardIdentifier);
    }

    @PostMapping("/api/v1/accounts/{accountId}/smart-cards/enrollment-challenge")
    public Object enrollmentChallenge(@AuthenticationPrincipal UserPrincipal user, @PathVariable String accountId, @Valid @RequestBody EnrollmentChallengeRequest request) {
        access.requireAccount(user, "card.manage", accountId);
        return service.enrollmentChallenge(user, accountId, request);
    }

    @PostMapping("/api/v1/accounts/{accountId}/smart-cards/reprovision")
    public Object reprovision(@AuthenticationPrincipal UserPrincipal user, @PathVariable String accountId, @Valid @RequestBody ReprovisionRequest request) {
        access.requireAccount(user, "card.manage", accountId);
        return service.reprovision(user, accountId, request);
    }
}
