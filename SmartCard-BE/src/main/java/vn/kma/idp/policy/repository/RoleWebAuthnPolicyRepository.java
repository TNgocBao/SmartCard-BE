package vn.kma.idp.policy.repository;

import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import vn.kma.idp.policy.entity.RoleWebAuthnPolicy;

public interface RoleWebAuthnPolicyRepository extends JpaRepository<RoleWebAuthnPolicy, String> {
    Optional<RoleWebAuthnPolicy> findByRoleId(String roleId);
}
