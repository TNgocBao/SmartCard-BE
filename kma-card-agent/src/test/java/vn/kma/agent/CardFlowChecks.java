package vn.kma.agent;

import java.security.KeyFactory;
import java.security.SecureRandom;
import java.security.Signature;
import java.security.spec.X509EncodedKeySpec;
import java.util.Arrays;
import java.util.Base64;

/** Standalone regression check for the mock agent's card flow. */
public final class CardFlowChecks {
    private static final char[] PUK="99999999".toCharArray();

    private static final class SwapTransport implements CardTransport {
        private final CardTransport first;
        private final CardTransport replacement;
        private int connections;
        private CardTransport active;
        SwapTransport(CardTransport first,CardTransport replacement){this.first=first;this.replacement=replacement;}
        public String transportType(){return "SIMULATOR";}
        public boolean isCardPresent(){return true;}
        public void connect()throws CardOperationException{active=connections++==0?first:replacement;active.connect();}
        public byte[] transmit(byte[] apdu)throws CardOperationException{return active.transmit(apdu);}
        public void disconnect(){if(active!=null)active.disconnect();active=null;}
    }

    private static final class MalformedProfileTransport implements CardTransport {
        private final CardTransport delegate=new InMemorySimulatorTransport();
        private final byte[] profile;
        MalformedProfileTransport(byte[] profile){this.profile=profile;}
        public String transportType(){return "SIMULATOR";}
        public boolean isCardPresent(){return true;}
        public void connect()throws CardOperationException{delegate.connect();}
        public byte[] transmit(byte[] apdu)throws CardOperationException{
            if((apdu[1]&0xFF)==0x54){
                byte[] response=Arrays.copyOf(profile,profile.length+2);
                response[profile.length]=(byte)0x90;response[profile.length+1]=0;
                return response;
            }
            return delegate.transmit(apdu);
        }
        public void disconnect(){delegate.disconnect();}
    }

    public static void main(String[] args) throws Exception {
        var card = new CardClient(new InMemorySimulatorTransport());
        var identity = card.readIdentity();
        require(!card.readProfile().provisioned(), "new card should have no profile");
        try {
            card.provisionProfile("11111111".toCharArray(), "U01", "Demo User", "KMA", "2026");
            throw new AssertionError("wrong PUK accepted");
        } catch (CardOperationException expected) {
            require(expected.getHttpStatus() == 401, "wrong PUK response");
        }
        card.provisionProfile("99999999".toCharArray(), "U01", "Demo User", "KMA", "2026");
        require("Demo User".equals(card.readProfile().fullName()), "profile round trip");
        byte[] challenge = new byte[32];
        new SecureRandom().nextBytes(challenge);
        String payload = Base64.getEncoder().encodeToString(challenge);
        try {
            card.signChallenge(payload, "000000".toCharArray());
            throw new AssertionError("wrong PIN accepted");
        } catch (CardOperationException expected) {
            require(expected.getHttpStatus() == 401, "wrong PIN response");
        }
        byte[] signature = Base64.getDecoder().decode(card.signChallenge(payload, "123456".toCharArray()));
        var key = KeyFactory.getInstance("RSA").generatePublic(new X509EncodedKeySpec(Base64.getDecoder().decode(identity.publicKeySpki())));
        var verifier = Signature.getInstance("SHA256withRSA");
        verifier.initVerify(key);
        verifier.update(challenge);
        require(verifier.verify(signature), "RSA signature");
        card.changePin("123456".toCharArray(), "654321".toCharArray());
        card.signChallenge(payload, "654321".toCharArray());
        try {
            card.provisionProfile("99999999".toCharArray(), "U01", "X".repeat(241), "KMA", "2026");
            throw new AssertionError("oversized profile accepted");
        } catch (CardOperationException expected) {
            require("PROFILE_TOO_LARGE".equals(expected.getErrorCode()), "oversized profile response");
        }
        require("Demo User".equals(card.readProfile().fullName()), "invalid write changed profile");
        for (int attempt = 0; attempt < 5; attempt++) {
            try {
                card.signChallenge(payload, "000000".toCharArray());
                throw new AssertionError("wrong PIN accepted");
            } catch (CardOperationException expected) {
                require(expected.getHttpStatus() >= 400, "wrong PIN status");
            }
        }
        try {
            card.signChallenge(payload, "654321".toCharArray());
            throw new AssertionError("blocked PIN accepted");
        } catch (CardOperationException expected) {
            require(expected.getStatusWord() == 0x6983, "blocked PIN response");
        }
        card.provisionProfile(PUK.clone(),"SV01","Nguyễn Văn Á","Đơn vị bảo mật","2026-12-04T10:20:30Z");
        var unicodeProfile=card.readProfile();
        require("Nguyễn Văn Á".equals(unicodeProfile.fullName())&&"Đơn vị bảo mật".equals(unicodeProfile.orgUnit()),"UTF-8 profile round trip");
        var reset = card.resetCard("99999999".toCharArray(), "123456".toCharArray());
        require(!identity.cardIdentifier().equals(reset.cardIdentifier()), "reset retained identity");
        require(!identity.publicKeySpki().equals(reset.publicKeySpki()), "reset retained RSA key");
        require(!card.readProfile().provisioned(), "reset retained profile");
        card.signChallenge(payload, "123456".toCharArray());

        var oldCard=new InMemorySimulatorTransport();
        var replacementCard=new InMemorySimulatorTransport();
        var swapped=new CardClient(new SwapTransport(oldCard,replacementCard));
        String expectedId=swapped.readIdentity().cardIdentifier();
        try {
            swapped.provisionProfile(PUK.clone(),"U02","Swapped","KMA","2026",null,null,expectedId);
            throw new AssertionError("provision accepted a swapped card");
        } catch(CardOperationException expected) {
            require("CARD_CHANGED".equals(expected.getErrorCode()),"swapped card rejected before provisioning");
        }
        require(!new CardClient(replacementCard).readProfile().provisioned(),"swapped card was not modified");
        for(byte[] malformed:new byte[][]{
                "U|Name|Org".getBytes(java.nio.charset.StandardCharsets.UTF_8),
                new byte[]{(byte)0xC3,'|','N','|','O','|','D'},
                "|||".getBytes(java.nio.charset.StandardCharsets.UTF_8)}) {
            try {
                new CardClient(new MalformedProfileTransport(malformed)).readProfile();
                throw new AssertionError("malformed profile accepted");
            } catch(CardOperationException expected) {
                require("CARD_DATA_INVALID".equals(expected.getErrorCode()),"malformed profile rejected");
            }
        }
        System.out.println("CARD FLOW CHECKS PASSED");
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
