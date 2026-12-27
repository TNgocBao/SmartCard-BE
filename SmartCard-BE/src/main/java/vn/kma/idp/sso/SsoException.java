package vn.kma.idp.sso;

/**
 * Protocol errors contain fixed descriptions, never tokens or client secrets.
 */
public final class SsoException extends RuntimeException {
    public final String error;
    public final int status;

    public SsoException(String error) {
        this(error, 400);
    }

    public SsoException(String error, int status) {
        super(error);
        this.error = error;
        this.status = status;
    }
}
