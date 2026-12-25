package com.stressguard.auth;

import static org.assertj.core.api.Assertions.assertThat;

import com.stressguard.support.Api;
import com.stressguard.support.Database;
import com.stressguard.support.IntegrationTest;
import com.stressguard.shared.security.Role;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class AuthFlowTest extends IntegrationTest {

    // ------------------------------------------------------------------------------------- registration

    @Test
    void anIndividualGetsAPersonalSpaceAndNoSecretComesBack() {
        String email = uniqueEmail("solo");
        Api.Res r = api.post("/api/v1/auth/register", api.map("accountType", "INDIVIDUAL", "displayName", "Asha",
                "email", email, "password", PASSWORD), null);

        assertThat(r.status()).as(r.raw()).isEqualTo(201);
        assertThat(r.text("tokenType")).isEqualTo("Bearer");
        assertThat(r.json().path("expiresIn").asLong()).isEqualTo(900);
        assertThat(r.json().path("user").path("role").asString()).isEqualTo("INDIVIDUAL");
        assertThat(r.json().path("user").path("orgType").asString()).isEqualTo("PERSONAL");
        assertThat(r.raw()).doesNotContainIgnoringCase("passwordHash").doesNotContain(PASSWORD).doesNotContain("$argon2");
        assertThat(r.header("Cache-Control")).contains("no-store");
        // the password is stored as an Argon2id hash only
        assertThat(Database.ownerQuery("SELECT password_hash FROM users WHERE email = ?", email).get(0)).startsWith("$argon2id$");
    }

    @Test
    void aCompanyAdminGetsTheCompanyPermissionsButNeverPlatformOnes() {
        Account admin = registerCompany("Alpha Works");
        Api.Res me = api.get("/api/v1/auth/me", admin.access());

        assertThat(me.status()).isEqualTo(200);
        assertThat(admin.role()).isEqualTo(Role.ORG_ADMIN);
        assertThat(me.json().path("user").path("orgType").asString()).isEqualTo("COMPANY");
        String permissions = me.json().path("permissions").toString();
        assertThat(permissions).contains("BRANCH_MANAGE", "USER_CREATE", "AUDIT_READ_ORG")
                .doesNotContain("ORG_LIST_ALL", "ORG_SUSPEND", "AUDIT_READ_ALL");
    }

    @Test
    void theSameEmailCannotRegisterTwiceNotEvenInAnotherCase() {
        Account first = registerIndividual("First");
        for (String variant : new String[] {first.email(), first.email().toUpperCase()}) {
            Api.Res r = api.post("/api/v1/auth/register", api.map("accountType", "INDIVIDUAL", "displayName", "Second",
                    "email", variant, "password", PASSWORD), null);
            assertThat(r.status()).as(variant).isEqualTo(409);
            assertThat(r.code()).isEqualTo("EMAIL_TAKEN");
        }
    }

    @Test
    void registrationRefusesWeakPasswordsAndNamelessCompanies() {
        Api.Res weak = api.post("/api/v1/auth/register", api.map("accountType", "INDIVIDUAL", "displayName", "Weak",
                "email", uniqueEmail("weak"), "password", "short1!"), null);
        assertThat(weak.status()).isEqualTo(400);
        assertThat(weak.code()).isEqualTo("WEAK_PASSWORD");

        Api.Res nameless = api.post("/api/v1/auth/register", api.map("accountType", "ORGANIZATION", "displayName", "Boss",
                "email", uniqueEmail("nameless"), "password", PASSWORD), null);
        assertThat(nameless.status()).isEqualTo(400);
        assertThat(nameless.code()).isEqualTo("ORGANIZATION_NAME_REQUIRED");
    }

    @Test
    void invalidRequestsGetAStructuredErrorWithARequestId() {
        Api.Res r = api.post("/api/v1/auth/register", api.map("accountType", "INDIVIDUAL", "displayName", "X",
                "email", "not-an-email", "password", PASSWORD), null);
        assertThat(r.status()).isEqualTo(400);
        assertThat(r.code()).isEqualTo("VALIDATION_FAILED");
        assertThat(r.text("requestId")).isNotBlank();
        assertThat(r.header("X-Request-Id")).isEqualTo(r.text("requestId"));

        Api.Res brokenJson = api.post("/api/v1/auth/login", "{ this is not json", null);
        assertThat(brokenJson.status()).isEqualTo(400);
        assertThat(brokenJson.raw()).doesNotContain("Exception").doesNotContain("at com.");
    }

    // --------------------------------------------------------------------------------------------- login

    @Test
    void loginGivesAWorkingSession() {
        Account registered = registerIndividual("Login Test");
        Account again = login(registered.email(), registered.password());

        assertThat(again.access()).isNotEqualTo(registered.access());
        assertThat(again.refresh()).isNotEqualTo(registered.refresh());
        assertThat(api.get("/api/v1/auth/me", again.access()).status()).isEqualTo(200);
        assertThat(api.get("/api/v1/auth/me", again.access()).json().path("user").path("email").asString()).isEqualTo(registered.email());
    }

    @Test
    void emailIsCaseInsensitiveAtLogin() {
        Account a = registerIndividual("Case Test");
        Api.Res r = api.post("/api/v1/auth/login", api.map("email", "  " + a.email().toUpperCase() + " ", "password", PASSWORD), null);
        assertThat(r.status()).isEqualTo(200);
    }

    @Test
    void wrongPasswordAndUnknownEmailLookExactlyTheSame() {
        Account a = registerIndividual("Same Answer");
        Api.Res wrong = api.post("/api/v1/auth/login", api.map("email", a.email(), "password", "Wrong-Password-123"), null);
        Api.Res unknown = api.post("/api/v1/auth/login", api.map("email", uniqueEmail("nobody"), "password", "Wrong-Password-123"), null);

        assertThat(wrong.status()).isEqualTo(401);
        assertThat(unknown.status()).isEqualTo(401);
        assertThat(wrong.code()).isEqualTo(unknown.code());
        assertThat(wrong.text("detail")).isEqualTo(unknown.text("detail")).isEqualTo("Invalid e-mail or password");
    }

    @Test
    void anAccountLocksAfterFiveWrongPasswordsEvenForTheRightPassword() {
        Account a = registerIndividual("Lock Test");
        for (int i = 0; i < 5; i++) {
            assertThat(api.post("/api/v1/auth/login", api.map("email", a.email(), "password", "Wrong-Password-" + i + "x"), null).status())
                    .isEqualTo(401);
        }
        Api.Res locked = api.post("/api/v1/auth/login", api.map("email", a.email(), "password", PASSWORD), null);
        assertThat(locked.status()).as("right password while locked").isEqualTo(401);
        assertThat(locked.text("detail")).isEqualTo("Invalid e-mail or password");
        assertThat(Database.ownerCount("SELECT count(*) FROM users WHERE email = ? AND locked_until > now()", a.email())).isEqualTo(1);
        assertThat(Database.ownerCount("SELECT count(*) FROM audit_logs WHERE actor_user_id = ? AND action = 'LOGIN_FAILED'", a.userId()))
                .isGreaterThanOrEqualTo(6);

        // when the lock time has passed the person can sign in again
        Database.ownerUpdate("UPDATE users SET locked_until = now() - interval '1 minute' WHERE email = ?", a.email());
        assertThat(api.post("/api/v1/auth/login", api.map("email", a.email(), "password", PASSWORD), null).status()).isEqualTo(200);
        assertThat(Database.ownerCount("SELECT failed_login_count FROM users WHERE email = ?", a.email())).as("counter reset").isZero();
    }

    // ------------------------------------------------------------------------------- refresh rotation

    @Test
    void refreshRotatesTheTokenAndTheOldOneStopsWorking() {
        Account a = registerIndividual("Rotate");
        Api.Res next = api.post("/api/v1/auth/refresh", api.map("refreshToken", a.refresh()), null);

        assertThat(next.status()).as(next.raw()).isEqualTo(200);
        assertThat(next.text("refreshToken")).isNotEqualTo(a.refresh());
        assertThat(api.get("/api/v1/auth/me", next.text("accessToken")).status()).isEqualTo(200);
        // only hashes are stored: the token itself is nowhere in the database
        assertThat(Database.ownerCount("SELECT count(*) FROM refresh_tokens WHERE token_hash IN (?, ?)", a.refresh(), next.text("refreshToken"))).isZero();
    }

    @Test
    void reusingAnOldRefreshTokenIsTreatedAsTheftAndEndsTheWholeSession() {
        Account a = registerIndividual("Theft");
        String stolen = a.refresh();
        Api.Res legit = api.post("/api/v1/auth/refresh", api.map("refreshToken", stolen), null);
        assertThat(legit.status()).isEqualTo(200);
        String legitNext = legit.text("refreshToken");

        Api.Res thief = api.post("/api/v1/auth/refresh", api.map("refreshToken", stolen), null);
        assertThat(thief.status()).isEqualTo(401);

        Api.Res victim = api.post("/api/v1/auth/refresh", api.map("refreshToken", legitNext), null);
        assertThat(victim.status()).as("the whole family is revoked, the real owner must sign in again").isEqualTo(401);
        assertThat(Database.ownerCount("SELECT count(*) FROM audit_logs WHERE actor_user_id = ? AND action = 'REFRESH_REUSE_DETECTED'", a.userId()))
                .isEqualTo(1);
    }

    @Test
    void garbageAndEmptyRefreshTokensAreRefused() {
        assertThat(api.post("/api/v1/auth/refresh", api.map("refreshToken", "garbage"), null).status()).isEqualTo(401);
        assertThat(api.post("/api/v1/auth/refresh", api.map("refreshToken", UUID.randomUUID().toString()), null).status()).isEqualTo(401);
        assertThat(api.post("/api/v1/auth/refresh", api.map("refreshToken", ""), null).status()).isEqualTo(400);
        assertThat(api.post("/api/v1/auth/refresh", "{}", null).status()).isEqualTo(400);
    }

    @Test
    void anExpiredRefreshTokenIsRefused() {
        Account a = registerIndividual("Expired");
        Database.ownerUpdate("UPDATE refresh_tokens SET expires_at = now() - interval '1 minute' WHERE user_id = ?", a.userId());
        assertThat(api.post("/api/v1/auth/refresh", api.map("refreshToken", a.refresh()), null).status()).isEqualTo(401);
    }

    @Test
    void theSessionHasAHardEndEvenIfTheTokenIsStillRotating() {
        Account a = registerIndividual("Hard End");
        Database.ownerUpdate("UPDATE refresh_tokens SET family_expires_at = now() - interval '1 second' WHERE user_id = ?", a.userId());
        assertThat(api.post("/api/v1/auth/refresh", api.map("refreshToken", a.refresh()), null).status()).isEqualTo(401);
    }

    @Test
    void anAccessTokenIsNotAcceptedAsARefreshTokenAndTheOtherWayRound() {
        Account a = registerIndividual("Mixed Up");
        // an access token is longer than any refresh token, so the size check answers 400; either way it is refused
        assertThat(api.post("/api/v1/auth/refresh", api.map("refreshToken", a.access()), null).status()).isIn(400, 401);
        assertThat(api.get("/api/v1/auth/me", a.refresh()).status()).isEqualTo(401);
    }

    @Test
    void logoutEndsTheSessionAndAlwaysSucceeds() {
        Account a = registerIndividual("Logout");
        assertThat(api.post("/api/v1/auth/logout", api.map("refreshToken", a.refresh()), null).status()).isEqualTo(204);
        assertThat(api.post("/api/v1/auth/refresh", api.map("refreshToken", a.refresh()), null).status()).isEqualTo(401);
        // an unknown token gives the same answer, so logout cannot be used to probe for valid tokens
        assertThat(api.post("/api/v1/auth/logout", api.map("refreshToken", "never-existed"), null).status()).isEqualTo(204);
    }

    // ----------------------------------------------------------------------------- password change

    @Test
    void changingThePasswordEndsOtherSessionsAndOldTokens() throws Exception {
        Account a = registerIndividual("Change Pass");
        Account otherDevice = login(a.email(), a.password());
        Thread.sleep(1200); // tokens carry whole seconds; see SECURITY.md (same-second limit)

        Api.Res wrong = api.post("/api/v1/auth/change-password", api.map("currentPassword", "Not-My-Password-1", "newPassword", "Brand-New-Password-77"), a.access());
        assertThat(wrong.status()).isEqualTo(400);
        assertThat(wrong.code()).isEqualTo("WRONG_PASSWORD");

        Api.Res weak = api.post("/api/v1/auth/change-password", api.map("currentPassword", PASSWORD, "newPassword", "short"), a.access());
        assertThat(weak.code()).isEqualTo("WEAK_PASSWORD");

        Api.Res same = api.post("/api/v1/auth/change-password", api.map("currentPassword", PASSWORD, "newPassword", PASSWORD), a.access());
        assertThat(same.status()).isEqualTo(400);

        Api.Res ok = api.post("/api/v1/auth/change-password", api.map("currentPassword", PASSWORD, "newPassword", "Brand-New-Password-77"), a.access());
        assertThat(ok.status()).as(ok.raw()).isEqualTo(200);

        assertThat(api.get("/api/v1/auth/me", a.access()).status()).as("old access token").isEqualTo(401);
        assertThat(api.get("/api/v1/auth/me", otherDevice.access()).status()).as("other device access token").isEqualTo(401);
        assertThat(api.post("/api/v1/auth/refresh", api.map("refreshToken", a.refresh()), null).status()).as("old refresh token").isEqualTo(401);
        assertThat(api.post("/api/v1/auth/refresh", api.map("refreshToken", otherDevice.refresh()), null).status()).as("other device refresh").isEqualTo(401);
        assertThat(api.get("/api/v1/auth/me", ok.text("accessToken")).status()).as("the fresh token pair works").isEqualTo(200);
        assertThat(api.post("/api/v1/auth/login", api.map("email", a.email(), "password", PASSWORD), null).status()).as("old password").isEqualTo(401);
        assertThat(api.post("/api/v1/auth/login", api.map("email", a.email(), "password", "Brand-New-Password-77"), null).status()).isEqualTo(200);
    }

    @Test
    void guessingTheCurrentPasswordWithAStolenTokenLocksTheAccount() {
        Account a = registerIndividual("Guessing");
        for (int i = 0; i < 5; i++) {
            assertThat(api.post("/api/v1/auth/change-password", api.map("currentPassword", "Guess-Number-" + i + "-x", "newPassword", "Brand-New-Password-77"), a.access()).status())
                    .isEqualTo(400);
        }
        Api.Res locked = api.post("/api/v1/auth/change-password", api.map("currentPassword", PASSWORD, "newPassword", "Brand-New-Password-77"), a.access());
        assertThat(locked.status()).isEqualTo(429);
    }

    // ---------------------------------------------------------------------------------- invitation

    @Test
    void anInvitedPersonSetsTheirOwnPasswordOnceAndCannotSignInBefore() {
        Account admin = registerCompany("Invite Co");
        String email = uniqueEmail("newbie");
        Api.Res invite = api.post("/api/v1/users", api.map("email", email, "displayName", "New Person", "role", "EMPLOYEE"), admin.access());
        assertThat(invite.status()).as(invite.raw()).isEqualTo(201);
        assertThat(invite.json().path("user").path("status").asString()).isEqualTo("INVITED");
        assertThat(invite.raw()).doesNotContainIgnoringCase("passwordHash");
        String token = invite.text("activationToken");
        assertThat(token).hasSize(43);
        assertThat(Database.ownerCount("SELECT count(*) FROM one_time_tokens WHERE token_hash = ?", token)).as("only the hash is stored").isZero();

        assertThat(api.post("/api/v1/auth/login", api.map("email", email, "password", PASSWORD), null).status()).as("before activation").isEqualTo(401);

        Api.Res weak = api.post("/api/v1/auth/activate", api.map("token", token, "password", "short"), null);
        assertThat(weak.code()).isEqualTo("WEAK_PASSWORD");
        assertThat(api.post("/api/v1/auth/activate", api.map("token", token, "password", PASSWORD), null).status()).isEqualTo(204);
        assertThat(api.post("/api/v1/auth/login", api.map("email", email, "password", PASSWORD), null).status()).isEqualTo(200);

        Api.Res again = api.post("/api/v1/auth/activate", api.map("token", token, "password", "Another-Password-55"), null);
        assertThat(again.status()).as("a token works once").isEqualTo(400);
        assertThat(api.post("/api/v1/auth/login", api.map("email", email, "password", "Another-Password-55"), null).status()).isEqualTo(401);
    }

    @Test
    void anExpiredOrInventedActivationTokenIsRefused() {
        Account admin = registerCompany("Expiry Co");
        Api.Res invite = api.post("/api/v1/users", api.map("email", uniqueEmail("late"), "displayName", "Late", "role", "EMPLOYEE"), admin.access());
        String token = invite.text("activationToken");
        Database.ownerUpdate("UPDATE one_time_tokens SET expires_at = now() - interval '1 minute' WHERE user_id = ?",
                UUID.fromString(invite.json().path("user").path("id").asString()));

        assertThat(api.post("/api/v1/auth/activate", api.map("token", token, "password", PASSWORD), null).status()).isEqualTo(400);
        assertThat(api.post("/api/v1/auth/activate", api.map("token", "invented", "password", PASSWORD), null).status()).isEqualTo(400);
    }

    // ------------------------------------------------------------------------------- response hygiene

    @Test
    void everyAnswerCarriesARequestIdAndSecurityHeaders() {
        Api.Res unauthenticated = api.get("/api/v1/auth/me", null);
        assertThat(unauthenticated.status()).isEqualTo(401);
        assertThat(unauthenticated.header("X-Request-Id")).isNotBlank();
        assertThat(unauthenticated.text("requestId")).isEqualTo(unauthenticated.header("X-Request-Id"));
        assertThat(unauthenticated.code()).isEqualTo("UNAUTHORIZED");
        assertThat(unauthenticated.header("X-Content-Type-Options")).isEqualTo("nosniff");
        assertThat(unauthenticated.header("X-Frame-Options")).isEqualTo("DENY");
        assertThat(unauthenticated.header("Referrer-Policy")).isEqualTo("no-referrer");
        assertThat(unauthenticated.header("Cache-Control")).contains("no-store");
        assertThat(unauthenticated.header("Server")).isNull();
    }

    @Test
    void unexpectedTechnicalDetailNeverLeaks() {
        Api.Res r = api.get("/api/v1/does-not-exist", registerIndividual("Leak").access());
        assertThat(r.status()).isIn(401, 403, 404);
        assertThat(r.raw()).doesNotContain("java.").doesNotContain("org.springframework").doesNotContain("Exception");
    }
}
