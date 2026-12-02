package vn.kma.idp.credential.repository;

import java.util.*;
import org.springframework.stereotype.Repository;
import vn.kma.idp.shared.*;

@Repository
public class CredentialQueryRepository {
    private final Database db;
    public CredentialQueryRepository(Database db){this.db=db;}
    public List<Map<String,Object>> own(String account){return db.jdbc.queryForList("""
        SELECT c.id,c.credential_type,COALESCE(w.authenticator_attachment,c.credential_type) AS authenticator_class,c.credential_name,
               c.status,c.registered_at,c.last_used_at,c.expires_at,c.revoked_at,
               COALESCE(NULLIF(w.transports,''),sc.transport) AS transport,
               w.aaguid,w.resident_key,w.backup_eligible,w.backup_state
        FROM credential c
        LEFT JOIN webauthn_credential w ON w.credential_id=c.id
        LEFT JOIN smart_card_credential sc ON sc.credential_id=c.id
        WHERE c.account_id=?
        ORDER BY c.registered_at DESC,c.id
        LIMIT 100
        """,account);}
    public Map<String,Object> requireOwn(String account,String id){return db.one("SELECT id,credential_type,status FROM credential WHERE account_id=? AND id=?",account,id);}
    public void lockAccount(String account){db.one("SELECT id FROM account WHERE id=? FOR UPDATE",account);}
    public void lockSuperuserRole(){db.jdbc.queryForList("SELECT id FROM role WHERE role_code='SUPER_ADMIN' FOR UPDATE");}
    public int otherPrimary(String account,String excluding){return db.jdbc.queryForObject("SELECT COUNT(*) FROM credential WHERE account_id=? AND id<>? AND credential_type IN ('PASSWORD','SMART_CARD','WEBAUTHN') AND status='ACTIVE' AND (expires_at IS NULL OR expires_at>?)",Integer.class,account,excluding,Database.now());}
    public int renameOwnActive(String account,String id,String name){return db.jdbc.update("UPDATE credential SET credential_name=? WHERE account_id=? AND id=? AND status='ACTIVE'",name,account,id);}
    public void audit(String actor,String action,String id){db.audit(actor,action,"credential",id,"SUCCESS");}
}
