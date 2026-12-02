package vn.kma.idp.credential.controller;

import org.springframework.web.bind.annotation.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import jakarta.validation.Valid;
import vn.kma.idp.credential.dto.CredentialRenameRequest;
import vn.kma.idp.credential.service.CredentialSelfService;
import vn.kma.idp.security.*;

@RestController
@RequestMapping("/api/v1/me/credentials")
public class CredentialSelfController {
    private final CredentialSelfService service;private final AccessService access;
    public CredentialSelfController(CredentialSelfService service,AccessService access){this.service=service;this.access=access;}
    @GetMapping public Object list(@AuthenticationPrincipal UserPrincipal user){return service.list(user);}
    @PatchMapping("/{id}") public Object rename(@AuthenticationPrincipal UserPrincipal user,@PathVariable String id,@Valid @RequestBody CredentialRenameRequest request){access.recentAal2(user,"credential.manage");return service.rename(user,id,request.credentialName());}
    @DeleteMapping("/{id}") public void revoke(@AuthenticationPrincipal UserPrincipal user,@PathVariable String id){access.recentAal2(user,"credential.manage");service.revoke(user,id);}
}
