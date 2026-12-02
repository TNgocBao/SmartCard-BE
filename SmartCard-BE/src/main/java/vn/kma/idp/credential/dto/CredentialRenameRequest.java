package vn.kma.idp.credential.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record CredentialRenameRequest(
    @NotBlank
    @Size(max = 80)
    @Pattern(regexp = "[^\\p{Cntrl}]+")
    String credentialName) {}
