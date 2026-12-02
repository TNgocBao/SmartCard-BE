package vn.kma.idp.credential.dto;
import java.util.List;
import jakarta.validation.constraints.*;
public record WebAuthnRegistration(
    @NotBlank @Size(max=128) String transactionToken,
    @NotBlank @Size(max=44000) String attestationObject,
    @NotBlank @Size(max=6000) String clientDataJSON,
    @Size(max=5) List<@NotBlank @Pattern(regexp="^(usb|nfc|ble|internal|hybrid)$") String> transports,
    Boolean residentKey,
    @Pattern(regexp="^(platform|cross-platform)$") String authenticatorAttachment) {}
