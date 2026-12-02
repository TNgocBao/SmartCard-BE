package vn.kma.idp.credential.repository;

import java.util.*;
import org.springframework.stereotype.Repository;
import vn.kma.idp.shared.*;
import vn.kma.idp.auth.service.AuthService;

@Repository
public class WebAuthnStore {
    private final Database db;
    public WebAuthnStore(Database db){this.db=db;}
    public Map<String,Object> account(String id){return db.one("SELECT * FROM account WHERE id=? FOR UPDATE",id);}
    public Map<String,Object> byUsername(String username){return db.one("SELECT * FROM account WHERE username=?",username);}
    public Map<String,Object> byUserHandle(String userHandle){return db.one("SELECT a.* FROM account a JOIN webauthn_user_handle_lookup h ON h.account_id=a.id WHERE h.user_handle=?",userHandle);}
    public String handle(String account){
        var row=account(account);
        if(row.get("webauthn_user_handle")!=null)return row.get("webauthn_user_handle").toString();
        byte[] random=new byte[32];new java.security.SecureRandom().nextBytes(random);
        String handle=Base64.getUrlEncoder().withoutPadding().encodeToString(random);
        db.insert("webauthn_user_handle_lookup",Map.of("account_id",account,"user_handle",handle));
        db.jdbc.update("UPDATE account SET webauthn_user_handle=? WHERE id=?",handle,account);return handle;
    }
    public List<Map<String,Object>> credentialDescriptors(String account){return db.jdbc.queryForList("SELECT w.webauthn_credential_id,w.transports FROM webauthn_credential w JOIN credential c ON w.credential_id=c.id WHERE c.account_id=? AND c.status='ACTIVE' AND (c.expires_at IS NULL OR c.expires_at>?)",account,Database.now());}
    public Map<String,Object> credential(String account,String encodedId){return db.one("SELECT w.*,c.status AS credential_status,c.expires_at FROM webauthn_credential w JOIN credential c ON w.credential_id=c.id WHERE c.account_id=? AND w.credential_id_hash=? FOR UPDATE",account,AuthService.hash(encodedId));}
    public String register(String account,Map<String,Object> values){
        String id=Database.id();
        db.insert("credential",Map.of("id",id,"account_id",account,"credential_type","WEBAUTHN","credential_name","Passkey","status","ACTIVE","registered_at",Database.now()));
        var row=new LinkedHashMap<>(values);row.put("credential_id",id);row.putIfAbsent("resident_key",null);db.insert("webauthn_credential",row);
        db.audit(account,"credential.webauthn.registered","credential",id,"SUCCESS");return id;
    }
    public void observed(String id,long counter,boolean backupEligible,boolean backedUp){
        db.jdbc.update("UPDATE webauthn_credential SET sign_count=?,backup_eligible=?,backup_state=?,backup_flags_verified_at=? WHERE credential_id=?",
                counter,backupEligible,backedUp,Database.now(),id);
    }
    public void used(String account,String id,long counter,boolean backupEligible,boolean backedUp){
        observed(id,counter,backupEligible,backedUp);
        db.jdbc.update("UPDATE credential SET last_used_at=? WHERE id=?",Database.now(),id);
        db.audit(account,"auth.webauthn.verified","credential",id,"SUCCESS");
    }
    public void failed(String account,String transaction,String reason){db.audit(account,"auth.webauthn."+reason,"authentication_transaction",transaction,"FAILURE");}
}
