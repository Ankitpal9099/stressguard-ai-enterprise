package com.stressguard.support;

import com.stressguard.shared.security.Role;
import java.util.UUID;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.TestInstance;

/**
 * A ready-made world for the isolation and permission tests: two separate companies (Alpha and Beta) with people
 * in every role, one individual, and the platform's Super Admin. Built once per test class.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
public abstract class TwoCompanyTest extends IntegrationTest {

    protected Account adminA;
    protected Account hrA;
    protected Account branchManagerA;
    protected Account employeeA;
    protected UUID branchA;
    protected UUID branchA2;
    protected UUID departmentA;

    protected Account adminB;
    protected Account employeeB;
    protected UUID branchB;
    protected UUID departmentB;

    protected Account solo;
    protected Account superAdmin;

    @BeforeAll
    void buildWorld() {
        api = new Api(mvc, json);
        adminA = registerCompany("Alpha Industries");
        branchA = createBranch(adminA, "Alpha North");
        branchA2 = createBranch(adminA, "Alpha South");
        departmentA = createDepartment(adminA, "Alpha Finance", branchA);
        hrA = addPerson(adminA, Role.HR_MANAGER, null, null);
        branchManagerA = addPerson(adminA, Role.BRANCH_MANAGER, branchA, null);
        employeeA = addPerson(adminA, Role.EMPLOYEE, branchA, departmentA);

        adminB = registerCompany("Beta Logistics");
        branchB = createBranch(adminB, "Beta Harbour");
        departmentB = createDepartment(adminB, "Beta Ops", branchB);
        employeeB = addPerson(adminB, Role.EMPLOYEE, branchB, departmentB);

        solo = registerIndividual("Solo Person");
        superAdmin = platformAdmin();
    }

    protected Account byRole(Role role) {
        return switch (role) {
            case SUPER_ADMIN -> superAdmin;
            case ORG_ADMIN -> adminA;
            case HR_MANAGER -> hrA;
            case BRANCH_MANAGER -> branchManagerA;
            case EMPLOYEE -> employeeA;
            case INDIVIDUAL -> solo;
        };
    }
}
