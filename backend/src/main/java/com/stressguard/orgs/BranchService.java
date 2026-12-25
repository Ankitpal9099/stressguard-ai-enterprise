package com.stressguard.orgs;

import com.stressguard.audit.AuditService;
import com.stressguard.orgs.OrgDtos.BranchRequest;
import com.stressguard.orgs.OrgDtos.BranchResponse;
import com.stressguard.orgs.OrgDtos.BranchUpdateRequest;
import com.stressguard.shared.error.ApiException;
import com.stressguard.shared.security.CurrentUser;
import com.stressguard.shared.web.PageResponse;
import java.util.UUID;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Every query names the organisation explicitly. The database policy would filter anyway; having both means
 * a mistake in one of them does not leak data.
 */
@Service
@Transactional
public class BranchService {

    private final BranchRepository branches;
    private final AuditService audit;

    public BranchService(BranchRepository branches, AuditService audit) {
        this.branches = branches;
        this.audit = audit;
    }

    @Transactional(readOnly = true)
    public PageResponse<BranchResponse> list(int page, int size) {
        UUID org = CurrentUser.require().orgId();
        return PageResponse.of(branches.findAll(org(org), PageResponse.pageable(page, size, Sort.by("name"))), BranchResponse::of);
    }

    @Transactional(readOnly = true)
    public BranchResponse get(UUID id) {
        return BranchResponse.of(load(id));
    }

    public BranchResponse create(BranchRequest request) {
        Branch branch = new Branch(CurrentUser.require().orgId(), request.name().strip(), blankToNull(request.code()));
        branches.saveAndFlush(branch);
        audit.event("BRANCH_CREATED").entity("BRANCH", branch.getId()).detail("name", branch.getName()).save();
        return BranchResponse.of(branch);
    }

    public BranchResponse update(UUID id, BranchUpdateRequest request) {
        Branch branch = load(id);
        branch.setName(request.name().strip());
        branch.setCode(blankToNull(request.code()));
        branch.setActive(request.active());
        branches.saveAndFlush(branch);
        audit.event("BRANCH_UPDATED").entity("BRANCH", id).save();
        return BranchResponse.of(branch);
    }

    public void delete(UUID id) {
        Branch branch = load(id);
        branches.delete(branch);
        branches.flush(); // surfaces "still in use" now, inside this transaction
        audit.event("BRANCH_DELETED").entity("BRANCH", id).detail("name", branch.getName()).save();
    }

    /** Used by other modules to check that a branch id given in a request really belongs to the caller's organisation. */
    @Transactional(readOnly = true)
    public Branch requireInOwnOrganization(UUID id) {
        return branches.findOne(org(CurrentUser.require().orgId()).and((root, q, cb) -> cb.equal(root.get("id"), id)))
                .orElseThrow(() -> ApiException.badRequest("INVALID_REFERENCE", "branchId does not exist"));
    }

    private Branch load(UUID id) {
        return branches.findOne(org(CurrentUser.require().orgId()).and((root, q, cb) -> cb.equal(root.get("id"), id)))
                .orElseThrow(() -> ApiException.notFound("Branch"));
    }

    private static org.springframework.data.jpa.domain.Specification<Branch> org(UUID orgId) {
        return (root, query, cb) -> cb.equal(root.get("orgId"), orgId);
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.strip();
    }
}
