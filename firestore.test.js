const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const ADMIN_UID = "admin_uid_1";
const USER_UID = "member_uid_2";

const [emulatorHost, emulatorPortStr] = (
  process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085"
).split(":");
const emulatorPort = parseInt(emulatorPortStr, 10);

before(async () => {
  const rules = fs.readFileSync("./firestore.rules", "utf8");
  testEnv = await initializeTestEnvironment({
    projectId: PROJECT_ID,
    firestore: {
      rules,
      host: emulatorHost,
      port: emulatorPort,
    },
  });
});

after(async () => {
  if (testEnv) {
    await testEnv.cleanup();
  }
});

beforeEach(async () => {
  if (testEnv) {
    await testEnv.clearFirestore();
  }
});

test("Unauthenticated user cannot read or write admins or accessKeys", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  await assertFails(unauthDb.collection("admins").doc(ADMIN_UID).get());
  await assertFails(unauthDb.collection("accessKeys").doc("RL-1234-ABCD").get());
  await assertFails(unauthDb.collection("accessKeys").get());
});

test("Only user knowing Idriss.2008 can register admin record for themselves", async () => {
  const adminDb = testEnv.authenticatedContext(ADMIN_UID).firestore();
  const past = new Date(Date.now() - 2000);

  await assertFails(
    adminDb.collection("admins").doc(ADMIN_UID).set({
      userId: ADMIN_UID,
      adminKey: "wrong-key",
      createdAt: past,
      updatedAt: past,
    })
  );

  await assertFails(
    adminDb.collection("admins").doc(USER_UID).set({
      userId: USER_UID,
      adminKey: "Idriss.2008",
      createdAt: past,
      updatedAt: past,
    })
  );

  await assertSucceeds(
    adminDb.collection("admins").doc(ADMIN_UID).set({
      userId: ADMIN_UID,
      adminKey: "Idriss.2008",
      createdAt: past,
      updatedAt: past,
    })
  );
});

test("Admin creates, lists, adjusts duration, and deactivates key; non-admin cannot forge or mutate key state", async () => {
  const adminDb = testEnv.authenticatedContext(ADMIN_UID).firestore();
  const userDb = testEnv.authenticatedContext(USER_UID).firestore();
  const past = new Date(Date.now() - 2000);
  const expires = Date.now() + 30 * 60 * 1000;

  await assertSucceeds(
    adminDb.collection("admins").doc(ADMIN_UID).set({
      userId: ADMIN_UID,
      adminKey: "Idriss.2008",
      createdAt: past,
      updatedAt: past,
    })
  );

  // Non-admin cannot create key
  await assertFails(
    userDb.collection("accessKeys").doc("RL-FAKE-0001").set({
      keyCode: "RL-FAKE-0001",
      label: "Fake",
      active: true,
      durationMinutes: 30,
      expiresAtMillis: expires,
      createdByUid: USER_UID,
      createdAt: past,
      updatedAt: past,
    })
  );

  // Admin creates valid key
  await assertSucceeds(
    adminDb.collection("accessKeys").doc("RL-TEST-1001").set({
      keyCode: "RL-TEST-1001",
      label: "Member 1",
      active: true,
      durationMinutes: 30,
      expiresAtMillis: expires,
      createdByUid: ADMIN_UID,
      createdAt: past,
      updatedAt: past,
    })
  );

  // Admin scoped query succeeds; unfiltered query fails
  await assertSucceeds(
    adminDb.collection("accessKeys").where("createdByUid", "==", ADMIN_UID).get()
  );
  await assertFails(adminDb.collection("accessKeys").get());
  await assertFails(userDb.collection("accessKeys").get());

  // Non-admin can get single key and claim lastUsedByUid
  await assertSucceeds(userDb.collection("accessKeys").doc("RL-TEST-1001").get());
  await assertSucceeds(
    userDb.collection("accessKeys").doc("RL-TEST-1001").update({
      lastUsedByUid: USER_UID,
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Non-admin cannot change duration or active state
  await assertFails(
    userDb.collection("accessKeys").doc("RL-TEST-1001").update({
      durationMinutes: 9999,
      updatedAt: new Date(Date.now() - 400),
    })
  );

  // Admin adjusts duration and deactivates key
  await assertSucceeds(
    adminDb.collection("accessKeys").doc("RL-TEST-1001").update({
      durationMinutes: 60,
      expiresAtMillis: Date.now() + 60 * 60 * 1000,
      active: false,
      updatedAt: new Date(Date.now() - 300),
    })
  );

  // Non-admin cannot claim deactivated key
  await assertFails(
    userDb.collection("accessKeys").doc("RL-TEST-1001").update({
      lastUsedByUid: USER_UID,
      updatedAt: new Date(Date.now() - 200),
    })
  );
});
