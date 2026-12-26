-- StressGuard AI Enterprise - who may use the wellness functions (Phase 5)
--
-- Four permissions, all of them about the person's OWN data. Every role that is a person in a tenant has them.
-- The Super Admin does not: the platform operator manages organisations and has no wellness data of its own to
-- manage here. And there is deliberately NO permission to read another person's devices, consent or biometric
-- records, for any role. (The database policies of V5 would refuse it as well.)

INSERT INTO permissions (code, description) VALUES
    ('DEVICE_MANAGE_OWN',   'Register, rename and revoke the own devices'),
    ('CONSENT_MANAGE_OWN',  'Read and change the own consent decisions'),
    ('BIOMETRIC_WRITE_OWN', 'Send the own biometric summaries'),
    ('BIOMETRIC_READ_OWN',  'Read the own biometric summaries');

INSERT INTO role_permissions (role_code, permission_code)
SELECT r.code, p.code
FROM (VALUES ('ORG_ADMIN'), ('HR_MANAGER'), ('BRANCH_MANAGER'), ('EMPLOYEE'), ('INDIVIDUAL')) AS r (code)
CROSS JOIN (VALUES ('DEVICE_MANAGE_OWN'), ('CONSENT_MANAGE_OWN'), ('BIOMETRIC_WRITE_OWN'), ('BIOMETRIC_READ_OWN')) AS p (code);
