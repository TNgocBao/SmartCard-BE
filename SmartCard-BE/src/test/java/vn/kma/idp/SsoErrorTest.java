package vn.kma.idp;

import org.junit.jupiter.api.Test;

class SsoErrorTest {
    @Test
    void browserAuthorizationNeverPromptsForHttpBasicCredentials() throws Exception {
        SsoErrorChecks.main(new String[0]);
    }
}
