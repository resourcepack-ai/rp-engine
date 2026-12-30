// A player clicking through a dialog while a plugin holds on to it: openings,
// late clicks, controls a plugin answers and page turns it refuses. Run by
// `run.mjs --session dialogs`, which reads what this prints as it reads
// session.cjs. DialogProbe is the plugin; what it hears arrives on stdin.
const mineflayer = require("mineflayer");
const nbt = require("prismarine-nbt");

const port = Number(process.argv[2] || 25778);
const wait = (ms) => new Promise((r) => setTimeout(r, ms));
const consoleCmd = (line) => console.log(`CONSOLE ${line}`);
const check = (what, ok) => console.log(`CHECK ${ok ? "PASS" : "FAIL"} ${what}`);

let serverLog = "";
process.stdin.on("data", (d) => { serverLog += d.toString(); });

const dialogs = [];

async function until(ready, ms = 3000) {
  const end = Date.now() + ms;
  while (Date.now() < end) {
    const got = ready();
    if (got) return got;
    await wait(50);
  }
  return null;
}
const nextDialog = (count, ms) => until(() => (dialogs.length > count ? dialogs[dialogs.length - 1] : null), ms);
const logged = async (re, from) => !!await until(() => re.test(serverLog.slice(from)));

/** Every command a click on the dialog runs. */
function clicks(dialog) {
  const out = [];
  const walk = (node) => {
    if (!node || typeof node !== "object") return;
    if (Array.isArray(node)) return node.forEach(walk);
    if (typeof node.command === "string") out.push(`/${node.command.replace(/^\//, "")}`);
    Object.values(node).forEach(walk);
  };
  walk(dialog);
  return out;
}

(async () => {
  const bot = mineflayer.createBot({ host: "127.0.0.1", port, username: "DialogBot", version: "1.21.8", auth: "offline" });
  bot._client.on("show_dialog", (p) => {
    const data = p.dialog && (p.dialog.data || p.dialog);
    dialogs.push(data && data.type ? nbt.simplify(data) : data);
    console.log("dialog:", JSON.stringify(dialogs[dialogs.length - 1]));
  });
  bot._client.on("add_resource_pack", (p) => {
    bot._client.write("resource_pack_receive", { uuid: p.uuid, result: 3 });
    bot._client.write("resource_pack_receive", { uuid: p.uuid, result: 0 });
  });
  bot.on("messagestr", (m) => console.log("chat:", m.slice(0, 200)));
  bot.on("error", (e) => console.log("error", e.message));
  await new Promise((resolve) => bot.once("spawn", resolve));
  await wait(3000);

  const says = (dialog) => (JSON.stringify(dialog).match(/SORT=\w* ITEM=\w*/) || [null])[0];
  const clickOn = (dialog, word) => (dialog ? clicks(dialog) : []).find((cmd) => cmd.includes(word));
  /** Clicks what [word] names on [dialog], and answers with what is drawn next, or null for nothing. */
  // A second apart: faster, and after ten of them the game kicks the player for spamming.
  let pressed = 0;
  const press = async (dialog, word, ms = 1200) => {
    await wait(Math.max(0, pressed + 1000 - Date.now()));
    pressed = Date.now();
    const k = dialogs.length;
    bot.chat(clickOn(dialog, word) || `/no-click-${word}`);
    return nextDialog(k, ms);
  };
  const open = async (id, values = "") => {
    const k = dialogs.length;
    consoleCmd(`probe open DialogBot ${id} ${values}`);
    return nextDialog(k);
  };
  const probe = async (line, re) => {
    const from = serverLog.length;
    consoleCmd(`probe ${line}`);
    return logged(re, from);
  };
  const PANEL = "foliapack:panel";
  const LIST = "foliapack:panel\\.main-sort";

  // ---- openings ------------------------------------------------------------
  const sword = await open(PANEL, "item=sword sort=name");
  check("a dialog opens with its values", says(sword) === "SORT=name ITEM=sword");
  check("its own clicks say which drawing they are from", / ~[0-9a-z]+\.1$/.test(clickOn(sword, "rp var sort price")));
  check("another plugin's command is left as it is", clickOn(sword, "buy") === "/buy sword");
  check("so is its Close", !!clicks(sword).find((cmd) => cmd === "/rp page close"));
  check("an opening is current, at its first drawing",
    await probe("keep DialogBot sword", /look sword current=true revision=1 page=foliapack:panel dropdown=- /));
  let n = dialogs.length;
  check("another thread refreshes it", await probe("refresh sword item=blade", /refresh sword true/));
  let shown = await nextDialog(n);
  check("and it is drawn with the new value", says(shown) === "SORT=name ITEM=blade");
  check("as another drawing of the same opening", await probe("look sword", /look sword current=true revision=2 .*item=blade/));
  let at = serverLog.length;
  bot.chat("/buy sword");
  check("a click on the drawing before is marked outdated", await logged(/EVENT click dialog=foliapack:panel command=buy sword outdated=true/, at));
  at = serverLog.length;
  bot.chat("/buy blade");
  check("and one on this drawing is not", await logged(/EVENT click dialog=foliapack:panel command=buy blade outdated=false current=true on=owner/, at));

  const axe = await open(PANEL, "item=axe");
  check("the same dialog opened again is another opening", await probe("look sword", /look sword current=false .*page=- /));
  n = dialogs.length;
  check("a refresh of the old one is refused", await probe("refresh sword item=late", /refresh sword false/));
  check("so is closing or replacing it", await probe("close sword", /shut sword false/) && await probe(`replace sword ${PANEL}`, /replace sword false/));
  at = serverLog.length;
  check("a click made in the old one does nothing in the new", !await press(sword, "rp var sort price"));
  check("and no plugin hears of it", dialogs.length === n && !/EVENT (control|click|setting)/.test(serverLog.slice(at)));

  // ---- controls, left to the engine -----------------------------------------
  at = serverLog.length;
  shown = await press(axe, "rp var sort price");
  check("a control is drawn at what was picked", says(shown) === "SORT=price ITEM=axe");
  check("DialogControlEvent: what was picked, and where",
    await logged(/EVENT control dialog=foliapack:panel name=sort previous=null selected=price repeated=false next=foliapack:panel outdated=false current=true on=owner/, at));
  at = serverLog.length;
  await press(shown, "rp var sort price");
  check("the same pick again is heard, as repeated", await logged(/EVENT control .*previous=price selected=price repeated=true/, at));
  check("and is no DialogSettingChangeEvent", !/EVENT setting/.test(serverLog.slice(at)));
  at = serverLog.length;
  await press(axe, "rp var sort name");
  check("a click on an earlier drawing of the same opening is marked outdated", await logged(/EVENT control .*selected=name .*outdated=true/, at));

  // ---- a dropdown's list, a page of its own ---------------------------------
  shown = dialogs[dialogs.length - 1];
  at = serverLog.length;
  let list = await press(shown, "rp page foliapack:panel.main-sort");
  check("DialogPageChangeEvent: opening a dropdown", await logged(new RegExp(`EVENT page from=foliapack:panel to=${LIST} on=owner`), at));
  check("an opening says which dropdown is open", await probe("keep DialogBot axe", new RegExp(`look axe current=true .*page=${LIST} dropdown=sort `)));
  at = serverLog.length;
  shown = await press(list, "rp var sort price foliapack:panel");
  check("picking from it is a control that turns the page", await logged(new RegExp(`EVENT control dialog=${LIST} .*selected=price .*next=foliapack:panel `), at));
  check("and a DialogSettingChangeEvent", await logged(/EVENT setting .*name=sort old=name new=price/, at));
  check("and the list is shut again", says(shown) === "SORT=price ITEM=axe" && await probe("look axe", /look axe current=true .*page=foliapack:panel dropdown=- /));
  await probe("answer refuse", /EVENT answering/);
  list = await press(shown, "rp page foliapack:panel.main-sort");
  shown = await press(list, "rp var sort name foliapack:panel");
  check("a pick a plugin refuses shuts the list on the old value", says(shown) === "SORT=price ITEM=axe");

  // ---- answered by a plugin --------------------------------------------------
  await probe("answer silent", /EVENT answering/);
  check("a handled control draws nothing", !await press(shown, "rp var sort name"));
  n = dialogs.length;
  check("and leaves the dialog open", await probe("refresh axe", /refresh axe true/));
  check("with nothing kept", says(await nextDialog(n)) === "SORT=price ITEM=axe");
  await probe("answer handle", /EVENT answering/);
  shown = await press(dialogs[dialogs.length - 1], "rp var sort name");
  check("a plugin that keeps the state itself draws it", says(shown) === "SORT=name ITEM=axe");
  list = await press(shown, "rp page foliapack:panel.main-sort");
  shown = await press(list, "rp var sort price foliapack:panel");
  check("and shuts the list it was picked from", says(shown) === "SORT=price ITEM=axe" && !!clickOn(shown, "rp page foliapack:panel.main-sort"));
  await probe("answer stay", /EVENT answering/);
  check("DialogPageChangeEvent cancelled: the page stays", !await press(shown, "rp page foliapack:panel.main-sort"));

  // ---- a Seamless dialog, which the engine closes when a click opens nothing --
  const seamless = await open("foliapack:seamless", "item=bow");
  await probe("keep DialogBot bow", /look bow current=true/);
  at = serverLog.length;
  await press(seamless, "rp page foliapack:panel", 600);
  check("a page turn refused does not close a Seamless dialog", await probe("look bow", /look bow current=true/) && !/EVENT close/.test(serverLog.slice(at)));
  await probe("answer silent", /EVENT answering/);
  at = serverLog.length;
  await press(seamless, "rp var sort price", 600);
  check("nor does a control a plugin handles", await probe("look bow", /look bow current=true/) && !/EVENT close/.test(serverLog.slice(at)));
  await probe("answer none", /EVENT answering/);
  at = serverLog.length;
  bot.chat(clickOn(seamless, "buy"));
  check("any other click still does", await logged(/EVENT close dialog=foliapack:seamless reason=BUTTON current=false on=owner/, at));
  check("and its opening is over", await probe("refresh bow", /refresh bow false/));

  bot.quit();
  await wait(1000);
  process.exit(0);
})().catch((e) => {
  console.log(`CHECK FAIL the session threw: ${e.message}`);
  process.exit(1);
});

setTimeout(() => {
  console.log("CHECK FAIL the session timed out");
  process.exit(2);
}, 180_000);
