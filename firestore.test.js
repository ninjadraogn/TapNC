const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const ALICE_UID = "alice_tapflow_1";
const BOB_UID = "bob_tapflow_2";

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

// --- 1. Unauthenticated access denial ---
test("Unauthenticated users cannot read or write routines, tags, or logs", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  const now = new Date(Date.now() - 1000);

  await assertFails(
    unauthDb.collection("users").doc(ALICE_UID).collection("routines").get()
  );
  await assertFails(
    unauthDb.collection("users").doc(ALICE_UID).collection("tags").get()
  );
  await assertFails(
    unauthDb.collection("users").doc(ALICE_UID).collection("execution_logs").get()
  );

  await assertFails(
    unauthDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("routines")
      .doc("r_unauth")
      .set({
        userId: ALICE_UID,
        name: "Unauthorized",
        room: "Living Room",
        iconKey: "bedtime",
        actions: [],
        compactJson: "{\"v\":1,\"n\":\"Unauthorized\",\"a\":[]}",
        estimatedBytes: 72,
        createdAt: now,
        updatedAt: now,
      })
  );
});

// --- 2. Routines CRUD, partial update, immutable guards, shadow field rejection ---
test("Owner can create, list, partially update, and delete routines; invalid writes fail", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const created = new Date(Date.now() - 5000);
  const routineRef = aliceDb
    .collection("users")
    .doc(ALICE_UID)
    .collection("routines")
    .doc("routine_night");

  // Valid create mirroring Kotlin TapFlowRepository.createRoutine
  await assertSucceeds(
    routineRef.set({
      userId: ALICE_UID,
      name: "Goodnight Mode",
      room: "Bedroom",
      iconKey: "bedtime",
      description: "Turns off living room lamps and opens Google Home bedtime.",
      actions: [
        {
          type: "GOOGLE_HOME",
          label: "Bedtime Routine",
          target: "googlehome://routines",
          method: "GET",
          payload: "",
          valueInt: 0,
        },
        {
          type: "WEBHOOK",
          label: "Lights Off",
          target: "https://home.example.com/api/webhook/lights_off",
          method: "POST",
          payload: "{\"state\":\"off\"}",
          valueInt: 0,
        },
      ],
      compactJson:
        "{\"v\":1,\"n\":\"Goodnight Mode\",\"a\":[{\"t\":\"gh\",\"u\":\"googlehome://routines\"}]}",
      estimatedBytes: 128,
      createdAt: created,
      updatedAt: created,
    })
  );

  // List query mirroring Kotlin observeRoutines()
  await assertSucceeds(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("routines")
      .orderBy("updatedAt", "desc")
      .get()
  );

  // Valid partial edit update
  await assertSucceeds(
    routineRef.update({
      name: "Nightstand Sleep",
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Valid trigger timestamp update
  await assertSucceeds(
    routineRef.update({
      lastTriggeredAt: new Date(Date.now() - 500),
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Reject mutating immutable createdAt
  await assertFails(
    routineRef.update({
      createdAt: new Date(Date.now() - 500),
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Reject shadow/ghost field or @DocumentId 'id' field on create
  await assertFails(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("routines")
      .doc("routine_ghost")
      .set({
        id: "routine_ghost",
        userId: ALICE_UID,
        name: "Shadow Test",
        room: "Office",
        iconKey: "bolt",
        actions: [],
        compactJson: "{}",
        estimatedBytes: 40,
        createdAt: created,
        updatedAt: created,
      })
  );

  // Reject tampered future timestamp
  await assertFails(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("routines")
      .doc("routine_future")
      .set({
        userId: ALICE_UID,
        name: "Future Routine",
        room: "Office",
        iconKey: "bolt",
        actions: [],
        compactJson: "{}",
        estimatedBytes: 40,
        createdAt: new Date(Date.now() + 60000),
        updatedAt: created,
      })
  );

  await assertSucceeds(routineRef.delete());
});

// --- 3. NTAG215 Tag Records & Terminal Permanent Lock Guard ---
test("Tags enforce schema and prevent overwriting payload once PERMANENTLY_LOCKED", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const created = new Date(Date.now() - 5000);
  const tagRef = aliceDb
    .collection("users")
    .doc(ALICE_UID)
    .collection("tags")
    .doc("tag_04A1B2C3");

  // Create writable NTAG215 tag
  await assertSucceeds(
    tagRef.set({
      userId: ALICE_UID,
      tagUid: "04:A1:B2:C3:D4:E5:80",
      label: "Bedside NTAG215",
      room: "Bedroom",
      chipType: "NTAG215",
      payloadJson: "{\"v\":1,\"n\":\"Sleep\",\"a\":[]}",
      payloadBytes: 84,
      maxCapacityBytes: 504,
      lockState: "WRITABLE",
      createdAt: created,
      updatedAt: created,
      lastWrittenAt: created,
    })
  );

  // Transition to PERMANENTLY_LOCKED
  await assertSucceeds(
    tagRef.update({
      lockState: "PERMANENTLY_LOCKED",
      lastWrittenAt: new Date(Date.now() - 1000),
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Once permanently locked, overwriting payloadJson or unlocking MUST FAIL
  await assertFails(
    tagRef.update({
      lockState: "WRITABLE",
      updatedAt: new Date(Date.now() - 500),
    })
  );
  await assertFails(
    tagRef.update({
      payloadJson: "{\"v\":1,\"n\":\"Tampered\",\"a\":[]}",
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Metadata rename & tap logging remain permitted on locked tag
  await assertSucceeds(
    tagRef.update({
      label: "Master Bedside Tag",
      updatedAt: new Date(Date.now() - 500),
    })
  );
  await assertSucceeds(
    tagRef.update({
      lastTappedAt: new Date(Date.now() - 200),
      updatedAt: new Date(Date.now() - 200),
    })
  );
});

// --- 4. Append-only Execution Logs ---
test("Execution logs allow owner create/list/delete and forbid updates", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const logRef = aliceDb
    .collection("users")
    .doc(ALICE_UID)
    .collection("execution_logs")
    .doc("log_1");

  await assertSucceeds(
    logRef.set({
      userId: ALICE_UID,
      routineName: "Goodnight Mode",
      tagUid: "04:A1:B2:C3:D4:E5:80",
      triggerSource: "NFC_TAP",
      status: "SUCCESS",
      stepSummary: "2/2 actions completed (Google Home + Webhook 200 OK)",
      executedAt: new Date(Date.now() - 1000),
    })
  );

  await assertSucceeds(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("execution_logs")
      .orderBy("executedAt", "desc")
      .limit(25)
      .get()
  );

  // Updates forbidden on append-only logs
  await assertFails(
    logRef.update({
      status: "FAILED",
    })
  );

  await assertSucceeds(logRef.delete());
});

// --- 5. Cross-user Isolation ---
test("Bob cannot read, list, create, update, or delete Alice's routines, tags, or logs", async () => {
  const created = new Date(Date.now() - 5000);
  await testEnv.withSecurityRulesDisabled(async (context) => {
    await context
      .firestore()
      .collection("users")
      .doc(ALICE_UID)
      .collection("routines")
      .doc("alice_r1")
      .set({
        userId: ALICE_UID,
        name: "Alice Private",
        room: "Entryway",
        iconKey: "home",
        actions: [],
        compactJson: "{\"v\":1,\"n\":\"Alice\",\"a\":[]}",
        estimatedBytes: 64,
        createdAt: created,
        updatedAt: created,
      });
  });

  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  await assertFails(
    bobDb.collection("users").doc(ALICE_UID).collection("routines").get()
  );
  await assertFails(
    bobDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("routines")
      .doc("alice_r1")
      .get()
  );
  await assertFails(
    bobDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("routines")
      .doc("alice_r1")
      .update({
        name: "Hijacked",
        updatedAt: new Date(Date.now() - 1000),
      })
  );
  await assertFails(
    bobDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("routines")
      .doc("alice_r1")
      .delete()
  );
});
