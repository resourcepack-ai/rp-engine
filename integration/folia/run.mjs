#!/usr/bin/env node
// Runs RP Engine on a real Folia server with two players in two regions.
//
//   npm install                       once, for mineflayer
//   node run.mjs                      build, boot Folia, play, check
//   node run.mjs --no-build           use the jar already in build/libs
//   node run.mjs --folia <jar>        a Folia jar of your own
//   node run.mjs --jar <jar>          an RP Engine jar other than this checkout's
//   node run.mjs --keep               leave build/folia behind
//   node run.mjs --session dialogs    dialogs.cjs instead: a plugin holding on to
//                                     dialogs (probe/), one player, a minute
//
// A Paper jar passed as --folia runs the same session on Paper, in build/paper
// on a port of its own, so the two can run at once.
//
// The Folia jar: --folia <path>, else RPENGINE_TEST_FOLIA, else downloaded once
// into integration/.cache. Java: $JAVA_HOME/bin/java when it is set, so a JDK
// 21 can be chosen without touching PATH.

import { spawn, spawnSync } from "node:child_process";
import { createWriteStream } from "node:fs";
import fs from "node:fs/promises";
import path from "node:path";
import process from "node:process";
import readline from "node:readline";
import { fileURLToPath } from "node:url";
import { PACK, WINDMILL } from "../pack.mjs";

const HERE = path.dirname(fileURLToPath(import.meta.url));
const ROOT = path.resolve(HERE, "..", "..");
const args = process.argv.slice(2);
const foliaArg = valueOf("--folia");
const SESSION = valueOf("--session") || "session";
const KIND = (/paper/i.test(path.basename(foliaArg || "")) ? "paper" : "folia") + (SESSION === "session" ? "" : `-${SESSION}`);
const WORK = path.join(ROOT, "build", KIND);
const CACHE = path.join(HERE, "..", ".cache");
const PORT = 25778 + (KIND.startsWith("paper") ? 20 : 0) + (SESSION === "session" ? 0 : 10);

/** The Minecraft this is pinned to: the newest Folia mineflayer speaks well. */
const MINECRAFT = "1.21.8";

/**
 * A second pack beside the harness's: what the harness does not need but a
 * session on Folia has to drive, because each is a runtime with a per-tick
 * loop of its own (a vehicle, emotes, a VFX) or a show path (a dialog).
 */
const FOLIA_PACK = {
  "pack.yml": "name: foliapack\nauthor: folia-session\nversion: 1.0.0\n",
  "vfx/spells.yml": "frost:\n  preset: frost_nova\n  name: Frost Nova\n",
  "emotes/emotes.json": JSON.stringify({
    wave: {
      name: "Wave", length: 1.2, loop: false,
      animators: { rightArm: { rotation: [
        { time: 0, value: [0, 0, 0] },
        { time: 0.3, value: [-160, 0, -20], interpolation: "smooth" },
        { time: 1.2, value: [0, 0, 0] },
      ] } },
    },
    dance: {
      name: "Dance", length: 2.0, loop: true,
      animators: { leftArm: { rotation: [
        { time: 0, value: [0, 0, 0] },
        { time: 1.0, value: [-90, 0, 0] },
        { time: 2.0, value: [0, 0, 0] },
      ] } },
    },
  }, null, 2),
  // A model of its own: placing a vehicle's model parks the vehicle, and the
  // windmill has to be placed as a windmill.
  "assets/models/cart.bbmodel": WINDMILL,
  "vehicles/cars.yml": [
    "kart:",
    "  model: foliapack:cart",
    "  name: \"Kart\"",
    "  medium: land",
    "  speed: 12",
    "  acceleration: 6",
    "  turn-speed: 120",
    "  weight: 10",
    "  hitbox: {width: 1.2, height: 1.0, length: 2.0}",
    "  seats:",
    "    - {role: driver, x: 0, y: 0.5, z: 0}",
    "",
  ].join("\n"),
  "dialogs/menus.yml": [
    "welcome:",
    "  title: Welcome",
    "  body:",
    "    - Glad you made it.",
    "  buttons:",
    "    - label: Info",
    "      command: rp info",
    "    - label: Shout",
    "      console: say console-button {player}",
    "",
  ].join("\n"),
  // What dialogs.cjs clicks through: Studio's shape, written by hand so what
  // it says can be read. A dropdown's open list is a page of its own.
  "dialogs/panel.yml": [
    "panel:",
    "  json: foliapack/dialogs/panel.json",
    "  vars: {sort: [name, price]}",
    "panel.main-sort:",
    "  json: foliapack/dialogs/panel-list.json",
    "  vars: {sort: [name, price]}",
    "seamless:",
    "  json: foliapack/dialogs/panel.json",
    "  close-after-click: true",
    "  vars: {sort: [name, price]}",
    "",
  ].join("\n"),
  "dialogs/panel.json": panel([
    ["price", "rp var sort price"], ["name", "rp var sort name"],
    ["list", "rp page foliapack:panel.main-sort"], ["first", "rp page foliapack:panel"], ["buy", "buy {item}"],
  ]),
  "dialogs/panel-list.json": panel([
    ["price", "rp var sort price foliapack:panel"], ["name", "rp var sort name foliapack:panel"],
    ["shut", "rp page foliapack:panel"],
  ]),
};

function panel(clicks) {
  return JSON.stringify({
    type: "minecraft:notice", title: "Panel", after_action: "none", pause: false,
    body: [{ type: "minecraft:plain_message", contents: {
      text: "SORT={sort} ITEM={item}",
      extra: clicks.map(([text, command]) => ({ text, click_event: { action: "run_command", command } })),
    } }],
    action: { label: "Close", action: { type: "minecraft:run_command", command: "rp page close" } },
  });
}

/** The spigot-api jar Gradle already has, which the probe compiles against. */
async function spigotApi() {
  const base = path.join(process.env.USERPROFILE || process.env.HOME || "", ".gradle", "caches", "modules-2",
    "files-2.1", "org.spigotmc", "spigot-api");
  for (const version of (await fs.readdir(base).catch(() => [])).filter((v) => v.startsWith("1.21"))) {
    for (const hash of await fs.readdir(path.join(base, version))) {
      for (const file of await fs.readdir(path.join(base, version, hash))) {
        if (/^spigot-api-.*\.jar$/.test(file) && !/sources|javadoc/.test(file)) return path.join(base, version, hash, file);
      }
    }
  }
  throw new Error(`No spigot-api 1.21 in ${base}: build RP Engine once with Gradle first.`);
}

/** Compiles probe/DialogProbe.java into plugins/DialogProbe.jar, against the RP Engine jar under test. */
async function probe() {
  const bin = (name) => process.env.JAVA_HOME
    ? path.join(process.env.JAVA_HOME, "bin", process.platform === "win32" ? `${name}.exe` : name)
    : name;
  const classes = path.join(WORK, "probe-classes");
  await fs.mkdir(classes, { recursive: true });
  const cp = [await spigotApi(), path.join(WORK, "plugins", "RPEngine.jar")].join(path.delimiter);
  const javac = spawnSync(bin("javac"), ["-nowarn", "-d", classes, "-cp", cp, path.join(HERE, "probe", "DialogProbe.java")], { stdio: "inherit" });
  if (javac.status !== 0) throw new Error("The dialog probe did not compile.");
  await fs.copyFile(path.join(HERE, "probe", "plugin.yml"), path.join(classes, "plugin.yml"));
  const jar = spawnSync(bin("jar"), ["cf", path.join(WORK, "plugins", "DialogProbe.jar"), "-C", classes, "."], { stdio: "inherit" });
  if (jar.status !== 0) throw new Error("The dialog probe did not package.");
}

/**
 * What in the server's log means the engine went wrong. Any stack trace at all
 * fails the run, since a Folia thread violation is an exception wherever it is
 * caught; the engine's own warnings are the ones its loops log when a single
 * item's pass throws and the loop carries on.
 */
const FAULTS = [
  /Exception/,
  /Error occurred/,
  /\[RPEngine\].*(stopped: |failed a tick|failed to settle|tick failed|Could not tidy up)/,
];

const keep = args.includes("--keep");
const noBuild = args.includes("--no-build");
const jarArg = valueOf("--jar");

function valueOf(flag) {
  const at = args.indexOf(flag);
  return at === -1 ? null : args[at + 1];
}

function say(line) {
  process.stdout.write(`${line}\n`);
}

function java() {
  return process.env.JAVA_HOME
    ? path.join(process.env.JAVA_HOME, "bin", process.platform === "win32" ? "java.exe" : "java")
    : "java";
}

function build() {
  say("Building RPEngine.jar…");
  const wrapper = path.join(ROOT, process.platform === "win32" ? "gradlew.bat" : "gradlew");
  const built = spawnSync(wrapper, ["shadowJar", "-q"], {
    cwd: ROOT, stdio: "inherit", shell: process.platform === "win32",
  });
  if (built.status !== 0) {
    throw new Error("Gradle build failed.");
  }
}

async function exists(at) {
  try {
    await fs.access(at);
    return true;
  } catch {
    return false;
  }
}

async function folia() {
  if (foliaArg) return path.resolve(foliaArg);
  if (process.env.RPENGINE_TEST_FOLIA) return path.resolve(process.env.RPENGINE_TEST_FOLIA);
  await fs.mkdir(CACHE, { recursive: true });
  const latest = await fetch(
    `https://fill.papermc.io/v3/projects/folia/versions/${MINECRAFT}/builds/latest`,
    { headers: { "User-Agent": "rp-engine-folia-session/1.0" } },
  ).then((r) => r.json());
  const download = latest?.downloads?.["server:default"];
  if (!download) {
    throw new Error(`No Folia build for ${MINECRAFT}. Pass --folia <path> instead.`);
  }
  const at = path.join(CACHE, download.name);
  if (await exists(at)) return at;
  say(`Downloading ${download.name}…`);
  const jar = await fetch(download.url, { headers: { "User-Agent": "rp-engine-folia-session/1.0" } });
  await fs.writeFile(at, Buffer.from(await jar.arrayBuffer()));
  return at;
}

async function version() {
  const gradle = await fs.readFile(path.join(ROOT, "build.gradle"), "utf8");
  return gradle.match(/^version = '([^']+)'/m)[1];
}

async function writePack(name, files) {
  for (const [file, body] of Object.entries(files)) {
    const at = path.join(WORK, "plugins", "RPEngine", "content", name, file);
    await fs.mkdir(path.dirname(at), { recursive: true });
    await fs.writeFile(at, body);
  }
}

async function prepare(jar) {
  await fs.rm(WORK, { recursive: true, force: true });
  await fs.mkdir(path.join(WORK, "plugins"), { recursive: true });
  await fs.copyFile(jar, path.join(WORK, "folia.jar"));
  await fs.copyFile(
    jarArg ? path.resolve(jarArg) : path.join(ROOT, "build", "libs", `rp-engine-${await version()}.jar`),
    path.join(WORK, "plugins", "RPEngine.jar"),
  );
  await fs.writeFile(path.join(WORK, "eula.txt"), "eula=true\n");
  await fs.writeFile(path.join(WORK, "server.properties"), [
    `server-port=${PORT}`,
    "online-mode=false",
    "max-players=4",
    "view-distance=4",
    "simulation-distance=4",
    "spawn-protection=0",
    "difficulty=peaceful",
    "level-type=minecraft\\:flat",
    "allow-nether=false",
    "generate-structures=false",
    "",
  ].join("\n"));
  await writePack("testpack", PACK);
  await writePack("foliapack", FOLIA_PACK);
  if (SESSION === "dialogs") await probe();
}

/** Boots the server, runs the session against it, stops it, and hands back the log. */
function play() {
  return new Promise((resolve, reject) => {
    const logPath = path.join(WORK, "server.log");
    const log = createWriteStream(logPath);
    const server = spawn(java(), ["-Xms1G", "-Xmx3G", "-jar", "folia.jar", "nogui"], { cwd: WORK });
    let session = null;
    let checks = { passed: 0, failed: 0 };
    let started = false;
    const patience = setTimeout(() => {
      server.kill();
      if (session) session.kill();
      reject(new Error(`No result after 8 minutes; see ${logPath}`));
    }, 8 * 60_000);

    const watch = (chunk) => {
      log.write(chunk);
      if (session) session.stdin.write(chunk);
      if (!started && /Done \(/.test(chunk.toString())) {
        started = true;
        say(`${KIND} is up. Players join…`);
        session = spawn(process.execPath, [path.join(HERE, `${SESSION}.cjs`), String(PORT)], { cwd: HERE });
        readline.createInterface({ input: session.stdout }).on("line", (line) => {
          const console_ = line.match(/^CONSOLE (.*)$/);
          if (console_) {
            server.stdin.write(`${console_[1]}\n`);
            return;
          }
          const check = line.match(/^CHECK (PASS|FAIL) (.*)$/);
          if (check) {
            checks[check[1] === "PASS" ? "passed" : "failed"]++;
            say(`   ${check[1] === "PASS" ? "pass" : "FAIL"}  ${check[2]}`);
            return;
          }
          if (process.env.VERBOSE) say(`   ${line}`);
        });
        session.stderr.on("data", (d) => process.stderr.write(d));
        session.stdin.on("error", () => {});
        session.on("close", (code) => {
          if (code !== 0) checks.failed++;
          session = null;
          server.stdin.write("stop\n");
        });
      }
    };
    server.stdout.on("data", watch);
    server.stderr.on("data", watch);
    server.on("close", async () => {
      clearTimeout(patience);
      log.end();
      resolve({ checks, log: await fs.readFile(logPath, "utf8").catch(() => "") });
    });
  });
}

async function main() {
  if (!noBuild && !jarArg) build();
  await prepare(await folia());
  const { checks, log } = await play();

  const faults = log.split(/\r?\n/).filter((line) => FAULTS.some((f) => f.test(line)));
  for (const line of faults.slice(0, 20)) {
    say(`   FAIL  log: ${line.slice(0, 220)}`);
  }
  if (!/Disabling RPEngine/.test(log)) {
    faults.push("never disabled");
    say("   FAIL  RP Engine was never disabled: the server did not stop cleanly");
  }

  const failed = checks.failed + faults.length;
  if (!keep) {
    for (const name of ["world", "world_the_end", "libraries", "versions", "cache", "folia.jar"]) {
      await fs.rm(path.join(WORK, name), { recursive: true, force: true }).catch(() => {});
    }
  }
  say(`\n${failed ? "FAILED" : "OK"}: ${checks.passed} checks passed, ${checks.failed} failed, `
    + `${faults.length} faults in the log (build/${KIND}/server.log)`);
  process.exit(failed ? 1 : 0);
}

main().catch((e) => {
  say(`\n${e.message}`);
  process.exit(1);
});
