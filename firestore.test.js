const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const ALICE_UID = "alice_creator_123";
const BOB_UID = "bob_creator_456";

const [emulatorHost, emulatorPortStr] = (
  process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085"
).split(":");
const emulatorPort = parseInt(emulatorPortStr, 10);

function validUserSettings(uid, now = new Date(Date.now() - 2000)) {
  return {
    userId: uid,
    displayName: "Alex Rivera",
    notificationsEnabled: true,
    defaultCaptionsEnabled: true,
    defaultFaceTrackingEnabled: true,
    defaultCaptionStyle: "KARAOKE_HIGHLIGHT",
    defaultCaptionLanguage: "AUTO",
    totalClipsGenerated: 0,
    createdAt: now,
    updatedAt: now,
  };
}

function validClipPayload(uid, now = new Date(Date.now() - 2000)) {
  return {
    userId: uid,
    title: "The 3-Second Hook That Tripled Retention",
    openingHook: "99% of creators miss this 2-second hook!",
    hookSummary: "High-energy opening reveal with strong eye contact.",
    sourceType: "YOUTUBE",
    sourceLabel: "How Top Creators Edit Shorts",
    sourceUrl: "https://www.youtube.com/watch?v=dQw4w9WgXcQ",
    thumbnailUrl: "https://i.ytimg.com/vi/dQw4w9WgXcQ/hqdefault.jpg",
    startTimeSec: 12,
    endTimeSec: 42,
    durationSec: 30,
    aspectRatio: "9:16",
    viralScore: 94,
    captionsEnabled: true,
    captionStyle: "HORMOZI_IMPACT",
    captionLanguage: "EN",
    captionText: "00:00 Most creators lose viewers here\n00:04 Watch what happens when we cut faster",
    faceTrackingEnabled: true,
    faceCenterX: 0.52,
    faceCenterY: 0.38,
    faceDetectedCount: 1,
    hashtags: ["#shorts", "#videoediting", "#viral"],
    exportedCount: 0,
    favorite: false,
    createdAt: now,
    updatedAt: now,
  };
}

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

test("Unauthenticated users are denied all access to settings and clips", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).get());
  await assertFails(
    unauthDb.collection("users").doc(ALICE_UID).set(validUserSettings(ALICE_UID))
  );
  await assertFails(
    unauthDb.collection("users").doc(ALICE_UID).collection("clips").get()
  );
  await assertFails(
    unauthDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("clips")
      .doc("clip_1")
      .set(validClipPayload(ALICE_UID))
  );
});

test("Owner can create, read, and update their own UserSettings; cannot list users or inject ghost fields", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const created = new Date(Date.now() - 5000);

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).set(validUserSettings(ALICE_UID, created))
  );
  await assertSucceeds(aliceDb.collection("users").doc(ALICE_UID).get());
  await assertFails(aliceDb.collection("users").get());

  // Action 1: update preferences
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).update({
      notificationsEnabled: false,
      defaultCaptionStyle: "NEON_GLOW",
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Action 2: increment counter
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).update({
      totalClipsGenerated: 3,
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Reject ghost field injection
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).update({
      isAdmin: true,
      updatedAt: new Date(Date.now() - 200),
    })
  );

  // Reject createdAt mutation
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).update({
      createdAt: new Date(Date.now() - 200),
      updatedAt: new Date(Date.now() - 200),
    })
  );
});

test("Owner can create, list (including empty), update, favorite, export, and delete clips", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const clipsCol = aliceDb.collection("users").doc(ALICE_UID).collection("clips");

  // Empty subcollection list must succeed
  await assertSucceeds(clipsCol.orderBy("createdAt", "desc").get());

  const created = new Date(Date.now() - 5000);
  await assertSucceeds(clipsCol.doc("clip_01").set(validClipPayload(ALICE_UID, created)));

  // List non-empty subcollection
  await assertSucceeds(clipsCol.orderBy("createdAt", "desc").get());

  // Edit hook, captions, style, language, aspect ratio, duration, and face tracking
  await assertSucceeds(
    clipsCol.doc("clip_01").update({
      title: "Updated Viral Hook Title",
      openingHook: "یہ 3 سیکنڈ کا ہک ویوز دگنا کر دے گا!",
      captionsEnabled: true,
      captionStyle: "GRADIENT_PILL",
      captionLanguage: "UR",
      faceTrackingEnabled: true,
      faceCenterX: 0.45,
      aspectRatio: "4:5",
      startTimeSec: 15,
      endTimeSec: 45,
      durationSec: 30,
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Reject invalid duration range where endTimeSec <= startTimeSec
  await assertFails(
    clipsCol.doc("clip_01").update({
      startTimeSec: 50,
      endTimeSec: 40,
      durationSec: 10,
      updatedAt: new Date(Date.now() - 900),
    })
  );

  // Toggle favorite
  await assertSucceeds(
    clipsCol.doc("clip_01").update({
      favorite: true,
      updatedAt: new Date(Date.now() - 800),
    })
  );

  // Increment exportedCount + update localFilePath
  await assertSucceeds(
    clipsCol.doc("clip_01").update({
      exportedCount: 1,
      localFilePath: "/data/user/0/com.aistudio.clippulse.vrmkxq/files/clips/clip_01.mp4",
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Delete clip
  await assertSucceeds(clipsCol.doc("clip_01").delete());
});

test("Rejects @DocumentId 'id' field, future timestamps, invalid enum, and shadow updates", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const clipsCol = aliceDb.collection("users").doc(ALICE_UID).collection("clips");

  // Extra 'id' field forbidden
  await assertFails(
    clipsCol.doc("clip_bad_id").set({
      id: "clip_bad_id",
      ...validClipPayload(ALICE_UID),
    })
  );

  // Tampered future timestamp forbidden
  await assertFails(
    clipsCol.doc("clip_future").set(validClipPayload(ALICE_UID, new Date(Date.now() + 60000)))
  );

  // Invalid caption style forbidden
  await assertFails(
    clipsCol.doc("clip_bad_style").set({
      ...validClipPayload(ALICE_UID),
      captionStyle: "COMIC_SANS",
    })
  );

  // Invalid caption language forbidden
  await assertFails(
    clipsCol.doc("clip_bad_lang").set({
      ...validClipPayload(ALICE_UID),
      captionLanguage: "KLINGON",
    })
  );

  // Create valid doc then test value poisoning / immutable field tampering
  await assertSucceeds(clipsCol.doc("clip_valid").set(validClipPayload(ALICE_UID)));
  await assertFails(
    clipsCol.doc("clip_valid").update({
      sourceType: "UPLOAD",
      updatedAt: new Date(Date.now() - 200),
    })
  );
  await assertFails(
    clipsCol.doc("clip_valid").update({
      exportedCount: -1,
      updatedAt: new Date(Date.now() - 200),
    })
  );
});

test("Cross-user isolation: Bob cannot read, list, create, update, or delete Alice's data", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).set(validUserSettings(ALICE_UID))
  );
  await assertSucceeds(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("clips")
      .doc("alice_clip")
      .set(validClipPayload(ALICE_UID))
  );

  await assertFails(bobDb.collection("users").doc(ALICE_UID).get());
  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("clips").get());
  await assertFails(
    bobDb.collection("users").doc(ALICE_UID).collection("clips").doc("alice_clip").get()
  );
  await assertFails(
    bobDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("clips")
      .doc("alice_clip")
      .update({ favorite: true, updatedAt: new Date(Date.now() - 500) })
  );
  await assertFails(
    bobDb.collection("users").doc(ALICE_UID).collection("clips").doc("alice_clip").delete()
  );
  // Bob trying to spoof Alice's userId under Bob's path
  await assertFails(
    bobDb
      .collection("users")
      .doc(BOB_UID)
      .collection("clips")
      .doc("spoof_clip")
      .set(validClipPayload(ALICE_UID))
  );
});
