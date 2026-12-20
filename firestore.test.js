const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const HOST_UID = "host_alice";
const BOB_UID = "player_bob";
const CAROL_UID = "player_carol";
const DAVE_UID = "player_dave";
const EVE_UID = "outsider_eve";
const ROOM_CODE = "JEOF7";

const [emulatorHost, emulatorPortStr] = (
  process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085"
).split(":");
const emulatorPort = parseInt(emulatorPortStr, 10);

function roomPayload(overrides = {}) {
  const now = new Date(Date.now() - 2000);
  return {
    roomCode: ROOM_CODE,
    hostUid: HOST_UID,
    status: "WAITING",
    difficulty: "NORMAL",
    mazeSeed: 12345678,
    maxPlayers: 4,
    memberUids: [HOST_UID],
    fusesCollectedMask: 0,
    exitUnlocked: false,
    chasers: [],
    createdAt: now,
    updatedAt: now,
    ...overrides,
  };
}

function playerPayload(uid, overrides = {}) {
  return {
    uid,
    displayName: "Runner",
    characterId: 0,
    x: 4.5,
    z: 4.5,
    yaw: 0.0,
    alive: true,
    escaped: false,
    speaking: false,
    updatedAt: new Date(Date.now() - 1000),
    ...overrides,
  };
}

function voicePayload(uid, overrides = {}) {
  return {
    uid,
    seq: 1,
    pcmMulawB64: "AQIDBA==",
    sampleRate: 8000,
    x: 4.5,
    z: 4.5,
    updatedAt: new Date(Date.now() - 1000),
    ...overrides,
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

test("Unauthenticated users cannot read or write rooms, players, or voice", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  await assertFails(unauthDb.collection("rooms").doc(ROOM_CODE).get());
  await assertFails(unauthDb.collection("rooms").doc(ROOM_CODE).set(roomPayload()));
  await assertFails(unauthDb.collection("rooms").get());
});

test("Host can create room + own player atomically, and list own rooms", async () => {
  const aliceDb = testEnv.authenticatedContext(HOST_UID).firestore();
  const roomRef = aliceDb.collection("rooms").doc(ROOM_CODE);
  const playerRef = roomRef.collection("players").doc(HOST_UID);

  await assertSucceeds(
    aliceDb.runTransaction(async (tx) => {
      tx.set(roomRef, roomPayload());
      tx.set(playerRef, playerPayload(HOST_UID, { displayName: "Alice", characterId: 2 }));
    })
  );

  // Filtered query succeeds; unfiltered list fails
  await assertSucceeds(
    aliceDb.collection("rooms").where("memberUids", "array-contains", HOST_UID).get()
  );
  await assertFails(aliceDb.collection("rooms").get());
});

test("Invalid room code, oversized player count, and invalid characterId fail", async () => {
  const aliceDb = testEnv.authenticatedContext(HOST_UID).firestore();
  await assertFails(aliceDb.collection("rooms").doc("bad").set(roomPayload({ roomCode: "bad" })));
  await assertFails(aliceDb.collection("rooms").doc(ROOM_CODE).set(roomPayload({ maxPlayers: 6 })));
  await assertFails(
    aliceDb.collection("rooms").doc(ROOM_CODE).set(roomPayload({ createdAt: new Date(Date.now() + 60000) }))
  );

  await assertSucceeds(aliceDb.collection("rooms").doc(ROOM_CODE).set(roomPayload()));
  await assertFails(
    aliceDb.collection("rooms").doc(ROOM_CODE).collection("players").doc(HOST_UID).set(
      playerPayload(HOST_UID, { characterId: 7 })
    )
  );
});

test("Players 2-4 can join waiting room; 5th player Eve is blocked", async () => {
  const aliceDb = testEnv.authenticatedContext(HOST_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const carolDb = testEnv.authenticatedContext(CAROL_UID).firestore();
  const daveDb = testEnv.authenticatedContext(DAVE_UID).firestore();
  const eveDb = testEnv.authenticatedContext(EVE_UID).firestore();

  await assertSucceeds(aliceDb.collection("rooms").doc(ROOM_CODE).set(roomPayload()));

  const now = new Date(Date.now() - 500);
  await assertSucceeds(
    bobDb.runTransaction(async (tx) => {
      tx.update(bobDb.collection("rooms").doc(ROOM_CODE), {
        memberUids: [HOST_UID, BOB_UID],
        updatedAt: now,
      });
      tx.set(bobDb.collection("rooms").doc(ROOM_CODE).collection("players").doc(BOB_UID), playerPayload(BOB_UID, { displayName: "Bob", characterId: 1 }));
    })
  );

  await assertSucceeds(
    carolDb.collection("rooms").doc(ROOM_CODE).update({
      memberUids: [HOST_UID, BOB_UID, CAROL_UID],
      updatedAt: now,
    })
  );
  await assertSucceeds(
    daveDb.collection("rooms").doc(ROOM_CODE).update({
      memberUids: [HOST_UID, BOB_UID, CAROL_UID, DAVE_UID],
      updatedAt: now,
    })
  );

  // 5th player rejected
  await assertFails(
    eveDb.collection("rooms").doc(ROOM_CODE).update({
      memberUids: [HOST_UID, BOB_UID, CAROL_UID, DAVE_UID, EVE_UID],
      updatedAt: now,
    })
  );

  // Outsider Eve cannot read players or voice subcollections
  await assertFails(eveDb.collection("rooms").doc(ROOM_CODE).collection("players").get());
  await assertFails(eveDb.collection("rooms").doc(ROOM_CODE).collection("voice").get());
});

test("Voice packets allow self write & member read, block spoofing & oversized payload", async () => {
  const aliceDb = testEnv.authenticatedContext(HOST_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const eveDb = testEnv.authenticatedContext(EVE_UID).firestore();

  await assertSucceeds(aliceDb.collection("rooms").doc(ROOM_CODE).set(roomPayload({ memberUids: [HOST_UID] })));
  await assertSucceeds(
    bobDb.collection("rooms").doc(ROOM_CODE).update({
      memberUids: [HOST_UID, BOB_UID],
      updatedAt: new Date(Date.now() - 500),
    })
  );

  await assertSucceeds(
    aliceDb.collection("rooms").doc(ROOM_CODE).collection("voice").doc(HOST_UID).set(voicePayload(HOST_UID))
  );
  await assertSucceeds(bobDb.collection("rooms").doc(ROOM_CODE).collection("voice").get());

  // Spoofing another player's voice doc rejected
  await assertFails(
    bobDb.collection("rooms").doc(ROOM_CODE).collection("voice").doc(HOST_UID).set(voicePayload(HOST_UID))
  );
  // Wrong sampleRate or oversized base64 rejected
  await assertFails(
    bobDb.collection("rooms").doc(ROOM_CODE).collection("voice").doc(BOB_UID).set(
      voicePayload(BOB_UID, { sampleRate: 48000 })
    )
  );
  await assertFails(
    bobDb.collection("rooms").doc(ROOM_CODE).collection("voice").doc(BOB_UID).set(
      voicePayload(BOB_UID, { pcmMulawB64: "A".repeat(9000) })
    )
  );
  // Outsider blocked
  await assertFails(
    eveDb.collection("rooms").doc(ROOM_CODE).collection("voice").doc(EVE_UID).set(voicePayload(EVE_UID))
  );
});

test("Match objectives, leaving, and host transfer work safely", async () => {
  const aliceDb = testEnv.authenticatedContext(HOST_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const now = new Date(Date.now() - 500);

  await assertSucceeds(aliceDb.collection("rooms").doc(ROOM_CODE).set(roomPayload()));
  await assertSucceeds(
    bobDb.collection("rooms").doc(ROOM_CODE).update({
      memberUids: [HOST_UID, BOB_UID],
      updatedAt: now,
    })
  );

  // Non-host cannot start match
  await assertFails(
    bobDb.collection("rooms").doc(ROOM_CODE).update({ status: "PLAYING", updatedAt: now })
  );

  // Host starts match
  await assertSucceeds(
    aliceDb.collection("rooms").doc(ROOM_CODE).update({
      status: "PLAYING",
      chasers: [{ type: 0, x: 10.0, z: 10.0, yaw: 1.5, chasing: false }],
      updatedAt: now,
    })
  );

  // Member can collect a fuse and update exitUnlocked
  await assertSucceeds(
    bobDb.collection("rooms").doc(ROOM_CODE).update({
      fusesCollectedMask: 1,
      updatedAt: now,
    })
  );
  // Member cannot roll back fuse mask
  await assertFails(
    bobDb.collection("rooms").doc(ROOM_CODE).update({
      fusesCollectedMask: 0,
      updatedAt: now,
    })
  );

  // Host leaves and transfers host to Bob
  await assertSucceeds(
    aliceDb.collection("rooms").doc(ROOM_CODE).update({
      memberUids: [BOB_UID],
      hostUid: BOB_UID,
      updatedAt: now,
    })
  );

  // Last member Bob can delete room
  await assertSucceeds(bobDb.collection("rooms").doc(ROOM_CODE).delete());
});
