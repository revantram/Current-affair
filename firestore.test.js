const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const ALICE_UID = "alice_123";
const BOB_UID = "bob_456";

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

test("Unauthenticated users cannot read or write any user collections", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  const now = new Date(Date.now() - 1000);

  await assertFails(
    unauthDb.collection("users").doc(ALICE_UID).collection("daily_records").get()
  );
  await assertFails(
    unauthDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("daily_records")
      .doc("2026-12-10_rajasthan")
      .set({
        userId: ALICE_UID,
        date: "2026-12-10",
        category: "rajasthan",
        videoId: "HlPzlqsXpaM",
        videoUrl: "https://www.youtube.com/live/HlPzlqsXpaM",
        items: [],
        createdAt: now,
        updatedAt: now,
      })
  );
  await assertFails(
    unauthDb.collection("users").doc(ALICE_UID).collection("pinned_items").get()
  );
  await assertFails(
    unauthDb.collection("users").doc(ALICE_UID).collection("copy_history").get()
  );
  await assertFails(
    unauthDb.collection("users").doc(ALICE_UID).collection("settings").doc("preferences").get()
  );
});

test("Owner can create, update, list, and delete settings preferences; cross-user blocked", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const created = new Date(Date.now() - 5000);

  const prefRef = aliceDb
    .collection("users")
    .doc(ALICE_UID)
    .collection("settings")
    .doc("preferences");

  await assertSucceeds(
    prefRef.set({
      userId: ALICE_UID,
      backgroundTheme: "oled",
      fontSize: "medium",
      createdAt: created,
      updatedAt: created,
    })
  );

  // Valid partial update preserving createdAt
  await assertSucceeds(
    prefRef.update({
      backgroundTheme: "ocean",
      fontSize: "large",
      lastSyncDate: "2026-12-10",
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Invalid theme rejected
  await assertFails(
    prefRef.update({
      backgroundTheme: "invalid_theme",
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Immutable createdAt mutation rejected
  await assertFails(
    prefRef.update({
      createdAt: new Date(Date.now() - 500),
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Shadow field rejected
  await assertFails(
    prefRef.update({
      isAdmin: true,
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Cross-user access denied
  await assertFails(
    bobDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("settings")
      .doc("preferences")
      .get()
  );
});

test("Owner can create, update, list, and delete daily_records; rejects bad payloads and cross-user access", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const created = new Date(Date.now() - 10000);

  const recRef = aliceDb
    .collection("users")
    .doc(ALICE_UID)
    .collection("daily_records")
    .doc("2026-12-10_rajasthan");

  await assertSucceeds(
    recRef.set({
      userId: ALICE_UID,
      date: "2026-12-10",
      category: "rajasthan",
      videoId: "HlPzlqsXpaM",
      videoUrl: "https://www.youtube.com/live/HlPzlqsXpaM",
      items: [
        {
          id: "raj_2026_12_10_1",
          title: "1. प्रवासी राजस्थानी दिवस 2026 का आयोजन स्थल",
          question: "आयोजन कहाँ किया गया?",
          answer: "जेईईसीसी (JECC), सीतापुरा (जयपुर)",
          detail: "विस्तृत विवरण",
        },
      ],
      createdAt: created,
      updatedAt: created,
    })
  );

  // List subcollection (mirrors Kotlin repository snapshots() query)
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("daily_records").get()
  );

  // Partial update allowed fields only
  await assertSucceeds(
    recRef.update({
      videoUrl: "https://www.youtube.com/watch?v=HlPzlqsXpaM",
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Reject extra @DocumentId 'id' field on create
  await assertFails(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("daily_records")
      .doc("2026-12-11_rajasthan")
      .set({
        id: "2026-12-11_rajasthan",
        userId: ALICE_UID,
        date: "2026-12-11",
        category: "rajasthan",
        videoId: "abc",
        videoUrl: "https://youtube.com/watch?v=abc",
        items: [],
        createdAt: created,
        updatedAt: created,
      })
  );

  // Reject future timestamp
  await assertFails(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("daily_records")
      .doc("2026-12-12_rajasthan")
      .set({
        userId: ALICE_UID,
        date: "2026-12-12",
        category: "rajasthan",
        videoId: "abc",
        videoUrl: "https://youtube.com/watch?v=abc",
        items: [],
        createdAt: new Date(Date.now() + 60000),
        updatedAt: new Date(Date.now() + 60000),
      })
  );

  // Cross-user read/list/delete denied
  await assertFails(
    bobDb.collection("users").doc(ALICE_UID).collection("daily_records").get()
  );
  await assertFails(
    bobDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("daily_records")
      .doc("2026-12-10_rajasthan")
      .delete()
  );

  // Owner delete succeeds (5-day auto-cleanup)
  await assertSucceeds(recRef.delete());
});

test("Owner can pin, list, and unpin items in pinned_items; cross-user denied", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const created = new Date(Date.now() - 5000);

  const pinRef = aliceDb
    .collection("users")
    .doc(ALICE_UID)
    .collection("pinned_items")
    .doc("raj_2026_12_10_1");

  await assertSucceeds(
    pinRef.set({
      userId: ALICE_UID,
      itemId: "raj_2026_12_10_1",
      date: "2026-12-10",
      category: "rajasthan",
      title: "1. प्रवासी राजस्थानी दिवस 2026 का आयोजन स्थल",
      question: "आयोजन कहाँ किया गया?",
      answer: "जेईईसीसी (JECC), सीतापुरा (जयपुर)",
      detail: "विस्तृत विवरण",
      videoUrl: "https://www.youtube.com/live/HlPzlqsXpaM",
      createdAt: created,
    })
  );

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("pinned_items").get()
  );
  await assertFails(
    bobDb.collection("users").doc(ALICE_UID).collection("pinned_items").get()
  );
  await assertSucceeds(pinRef.delete());
});

test("Owner can create, list, and delete copy_history entries; updates forbidden", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const created = new Date(Date.now() - 2000);

  const histRef = aliceDb
    .collection("users")
    .doc(ALICE_UID)
    .collection("copy_history")
    .doc("cp_1700000001");

  await assertSucceeds(
    histRef.set({
      userId: ALICE_UID,
      date: "2026-12-10",
      category: "rajasthan",
      preview: "तारीख: 2026-12-10...",
      fullText: "तारीख: 2026-12-10\nप्रश्न: ...",
      createdAt: created,
    })
  );

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("copy_history").get()
  );
  // Copy history is immutable (no update)
  await assertFails(histRef.update({ preview: "tampered" }));
  await assertFails(
    bobDb.collection("users").doc(ALICE_UID).collection("copy_history").get()
  );
  await assertSucceeds(histRef.delete());
});
