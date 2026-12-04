package vn.kma.idp;

import java.security.*;
import java.util.*;
import java.util.concurrent.*;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.*;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.transaction.support.TransactionTemplate;
import vn.kma.idp.account.repository.AccountRepository;
import vn.kma.idp.account.service.AccountService;
import vn.kma.idp.credential.dto.*;
import vn.kma.idp.credential.repository.SmartCardEnrollmentChallengeRepository;
import vn.kma.idp.credential.service.SmartCardReprovisionService;
import vn.kma.idp.security.UserPrincipal;
import vn.kma.idp.shared.*;
import static org.junit.jupiter.api.Assertions.*;

class SmartCardAssignmentTest {
    private Database db;
    private AccountService accounts;
    private SmartCardReprovisionService cards;
    private TransactionTemplate tx;
    private KeyPair keys;
    private String spki;

    @BeforeEach void setup() throws Exception {
        var source = new DriverManagerDataSource("jdbc:h2:mem:cards" + UUID.randomUUID() + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "sa", "");
        Flyway.configure().dataSource(source).locations("classpath:db/migration").load().migrate();
        db = new Database(new JdbcTemplate(source));
        tx = new TransactionTemplate(new DataSourceTransactionManager(source));
        var env = new MockEnvironment().withProperty("app.allow-simulator", "true");
        accounts = new AccountService(new AccountRepository(db), null, env, null);
        cards = new SmartCardReprovisionService(db, new SmartCardEnrollmentChallengeRepository(db), env);
        var generator = KeyPairGenerator.getInstance("RSA"); generator.initialize(2048);
        keys = generator.generateKeyPair();
        spki = Base64.getEncoder().encodeToString(keys.getPublic().getEncoded());
    }

    private String account(String name) {
        return tx.execute(status -> accounts.onboard(null, name, name, name + "@example.invalid").get("accountId").toString());
    }
    private void enroll(String account, String card) {
        tx.executeWithoutResult(status -> accounts.enroll(account, account, card, spki, "SIMULATOR"));
    }
    private int active(String account) {
        return db.jdbc.queryForObject("SELECT COUNT(*) FROM credential WHERE account_id=? AND credential_type='SMART_CARD' AND status='ACTIVE'", Integer.class, account);
    }
    private void error(String code, Runnable action) {
        var failure = assertThrows(ApiException.class, action::run);
        assertEquals(409, failure.status); assertEquals(code, failure.code);
    }
    private Map<String,Object> replace(String account, String oldCard, String newCard) throws Exception {
        var actor = new UserPrincipal(account, "test", List.of("idp.manage"));
        var challenge = tx.execute(status -> cards.enrollmentChallenge(actor, account, new EnrollmentChallengeRequest(newCard, spki, "SIMULATOR")));
        var signer = Signature.getInstance("SHA256withRSA"); signer.initSign(keys.getPrivate());
        signer.update(Base64.getDecoder().decode(challenge.get("payload").toString()));
        var request = new ReprovisionRequest(oldCard, challenge.get("challengeId").toString(), newCard, spki, "SIMULATOR", Base64.getEncoder().encodeToString(signer.sign()), "Replace lost card");
        return tx.execute(status -> cards.reprovision(actor, account, request));
    }

    @Test void rejectsSecondActiveCardAndSharedCard() {
        var first = account("first"); var second = account("second");
        enroll(first, "1".repeat(32));
        error("ACCOUNT_ALREADY_HAS_ACTIVE_CARD", () -> enroll(first, "2".repeat(32)));
        error("CARD_ALREADY_ASSIGNED", () -> enroll(second, "1".repeat(32)));
        assertEquals(1, active(first)); assertEquals(0, active(second));
    }

    @Test void rejectsEnrollmentForLockedAccount() {
        var locked = account("locked");
        tx.executeWithoutResult(status -> db.jdbc.update("UPDATE account SET is_locked=true WHERE id=?", locked));
        error("ACCOUNT_NOT_ENROLLABLE", () -> enroll(locked, "3".repeat(32)));
        assertEquals(0, active(locked));
    }

    @Test void replacementWithoutOldIdentifierRevokesOldAndKeepsHistory() throws Exception {
        var account = account("replace"); enroll(account, "1".repeat(32));
        var session = db.insert("idp_session", Map.of("account_id", account, "session_id_hash", "session", "status", "ACTIVE", "expires_at", "2099-01-01T00:00:00Z"));
        var refresh = db.insert("refresh_token", Map.of("account_id", account, "session_id", session, "token_hash", "refresh", "status", "ACTIVE"));
        var result = replace(account, null, "2".repeat(32));
        assertEquals("1".repeat(32), result.get("revokedOldCardIdentifier"));
        assertEquals(1, active(account));
        assertEquals("REVOKED", db.one("SELECT status FROM smart_card_credential WHERE card_identifier=?", "1".repeat(32)).get("status"));
        assertEquals(2, db.jdbc.queryForObject("SELECT COUNT(*) FROM credential WHERE account_id=? AND credential_type='SMART_CARD'", Integer.class, account));
        assertEquals("REVOKED", db.one("SELECT status FROM idp_session WHERE id=?", session).get("status"));
        assertEquals("REVOKED", db.one("SELECT status FROM refresh_token WHERE id=?", refresh).get("status"));
    }

    @Test void replacementCannotTakeAnotherAccountsCardOrRevokeItsCard() throws Exception {
        var first = account("first"); var second = account("second");
        enroll(first, "1".repeat(32)); enroll(second, "2".repeat(32));
        error("CARD_ALREADY_ASSIGNED", () -> {
            try { replace(first, "1".repeat(32), "2".repeat(32)); }
            catch (RuntimeException e) { throw e; } catch (Exception e) { throw new RuntimeException(e); }
        });
        replace(first, "2".repeat(32), "3".repeat(32));
        assertEquals(1, active(first)); assertEquals(1, active(second));
        assertEquals("ACTIVE", db.one("SELECT status FROM smart_card_credential WHERE card_identifier=?", "2".repeat(32)).get("status"));
    }

    @Test void databaseRejectsBypassingAccountLimitAndReleasesSlotOnRevocation() {
        var account = account("constraint"); enroll(account, "1".repeat(32));
        assertThrows(DataIntegrityViolationException.class, () -> tx.executeWithoutResult(status ->
            db.insert("credential", Map.of("account_id", account, "credential_type", "SMART_CARD", "status", "ACTIVE"))));
        tx.executeWithoutResult(status -> {
            db.jdbc.update("UPDATE credential SET status='REVOKED' WHERE account_id=? AND credential_type='SMART_CARD'", account);
            db.jdbc.update("UPDATE smart_card_credential SET status='REVOKED' WHERE card_identifier=?", "1".repeat(32));
        });
        enroll(account, "2".repeat(32));
        assertEquals(1, active(account));
        error("CARD_IDENTIFIER_RETIRED", () -> enroll(account("reuse"), "1".repeat(32)));
    }

    @Test void concurrentEnrollmentsOnlyActivateOneCard() throws Exception {
        var account = account("concurrent");
        var start = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var tasks = new ArrayList<Future<Boolean>>();
            for (var card : List.of("1".repeat(32), "2".repeat(32))) tasks.add(pool.submit(() -> {
                start.await();
                try { enroll(account, card); return true; }
                catch (ApiException conflict) { assertEquals("ACCOUNT_ALREADY_HAS_ACTIVE_CARD", conflict.code); return false; }
            }));
            start.countDown();
            int success = 0; for (var task : tasks) if (task.get(15, TimeUnit.SECONDS)) success++;
            assertEquals(1, success); assertEquals(1, active(account));
        }
    }

    @Test void concurrentAccountsCannotShareOneCard() throws Exception {
        var first = account("first"); var second = account("second");
        var start = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var tasks = new ArrayList<Future<Boolean>>();
            for (var account : List.of(first, second)) tasks.add(pool.submit(() -> {
                start.await();
                try { enroll(account, "1".repeat(32)); return true; }
                catch (ApiException conflict) { assertEquals("CARD_ALREADY_ASSIGNED", conflict.code); return false; }
                catch (DataIntegrityViolationException conflict) { return false; }
            }));
            start.countDown();
            int success = 0; for (var task : tasks) if (task.get(15, TimeUnit.SECONDS)) success++;
            assertEquals(1, success); assertEquals(1, active(first) + active(second));
            assertEquals(1, db.jdbc.queryForObject("SELECT COUNT(*) FROM smart_card_credential", Integer.class));
            assertEquals(1, db.jdbc.queryForObject("SELECT COUNT(*) FROM credential WHERE credential_type='SMART_CARD'", Integer.class));
        }
    }
}
