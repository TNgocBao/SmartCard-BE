package vn.kma.idp;

import org.junit.jupiter.api.Test;

public class SsoFlowTest {
    @Test
    void oidcAuthorizationLifecycle() throws Exception {
        SsoFlowChecks.main(new String[0]);
    }
}
