package com.stressguard.users;

import com.stressguard.shared.security.Role;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

public interface UserRepository extends JpaRepository<UserAccount, UUID>, JpaSpecificationExecutor<UserAccount> {

    long countByOrgIdAndRoleAndStatus(UUID orgId, Role role, UserStatus status);
}
