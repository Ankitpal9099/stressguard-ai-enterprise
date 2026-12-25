-- StressGuard AI Enterprise - the six roles and what each may do (Phase 3)
--
-- Note what is NOT here: no role has a permission to read another person's biometric data. Group views for
-- managers and HR will be aggregates only (Phase 7), and nobody, a Super Admin included, can open an
-- individual's heart or stress records.

INSERT INTO roles (code, description) VALUES
    ('SUPER_ADMIN',    'Runs the platform: organisations, suspensions, platform audit log. Cannot see personal health data.'),
    ('ORG_ADMIN',      'Runs one organisation: structure, people, roles, its audit log.'),
    ('BRANCH_MANAGER', 'Sees the people of one branch (names and roles only).'),
    ('HR_MANAGER',     'Adds and edits employees of the organisation.'),
    ('EMPLOYEE',       'A member of an organisation. Sees the structure, manages only their own password.'),
    ('INDIVIDUAL',     'A person using the service on their own, in a personal space.');

INSERT INTO permissions (code, description) VALUES
    ('ORG_READ',          'Read the own organisation'),
    ('ORG_UPDATE',        'Change the name of the own organisation'),
    ('ORG_LIST_ALL',      'List and read every organisation (platform)'),
    ('ORG_SUSPEND',       'Suspend or reactivate an organisation (platform)'),
    ('BRANCH_READ',       'Read branches'),
    ('BRANCH_MANAGE',     'Create, change and delete branches'),
    ('DEPARTMENT_READ',   'Read departments'),
    ('DEPARTMENT_MANAGE', 'Create, change and delete departments'),
    ('USER_READ_ORG',     'List and read the people of the own organisation'),
    ('USER_READ_BRANCH',  'List and read the people of the own branch'),
    ('USER_CREATE',       'Add a person to the own organisation'),
    ('USER_UPDATE',       'Change name, branch and department of a person'),
    ('USER_ROLE_ASSIGN',  'Change the role of a person'),
    ('USER_SUSPEND',      'Suspend or reactivate a person'),
    ('AUDIT_READ_ORG',    'Read the audit log of the own organisation'),
    ('AUDIT_READ_ALL',    'Read the audit log of the whole platform');

INSERT INTO role_permissions (role_code, permission_code) VALUES
    ('SUPER_ADMIN', 'ORG_READ'), ('SUPER_ADMIN', 'ORG_LIST_ALL'), ('SUPER_ADMIN', 'ORG_SUSPEND'),
    ('SUPER_ADMIN', 'AUDIT_READ_ALL'),

    ('ORG_ADMIN', 'ORG_READ'), ('ORG_ADMIN', 'ORG_UPDATE'),
    ('ORG_ADMIN', 'BRANCH_READ'), ('ORG_ADMIN', 'BRANCH_MANAGE'),
    ('ORG_ADMIN', 'DEPARTMENT_READ'), ('ORG_ADMIN', 'DEPARTMENT_MANAGE'),
    ('ORG_ADMIN', 'USER_READ_ORG'), ('ORG_ADMIN', 'USER_CREATE'), ('ORG_ADMIN', 'USER_UPDATE'),
    ('ORG_ADMIN', 'USER_ROLE_ASSIGN'), ('ORG_ADMIN', 'USER_SUSPEND'), ('ORG_ADMIN', 'AUDIT_READ_ORG'),

    ('HR_MANAGER', 'ORG_READ'), ('HR_MANAGER', 'BRANCH_READ'), ('HR_MANAGER', 'DEPARTMENT_READ'),
    ('HR_MANAGER', 'USER_READ_ORG'), ('HR_MANAGER', 'USER_CREATE'), ('HR_MANAGER', 'USER_UPDATE'),

    ('BRANCH_MANAGER', 'ORG_READ'), ('BRANCH_MANAGER', 'BRANCH_READ'), ('BRANCH_MANAGER', 'DEPARTMENT_READ'),
    ('BRANCH_MANAGER', 'USER_READ_BRANCH'),

    ('EMPLOYEE', 'ORG_READ'), ('EMPLOYEE', 'BRANCH_READ'), ('EMPLOYEE', 'DEPARTMENT_READ'),

    ('INDIVIDUAL', 'ORG_READ');
