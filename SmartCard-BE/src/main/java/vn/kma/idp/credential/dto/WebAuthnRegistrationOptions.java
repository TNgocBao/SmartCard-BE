package vn.kma.idp.credential.dto;

import jakarta.validation.constraints.Pattern;

public record WebAuthnRegistrationOptions(
    @Pattern(regexp="^(preferred|required)$") String residentKey) {}
