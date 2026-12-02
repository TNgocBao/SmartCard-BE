package vn.kma.idp.credential.service;

import java.time.Instant;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.kma.idp.auth.service.*;
import vn.kma.idp.credential.dto.*;
import vn.kma.idp.credential.repository.WebAuthnStore;
import vn.kma.idp.policy.service.RoleWebAuthnPolicyService;
import vn.kma.idp.security.UserPrincipal;
import vn.kma.idp.shared.*;

@Service
public class WebAuthnService {
    private final WebAuthnStore repository;
    private final WebAuthnVerifier verifier;
    private final AuthenticationTransactions transactions;
    private final AuthService auth;
    private final RoleWebAuthnPolicyService policies;
    public WebAuthnService(WebAuthnStore repository,WebAuthnVerifier verifier,AuthenticationTransactions transactions,AuthService auth,RoleWebAuthnPolicyService policies){this.repository=repository;this.verifier=verifier;this.transactions=transactions;this.auth=auth;this.policies=policies;}
    private String nonce(){byte[] bytes=new byte[32];new java.security.SecureRandom().nextBytes(bytes);return WebAuthnVerifier.encode(bytes);}
    private List<Map<String,Object>> descriptors(String account){
        return repository.credentialDescriptors(account).stream().map(row->{
            Map<String,Object> descriptor=new LinkedHashMap<>();
            descriptor.put("type","public-key");
            descriptor.put("id",row.get("webauthn_credential_id").toString());
            Object transports=row.get("transports");
            if(transports!=null&&!transports.toString().isBlank())descriptor.put("transports",Arrays.stream(transports.toString().split(",")).filter(value->!value.isBlank()).toList());
            return descriptor;
        }).toList();
    }
    @Transactional public Map<String,Object> registrationOptions(UserPrincipal user,WebAuthnRegistrationOptions request){
        var account=repository.account(user.accountId());auth.assertActive(account);
        String residentKey=request==null||request.residentKey()==null?"preferred":request.residentKey();
        String challenge=nonce(),handle=repository.handle(user.accountId());
        var context=new LinkedHashMap<String,Object>();
        context.put("challenge",challenge);context.put("handle",handle);context.put("sid",user.sessionId());context.put("residentKey",residentKey);
        String token=transactions.create(user.accountId(),"WEBAUTHN_REGISTER",context,120);
        return Map.of("transactionToken",token,"publicKey",Map.of("challenge",challenge,"rp",Map.of("id",verifier.rpId(),"name","KMA IdP"),"user",Map.of("id",handle,"name",account.get("username"),"displayName",account.get("username")),"pubKeyCredParams",List.of(Map.of("type","public-key","alg",-7)),"timeout",120000,"attestation","none","authenticatorSelection",Map.of("residentKey",residentKey,"userVerification","required"),"extensions",Map.of("credProps",true),"excludeCredentials",descriptors(user.accountId())));
    }
    @Transactional public Map<String,Object> register(UserPrincipal user,WebAuthnRegistration request){
        var tx=transactions.claim(request.transactionToken(),"WEBAUTHN_REGISTER",user.accountId(),user.sessionId());
        auth.assertActive(repository.account(tx.account()));
        Map<String,Object> record;
        try{record=verifier.registration(tx.context().get("challenge").toString(),tx.context().get("handle").toString(),request);}
        catch(RuntimeException e){repository.failed(tx.account(),tx.id(),"registration_failed");return Map.of("error","WEBAUTHN_VERIFICATION_FAILED");}
        var stored=new LinkedHashMap<>(record);
        if(request.transports()!=null&&!request.transports().isEmpty())stored.put("transports",request.transports().stream().distinct().sorted().collect(java.util.stream.Collectors.joining(",")));
        if(request.residentKey()!=null)stored.put("resident_key",request.residentKey());
        if(request.authenticatorAttachment()!=null)stored.put("authenticator_attachment",request.authenticatorAttachment().toUpperCase(Locale.ROOT));
        return Map.of("credentialId",repository.register(tx.account(),stored),"credentialName","Passkey","status","ACTIVE");
    }
    @Transactional public Map<String,Object> authenticationOptions(String username){
        Map<String,Object> account;
        try{account=repository.byUsername(username);}catch(ApiException e){throw new ApiException(401,"AUTHENTICATION_FAILED");}
        auth.assertActive(account);String id=account.get("id").toString(),challenge=nonce();
        var allowed=descriptors(id);if(allowed.isEmpty())throw new ApiException(401,"AUTHENTICATION_FAILED");
        return Map.of("transactionToken",transactions.create(id,"WEBAUTHN_AUTHENTICATE",Map.of("challenge",challenge),120),"publicKey",Map.of("challenge",challenge,"rpId",verifier.rpId(),"allowCredentials",allowed,"userVerification","required","timeout",120000));
    }
    @Transactional public Map<String,Object> discoverableAuthenticationOptions(){
        String challenge=nonce();
        String token=transactions.create(null,"WEBAUTHN_DISCOVERABLE_AUTHENTICATE",Map.of("challenge",challenge),120);
        return Map.of("transactionToken",token,"publicKey",Map.of("challenge",challenge,"rpId",verifier.rpId(),"userVerification","required","timeout",120000));
    }
    @Transactional public Map<String,Object> authenticate(WebAuthnAssertion proof){
        var tx=transactions.claim(proof.transactionToken(),"WEBAUTHN_AUTHENTICATE",null,null);
        auth.assertActive(repository.account(tx.account()));
        Map<String,Object> stored;WebAuthnVerifier.Verified verified;
        try{
            stored=repository.credential(tx.account(),WebAuthnVerifier.encode(WebAuthnVerifier.decode(proof.credentialId())));
            if(!"ACTIVE".equals(stored.get("credential_status"))||stored.get("expires_at")!=null&&!Instant.parse(stored.get("expires_at").toString()).isAfter(Instant.now()))throw new IllegalArgumentException();
            verified=verifier.assertion(tx.context().get("challenge").toString(),stored,proof);
        }catch(RuntimeException e){repository.failed(tx.account(),tx.id(),"assertion_failed");return Map.of("error","WEBAUTHN_VERIFICATION_FAILED");}
        if(!policies.allowsCredential(tx.account(),verified.backupEligible())){
            repository.observed(stored.get("credential_id").toString(),verified.counter(),verified.backupEligible(),verified.backedUp());
            repository.failed(tx.account(),tx.id(),"backup_eligible_policy");
            return Map.of("error","WEBAUTHN_VERIFICATION_FAILED");
        }
        repository.used(tx.account(),stored.get("credential_id").toString(),verified.counter(),verified.backupEligible(),verified.backedUp());
        return auth.createSession(tx.account(),"WEBAUTHN_UV");
    }
    @Transactional public Map<String,Object> authenticateDiscoverable(WebAuthnAssertion proof){
        var tx=transactions.claim(proof.transactionToken(),"WEBAUTHN_DISCOVERABLE_AUTHENTICATE",null,null);
        String account=null;
        if(proof.userHandle()==null||proof.userHandle().isBlank())return discoverableFailure(account,tx.id());
        Map<String,Object> accountRecord;
        try {
            accountRecord=repository.byUserHandle(proof.userHandle());
            account=accountRecord.get("id").toString();
            auth.assertActive(accountRecord);
        } catch(ApiException e) {
            return discoverableFailure(account,tx.id());
        }
        String encodedCredentialId;
        try {encodedCredentialId=WebAuthnVerifier.encode(WebAuthnVerifier.decode(proof.credentialId()));}
        catch(IllegalArgumentException e) {return discoverableFailure(account,tx.id());}
        Map<String,Object> stored;
        try {stored=repository.credential(account,encodedCredentialId);}
        catch(ApiException e) {return discoverableFailure(account,tx.id());}
        if(!"ACTIVE".equals(stored.get("credential_status"))||stored.get("expires_at")!=null&&!Instant.parse(stored.get("expires_at").toString()).isAfter(Instant.now()))return discoverableFailure(account,tx.id());
        if(!proof.userHandle().equals(stored.get("user_handle")))return discoverableFailure(account,tx.id());
        WebAuthnVerifier.Verified verified;
        try {verified=verifier.assertion(tx.context().get("challenge").toString(),stored,proof);}
        catch(RuntimeException e) {return discoverableFailure(account,tx.id());}
        if(!policies.allowsCredential(account,verified.backupEligible())){
            repository.observed(stored.get("credential_id").toString(),verified.counter(),verified.backupEligible(),verified.backedUp());
            return discoverableFailure(account,tx.id());
        }
        repository.used(account,stored.get("credential_id").toString(),verified.counter(),verified.backupEligible(),verified.backedUp());
        return auth.createSession(account,"WEBAUTHN_UV");
    }
    private Map<String,Object> discoverableFailure(String account,String transaction){
        repository.failed(account,transaction,"assertion_failed");
        return Map.of("error","AUTHENTICATION_FAILED");
    }
}
