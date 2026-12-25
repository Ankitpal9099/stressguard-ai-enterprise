package com.stressguard.orgs;

import com.stressguard.audit.AuditService;
import com.stressguard.orgs.OrgDtos.DepartmentRequest;
import com.stressguard.orgs.OrgDtos.DepartmentResponse;
import com.stressguard.orgs.OrgDtos.DepartmentUpdateRequest;
import com.stressguard.shared.error.ApiException;
import com.stressguard.shared.security.CurrentUser;
import com.stressguard.shared.web.PageResponse;
import java.util.UUID;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
public class DepartmentService {

    private final DepartmentRepository departments;
    private final BranchService branches;
    private final AuditService audit;

    public DepartmentService(DepartmentRepository departments, BranchService branches, AuditService audit) {
        this.departments = departments;
        this.branches = branches;
        this.audit = audit;
    }

    @Transactional(readOnly = true)
    public PageResponse<DepartmentResponse> list(int page, int size) {
        return PageResponse.of(departments.findAll(inOwnOrg(), PageResponse.pageable(page, size, Sort.by("name"))),
                DepartmentResponse::of);
    }

    @Transactional(readOnly = true)
    public DepartmentResponse get(UUID id) {
        return DepartmentResponse.of(load(id));
    }

    public DepartmentResponse create(DepartmentRequest request) {
        if (request.branchId() != null) {
            branches.requireInOwnOrganization(request.branchId());
        }
        Department department = new Department(CurrentUser.require().orgId(), request.branchId(), request.name().strip());
        departments.saveAndFlush(department);
        audit.event("DEPARTMENT_CREATED").entity("DEPARTMENT", department.getId()).detail("name", department.getName()).save();
        return DepartmentResponse.of(department);
    }

    public DepartmentResponse update(UUID id, DepartmentUpdateRequest request) {
        Department department = load(id);
        if (request.branchId() != null) {
            branches.requireInOwnOrganization(request.branchId());
        }
        department.setName(request.name().strip());
        department.setBranchId(request.branchId());
        department.setActive(request.active());
        departments.saveAndFlush(department);
        audit.event("DEPARTMENT_UPDATED").entity("DEPARTMENT", id).save();
        return DepartmentResponse.of(department);
    }

    public void delete(UUID id) {
        Department department = load(id);
        departments.delete(department);
        departments.flush();
        audit.event("DEPARTMENT_DELETED").entity("DEPARTMENT", id).detail("name", department.getName()).save();
    }

    /** Used by the users module: a department id from a request must belong to the caller's organisation. */
    @Transactional(readOnly = true)
    public Department requireInOwnOrganization(UUID id) {
        return departments.findOne(inOwnOrg().and(withId(id)))
                .orElseThrow(() -> ApiException.badRequest("INVALID_REFERENCE", "departmentId does not exist"));
    }

    private Department load(UUID id) {
        return departments.findOne(inOwnOrg().and(withId(id))).orElseThrow(() -> ApiException.notFound("Department"));
    }

    private static Specification<Department> inOwnOrg() {
        UUID org = CurrentUser.require().orgId();
        return (root, query, cb) -> cb.equal(root.get("orgId"), org);
    }

    private static Specification<Department> withId(UUID id) {
        return (root, query, cb) -> cb.equal(root.get("id"), id);
    }
}
