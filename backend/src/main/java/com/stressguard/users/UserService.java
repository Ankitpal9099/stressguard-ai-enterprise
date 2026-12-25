package com.stressguard.users;

import com.stressguard.audit.AuditService;
import com.stressguard.orgs.BranchService;
import com.stressguard.orgs.DepartmentService;
import com.stressguard.orgs.Department;
import com.stressguard.shared.config.StressGuardProperties;
import com.stressguard.shared.error.ApiException;
import com.stressguard.shared.security.AuthenticatedUser;
import com.stressguard.shared.security.CurrentUser;
import com.stressguard.shared.security.Emails;
import com.stressguard.shared.security.OrgType;
import com.stressguard.shared.security.Role;
import com.stressguard.shared.security.Tokens;
import com.stressguard.shared.security.UserAccessRevoked;
import com.stressguard.shared.web.PageResponse;
import com.stressguard.users.UserDtos.ChangeRoleRequest;
import com.stressguard.users.UserDtos.CreateUserRequest;
import com.stressguard.users.UserDtos.InvitationResponse;
import com.stressguard.users.UserDtos.UpdateUserRequest;
import com.stressguard.users.UserDtos.UserResponse;
import jakarta.persistence.criteria.Predicate;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The people of an organisation. Every method works inside the signed-in person's own organisation only
 * (named in the query and enforced again by the database), and applies the role rules in {@link RoleRules}.
 */
@Service
@Transactional
public class UserService {

    private final UserRepository users;
    private final BranchService branches;
    private final DepartmentService departments;
    private final OneTimeTokenStore tokens;
    private final AuditService audit;
    private final ApplicationEventPublisher events;
    private final StressGuardProperties properties;

    public UserService(UserRepository users, BranchService branches, DepartmentService departments, OneTimeTokenStore tokens,
                       AuditService audit, ApplicationEventPublisher events, StressGuardProperties properties) {
        this.users = users;
        this.branches = branches;
        this.departments = departments;
        this.tokens = tokens;
        this.audit = audit;
        this.events = events;
        this.properties = properties;
    }

    @Transactional(readOnly = true)
    public PageResponse<UserResponse> list(String q, Role role, UUID branchId, int page, int size) {
        Specification<UserAccount> spec = visibleToActor();
        if (role != null) {
            spec = spec.and((root, query, cb) -> cb.equal(root.get("role"), role));
        }
        if (branchId != null) {
            spec = spec.and((root, query, cb) -> cb.equal(root.get("branchId"), branchId));
        }
        if (q != null && !q.isBlank()) {
            String like = "%" + q.strip().toLowerCase(Locale.ROOT).replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
            spec = spec.and((root, query, cb) -> {
                List<Predicate> any = new ArrayList<>();
                any.add(cb.like(cb.lower(root.get("displayName")), like, '\\'));
                any.add(cb.like(root.get("email"), like, '\\'));
                return cb.or(any.toArray(Predicate[]::new));
            });
        }
        return PageResponse.of(users.findAll(spec, PageResponse.pageable(page, size, Sort.by("displayName"))), UserResponse::of);
    }

    @Transactional(readOnly = true)
    public UserResponse get(UUID id) {
        return UserResponse.of(find(id));
    }

    public InvitationResponse invite(CreateUserRequest request) {
        AuthenticatedUser actor = CurrentUser.require();
        if (actor.orgType() != OrgType.COMPANY) {
            throw ApiException.badRequest("ORG_TYPE_NOT_SUPPORTED", "People can only be added to a company organisation");
        }
        if (!RoleRules.assignableBy(actor.role(), actor.orgType()).contains(request.role())) {
            throw ApiException.forbidden("Your role may not give the role " + request.role());
        }
        checkPlacement(request.role(), request.branchId(), request.departmentId());

        UserAccount user = new UserAccount(actor.orgId(), Emails.normalize(request.email()),
                request.displayName().strip(), request.role(), UserStatus.INVITED, request.branchId(), request.departmentId());
        users.saveAndFlush(user); // a taken e-mail address fails here with a 409

        String token = Tokens.newOpaque();
        tokens.insertActivation(actor.orgId(), user.getId(), Tokens.sha256(token),
                Instant.now().plus(properties.invitations().ttl()));
        audit.event("USER_INVITED").entity("USER", user.getId()).detail("role", user.getRole().name()).save();

        boolean expose = properties.invitations().exposeToken();
        return new InvitationResponse(UserResponse.of(user), expose ? token : null,
                expose ? "EXPOSED_IN_RESPONSE" : "PENDING_MAIL_MODULE");
    }

    public UserResponse update(UUID id, UpdateUserRequest request) {
        UserAccount user = manageable(id);
        checkPlacement(user.getRole(), request.branchId(), request.departmentId());
        user.setDisplayName(request.displayName().strip());
        user.setBranchId(request.branchId());
        user.setDepartmentId(request.departmentId());
        users.saveAndFlush(user);
        audit.event("USER_UPDATED").entity("USER", id).save();
        return UserResponse.of(user);
    }

    public UserResponse changeRole(UUID id, ChangeRoleRequest request) {
        AuthenticatedUser actor = CurrentUser.require();
        UserAccount user = manageable(id);
        if (user.getId().equals(actor.userId())) {
            throw ApiException.badRequest("CANNOT_TARGET_SELF", "You cannot change your own role");
        }
        if (!RoleRules.assignableBy(actor.role(), actor.orgType()).contains(request.role())) {
            throw ApiException.forbidden("Your role may not give the role " + request.role());
        }
        checkPlacement(request.role(), user.getBranchId(), user.getDepartmentId());
        if (user.getRole() == Role.ORG_ADMIN && request.role() != Role.ORG_ADMIN) {
            requireAnotherActiveAdmin(user);
        }
        Role before = user.getRole();
        user.setRole(request.role());
        users.saveAndFlush(user);
        audit.event("USER_ROLE_CHANGED").entity("USER", id).detail("from", before.name()).detail("to", request.role().name()).save();
        return UserResponse.of(user);
    }

    public UserResponse suspend(UUID id) {
        AuthenticatedUser actor = CurrentUser.require();
        UserAccount user = manageable(id);
        if (user.getId().equals(actor.userId())) {
            throw ApiException.badRequest("CANNOT_TARGET_SELF", "You cannot suspend yourself");
        }
        if (user.getRole() == Role.ORG_ADMIN && user.getStatus() == UserStatus.ACTIVE) {
            requireAnotherActiveAdmin(user);
        }
        user.setStatus(UserStatus.SUSPENDED);
        users.saveAndFlush(user);
        events.publishEvent(new UserAccessRevoked(user.getOrgId(), user.getId()));
        audit.event("USER_SUSPENDED").entity("USER", id).save();
        return UserResponse.of(user);
    }

    public UserResponse reactivate(UUID id) {
        UserAccount user = manageable(id);
        if (user.getStatus() != UserStatus.SUSPENDED) {
            throw ApiException.conflict("NOT_SUSPENDED", "This person is not suspended");
        }
        user.setStatus(UserStatus.ACTIVE);
        users.saveAndFlush(user);
        audit.event("USER_REACTIVATED").entity("USER", id).save();
        return UserResponse.of(user);
    }

    // ------------------------------------------------------------------------------------------ helpers

    /** The people the signed-in person may see: their organisation, or only their branch for a Branch Manager. */
    private Specification<UserAccount> visibleToActor() {
        AuthenticatedUser actor = CurrentUser.require();
        Specification<UserAccount> spec = (root, query, cb) -> cb.equal(root.get("orgId"), actor.orgId());
        if (CurrentUser.has("USER_READ_ORG")) {
            return spec;
        }
        if (CurrentUser.has("USER_READ_BRANCH") && actor.branchId() != null) {
            return spec.and((root, query, cb) -> cb.equal(root.get("branchId"), actor.branchId()));
        }
        throw ApiException.forbidden("You may not look at other people");
    }

    private UserAccount find(UUID id) {
        return users.findOne(visibleToActor().and((root, query, cb) -> cb.equal(root.get("id"), id)))
                .orElseThrow(() -> ApiException.notFound("User"));
    }

    /** A person the signed-in person is allowed to change. Others look exactly like missing ones. */
    private UserAccount manageable(UUID id) {
        AuthenticatedUser actor = CurrentUser.require();
        UserAccount user = find(id);
        if (!RoleRules.assignableBy(actor.role(), actor.orgType()).contains(user.getRole())) {
            throw ApiException.forbidden("Your role may not change a person with the role " + user.getRole());
        }
        return user;
    }

    private void checkPlacement(Role role, UUID branchId, UUID departmentId) {
        if (role == Role.BRANCH_MANAGER && branchId == null) {
            throw ApiException.badRequest("BRANCH_REQUIRED", "A Branch Manager needs a branch");
        }
        UUID departmentBranch = null;
        if (branchId != null) {
            branches.requireInOwnOrganization(branchId);
        }
        if (departmentId != null) {
            Department department = departments.requireInOwnOrganization(departmentId);
            departmentBranch = department.getBranchId();
        }
        if (departmentBranch != null && branchId != null && !departmentBranch.equals(branchId)) {
            throw ApiException.badRequest("BRANCH_DEPARTMENT_MISMATCH", "The department belongs to a different branch");
        }
    }

    private void requireAnotherActiveAdmin(UserAccount leaving) {
        long admins = users.countByOrgIdAndRoleAndStatus(leaving.getOrgId(), Role.ORG_ADMIN, UserStatus.ACTIVE);
        boolean leavingCounts = leaving.getStatus() == UserStatus.ACTIVE;
        if (admins - (leavingCounts ? 1 : 0) < 1) {
            throw ApiException.conflict("LAST_ADMIN", "An organisation needs at least one active Org Admin");
        }
    }
}
