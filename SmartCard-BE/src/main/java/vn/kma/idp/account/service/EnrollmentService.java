package vn.kma.idp.account.service;

import java.nio.charset.StandardCharsets;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.kma.idp.auth.service.*;
import vn.kma.idp.credential.service.TotpService;
import vn.kma.idp.shared.ApiException;
import vn.kma.idp.account.dto.PasswordSetupProof;
import vn.kma.idp.account.repository.AccountRepository;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

@Service
public class EnrollmentService {
    private final AuthenticationTransactions transactions;private final TotpService totp;private final RecoveryService recovery;private final AuthService auth;private final AccountRepository accounts;private final BCryptPasswordEncoder passwords;
    public EnrollmentService(AuthenticationTransactions transactions,TotpService totp,RecoveryService recovery,AuthService auth,AccountRepository accounts,BCryptPasswordEncoder passwords){this.transactions=transactions;this.totp=totp;this.recovery=recovery;this.auth=auth;this.accounts=accounts;this.passwords=passwords;}
    @Transactional public void setPassword(PasswordSetupProof request) {
        String password = request.password();
        if (password == null || password.isBlank()) throw new ApiException(400, "PASSWORD_REQUIRED");
        if (password.codePointCount(0, password.length()) < 6) throw new ApiException(400, "PASSWORD_TOO_SHORT");
        if (password.getBytes(StandardCharsets.UTF_8).length > 72) throw new ApiException(400, "PASSWORD_TOO_LONG");
        if (!password.equals(request.confirmPassword())) throw new ApiException(400, "PASSWORD_CONFIRMATION_MISMATCH");
        var tx=transactions.load(request.enrollmentToken(),"ENROLLMENT","RECOVERY_ENROLLMENT");
        accounts.lockAccount(tx.account());
        accounts.setInitialPassword(tx.account(),"Initial password",passwords.encode(password));
        tx.context().put("initialPasswordSet",true);
        transactions.update(tx);
    }
    @Transactional public Map<String,Object> setup(String token) {
        var tx=transactions.load(token,"ENROLLMENT","RECOVERY_ENROLLMENT");
        if("ENROLLMENT".equals(tx.purpose())&&!Boolean.TRUE.equals(tx.context().get("initialPasswordSet")))throw new ApiException(409,"INITIAL_PASSWORD_REQUIRED");
        if(tx.context().containsKey("credentialId"))throw new ApiException(409,"SETUP_ALREADY_STARTED");
        var result=totp.setup(tx.account());tx.context().put("credentialId",result.get("credentialId"));transactions.update(tx);return result;
    }
    @Transactional public Map<String,Object> verify(String token,String code) {
        var tx=transactions.load(token,"ENROLLMENT","RECOVERY_ENROLLMENT");
        if("ENROLLMENT".equals(tx.purpose())&&!Boolean.TRUE.equals(tx.context().get("initialPasswordSet")))throw new ApiException(409,"INITIAL_PASSWORD_REQUIRED");
        if(!tx.context().containsKey("credentialId"))throw new ApiException(409,"SETUP_REQUIRED");
        if(!totp.confirm(tx.account(),tx.context().get("credentialId").toString(),code)){transactions.failed(tx);return Map.of("error","AUTHENTICATION_FAILED");}
        transactions.consume(tx);var result=new HashMap<>(auth.createSession(tx.account(),tx.context().get("primary").toString()+"+TOTP"));result.put("oneTimeRecoveryCodes",recovery.regenerate(tx.account()));return result;
    }
}
