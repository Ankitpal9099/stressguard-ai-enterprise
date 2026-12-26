package com.stressguard.wellness;

import static org.assertj.core.api.Assertions.assertThat;

import com.stressguard.shared.security.Role;
import com.stressguard.support.Api;
import com.stressguard.support.Database;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class DeviceApiTest extends WellnessTestBase {

    private Api.Res register(Account who, String name, String type) {
        return api.post(BASE + "/devices", api.map("name", name, "deviceType", type), who.access());
    }

    @Test
    void aPersonRegistersADeviceAndSeesItBack() {
        Account person = registerIndividual("Device Owner");
        Api.Res r = api.post(BASE + "/devices", api.map("name", "  Chest strap  ", "deviceType", "BLE_HEART_RATE_BAND",
                "manufacturer", "Acme", "model", "HR-1"), person.access());

        assertThat(r.status()).as(r.raw()).isEqualTo(201);
        assertThat(r.text("name")).as("surrounding spaces are removed").isEqualTo("Chest strap");
        assertThat(r.text("deviceType")).isEqualTo("BLE_HEART_RATE_BAND");
        assertThat(r.text("status")).isEqualTo("ACTIVE");
        assertThat(r.text("manufacturer")).isEqualTo("Acme");
        assertThat(r.json().path("simulated").asBoolean()).as("a real band is not a simulator").isFalse();
        assertThat(empty(r.json().path("lastSeenAt"))).as("never heard from yet").isTrue();
        assertThat(empty(r.json().path("revokedAt"))).isTrue();

        Api.Res one = api.get(BASE + "/devices/" + r.text("id"), person.access());
        assertThat(one.status()).isEqualTo(200);
        assertThat(one.text("name")).isEqualTo("Chest strap");
        assertThat(Database.ownerCount("SELECT count(*) FROM devices WHERE user_id = ? AND org_id = ?", person.userId(), person.orgId())).isEqualTo(1);
        assertThat(Database.ownerCount("SELECT count(*) FROM audit_logs WHERE action = 'DEVICE_REGISTERED' AND actor_user_id = ?", person.userId())).isEqualTo(1);
    }

    @Test
    void aSimulatorIsClearlyMarkedAsSimulated() {
        Account person = registerIndividual("Sim Owner");
        Api.Res r = register(person, "Demo generator", "SIMULATOR");
        assertThat(r.status()).isEqualTo(201);
        assertThat(r.json().path("simulated").asBoolean()).as("whatever a simulator sends is demo data").isTrue();
    }

    @Test
    void invalidRegistrationsAreRefusedWithTheCommonErrorFormat() {
        Account person = registerIndividual("Device Bad");
        for (var body : new Object[] {
                api.map("deviceType", "SMARTWATCH"),                                    // no name
                api.map("name", "   ", "deviceType", "SMARTWATCH"),                     // blank name
                api.map("name", "x".repeat(81), "deviceType", "SMARTWATCH"),            // too long
                api.map("name", "Watch"),                                               // no type
                api.map("name", "Watch", "deviceType", "TOASTER"),                      // unknown type
                api.map("name", "Watch", "deviceType", "SMARTWATCH", "model", "m".repeat(81))}) {
            Api.Res r = api.post(BASE + "/devices", body, person.access());
            assertThat(r.status()).as(String.valueOf(body)).isEqualTo(400);
            assertThat(r.json().has("code")).isTrue();
            assertThat(r.json().has("requestId")).isTrue();
            assertThat(r.json().has("timestamp")).isTrue();
        }
        assertThat(Database.ownerCount("SELECT count(*) FROM devices WHERE user_id = ?", person.userId())).isZero();
    }

    @Test
    void aNameCanOnlyBeUsedOnceAmongTheActiveDevicesOfOnePersonButAnotherPersonMayUseIt() {
        Account person = registerIndividual("Dup Name");
        Account other = registerIndividual("Dup Name Other");
        assertThat(register(person, "Wrist", "SMARTWATCH").status()).isEqualTo(201);
        Api.Res twice = register(person, "Wrist", "SMARTPHONE");
        assertThat(twice.status()).isEqualTo(409);
        assertThat(twice.code()).isEqualTo("NAME_TAKEN");
        assertThat(register(other, "Wrist", "SMARTWATCH").status()).as("names are private to the person").isEqualTo(201);
    }

    @Test
    void renamingAndRevokingWork_RevokingTwiceIsHarmless_AndARevokedDeviceFreesItsName() {
        Account person = registerIndividual("Lifecycle");
        UUID id = UUID.fromString(register(person, "Old name", "SMARTWATCH").text("id"));

        Api.Res renamed = api.put(BASE + "/devices/" + id, api.map("name", "New name"), person.access());
        assertThat(renamed.status()).isEqualTo(200);
        assertThat(renamed.text("name")).isEqualTo("New name");

        Api.Res revoked = api.post(BASE + "/devices/" + id + "/revoke", null, person.access());
        assertThat(revoked.status()).isEqualTo(200);
        assertThat(revoked.text("status")).isEqualTo("REVOKED");
        assertThat(empty(revoked.json().path("revokedAt"))).isFalse();

        Api.Res again = api.post(BASE + "/devices/" + id + "/revoke", null, person.access());
        assertThat(again.status()).isEqualTo(200);
        assertThat(again.text("status")).isEqualTo("REVOKED");
        assertThat(Database.ownerCount("SELECT count(*) FROM audit_logs WHERE action = 'DEVICE_REVOKED' AND entity_id = ?", id.toString()))
                .as("only the first revoke is an event").isEqualTo(1);

        Api.Res rename = api.put(BASE + "/devices/" + id, api.map("name", "Zombie"), person.access());
        assertThat(rename.status()).isEqualTo(409);
        assertThat(rename.code()).isEqualTo("DEVICE_REVOKED");

        assertThat(register(person, "New name", "SMARTWATCH").status()).as("the name of a revoked device is free again").isEqualTo(201);
        assertThat(api.get(BASE + "/devices/" + id, person.access()).text("status")).as("the revoked device stays visible").isEqualTo("REVOKED");
    }

    @Test
    void theListIsPagedFilteredAndCapped() {
        Account person = registerIndividual("Listing");
        UUID first = UUID.fromString(register(person, "A watch", "SMARTWATCH").text("id"));
        register(person, "A phone", "SMARTPHONE");
        register(person, "A band", "BLE_HEART_RATE_BAND");
        api.post(BASE + "/devices/" + first + "/revoke", null, person.access());

        Api.Res all = api.get(BASE + "/devices", person.access());
        assertThat(all.json().path("totalItems").asInt()).isEqualTo(3);
        assertThat(all.json().path("items").size()).isEqualTo(3);
        assertThat(all.json().has("page") && all.json().has("size") && all.json().has("totalPages")).isTrue();

        Api.Res paged = api.get(BASE + "/devices?size=2&page=1", person.access());
        assertThat(paged.json().path("items").size()).isEqualTo(1);
        assertThat(paged.json().path("totalItems").asInt()).isEqualTo(3);
        assertThat(paged.json().path("totalPages").asInt()).isEqualTo(2);

        assertThat(api.get(BASE + "/devices?status=REVOKED", person.access()).json().path("totalItems").asInt()).isEqualTo(1);
        assertThat(api.get(BASE + "/devices?status=ACTIVE", person.access()).json().path("totalItems").asInt()).isEqualTo(2);
        assertThat(api.get(BASE + "/devices?type=SMARTPHONE", person.access()).json().path("totalItems").asInt()).isEqualTo(1);
        assertThat(api.get(BASE + "/devices?type=SMARTPHONE&status=REVOKED", person.access()).json().path("totalItems").asInt()).isZero();
        assertThat(api.get(BASE + "/devices?size=100000", person.access()).json().path("size").asInt()).as("the page size is capped").isLessThanOrEqualTo(100);
        assertThat(api.get(BASE + "/devices?status=NONSENSE", person.access()).status()).isEqualTo(400);
    }

    @Test
    void aDeviceIsNeverVisibleToAnotherPersonNotEvenTheAdministratorOfTheSameCompany() {
        Account employee = addPerson(adminA, Role.EMPLOYEE, null, null);
        UUID id = UUID.fromString(register(employee, "Private band", "BLE_HEART_RATE_BAND").text("id"));
        String random = UUID.randomUUID().toString();

        for (Account snooper : new Account[] {adminA, hrA, branchManagerA, employeeA, adminB, solo}) {
            Api.Res foreign = api.get(BASE + "/devices/" + id, snooper.access());
            Api.Res missing = api.get(BASE + "/devices/" + random, snooper.access());
            assertThat(foreign.status()).as(snooper.role() + " reads").isEqualTo(404);
            assertThat(foreign.code()).isEqualTo(missing.code());
            assertThat(foreign.text("detail")).as("a foreign id looks exactly like an unknown id").isEqualTo(missing.text("detail"));

            assertThat(api.put(BASE + "/devices/" + id, api.map("name", "Hijacked"), snooper.access()).status()).as(snooper.role() + " renames").isEqualTo(404);
            assertThat(api.post(BASE + "/devices/" + id + "/revoke", null, snooper.access()).status()).as(snooper.role() + " revokes").isEqualTo(404);
            assertThat(api.get(BASE + "/devices?size=100", snooper.access()).raw()).as(snooper.role() + " lists").doesNotContain(id.toString()).doesNotContain("Private band");
        }
        Api.Res mine = api.get(BASE + "/devices/" + id, employee.access());
        assertThat(mine.status()).isEqualTo(200);
        assertThat(mine.text("name")).as("nothing was changed by the attempts").isEqualTo("Private band");
        assertThat(mine.text("status")).isEqualTo("ACTIVE");
    }

    @Test
    void theSuperAdminHasNoDevices() {
        assertThat(api.get(BASE + "/devices", superAdmin.access()).status()).isEqualTo(403);
        assertThat(register(superAdmin, "Nope", "SMARTWATCH").status()).isEqualTo(403);
    }
}
