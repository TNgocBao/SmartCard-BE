package vn.kma.idp.credential.dto;

public record SmartCardLookup(boolean assigned, String accountId, String username, String fullName, String status) {
}
