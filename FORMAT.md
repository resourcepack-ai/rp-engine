# The content folder

This is the format a server owner writes by hand. It is the **primary** way
content gets into RP Engine, not a fallback: everything the engine can do has
to be expressible here, because a Studio push compiles down to the same
registry entries and gets no capability this format lacks.

It is specified here before the loader is written, and the loader is tested
against this document rather than the other way round.

## Layout

```
plugins/RPEngine/content/
  mypack/                    <- the folder name IS the namespace
    pack.yml                 <- required
    items/       *.yml
    sounds/      *.yml
    fonts/       *.yml
    screens/     *.yml
    huds/        *.yml
    recipes/     *.yml
    entities/    *.yml
    skills/      *.yml       mob skills, MythicMobs' metaskill shape - see Skills below
    liquids/     *.yml
    vehicles/    *.yml
    emotes/      *.json      also *.yml - see Emotes below
    armor3d/     *.yml       3D armour sets - see 3D armour below
    cosmetics/   *.yml       hats, backpacks, wings - see Cosmetics below
    objects/     *.yml       3D shader objects and their sequences - see below
    text-effects/ *.yml      Text Effects, a preset or GLSL each - see below
    vfx/         *.yml       VFX, a preset or a recipe each; also *.json - see below
    assets/                  -> assets/mypack/ in the built pack
      textures/  **.png
      models/    **.json     Blockbench exports (see below)
      sounds/    **.ogg
      fonts/     **.png
    overrides/               -> assets/minecraft/ in the built pack
      textures/block/stone.png
    pack.png                 optional, offered to the bundle
```

**A category folder exists only if something reads it.** There is no
`models/` — a placed model is a `place:` block on the item, below. Any other
folder is warned about by name, which is what catches `item/` and `Sounds/`.

**The folder name is the namespace**, and it has to satisfy
`ContentId.isValidNamespace`: lowercase `a-z`, digits, and `_ . -`. A folder
named `MyPack` is refused rather than lowercased, because `MyPack` and
`mypack` would be one ID to us and two to the client.

**Definitions and assets never mix.** Every raw file lives under `assets/`,
every YAML definition lives in a category folder. That is why `models/` can be
a folder of YAML while `.bbmodel` files sit in `assets/geometry/` without the
two ever fighting over a name.

**File names under `assets/` should be lowercase.** Minecraft refuses a capital
letter anywhere in a resource path and skips the file, so `Aal.png` would draw
as the missing texture. The built pack lowercases such a file and every name
for it in the pack (an item's `texture: item/Aal` included) and the console
lists them, but renaming them is what quiets the warning. Two files that
differ only in case cannot both be kept and are reported.

**`assets/` is namespaced and `overrides/` is not.** Everything under
`assets/` lands under `assets/<your namespace>/` in the built pack, where it
cannot collide with anybody. Everything under `overrides/` replaces a vanilla
file, landing under `assets/minecraft/`, and is therefore the **only** way two
packs in one bundle can fight. Writing `assets/minecraft/` yourself does not
work and is not meant to: the folder is named for what it does so the risk is
visible while you are writing it, rather than on the day somebody installs your
pack next to another one.

If two packs in a bundle override the same file, the later namespace
alphabetically wins and both are named in a warning. Arbitrary, but the same on
every machine, which is the property that matters.

**Models live in `assets/models/`.** An item names one with `model: <name>`,
and either form works:

- `assets/models/<name>.bbmodel` — the Blockbench **project**, saved straight
  out of the editor. Preferred, and the one to use: its textures are inside it,
  so a model is one file you can hand to somebody.
- `assets/models/<name>.json` — a Java model **exported** from Blockbench
  (File > Export > Java Block/Item model), with its PNGs shipped beside it.

With no `model:` an item is a flat sprite, which is what a vanilla item is.
It is held the way its material is: a sword, axe, pickaxe, shovel, hoe or
stick at an angle, anything else flat. **`held:` says otherwise**:

| `held:` | Held like | Parent model |
|---|---|---|
| `item` | paper: flat, upright | `minecraft:item/generated` |
| `tool` | a sword: at an angle, the picture's bottom left in the hand | `minecraft:item/handheld` |
| `rod` | a fishing rod: the same angle turned the other way | `minecraft:item/handheld_rod` |

```yaml
flag:
  material: PAPER
  texture: item/flag
  held: rod
```

Given `held:`, the picture is drawn exactly as it is. Without it, a tool whose
picture is drawn the mirror way round (handle bottom right) is turned for the
hand automatically.

What a `.bbmodel` loses on the way in, because the format cannot express it:
meshes (convert them to cubes first), and rotations beyond one axis at one of
-45, -22.5, 0, 22.5, 45 degrees. Animations are carried through untouched;
nothing plays them yet.

Bare texture paths inside it (`item/sword`) are rewritten into your namespace;
one that already carries a namespace (`minecraft:item/stick`) is left exactly
as written, because somebody who typed that meant it.

A model **an item actually uses** does not ship: it is read, rewritten, and
written out as `assets/<namespace>/models/item/<id>.json`, and the original
goes rather than having every player download both. A model **nothing
references** stays exactly where you put it — that is how a shared parent
model works, and dropping those would break every model that inherits one.

**A model can also be a resource location or written out.** `model:
minecraft:item/custom/lamp` names the model the built pack will have at
`assets/minecraft/models/item/custom/lamp.json`: it is read from a
`resourcepack/` folder in the pack (see [A CraftEngine pack](#a-craftengine-pack)),
from `overrides/models/` for `minecraft`, or from `assets/models/` for the pack's
own namespace. A bare texture path inside a file read this way means
`minecraft:`, as it does in any resource pack, and the file itself stays where it
is because something else may name it. A `texture:` can be a resource location
in the same way (`texture: minecraft:item/custom/ruby`).

A small model can be written into the item itself, which is how a generated one
is said without a file:

```yaml
pick:
  material: IRON_PICKAXE
  model:
    parent: minecraft:item/handheld
    textures: { layer0: mypack:item/pick }
```

It is written out exactly as given, as the item's model.

**`first-person:` is a second model for the holder's own view**, written the
same three ways as `model:`. The game draws it while the item is held in first
person and the item's own model everywhere else: other players, the inventory,
the ground. It is what an aimed gun needs, because down the sights the parts
behind the optic are between the eye and everything else:

```yaml
rifle_aimed:
  material: PAPER
  model: {parent: mypack:rifle, textures: {skin: mypack:item/rifle}}
  first-person: {parent: mypack:rifle_sights, textures: {skin: mypack:item/rifle}}
```

Minecraft 1.21.4 and newer; on an older server the item's own model is drawn in
first person too, with a warning.

**`gui:` is how the item looks in an inventory**, in place of its own model:
the hotbar, a chest, a creative tab. A model built to be seen in the world (a
vehicle, a chair, a big prop) shrunk into a slot reads as a smudge, and an icon
drawn for sixteen pixels does not. Written the three ways `model:` is, or as
`{texture: ...}` for a flat icon, where a bare file name means `textures/item/`:

```yaml
red_kart:
  material: PAPER
  model: red_kart
  gui: {texture: red_kart_icon}     # textures/item/red_kart_icon.png
```

Held, worn, dropped or placed, the item is still its own model. Minecraft
1.21.4 and newer, like `first-person:`; on an older server the model is drawn
in inventories too, with a warning.

On an item with `armor3d:` it works the same way: the slot shows the icon, and
everywhere else (worn, held, dropped) the item is the 3D piece.

**`pull:` is the look of each stage of being drawn**, the way a vanilla bow has
three; `charged:` and `charged-firework:` are a crossbow's loaded looks:

```yaml
longbow:
  material: BOW
  model: longbow
  pull: [longbow_pull_0, longbow_pull_1, longbow_pull_2]

repeater:
  material: CROSSBOW
  model: repeater
  pull:
    - { at: 0,    model: repeater_pull_0 }
    - { at: 0.58, model: repeater_pull_1 }
    - { at: 1,    texture: item/repeater_pull_2 }
  charged: repeater_arrow
  charged-firework: repeater_rocket   # optional; charged: is shown for a rocket too
```

A bare entry is the same kind of thing as the item's own look: a model (written
any of the three ways `model:` is) on an item with a `model:`, and a texture on
a flat one, where a bare file name means `textures/item/`. Written out, an entry
is `model:` or `texture:`, exactly one. **The first stage is shown from the
moment drawing starts** whatever its `at:` says; entries are put in `at:` order
whatever order they are written in. `at:` is seconds held for anything but a
crossbow (a bow is fully drawn at one, so it reads as a fraction) and the
fraction of the charge time for a crossbow, Quick Charge included. Left out, a
three-stage bow or crossbow gets vanilla's own (0, 0.65, 0.9 and 0, 0.58, 1)
and anything else an even spread.

The client draws all of it: the item definition asks whether the item is in use
and for how long, exactly as vanilla's bow does, and `first-person:` still
applies when nothing is being drawn. Below 1.21.4 the stages are `pulling`,
`pull`, `charged` and `firework` predicates after the item's number in the
base material's model, which only a bow and a crossbow have, so `pull:` on
anything else is dropped with a warning there. `charged:` on anything but a
`CROSSBOW` is dropped with a warning on every version: nothing else is loaded.
A stage whose model is missing is an error and is left out; the others still
draw.

An item can also wear another item's model with `copy-model: mypack:other`.
Nothing is generated for it; it points at what is already there, which is how
a pack ships five items that look the same without five copies of one file.

**`pack.png` is offered, not claimed.** A bundle has one icon and takes it from
the first namespace alphabetically that ships one. The rest get a warning
saying theirs is unused.

**The category folder decides the kind.** `items/` yields `ITEM`, `blocks/`
yields `BLOCK`, and so on. A folder that is not one of them is ignored with a
warning rather than an error, so a `README/` or a `.git/` in somebody's pack
does not stop it loading.

There is deliberately **no `furniture/` folder**: putting a model down is
something an item does, not a kind of content. See below.

**Colours in text.** Every piece of text you write (an item's `name:` and
`lore:`, a `message`, a mob's or a vehicle's name, a screen's `title:`, a
scoreboard line, the pack prompt) takes `&` codes (`&c`, `&l`), `&#rrggbb`,
`&x&r&r&g&g&b&b`, and MiniMessage's colour and style tags: `<red>`,
`<#fa4943>`, `<color:#fa4943>`, `<bold>`, `<italic>`, `<!italic>`,
`<underlined>`, `<strikethrough>`, `<obfuscated>`, `<gradient:#9055FF:#13E2DA>`,
`<rainbow>`, `<transition:>`, `<pride>`, `<reset>` and their closing tags,
mixed freely. Neither is required: write `&` codes and nothing else if that is
what you know.

**The rest of MiniMessage** (0.3.19+), the tags that do more than colour:
`<hover:show_text:'...'>`, `<click:run_command:'/spawn'>`, `<insert:>`,
`<newline>`, `<lang:item.minecraft.stick>` (the game's word, in each player's
language), `<key:key.jump>` (whatever they have it on), `<font:>`,
`<shadow:#000000:1>`, `<sprite:>` and `<head:>`.

| Where | What it takes |
|---|---|
| `message`, `broadcast`, `actionbar`; a skill's `message`, `actionmessage`, `speak` | All of it, on Spigot and Paper |
| A dialog's `title`, `body`, button `label` and `tooltip` | All of it. Here `&` codes are only read in text that also has a tag |
| An item's `name` and `lore`, a skill's `title`, a container's `title:` | All of it on Paper. On Spigot the words and colours |
| Mob and vehicle names, scoreboards, boss bars, the pack prompt, `messages.yml` | Colours and styles |

A `<newline>` in `lore:` starts another line. A tag the server's Minecraft is
too old for is shown as its words. What a placeholder puts in is never read as
one of these tags, so a player cannot name themselves a link. A gradient
treats a placeholder (`{player}`, `%papi%`) or an icon (`:pack:name:`) as one
letter. An item name that starts with `&r` or `<!italic>` is not drawn in
italics.

## Items made of parts

```yaml
# items/tools.yml
pickaxe:
  material: IRON_PICKAXE
  parts:                      # slot: [the items that can fill it]
    handle: [oak_handle, birch_handle]
    head: [iron_head, gold_head]
```

Each option is an item of its own (a bare name is in this pack). A stack is
drawn as the models of the parts it holds, one layer per slot in the order
written, by a `minecraft:composite` item definition whose slot `i` is a
`select` on the stack's `custom_model_data` string at index `i`. Which parts a
stack holds is also kept in its persistent data, so it survives on every era.
A slot nothing has been set in draws its first option. The item writes no
model of its own on 1.21.4+; below 1.21.4 it draws as its own texture or
model, with a warning. Up to 16 slots. A crafting recipe fills the slots from
its ingredients (see Recipes, `a | b`), and plugins use `Items.withParts`.

## Making an item do something

```yaml
wand:
  material: STICK
  actions:
    right_click:
      - cooldown: 5
      - message: "&bWhoosh."
      - sound: mypack:chime
      - effect: SPEED 10 2
      - console: "effect give {player} minecraft:levitation 3"
```

A trigger holds a **list of steps**, run in order. Each step is one key, so it
needs its own `-`; two keys in one entry is a missing dash, and that is a load
error rather than a step that quietly never runs.

Triggers: `right_click`, `left_click`, `attack`, `drop`, `consume`,
`block_break`, `shoot`, `break` (durability ran out), `pickup`, and three about
the thing standing in the world rather than the stack in a hand: `place` (put
down), `interact` (right-clicked where it stands) and `remove` (punched out or
mined by a player). Those three fire for an item with a [`place:`](#placing-a-model)
block and for a [custom block](#custom-blocks), whose definition takes the same
`actions:`; on any other item they are a load warning, because they never can.
On `interact`, `cancel` stops the click's own effect (the seat, or a block
placed against it); `place` and `remove` run once it is down or gone and cannot
be cancelled; and `take` does nothing in any of them, because the click is on
the piece, not on whatever the player holds.

`break` fires after the item is already gone and cannot be cancelled — that is
vanilla's shape, not ours. It is still worth having for the sound and the
message.

There is deliberately no `wear`/`unwear`: Spigot has no equip event, and the
alternatives are a Paper dependency or polling everybody's armour every tick.
Neither is worth it for a trigger.

| Step | What it does |
|---|---|
| `message` | A line of chat to whoever used it. `&` codes or MiniMessage tags. |
| `broadcast` | The same, to everybody. |
| `actionbar` | A line above their hotbar. |
| `console` | Runs a command as the console — how an action reaches something the user may not do themselves. |
| `run` | Runs a command as the user, with the user's own permissions. |
| `sound` | `mypack:chime`, or a vanilla key like `minecraft:block.anvil.land`. Optional volume and pitch. |
| `effect` | `SPEED 10 2` — type, seconds, level. Level is 1-based, as it reads. |
| `particle` | `flame 12 0.3` — type, count, spread. At the block or piece the action is about, or at the user for a held item. A type that needs a colour or a block draws nothing. |
| `give` | `mypack:ruby 3`. What will not fit drops on the floor. |
| `take` | Takes this many off the stack. |
| `cancel` | Cancels the vanilla use, so a wand built on a bucket does not fill with water. |
| `cooldown` | Seconds. **Stops the run** if it has not been that long — so put a `message` before it and the refusal says something. |
| `dialog` | `mypack:menu`, then any `name=value` the dialog's placeholders want. Opens a dialog for the user. When it is a Studio dialog whose item slots show "the backpack it opened from", **the item becomes a backpack**: its contents are kept on it, the way a shulker box's are. |
| `permission` | Stops the run unless they have it. |

Text can carry `{player}`, `{uuid}`, `{world}`, `{x}`, `{y}`, `{z}`, and any
PlaceholderAPI placeholder if that plugin is installed.

**A step that cannot run is skipped and the rest still run.** A misspelled
potion costs that line, not the command after it.

**This is not scripting and is not going to become it.** There is no branching,
no state and no expression here, because the moment there is an `if` it is a
language and a bad one. Anything past these verbs is a plugin's job, and
`ItemUseEvent` — ID, stack, action, block — is what it listens to. The one
carve-out is a mob's [skills](#skills): a boss without timed attacks, phases
and conditions is not a boss, MythicMobs' skill lines are what thousands of
servers already have written down, and so mobs get that language, bounded (no
variables, no loops, no maths) and checked at load. Items do not. Cancel that
event and the vanilla use is cancelled too, and the item's own actions do not
run either: the event is the stronger statement of the two.

## The numbers on an item

An item here is a vanilla item wearing a different model, which is what makes
the whole ID scheme work — and it left a custom sword hitting exactly as hard
as the stick underneath it. These are the vanilla components that fix that:

```yaml
sword:
  material: IRON_SWORD
  model: sword
  durability: 500                     # replaces the material's own
  enchantments: { sharpness: 3, unbreaking: 2 }
  attributes:
    - attack_damage: 9
    - attack_speed: -2.4
    - max_health: { amount: 4, operation: add, slot: hand }
  food: { nutrition: 6, saturation: 7.2, always: false }
  flags: [HIDE_ENCHANTS, HIDE_ATTRIBUTES]   # lines of the tooltip to hide
```

- `flags` are Bukkit's item flag names, in either case. `HIDE_POTION_EFFECTS`
  and `HIDE_ADDITIONAL_TOOLTIP` (its name from 1.20.5) are each read as the
  other, and a flag the server does not have is a console line, not an error.
- Names are **vanilla's, unprefixed** — `sharpness`, `attack_damage` — because
  that is what is written on the wiki you are reading them off.
- An attribute is `name: amount` for the usual case, or a block with an
  `operation` (`add`, `multiply_base`, `multiply`) and a `slot` (`hand`,
  `head`, `chest`, `legs`, `feet`, `any`).
- **Every one of these is a real item component.** The game applies them, other
  plugins read them, and an item that leaves your server in somebody's
  inventory keeps them. Nothing here needs the plugin present to work.
- A name that resolves to nothing is one line in the console the first time the
  item is given, not a load error — the registries need a running server, and
  the definition parser deliberately does not have one.

## A designed tooltip

A Tooltip made in ResourcePack AI Studio is a picture shown in place of an
item's hover box. `tooltip:` puts one on an item:

```yaml
legend_blade:
  material: DIAMOND_SWORD
  name: "&6Legend Blade"     # shown only where the tooltip cannot be
  tooltip: legendary         # or studio:legendary
```

The id is the Tooltip's id in Studio, in the `studio-engine` namespace that pushed
content lands in (a bare id means that namespace; any other is a load warning
and the key is ignored). The Studio pack it comes from has to be one the server
holds: pushed to it, published to it, or exported and dropped into the content
folder. Its manifest says, for each Tooltip, the components that show it, and
every stack of the item the engine makes carries them:

- `item_name` empty, so nothing is written over the picture or above the hotbar;
- `lore`: one line of the picture's characters in the Tooltip's font (white,
  or the colour the pack's text shader animates; not italic, no shadow), then
  enough empty lines to make the box as tall as the picture;
- `tooltip_style` naming the empty box the pack ships;
- `tooltip_display` hiding the lines the game would add (attributes,
  enchantments and so on);
- `enchantment_glint_override: true` when the Tooltip shimmers.

**The tooltip replaces the item's own `name:` and `lore:`**, which are not put
on the stack while it wears one, and its `flags:` hiding lines make no
difference. They stay worth writing: an item shows its own name and lore when
the server is older than Minecraft 1.21.5 (one console line per item says so),
when no Studio pack the server holds has that Tooltip (one console line naming
the item and the id, said again after a reload or whenever the Studio packs
change), or when the server's item parser refuses the components.

Bukkit has no API for most of these, so the stack goes through the server's own
item parser: the item's components as the server writes them, less the ones the
tooltip sets, and the tooltip's after them, the way `/give` reads its argument.
The same on Spigot and Paper.

A stack keeps what it was made with. Its picture is in the pack, so a redrawn
Tooltip shows on stacks already in inventories; a change of height, of moving
or not, or of shimmer needs a fresh stack. Recipe results are made when the
content folder loads, so one wears a Tooltip from a pack that arrives later
(a published pack, fetched after start) from the next `/rp reload`.

### Values that change: placeholders

A Tooltip's words can hold placeholders, written in Studio as a name between
braces: `Damage: {damage}`, `Level {level} Sword`, `{charges}/5`. Those words
are not part of the picture. The game draws them over it as text, in the
Tooltip's font, size and colors, and **each stack says its own**, so an item a
player upgrades shows its new numbers.

```yaml
legend_blade:
  material: DIAMOND_SWORD
  tooltip: legendary
  tooltip-values:            # what a fresh stack of this item says
    damage: "10"
    level: "1"
    owner: nobody
```

A placeholder shows the first of these that exists:

1. the value set on that stack, by `/rp tooltip` or a plugin
   (`Items.withTooltipValues`, see API.md);
2. the item's `tooltip-values:`;
3. the value typed beside the placeholder in Studio's Tooltip editor;
4. the placeholder as written, `{damage}`.

`/rp tooltip <name> <value...>` sets one on the item you hold, `/rp tooltip
<name>` alone takes it off again, and `/rp tooltip` lists what the held item
says. `/rp tooltip for <player> <name> [value...]` does the same for the item
somebody else holds, and is the form the console, a command block or another
plugin's command runs: `rp tooltip for Steve damage 14`. Permissions
`rpengine.tooltip` and `rpengine.tooltip.others`, both op by default.

A choice picks words by value: `{tier?epic:Epic|rare:Rare|Common}` writes Epic
when `tier` is `epic`, Rare when it is `rare`, and the last entry otherwise.

- A name is letters, digits and underscores. A value is plain text: formatting
  codes in it are dropped (the color is the Tooltip's), a character Minecraft's
  default font lacks is drawn as `?`, and a value too long for its line is cut
  short with an ellipsis so it never runs out of the picture.
- The values belong to the **item**, not to whoever looks at it, so a
  PlaceholderAPI placeholder is not filled in here.
- The line a placeholder sits on is laid out in Studio around the value typed
  there, so type one of a typical length. Words do not re-wrap in game.
- Bars and gems are part of the picture and do not follow a value.
- Stacks keep their values when the server restarts and when the Tooltip is
  redrawn. A stack is rewritten when a value is set, not when the pack
  changes: after adding a placeholder to a Tooltip, set a value or give a
  fresh one.

Needs RP Engine 0.3.11 or newer, and a pack synced, published or exported
after Studio gained placeholders.

## A tooltip style

`tooltip-style:` keeps the item's own name and lore and draws them in a box of
the pack's own, the `tooltip_style` component:

```yaml
ruby_blade:
  material: DIAMOND_SWORD
  name: "&cRuby Blade"
  tooltip-style: ruby        # or mypack:ruby
```

The box is two pictures, `assets/textures/tooltip/ruby_background.png` and
`ruby_frame.png`, shaped like the game's own (`textures/gui/sprites/tooltip/`,
100x100). The build copies them to `assets/<namespace>/textures/gui/sprites/tooltip/`,
where the game reads them (a pack may ship them there itself), and gives a
picture with no `gui` section in its `.mcmeta` the game's nine-slice: a border
of 9 for the background and 10 for the frame, stretched in the middle, sized to
the picture (one frame of it, when it is animated). A style with a picture
missing is one warning at build naming the file.

A bare name is in the item's namespace. ItemsAdder's `tooltip_style` is read
too, and so is its spelling of the value, `mypack:tooltip/ruby` (the folder),
which names the same box. A Studio `tooltip:` wins over a style: it is a box of
its own. Needs Minecraft 1.21.2 (`Feature.TOOLTIP_STYLES`); older, one console
line per item and the game's own box.

## WorldGuard

Two region flags, if WorldGuard is installed:

```
/rg flag spawn rpengine-place deny
/rg flag arena rpengine-use deny
```

`rpengine-place` covers putting a model down and breaking one; `rpengine-use`
covers using a custom item. Both allow by default, and anything that goes wrong
allows too — a server should never be locked out of its own content by a hook.

## Claims and other protection plugins

A placed model is not a block, so claim plugins (GriefPrevention, Towny, Lands,
Residence, PlotSquared) do not stop somebody placing or breaking one in a claim
that is not theirs. `models.protection-check: true` in `config.yml` fixes that:
before a player puts a model down or breaks one, the engine asks with a block
place or break event at the model's block, and if a protection plugin says no,
the model is not placed or broken. Nothing is placed or broken by the question
itself. It is read at startup.

It is **off by default**, because every plugin hears that event, not only the
claim plugins:

- A logging plugin such as CoreProtect records it as a real block placed or
  broken, and a rollback of that player then acts on it.
- A plugin that rewards placing or breaking blocks (Jobs, mcMMO) may pay for it,
  so placing and picking up a model could be farmed.

WorldGuard needs none of this: its `rpengine-place` flag is asked directly.

It does not cover **opening** a storage model. Claim plugins decide who may
open a container by its block type, and a model has no block to judge, so
there is no question the engine could ask that would let a container-trusted
player in and keep a stranger out. A plugin that needs that rule can cancel
`ModelInteractEvent`.

## Icons in chat

Set `chat.icons: true` in `config.yml` and anybody with `rpengine.chat.icons`
can type `:wave:` to get the icon called `wave`. `:mypack:wave:` where two
packs use one name.

Off by default. A name that is not an icon is left exactly as typed, so
`10:30`, `:)` and a URL all survive.

An icon can list more ways to type it, and can be kept for some players:

```yaml
# fonts/icons.yml
heart:
  file: heart
  aliases: ["<3", ":love:"]       # also typed as these
  permission: mypack.icon.heart   # who may type it, by an alias or by :heart:
```

**An alias is matched as a word on its own** — a space or the end of the line on
both sides — so `<3` becomes the heart in `I <3 you` and not in `<33`, `a<3`,
`<3!` or the end of a link. It is matched exactly as written, punctuation and
all, and cannot contain a space. When two icons list the same alias, the first
by id keeps it and the load says so.

`permission` is on top of `rpengine.chat.icons`, not instead of it. Without
one, anybody who may use chat icons may use that icon. Somebody without it sees
what they typed go out as typed.

An animated icon is its **first frame** in chat — a chat line is drawn once, so
nothing ever sends it the next one. See [Animated icons](#animated-icons).

Two more flags, both of them things vanilla nearly does already:

```yaml
crown:
  material: GOLDEN_APPLE
  hat: true             # right-click to wear it, any item at all
  keep-on-death: true   # survives dying
```

`hat` is the click that saves a drag — vanilla already lets anybody wear
anything by dragging it into the helmet slot. A head that is already wearing
something is left alone rather than swapped.

**A helmet with a model of its own is worn as that model.** `material:
NETHERITE_HELMET` with a `model:` and no `armor:` is a 3D hat that keeps
netherite's armour points: on the head it draws the model, not the netherite
helmet (1.21.2 and newer; older servers draw the helmet). `hat: true` on a
helmet does the same. A helmet with only a flat `texture:` still wears as the
vanilla helmet, which is the only look it has.

There is a third, for one specific job: `liquid: mypack:acid` makes the item a
bucket of that [liquid](#liquids), which is how a pond gets built rather than
marked out afterwards.

**A custom item is kept out of vanilla's recipes.** It is a vanilla material
underneath, and the server matches its recipes on materials, so without this a
tomato carried on paper is paper: three and some leather make a book, and it
smelts, stonecuts and repairs as the material. The game's own recipes (the
`minecraft` namespace) refuse it at the crafting grid and the crafter, the furnaces and
campfire, the stonecutter, the smithing table and as an anvil's repair
material. A recipe whose result is the same custom item still works, so a
custom leather tunic can be dyed and a custom diamond sword made netherite.
Your own recipes and other plugins' are untouched. `vanilla-recipes: true` on
an item lets it in as its material; `items.vanilla-recipes: true` in
`config.yml` lets every item in.

```yaml
plain_stick:
  material: STICK
  vanilla-recipes: true
```

**There is no `gun`, `vehicle` or `music_disc` here**, and that is the same
line as the actions list: those are whole games rather than item properties,
and an engine that shipped a half-opinionated gun would be one every server
has to fight. `ItemUseEvent` is what they are built on.

An item can also carry a permission:

```yaml
wand:
  material: STICK
  permission: mypack.wand
```

Checked when the item is **used**, not when it is given or held — a permission
that stopped somebody holding an item would mean taking it out of their
inventory, which is a thing to do to somebody's stuff rather than a decision an
engine makes.

## Placing a model

An item with a model can be put down in the world. Say so on the item:

```yaml
chair:
  material: PAPER
  geometry: chair
  place:
    facing: cardinal     # cardinal | diagonal | free | fixed
    scale: 1.0
    solid: false         # shape: barriers through the whole model. true: one, in its own block
    vehicle-collision: true  # false lets vehicles drive through it
    seat: 0.5            # sit on it, this far above its base. 0 is no seat
    light: 0            # 0-15, what it gives off. A lamp wants 14.
    surface: floor      # floor | wall | ceiling | any
    drop: mypack:shard  # what breaking it gives back. Default: itself
    random:             # each one put down a little different (0.2.57)
      rotation: 180     # degrees either side of its facing. 180 is any way
      rotation-step: 90 # optional: whole quarter turns, so it stays on the grid
      scale: [0.8, 1.2] # or 0.8-1.2: a size between the two, times scale:
    # width and height are the hitbox, in blocks. Leave them out and they are
    # measured off the model, which is almost always what you want.
```

Not a category of its own, because an ID is unique across the whole registry:
`mypack:chair` cannot be an item and a placed model at once, and needing
`mypack:chair` plus `mypack:chair_placed` for one chair is the sort of tax that
makes a format feel like paperwork. It also means the item and the thing you
put down can never disagree about which model to use.

Right-clicking a block with that item places it. Punching it takes it back. It
is two entities — a display for what you see, an interaction for what you can
hit — both tagged in persistent data, so a placed model is an ordinary
chunk-saved entity and survives a restart with no file of its own.

**It renders at its real size.** 16 model units to the block, no transform
applied, so a model built to y=32 stands two blocks tall exactly as authored.
`scale:` multiplies that if you want it bigger.

**The hitbox is measured from the model** unless you state one. Whoever built
it already decided how big it is, and a hitbox smaller than what you can see
means most of a statue cannot be punched and the part that can is buried
inside it.

`solid: false` by default: a display entity has no collision at all.
`solid: shape` (0.3.13) puts an invisible barrier in every block the model's
cubes fill, measured off the model as it is turned, sized, moved by
`/rp adjust` and posed by a state, so a bench is solid along its length and a
statue up its height. A block where the art is under a quarter of a block thick
on any axis (a rug, a painting, a rail) gets none, because a barrier is a whole
cube. `solid: true` is one barrier in the anchor block, whatever shape the
piece is. Either way the barriers go only into air, never into a block a
living thing stands in, are taken away when the piece is broken, and a click
on one is a click on the piece: punching breaks it, right-clicking uses it.
A model that could not be measured is solid in its anchor only, with a warning.

`vehicle-collision: true` by default, and it is a different question with a
different answer. `solid` is about a **walking** player and is bought with
barrier blocks, which is why it is opt-in: it writes to the world. This is about a **driving** one, it
covers the whole piece rather than one block of it, and it costs the world
nothing: a vehicle asks the placed models around it where they are.

**It uses the model's own cubes**, not a box round them, so a vehicle can be
driven between the legs of a table and through an arch you modelled, and a
fence stops one along its whole length rather than only at its anchor block.
Any placement angle works, not only the four cardinals.

So a car stops at your fence whether or not anybody can walk through it, which
is what you want in every pack that has a fence. Set it to `false` for the
things a vehicle is meant to drive over rather than into — a rug, a manhole
cover, a painted road marking. Anything low enough to be a kerb is driven onto
and over anyway, so a flat piece rarely needs it; a piece a vehicle can stand on
holds it up, so you can lay a bridge out of models and drive across.

`random:` makes a field of rocks, a row of pots or a scatter of crates look
like many things rather than one model stamped out. Each placement by a player
rolls its own turn and size once, on top of `facing:` and `scale:`, and keeps
them: they are stored with the placement, so a restart does not reshuffle
anything and a seat, a state or growing sees the piece as it went down.
`rotation:` is how far either side of the way it would have faced, in degrees;
`rotation-step:` makes that a whole number of steps (`90` for something that
should stay square to the blocks, `45` for eight ways). `scale:` is a range
of multipliers, 0.1 to 10. A plugin putting a piece down through
`Models.place` gets exactly what it asked for, with nothing rolled. A model
pushed from Studio carries the same settings, set on the model's page.

`light:` works the same way and for the same reason — a display entity emits
nothing, so a real light block goes in the anchor and is taken away when the
piece is broken. **A solid piece cannot also be a lamp**: one block cannot be a
barrier and a light at once, and the barrier wins.

`surface:` refuses a placement rather than turning it sideways. A torch on a
wall, a chandelier under a ceiling, and a chair on neither.

Category folders are walked recursively, so `items/weapons/swords.yml` is
fine. The subfolder is organisation only: **it contributes nothing to the ID**.

### Animating one

If the `.bbmodel` has animations in it, the piece moves. Nothing to declare:
the keyframes are read out of the save file, and a piece with any is placed as
one display entity per moving bone instead of one still one, retimed by the
server a few times a second.

```
assets/models/windmill.bbmodel     bones and keyframes, as Blockbench saved it
```

A looping animation loops on its own. A one-shot plays when the piece is
right-clicked. That pair is derived rather than declared, because a `.bbmodel`
has no notion of a trigger and those are the two things an animation is
usually for.

Three things worth knowing:

- **The save file, not an export.** Blockbench's *File > Export > Java
  Block/Item model* writes cubes and nothing else — no bones, no keyframes.
  Save the project into `assets/models/` and it is read whole.
- **Only bones animate.** A keyframe on a cube inside an animated bone is
  played too, composed inside the bone's; a keyframe on a loose cube moves
  that cube. Anything with no keyframes anywhere stays still and rides along
  as one piece.
- **It costs entities.** One display per moving bone, plus one for the
  remainder. A ten-bone model standing in a world is eleven entities, so an
  animated model is a centrepiece rather than something to place a hundred of.

Right-clicking a piece that animates plays it rather than sitting on it.
Shift-right-click still sits, if it has a `seat`.

#### How an animation plays

Blockbench's own **loop / hold / once** comes across as authored. `hold` is the
one worth knowing: it stops on the last frame and stays there, which is what a
door, a lid and a drawbridge all are — without it they spring shut the moment
they finish opening.

The rest is a decision about your server rather than about the model, so it
lives here:

```yaml
chair:
  material: PAPER
  model: chair
  place:
    animations:
      spin:
        mode: loop      # loop | hold | once, overriding the .bbmodel
        speed: 0.5      # half the authored speed
        priority: 10    # wins when two animations claim one trigger
        blend: 0.25     # seconds to ease in and out of it
        layer: 0        # 0 plays instead of what is running; 1+ plays OVER it
        weight: 1.0     # how strongly, 0-1. Half a wave is a smaller wave
        bones: [torso]  # only these bones, and everything hanging off them
```

- **`blend`** is the difference between a model that snaps between poses and
  one that moves. A quarter of a second covers most things. **It does nothing
  on a vehicle**, whose animations the engine changes off the vehicle's state:
  those always cut, because there is no smooth path between a wheel spinning
  one way and the same wheel spinning the other.
- **`priority`** matters once a model has more than one animation on the same
  trigger. Higher wins; equal falls back to the order they are in the file.
- The same walk cycle is a stroll on one server and a sprint on another, which
  is why `speed` is here and not a second Blockbench file.

An animation nobody mentions plays exactly as authored.

**`layer` is how two animations play at once.** Layer 0 is the base — a walk
cycle, an idle — and only one plays at a time. Anything above it composes on
top, so a wave on layer 1 plays over whichever gait is running rather than
replacing it. One animation per layer, so waving twice replaces the first wave
and not the walk.

Nothing needs to know about this to use it: `/rp` and the API play an animation
by name, and an animation that names a layer goes on that layer.

`bones:` is how a layer is made to move part of a model. Naming a bone reaches
**everything hanging off it**, so `bones: [torso]` moves the arms with it —
which is what "upper body only" means in practice. `weight:` scales how far the
layer moves what it touches: rotation and position toward zero, scale toward 1,
because 1 is what no scaling is.

### What a hit on a bone is worth

```yaml
  place:
    hitboxes:
      head: 2.0
      wing: 0.5
```

Only bones with a `b_` or `ob_` name have hitboxes at all. This says what a hit
on each is multiplied by before it reaches the mob — the pack's rule, not the
engine's. Matched against the bone's **own** name and not its lineage: a hitbox
is a place you aimed at, and counting everything inside a torso as a torso hit
would make a head worthless the moment it was inside one.

### Sitting on one

`seat:` is how far above the model's base a player's backside goes, in blocks —
about `0.5` for a dining chair. Right-click to sit, shift to get up.

A seat is not always in the middle of the piece — a bench, a car, an L-shaped
sofa — so it can be three numbers instead:

```yaml
  place:
    seat:
      x: 0.4     # to the piece's RIGHT. Negative is left
      y: 0.5     # up, the same number as the short form
      z: -0.15   # in FRONT of it. Negative is behind
```

**Side and forward, not world x and z.** They turn with the piece, so a bench
placed facing east seats people along itself rather than across it.

If every chair on your server sits people slightly wrong, that is the game
drawing a seated player rather than your number being off: put a nudge in
`models.seat-offset` in `config.yml` and `/rp reload`. Positive is higher, and
it moves every seat at once.

The seat itself is a marker armour stand the player rides, which is the only
way to sit somebody in vanilla. It is **never saved**: gone on dismount, on
quit, when the model is broken, and when the server stops. That is deliberate,
because the way this feature usually rots is a world full of invisible stands
somebody can stand on.

One player per model, and a model with a seat keeps its hitbox.

### Storing things in one

A cabinet, a wardrobe, a bin, a crate:

```yaml
cabinet:
  material: PAPER
  model: cabinet
  name: "&6Oak Cabinet"
  place:
    storage:
      type: chest        # chest | personal | enderchest | disposal | shulker
      rows: 3            # 1-6
      title: "Cabinet"   # & codes or MiniMessage. Default: the item's name, else "Storage"
      open-sound: minecraft:block.chest.open
      close-sound: minecraft:block.chest.close
```

`storage: true` is a three-row chest, and `storage: personal` is that type with
everything else left alone. Right-click to open it.

| Type | Whose contents | When it is broken |
|---|---|---|
| `chest` | The piece's. Everybody who opens it sees the same inventory, live | Spills on the ground |
| `personal` | Each player's own, shared by every piece of that kind — every wardrobe opens the same wardrobe for the same person, and nobody else ever sees in | Nothing to spill: it was never the piece's |
| `enderchest` | The player's own vanilla ender chest | Nothing |
| `disposal` | Nobody's. **What goes in is deleted when it closes** | Nothing |
| `shulker` | The piece's, like a chest | Gives back the item **with the contents inside it**. Put it down again and they are back |

**Two players in one chest see each other's moves**, because there is only
ever one inventory for it while anybody has it open. That is the guard against
the duplication bug every chest plugin has had once, and it is why opening a
storage piece is never two copies racing to be saved.

**Breaking one with somebody looking in closes their screen first**, and only
then spills what was inside — and a break another plugin cancels spills
nothing. A creative-mode break, which does not give the piece back, still spills
the contents, as breaking a chest does.

A shulker-style piece always gives back itself, so it ignores `drop:`. Empty,
it is the same item as a new one and stacks with them.

`personal` is keyed by the item's id. Rename `mypack:wardrobe` and everybody's
wardrobe is a new, empty one; the old contents are still on the player, under
the old id, if you change it back.

`rows:` can be changed after people have filled things. A cabinet made
smaller opens big enough for what is already in it, and shrinks once the
extra rows are emptied, rather than deleting them.

A piece that is a seat and a container opens on a plain click and **sits on a
sneaking one**. The pack's own `interact` actions run before either, and a
`cancel` in them stops it opening.

The contents are kept on the piece itself, in the world, so they survive a
restart, move with a copied region and go back with a rolled-back one. There is
no file of them anywhere.

### A jukebox

A gramophone, a radio, a boombox:

```yaml
gramophone:
  material: PAPER
  model: gramophone
  place:
    jukebox:
      volume: 1.0                       # 1 is a vanilla jukebox, heard ~64 blocks away
      pitch: 1.0                        # 0.5-2
      permission: mypack.jukebox.use    # leave out and anybody may
      playing-model: mypack:gramophone_on   # what it looks like while a disc is in it
```

`jukebox: true` is one with every default. Right-click it holding a music disc
to put the disc in — it leaves your hand, unless you are in creative — and the
record plays at the piece. Right-click again and the disc pops out of the top
and the music stops for everybody who could hear it. Breaking the piece does the
same: **a disc is never broken with its jukebox.**

Every vanilla disc works on every version. From Minecraft 1.21, so does any item
a datapack made playable — but Bukkit does not say which sound a datapack's song
plays, so such a disc goes in and plays nothing unless this server has a
[sound](#sounds) with **the song's own id**, in which case it plays that. The
console says so once per song.

`playing-model` is an item id whose model the piece wears while a disc is in it
(or a model id with no item of its own), and it goes back to its own model when
the disc comes out. It does nothing on an [animated](#animating-one) piece,
whose look is its moving parts; the load says so.

A click with no disc in it and none in hand is not a jukebox click, so a
gramophone that is also a seat is still sat on. Sneaking on one that is a seat
always sits.

The record is sent once, when it goes in, as vanilla's is: somebody who walks up
halfway through hears nothing until the next disc, and a restart does not resume
it. The disc is still in the piece either way.

### A furnace

An oven, a stove, a forge that works like the real thing but looks like your model:

```yaml
oven:
  material: PAPER
  model: oven
  place:
    solid: true
    furnace:
      type: furnace             # furnace | smoker | blast_furnace
      title: "Oven"             # & codes or MiniMessage. Default: the item's name
      lit-model: mypack:oven_on # what it looks like while it burns
      speed: 2                  # 2 cooks twice as fast as the recipe says
      recipes: [mypack:pizza]   # only these recipes. Leave out for all of its kind's
      screen: mypack:oven_ui    # art for its screen, a screen with container: furnace
      effects:                  # what it does while it burns. false turns it all off
        particles: { type: flame, count: 2, every: 4, spread: 0.05, offset: [0, 0.4, 0.45] }
        sound: mypack:crackle   # false for silence. Leave out for the kind's own
        glow: true              # the model is drawn fully lit
        light: 13               # real light, 0-15. Not on a solid piece
        animation: burning      # an animated piece's animation while it burns
```

`effects: false` turns everything off, and each effect can be set or turned off
on its own. Left alone, a burning furnace gives off a little smoke and makes the
kind's own crackle. `particles:` can be `false`, a particle's name, or the block
above: `every` is in ticks, and `offset` is `[right, up, forward]` in blocks from
the bottom middle of the piece, turned with it. Without an `offset` they come
from the top. `glow` is the one to use on a solid piece, which cannot also give
light: one block cannot be a barrier and a light.

`recipes:` takes recipe ids, your own (`mypack:pizza`) or the game's
(`minecraft:cooked_beef`), and each must be a recipe of the furnace's kind.

`furnace: true` is a plain furnace with every default, and `furnace: smoker` is
that type with everything else left alone. Right-click opens the game's own
furnace screen, with its fuel, flame, arrow and recipe book.

| Type | What it cooks | Speed |
|---|---|---|
| `furnace` | Everything a furnace smelts | A furnace's |
| `smoker` | Food | Twice as fast, and fuel lasts half as long |
| `blast_furnace` | Ores, armour and tools | Twice as fast, and fuel lasts half as long |

It cooks by the server's own recipes, so a datapack's, another plugin's and
your own [`smelting`, `smoking` and `blasting` recipes](#recipes) all work, and
fuel burns for as long as it does in the game. A custom item is kept out of
vanilla's recipes, as it is in a real furnace. Taking from the result slot gives
the experience, and everybody who opens one sees the same three slots.

`lit-model` is an item id whose model the piece wears while fuel is burning (or
a model id with no item of its own), and it goes back to its own model when the
fire goes out. It does nothing on an [animated](#animating-one) piece, whose
look is its moving parts; the load says so.

It cooks while its chunk is loaded and pauses while it is not, as a real furnace
does, and carries on after a restart with its slots, fuel and progress. Breaking
one spills what is in it and drops its experience.

**Hoppers work as they do on the real block.** One pointing in from above fills
the input and one pointing in from the side fills the fuel, and one directly
underneath takes the result and any empty bucket. A brewing stand takes its
reagent from above and bottles and blaze powder from the side, and gives up its
finished bottles below. A powered hopper does nothing.

A screen's art goes over the furnace's window the same way it does on a real
one, so draw it as a `container: furnace` screen (`container: brewing` for a
brewing stand, under `station: { type: brewing_stand, screen: mypack:art }`).

A piece that is also a seat opens on a plain click and sits on a sneaking one, and
`storage:` beats `furnace:` on a piece that has both; the load says so.

### A work block

A crafting table, an anvil, a workbench that looks like your model:

```yaml
workbench:
  material: PAPER
  model: workbench
  place:
    solid: true
    station: crafting_table
```

`station:` is one of `crafting_table`, `enchanting_table`, `anvil`,
`stonecutter`, `smithing_table`, `grindstone`, `loom`, `cartography_table` or
`brewing_stand`. Right-click opens that block's own screen and the game does the
rest, so recipes, costs and everything else are the game's. Whatever is left in the
screen goes back to the player when it closes, as it does with the real block.

An enchanting table counts the bookshelves around the piece. An anvil never
wears out. Each screen has the game's own title.

A `brewing_stand` keeps its bottles, reagent and fuel on the piece, like a
[furnace](#a-furnace): it brews while its chunk is loaded, carries on after a
restart, spills what is in it when broken, and hoppers work on it. It brews
the server's own potions, including your [`brewing` recipes](#recipes), and
needs Paper 1.20.5 or newer, or Minecraft 26.1 or newer.

The six between the enchanting table and the brewing stand need Paper, or Spigot
1.21 or newer; on anything older the load says so and the piece opens nothing. A container or a furnace on the same piece
takes the click, and the load says that too.

A custom block can be one too. `furnace:` and `station:` work under a block as
they do under `place:`, kept in the chunk, and `lit-into:` under `furnace:` names
another block to become while it burns, which is where a block's burning look
and light go:

```yaml
stone_oven:
  model: stone_oven
  furnace: { speed: 2, lit-into: mypack:stone_oven_lit }
stone_oven_lit:
  model: stone_oven_lit
  light: 13
```

### States: lamps, doors and screens

A click can change a piece. Each entry under `states:` is one more look a click
cycles into, after the piece as you defined it — so one entry is a switch, and
three are a television with three channels:

```yaml
lamp:
  material: PAPER
  model: lamp
  place:
    light: 0                    # dark as placed
    states:
      - model: mypack:lamp_on   # an item id whose model to wear. Leave out to keep it
        light: 15               # light in this state. Leave out for the piece's own
        sound: minecraft:block.lever.click   # played on arriving in this state

door:
  material: PAPER
  model: door
  place:
    solid: true
    base-sound: minecraft:block.wooden_door.close   # played on going back to the start
    reset-after: 5s             # shuts itself 5 seconds after the last click
    states:
      - turn: 90                # degrees added to the way it faces
        offset: [-0.4, 0, 0.4]  # blocks it moves: right, up, forward
        solid: false
        sound: minecraft:block.wooden_door.open
```

A state's `model:` can name a model you never made an item for:
`mypack:lamp_on` with only `assets/models/lamp_on.json` (or `.bbmodel`) in the
pack. The build writes whatever the client needs to draw it, on every version
the engine runs on, so you do not have to invent an item just to give the piece
a second look. If there is no item and no model by that name either, the build
says so and names it. The same goes for a jukebox's `playing-model` and each
`connects` shape.

Right-click goes to the next state, and after the last one back to the start.
**Anything a state leaves out is the piece as defined** — a state that only says
`light: 15` keeps its model, its collision and its angle.

| Key | In a state |
|---|---|
| `model` | An item whose model it wears, or a model id with no item of its own (see below) |
| `light` | 0-15. `0` is dark |
| `solid` | Whether it is solid in this state, `true` or `false`. On a `solid: shape` piece `true` is the whole shape, turned and moved as the state turns and moves it |
| `turn` | Degrees added to the way it faces. A hinged door |
| `offset` | `[right, up, forward]` in blocks, the same directions as a [seat's](#sitting-on-one) `x`, `y` and `z`, so it moves along the piece however it was put down. A sliding door |
| `sound` | Played on arriving in this state |

Beside `states:`, `reset-after:` takes it back to the start that long after the
last click — `10t` ticks, `10s` seconds, `2m` minutes, and a bare number is
ticks — and `base-sound:` is what going back sounds like, by click or by timer.

A piece **turns about its own centre and then moves**, so a door hinged at one
edge is a quarter `turn` plus an `offset` that puts that edge back where it was.
It swings over a quarter of a second rather than jumping. Its hitbox stays where
it was put, and so does what a vehicle drives into.

The state is kept on the piece, so a lamp left on is still on after a restart. A
piece that resets itself and was left open when its chunk unloaded starts its
countdown again when the chunk comes back.

Light and collision follow the same rules as the piece's own: a solid state
gives no light, because the barrier and the light would have to be the same
block; and **only a block the piece put there is ever changed**, so if somebody
has put a block of their own in the space a model stands in, the model leaves it
alone and goes without being solid or lit in that state.

On an [animated](#animating-one) piece `light`, `solid` and `sound` work, and
`model`, `turn` and `offset` do not — its parts are posed by its animation, and
the load says so. Give it a right-click animation as well and both happen on a
click: the state changes and the animation plays.

A piece with states takes a plain click; sneaking on one that is also a seat
sits. A container or a furnace takes every click before its states would, and a jukebox
takes the ones that put a disc in or take one out.

### Joining up: sofas and counters

```yaml
sofa:
  material: PAPER
  model: sofa
  place:
    connects: true      # or name any of them: { straight: ..., left: ..., right: ..., inner: ..., outer: ... }
```

Pieces of the same kind put side by side join like a sofa: `straight` with
one either side, `left` at the end with one only on its right, `right` at the
other end, `inner` and `outer` at a corner. Each is an item (or a model) to
wear, and `connects: true` names them after the piece: `sofa_straight`,
`sofa_left`, and so on. A joining piece faces one of four ways.

Corners follow the game's own rule for stairs - a piece whose back touches one
turned a quarter is an inner corner, its front an outer one - and the corner
model is turned the way the game turns its own corner stairs, so one drawn like
the game's inner and outer stair turns the right way. Putting a piece down or
taking one away re-reads the row around it.

### Growing

A piece can turn into another piece over time — a sapling into a tree, a crop
through its stages:

```yaml
rose:
  material: PAPER
  model: rose
  place:
    grow:
      into: mypack:rose_stage2   # the item whose placed piece replaces this one
      after: 10s                 # the least time it stands first. t, s, m; bare = ticks
      chance: 0.5                # the chance per check once that has passed. Default 1
      light: 9                   # the least light at its block. Leave out for any

rose_stage2:
  material: PAPER
  model: rose2
  place:
    grow:
      into: mypack:rose_stage3
      after: 2m

rose_stage3:
  material: PAPER
  model: rose3
  place: {}                      # the last stage stays
```

Each piece is checked about once a second. Once it has stood for `after`, each
check has `chance` of growing it, so `after: 10s` with `chance: 0.5` grows a
couple of seconds after the ten, on average, and not all at once across a field.
The new piece goes in the same block, facing the same way, and starts its own
clock.

`into` has to be an item with a `place:` block. If it is not, the load says so
and the piece never grows — a piece that grew into nothing would just vanish.

**Growing is not breaking and planting**: no break or place event, no `remove`
or `place` actions, and nothing given back for the piece itself. What it was
holding is different, because that was never the piece's to lose — a disc, a
container's contents — and lands on the ground.

A piece is only checked while its chunk is loaded. The time keeps counting while
nobody is there, so one that has been left long enough grows at the first check
after somebody comes back — one stage, because the next starts its own clock
then. The time is the game's tick count, not the time of day, so `/time set` and
a frozen daylight cycle do not stop anything growing.

## Armour

Any item can be worn, with its own art:

```yaml
crown:
  material: GOLDEN_HELMET
  armor: head          # head | chest | legs | feet
```

Ship one texture, and which one depends on the slot:

- `legs` → `assets/textures/entity/equipment/humanoid_leggings/<id>.png`
- everything else → `assets/textures/entity/equipment/humanoid/<id>.png`

Leggings are a different layer rather than a second one: the game draws them
from their own narrower sheet, so art drawn for the wide one puts a belt buckle
on somebody's knee.

To draw it from other art, name an equipment texture with `armor-texture`:

```yaml
crown:
  material: PAPER
  armor: head
  armor-texture: minecraft:gold   # the game's own gold armour layer
```

`namespace:name` is the PNG at
`assets/<namespace>/textures/entity/equipment/<layer>/<name>.png`, so a texture
a pack ships in another namespace, or vanilla's, can be worn.

**Art kept somewhere else** is named with `armor-art`, which takes the same
reference as `texture:` — a path under `assets/textures/`, or a resource
location — and the build serves that PNG at the equipment path for you:

```yaml
ruby_leggings:
  material: PAPER
  armor: legs
  armor-art: armour/ruby_layer_2    # assets/textures/armour/ruby_layer_2.png
```

An old-style armour layer sheet is exactly what the game wants here: `layer_1`
(body and boots) for every slot but `legs`, `layer_2` for `legs`. A PNG you put
at the equipment path yourself wins over `armor-art`. This is how ItemsAdder,
Nexo and Oraxen armour is worn without moving a file.

This is vanilla's own equipment path, which arrived in 1.21.4. It replaces the
old tricks outright — dyed leather spends a colour that can then never be used
for anything else, and armour trims are stuck in the trim palette.

**On an older server this is the one part of the format that is reduced.**
Below 1.21.2 only materials that are already armour can be worn, so `armor:` on
a stick does nothing; on 1.21.2 and 1.21.3 any item can be worn but draws with
vanilla artwork. The item itself works either way, the plugin says which
you are on at startup, and every build names the armour that will be worn with
vanilla art.

## 3D armour

Armour with real depth: pauldrons that stand off the shoulder, a cape, a crown
taller than the head. Built in Blockbench and named here:

```yaml
# armor3d/costumes.yml
santa:
  name: "Santa Suit"     # optional; the id when absent
  model: armor_santa     # assets/models/armor_santa.bbmodel; the id when absent
  displays: true         # optional, default true; see How it is drawn
  shaders: true          # optional, default true; see How it is drawn
  shader-helmet: false   # optional, default false; see below
```

That is the set `mypack:santa`, and `/rp armor wear mypack:santa` puts it on.
`/rp armor` lists every set, `/rp armor give` hands the pieces over, and each
piece goes on by hand like any armour. Plugins reach the same sets through
`engine.armor()` (see API.md).

**The model is a Blockbench project** (`.bbmodel`, saved as it is, with its
textures embedded; there is nothing to export) built on the player template,
the same file MythicArmors reads. Its frame is the player's: feet on y = 0, the
front facing +Z, the wearer's right at -X, 16 units to a block. A model drawn
the other way round, facing -Z with the left arm at -X (which is how
Blockbench's own player template and Bedrock armour templates stand), is
recognised by where its left and right limbs are and turned to face forward,
so either works. Cubes go in groups named after the bone they ride:

| Group | Piece |
|---|---|
| `head` | helmet |
| `body`, `right_arm`, `left_arm` | chestplate |
| `waist`, `right_leg`, `left_leg` | leggings |
| `right_foot`, `left_foot` | boots |

A piece with no cubes is not part of the set, so a crown alone is a set with
one piece. A group inside a bone (a `cape` inside `body`) rides that bone, and
a group with any other name is warned about by name, because a typo there
means a pauldron glued to the wrong limb or to nothing. A cube in no bone at
all is left out and counted in the warning.

**A set's own pieces give no armour points.** For armour that protects, write
each piece as an ordinary item and add `armor3d:` naming the set (an id in the
item's own namespace, or `namespace:id`). The item keeps its name, attributes,
durability and everything else, and wears the set's piece for its `armor:`
slot, which is therefore required with it. It replaces `armor-art:`.

```yaml
# items/void_armour.yml
void_helmet:
  material: NETHERITE_HELMET
  armor: head
  armor3d: void_armour
  durability: 1000
  attributes:
    - armor: 5
```

Cubes may be turned any way at all, on any axis and by any angle, and groups
may be turned too. The block model format only allows one axis and five
angles, so a cube turned past that is drawn as a piece of its own that the
engine turns. Faces with no texture are left out, and any number of textures
is fine.

**Mesh elements** (Blockbench's mesh tool) are read too, as quads and
triangles; a face with more than four corners is left out with a warning, so
triangulate those. A mesh can be any shape at all, smooth surfaces and thin
locks of fur included, and a texel whose alpha is below 0.1 is cut out, so a
quad with strands painted on it reads as hair. **Only the client's shaders can
draw a mesh**: a block model and a display entity cannot, so a set with meshes
wants `displays: false` (display viewers would see it without them), and a
mesh on the head needs `shader-helmet: true` (below). Mesh faces are not
nudged apart the way cube faces are; keep two of them out of one plane
yourself. Each bone's faces cost one armour layer per four, drawn every frame,
so a few hundred per bone is a lot.

**`shader-helmet: true`** hands the helmet to the shaders as well, instead of
the game drawing it as a head item: it can then be anything the body can (any
turn, meshes), and a client outside the shader range sees no helmet at all.

**How it is drawn.** A vanilla client cannot draw 3D armour on a body, so the
pieces are drawn in up to three ways. The helmet is the game's: any item on the
head is drawn from its model, the pack's helmet is built to land exactly on the
head, and it follows the head on every client with nothing from the server.

The rest is drawn by **the client's own core shaders** wherever a shader port
exists for its version, which today is **Minecraft 26.1 to 26.4**: the pack
carries the set encoded into armour layers, and the client turns them back into
the set's cubes on the player's own limbs. That is part of the body, so it
never lags, not even for the wearer, and it is drawn on anything that wears
armour, an armour stand included. Faces that would sit in one plane are nudged
a fraction of a pixel apart first, because the game draws armour from both
sides. The shaders live in a version overlay only those clients load, so they
cannot break the pack for anybody else.

Every other viewer is shown **display entities** the engine poses onto the
limbs, moving with the wearer's walk, swing and crouch, unless the set says
`displays: false`, in which case they see only the helmet. Turn them off when
your server only admits the versions the shaders cover, or when you would
rather show less than show it a moment behind (a display can never be quite as
quick as the body). The wearer does not see their own displays in first person;
`/rp armor self` shows them in F5.

`shaders: false` keeps the set out of the shaders altogether: the pack carries
no shader for it and every viewer is shown the displays. The shaders need
OpenGL 4.5 with subgroup support, and a client whose graphics card or driver
lacks it (older integrated graphics, a Mac) refuses the whole pack, not only
the armour. If players report "Resource reload failed" once a set is added,
this is the switch.

**Needs Minecraft 1.21.4 or newer**, where art can be named by a string. On an
older server the sets still load (and are checked, so the warnings are worth
reading), nothing is built into the pack, and `/rp armor` says why.

## Cosmetics

Things worn that are not armour: a hat, a backpack, wings. Each sits in a slot
of its own, so it goes on over whatever armour the player has, and a helmet
does not take a hat off.

```yaml
# cosmetics/shop.yml
top_hat:
  name: "Top Hat"          # optional; the id when absent
  model: top_hat           # assets/models/top_hat.bbmodel; the id when absent
red_backpack:
  name: "Red Backpack"
angel_wings:
  name: "Angel Wings"
  slot: wings              # optional; see below
```

**The model is a 3D armour model** (see 3D armour above): a Blockbench project
on the player template, cubes in groups named after the bone they ride. A hat
is cubes in `head`, a backpack cubes in `body`, a cape or wings cubes in a
group inside `body`. Every bone may be used, so a cosmetic can be a tail on
`waist` or a pair of boots' spurs.

**`slot`** is any name of up to 32 lowercase letters, digits, `_` and `-`. A
player wears one cosmetic per slot, and putting on a second in the same slot
takes the first off. With no `slot`, a model with cubes only on `head` is in
`head` and anything else is in `back`. Name your own slots freely (`wings`,
`tail`, `aura`); there is no list.

**Every cosmetic has its own permission**,
`rpengine.cosmetic.wear.<namespace>.<path>` with `/` and `:` as `.`, so
`mypack:hats/top_hat` is `rpengine.cosmetic.wear.mypack.hats.top_hat`. A rank
or a store grants it. `rpengine.cosmetic.all` grants every one.
`/rp cosmetic` lists the ones a player may wear, `/rp cosmetic wear <id>` puts
one on, `/rp cosmetic remove <slot|all>` takes them off. Staff with
`rpengine.cosmetic.others`, and the console, can dress anybody in anything,
which is how a shop plugin or a menu button hands one out. What a player wears
is kept on the player and is back on when they next join.

**It is drawn as display entities**, exactly as 3D armour is for a client
outside the shader range: posed on the limbs, following the walk, swing and
crouch, a moment behind the wearer's own movement. Cosmetics never go to the
shaders, so a set of them costs nothing in the pack beyond its models. The
wearer does not see their own in first person; `/rp cosmetic self` (the same
switch as `/rp armor self`) shows them in F5, apart from anything on the head,
which would sit round the camera.

**Needs Minecraft 1.21.4 or newer**, as 3D armour does. Bedrock players do not
see cosmetics.

## Entities

A real mob wearing a model, animated by what it is doing.

```yaml
# entities/mobs.yml
rhino:
  type: POLAR_BEAR        # required. Chosen for BEHAVIOUR: the looks are replaced
  model: zoo:rhino        # assets/models/rhino.bbmodel, or an item id
  name: "&7Rhino"
  name-visible: false     # the name only when looked at. Default: shown when named
  health: 40              # max health, 1 to 1024. Default: the mob's own
  damage: 6               # attack damage. Default: the mob's own
  speed: 1.2              # times the mob's own speed, 0.1 to 4
  knockback-resistance: 0.5   # 0 to 1
  scale: 1.0              # how big the MODEL is drawn
  height: 1.4             # how tall the HITBOX is, in blocks (1.20.5 and newer)
  turn: 180               # degrees; 0 walks with the model's North (-Z) side in front
  head-bone: head         # turns toward whatever it is fighting
  ai: true                # false stands it still for ever
  burns: false            # true lets daylight set it alight, like a zombie
  silent: false
  tags: [zoo]
  animations:
    spawn: appear
    idle: idle
    walk: walk
    run: gallop
    attack: charge
    hurt: flinch
    death: fall
  sounds:
    ambient: zoo:grunt    # every 8 to 20 seconds while somebody is near
    hurt: zoo:ouch
    death: entity.cow.death   # a vanilla sound event works too
    attack: zoo:snort
    step: zoo:thud
  drops:
    - {item: minecraft:leather, min: 1, max: 3}
    - {item: zoo:horn, chance: 0.25}
    - minecraft:bone
  xp: 5
  hurt-flash: true        # red for a moment when hurt; the default
  follow-range: 32        # blocks it notices a target from. Default: the mob's own
  fire-immune: false      # true: fire, lava and burning do nothing
  glowing: false          # the spectral-arrow outline on the model
  boss-bar: {color: RED, style: SOLID, range: 32}
```

It is genuinely a mob: its own AI and pathing, found by `@e[tag=zoo]`, seen by
every other plugin. Pick `type` for how it should *behave*: a zombie hunts, a
polar bear wanders and fights back, an iron golem guards, a pig wanders and
runs when hit, an allay drifts, a phantom swoops. Everything else here is the
part `type` does not decide.

**The model is the whole rig.** An animated model is a display per moving
part, riding the mob with the vanilla body made invisible, so the hitbox stays
where the model looks. A still model is one display. A custom entity never
despawns, except one that [spawned on its own](#spawning-on-its-own), which
despawns like the mob it replaced. Whenever a mob wearing a model is removed
without dying (despawned, peaceful, another plugin's `remove()`), its parts are
taken away within a tick or two.

**It flashes red when hurt**, as a vanilla mob does, for about a third of a
second. On 1.21.4 and newer an animated model's parts are tinted red through
their item definitions (both this engine's pack and Studio's give every rig part
the tint); a still model, and any model on an older server, shows a red glowing
outline instead. `hurt-flash: false` turns it off.

**`animations:` maps a state to one of the model's animations by name.** The
states, most important first:

| State | When | Kind |
|---|---|---|
| `death` | It dies. The model stays for the animation (at most five seconds), then goes | once |
| `spawn` | It was just spawned | once |
| `attack` | It hits something, or fires at it | once |
| `hurt` | It takes damage | once |
| `run` | It moves fast, or chases what it is fighting | loop |
| `walk` | It moves | loop |
| `idle` | It stands | loop |

A *once* animation plays to its end and the mob goes back to moving; only a
more important one cuts it short (a mob hit mid-bite keeps biting, a mob killed
mid-bite falls over). A blank loop falls through: no `run` walks, no `walk`
idles, no `idle` stands in the rest pose. A blank once-animation does not play.
A name the model has no animation for is a state that does not animate.

**`sounds:`** silences the mob's own sounds as soon as any is set, so a rhino
does not growl like a polar bear. Each is a sound of a pack (`zoo:grunt`) or a
vanilla sound event.

**`drops:` replaces the vanilla loot entirely.** No `drops:` drops nothing. An
item is a vanilla one (`minecraft:leather`) or one of a pack's (`zoo:horn`); `min`
and `max` are a count (default 1), `chance` 0 to 1 (default 1). `xp` is the
experience it leaves (default 0), a number or a range (`xp: 5to10`).

MythicMobs' drop lines work too, so a `Drops:` list copies across:

```yaml
  drops:
    - minecraft:leather 1to3 0.5       # item, amount (or a range), chance
    - exp 10to20                       # experience
    - droptable rare_loot              # a table from drop-tables/ (also table, dt)
    - command{c="give <trigger.name> diamond 1"} 1 0.1   # a console command; the killer is <trigger.name>
```

### Drop tables

```yaml
# drop-tables/loot.yml - MythicMobs' DropTables shape (the droptables/ folder works too)
RareLoot:
  TotalItems: 2            # exactly two picks, each by WEIGHT (the third number)
  Drops:
  - minecraft:diamond 1 1
  - minecraft:emerald 1to3 3
  - nothing 1 6            # a pick that gives nothing
BossChest:
  MinItems: 1              # or a count in a range, by weight
  MaxItems: 3
  Conditions: [ "night" ]           # must pass on the mob as it dies
  TriggerConditions: [ "isplayer" ] # must pass on its killer
  Drops:
  - minecraft:gold_ingot 2to5 1
  - droptable RareLoot 1 1          # tables can name tables, 8 deep
```

Without `TotalItems`, `MinItems` or `MaxItems` each line rolls its own chance,
as a mob's own `drops:` do. A table's conditions are the skill conditions below;
one that fails drops nothing from that table. A bare table name is the mob's
own pack's first, then any pack's; `otherpack:Name` names another pack's.

**`head-bone:`** names a bone that turns toward whatever the mob is targeting,
as an `h_` bone does (below). The bone has to move in at least one animation: a
bone that never moves is drawn as part of the still body and has nothing of its
own to turn.

**`height:`** sizes the hitbox through the `scale` attribute, which arrived in
1.20.5; older servers keep the mob's own box. `scale:` sizes only the model.
Either way the model stands on the ground the mob stands on: its bottom (pixel
0 in Blockbench) is at the mob's feet, whatever the mob's type and size.

**`turn:`** is which way the model faces. **At `turn: 0` the side Blockbench
calls North (-Z) is the front**, which is ModelEngine's rule, so a rig made for
ModelEngine walks forwards here unchanged. A model built facing South (+Z) needs
`turn: 180`; one facing East (+X), `turn: 90`; West (-X), `turn: 270`. Mobs made
in Studio are turned for you. The same rule holds for `/rp bind` and
MythicMobs' `rpmodel`, which have no `turn:`: draw the model facing North.

**Bedrock players** (through Geyser) see the mob as its model too, sized by
`scale:`, turned by `turn:` and playing the same animations, whether its model
comes from this folder or from a Studio push (since 0.2.53). Two differences: a dying mob tips over the way a Bedrock mob does rather than
playing `death`, and its name sits where Geyser puts a name, over the hitbox.
If two mobs wear one model with different `turn:`s, Bedrock uses the first's.

A custom mob cannot be bred, tamed, ridden, sheared, milked or traded with, and
never turns into something else (a drowned zombie, a struck pig). A name tag and
a lead work on it.

`model:` is an item id, but nobody holds a mob's model in their hand, so the
item need not be written: a model of the same pack in `assets/models/` that no
item wears gets a plain one, as a blueprint does. An entity may share its id
with that item, and several entities may wear one model; entities are outside
the id space, as recipes are. One naming neither an item nor a model spawns as
the plain mob, and the load warns.

**Its name floats over the model**, not over the hidden body: just above the
model's top (its `tag_name` bone, if it has one), wherever the model is drawn,
whatever the mob type and `scale:`. `name-visible: true` shows it always;
`false` shows it only to a player whose crosshair is on the mob, within reach
and not through a block, as vanilla does for a named mob. A name tag, `/data`
or a plugin renaming the mob changes it within half a second, and the name goes
the moment the mob dies. Unlike a vanilla name it is not drawn through walls,
so it never vanishes behind a model; `&` colours and `<fx:...>` text effects
work in it. A `tag_name` bone sets its height at rest; it does not follow the
bone's animation.

**`boss-bar:`** shows a boss bar with its name (its name tag's, else its id) and
health to every player within `range` blocks (default 32, 1 to 256). `color` is
one of PINK, BLUE, RED, GREEN, YELLOW, PURPLE (default) or WHITE; `style` is
SOLID (default), SEGMENTED_6, SEGMENTED_10, SEGMENTED_12 or SEGMENTED_20.
`boss-bar: true` is the defaults.

**`follow-range:`** is how far away it notices something to chase, 1 to 128
blocks. **`fire-immune: true`** cancels fire, lava, magma-block and burning
damage and stops it catching fire at all. **`glowing: true`** draws the model
with the glowing outline.

### More options (MythicMobs' Options)

```yaml
knight:
  extends: brute                 # everything brute says, then this (also template:)
  type: ZOMBIE
  armor: 12                      # armour points, 0 to 30
  armor-toughness: 4             # 0 to 20
  equipment:                     # worn for real: armour counts, a weapon hits harder
    head: minecraft:iron_helmet
    hand: {item: zoo:axe, drop-chance: 0.1}
  damage-modifiers: {FIRE: 0, PROJECTILE: 0.5, MELEE: 1.5}   # per damage cause
  invincible: false              # true: takes nothing but the void and /kill
  collidable: true               # false: players and mobs walk through it
  gravity: true
  despawn: never                 # never, natural (when nobody is near) or chunk
  faction: undead                # never targets another mob of its faction
  level: 1to5                    # rolled per mob; or a number
  per-level: {health: 10, damage: 1, armor: 0.5, speed: 0.02, power: 0.25}
  prevent: [leash, rename]       # name tags and leads stop working on it
  kill-messages: ["{player} met the knight"]
  mount: zoo:warhorse            # rides this (a custom mob or a vanilla type), spawned under it
  boss-bar: {color: RED, fog: true, darken-sky: true, music: true}
```

**`extends:`** (MythicMobs' `Template:`) builds a mob on another: a key the mob
writes wins, a map (`sounds:`, `animations:`, `boss-bar:`) is merged key by key,
a list is replaced, and **`skills:` is the template's lines followed by the
mob's own**. A template marked `abstract: true` needs no `type:` and is never a
mob itself. Templates can extend templates; a loop is a load warning.

**`equipment:`** is `head`, `chest`, `legs`, `feet`, `hand` and `offhand`
(MythicMobs' `- iron_helmet HEAD` list and its slot numbers work too), each a
pack's item or a vanilla one, with an optional `drop-chance` (default 0; the
roll happens on top of `drops:`). **A mob wearing a model shows none of it**,
since the model is what is seen: on 1.21.4 and newer each piece is worn but
drawn as nothing, so its armour and damage still count. Older servers cannot
hide a worn item, so there a modelled mob wears nothing (`armor:` still
works); a mob with no model wears it as any mob does.

**`damage-modifiers:`** multiplies each kind of damage, by Bukkit's cause names
(`FIRE`, `FIRE_TICK`, `LAVA`, `PROJECTILE`, `ENTITY_ATTACK`, `FALL`,
`BLOCK_EXPLOSION`...) or MythicMobs' groups `MELEE`, `EXPLOSION` and `BURNING`.
0 makes it immune to that cause: the hit is cancelled, so it does not even
flinch. The list form `- FIRE 0` works too.

**`despawn:`** is `never` for a mob that stays until killed (the default for a
command, an egg, a spawner or a plugin), `natural` for one that despawns when no
player is near (the default for one that [spawned on its own](#spawning-on-its-own)),
and `chunk` for one that is never saved: it is gone when its chunk unloads or
the server stops.

**`level:`** is rolled for each mob as it spawns, unless `/rp spawn`, a spawner
or `summon{level=3}` says which. Each level above the first adds `per-level:`'s
amounts to `health`, `damage`, `armor` and `speed` (a multiplier added to
`speed:`), and `power` to the multiplier its skills' amounts take (`power:
0.25` makes a level 3 mob's skills hit 1.5 times as hard). The level shows in
its name as `{level}` and in a skill as `<caster.level>`, and the `level{l=3to5}`
condition tests it.

**`faction:`** stops a custom mob taking another of the same faction as a
target, whatever its type would do (an iron golem of the faction leaves its
zombies alone). The `faction{f=undead}` and `samefaction` conditions read it.

**`kill-messages:`** is the death message of a player this mob kills, one line
at random, with `{player}` and `{mob}` (or `<target.name>` and `<caster.name>`).

### Shooting

```yaml
archer:
  type: SKELETON
  model: zoo:mushroom
  ranged:
    projectile: snowball  # arrow (default), snowball, small_fireball, fireball, wither_skull, trident
    damage: 3             # per hit; 0 (default) is the projectile's own
    range: 18             # blocks, 2 to 64 (default 16)
    cooldown: 2           # seconds, 0.25 to 60 (default 2)
```

`ranged: snowball` is shorthand for the projectile alone. On a `SKELETON`,
`STRAY` or `BOGGED` with AI, on 1.21.4 and newer, the mob's own brain shoots: it
holds a bow drawn with vanilla's empty `minecraft:air` item model, so it keeps
its distance, strafes and aims like a skeleton with nothing floating in its
hand, and a non-arrow projectile replaces each arrow as it is loosed. Its pace
is the skeleton's own; `cooldown` is not used. Every other type, and those
three below 1.21.4, is shot for by the engine every `cooldown` seconds while
its target is within `range` and in sight; it closes in as its type would. The
`attack` animation and sound play as each shot leaves, not when it lands. A
`fireball` or `wither_skull` explodes without breaking blocks, and nobody can
pick up a custom mob's arrows.

### Spawning on its own

```yaml
desert_ghoul:
  type: HUSK
  model: zoo:ghoul
  spawning:
    worlds: [world]              # default: every world
    biomes: [desert, "*badlands*"]   # default: every biome
    replaces: [HUSK, ZOMBIE]     # default: any natural spawn of its own kind
    chance: 0.1                  # 0 to 1 (default 0.1)
    time: night                  # day, night or any (default)
    min-light: 0                 # 0 to 15 (default 0)
    max-light: 7                 # 0 to 15 (default 15)
    min-group: 1                 # 1 to 16 (default 1)
    max-group: 2                 # 1 to 16 (default min-group)
    max-per-chunk: 2             # 1 to 64 (default 2)
```

A share (`chance`) of the matching **natural** spawns (`NATURAL` and
`CHUNK_GEN`) is replaced by this mob: the vanilla one is removed a tick after it
appears and this one stands where it stood, with up to `max-group - 1` more
beside it. Replacing rather than adding is what keeps the server's mob caps,
the difficulty (peaceful spawns nothing) and every spawn rule the game already
has; a group's extra members are the one addition, and `max-per-chunk` caps
them. Without `replaces:` it stands in for natural spawns of its own type's
kind: a monster (anything hostile) for monsters, an animal for animals, a water
creature for water creatures. A type nothing spawns naturally as (an iron golem,
an allay) needs `replaces:`. Biomes are their names (`minecraft:` optional),
with `*` matching anything: `*forest*`. Biome tags are not read and warn at
load. Light is the block's combined light where it spawns; night is game time
12300 to 23850. A naturally spawned custom mob despawns when no player is near,
as the mob it replaced would have; one spawned by a command, an egg or a plugin
never does.

`/rp spawn zoo:rhino` puts one where you stand; `/rp spawn zoo:rhino <x> <y>
<z> [world] [count] [level]` (the world may also come first) puts up to 64 at a
place, which is how the console spawns one. `/rp egg zoo:rhino [player]
[amount]` gives a spawn egg that hatches one where it is used (on a spawner
too, where it does nothing to the spawner).

### Spawners

A spawner keeps some of one mob alive round a point, MythicMobs' Spawners:

```yaml
# spawners/arena.yml
pit:
  mob: zoo:ghoul
  location: world,120.5,64,-40.5   # or {world: world, x: 120.5, y: 64, z: -40.5}
  max-mobs: 3              # alive at once, 1 to 64 (default 1)
  mobs-per-spawn: 1        # how many each time (default 1)
  cooldown: 10             # seconds between spawns (default 10)
  warmup: 0                # seconds a player must be near before the first
  radius: 4                # spread round the point (default 0)
  activation-range: 32     # only while a player is this near (0: anywhere in the world)
  leash-range: 16          # one that strays further is pulled back (0: never)
  heal-on-leash: true      # and healed
  level: 0                 # 0 rolls the mob's own level:
```

MythicMobs' key spellings (`MobName`, `MaxMobs`, `ActivationRange`,
`LeashRange`, `HealOnLeash`...) read the same. A spawner only spawns while its
chunk is loaded and a player is in range, and counts its mobs again after a
restart by the mark they carry, so it never doubles up. Its mobs never despawn.
A content pack's spawners are ids like the rest (`arena:pit`) and change with
`/rp reload`.

Spawners can also be made in game; those are kept in
`plugins/RPEngine/spawners.yml`:

```
/rp spawner create <name> <mob> [x y z [world]]   (where you stand without a place)
/rp spawner set <name> <setting> <value>          (max-mobs, cooldown, warmup, radius,
                                                   activation-range, leash-range, ...)
/rp spawner remove <name>                          (its mobs stay)
/rp spawner list
/rp spawner info <name>
```

Each verb has its own permission, `rpengine.spawner.create` and so on, all
granted by `rpengine.spawner`. A content pack's spawner is listed and described
but changed only in its file.

Mobs made in Studio arrive with a push or a published pack and are spawned as
`studio:<id>`, exactly like these.

### Bones that do something

Name a bone with one of these prefixes in Blockbench and it does more than get
drawn. **They are Model Engine's prefixes**, deliberately: a rig you already
have, or bought, works here without being re-authored.

| Bone name | What it does |
|---|---|
| `h_head` | Turns to look at whatever its mob is targeting. |
| `hi_head` | The same, and every bone under it inherits it. |
| `b_wing` | A hitbox of its own — the mob is hit on the wing you aimed at. |
| `ob_wing` | The same, turning with the bone. |
| `p_seat1` | Somewhere to sit. Right-click it. |
| `mount` | Where the driver sits. One per model. |
| `tag_name` | Where a name floats, rather than inside the model's knee. On a custom mob, the height its name stands at. |

Anything else is an ordinary bone, which is nearly all of them. A model needs
none of this.

Two honest limits:

- **`h_` and `mount` only mean something on a model worn by a mob.** A placed
  statue has nothing to look with and nobody to carry.
- **A head follows its mob's TARGET, not its gaze.** Bukkit does not expose a
  mob's head yaw — the yaw you can read is the body's — so "look where it is
  looking" is not a question the API can answer. Looking at what it is fighting
  is, and is what you actually want from a boss.
- **A sub-hitbox forwards damage** to the mob rather than having health of its
  own. Aiming matters; a wing is not separately killable.

### Skills

A mob's `skills:` are what it does besides walk and bite: timed attacks,
phases, summons, auras. **They are MythicMobs' skill lines, as written**, so a
`Skills:` block copied out of a MythicMobs mob file runs here, as long as it
sticks to the mechanics below.

```yaml
# entities/bosses.yml
golem_king:
  type: ZOMBIE
  model: bosses:golem
  name: "&6Golem King &7{hp}/{max_hp}"
  health: 300
  boss-bar: {color: YELLOW}
  stance: calm                    # the stance it starts in (optional)
  skills:                         # or Skills:, as MythicMobs spells it
  - message{m="&6<caster.name>&f: Who disturbs my rest?"} @PlayersInRadius{r=30} ~onSpawn
  - skill{s=GroundSlam} @self ~onTimer:120 ?targetwithin{d=8}
  - leap{velocity=150} @target ~onTimer:100 ?distance{d=6to20} 0.6
  - skill{s=CallTheGuard} @self ~onDamaged =50%
  - potion{type=SLOW;duration=60;level=2} @trigger ~onAttack 0.3
  - command{c="say <caster.name> has fallen to <trigger.name>"} @self ~onDeath
```

```yaml
# skills/bosses.yml - metaskills, MythicMobs' own file shape
GroundSlam:
  Cooldown: 8                     # seconds, per mob
  Conditions:                     # tested on the caster
  - stance{s=calm}
  TargetConditions:               # each target must pass
  - isplayer
  Skills:
  - animate{a=attack} @self
  - delay 10                      # ticks; the rest of the list waits
  - vfx{id=bosses:shockwave} @selflocation
  - damage{a=6} @PlayersInRadius{r=6}
  - throw{velocity=12;velocityY=6} @PlayersInRadius{r=6}
```

**A line is** `mechanic{option=value;...} @targeter{...} ~trigger ?condition{...} <health> chance`,
everything after the mechanic optional and in any order:

- `{...}` and `[...]` both hold options; `"quotes"` keep spaces and `;` in a value.
- `@targeter` is who or where it aims. **None means the trigger** (whoever hit
  it, what it hit, who clicked it), else the mob itself; inside a metaskill, the
  targets the call aimed at. The model mechanics, `setstance` and `cancelevent`
  default to the mob itself.
- `~onTrigger` is when it runs, on a mob's own lines. None is `~onCombat`.
- `?condition` must pass on the mob, `?!condition` must fail, `?~condition`
  tests the trigger instead (`?~!` the trigger, negated).
- `<50%`, `>200`, `=30%-50%`: the mob's health, as a share or in points. `<`
  and `>` run every time they match. **`=` runs once per mob**: `=50%` is "the
  first time it is at or below half", MythicMobs' phase line. It does not
  re-arm when the mob heals (the usual phase skill heals it).
- a number from 0 to 1 at the end is the chance it runs.
- `delay 20` on a line of its own pauses the list for 20 ticks.
- Every mechanic also takes `delay=` (ticks before it runs, without holding up
  the list), `repeat=` and `repeatInterval=` (`ri`), `cooldown=` (seconds, this
  line, this mob) and `power` scales its amounts when a condition raised it.
- Numbers may be a range: `amount=2to5` picks one each time.

Names are case-insensitive and MythicMobs' short names work (`@PIR`, `a=` for
`amount=`). A metaskill is named in `skill{s=GroundSlam}` (also `skill:GroundSlam`,
`metaskill`, `meta`): bare, it is the mob's own pack's first, then any pack's;
`otherpack:GroundSlam` is another pack's. **A line that cannot run is a load
warning naming its file and place** (`bosses/entities/bosses.yml:
golem_king.skills[3]: There is no mechanic explode.`) and is skipped; the rest
of the mob loads. A line with `: ` in it that YAML read as a map (a message
like `"Boss: hi"` unquoted) is put back together.

Some limits stop a mistake becoming lag: 64 lines per mob or metaskill, 64
lines run in one go without a `delay`, 200 waiting skills per mob, metaskill
calls 16 deep, and skills setting off other mobs' skills (two mobs hurting each
other from `~onDamaged`) 8 deep. Each says so once in the console. A mob's
waiting skills stop when it dies (except its `~onDeath` skills, which finish
where it fell) and on `/rp reload`. `skills.debug: true` in config.yml logs
every line as it runs and what it aimed at.

**Text** in a skill can carry `<caster.hp>`, `<caster.mhp>`, `<caster.name>`,
`<caster.uuid>`, `<caster.stance>`, `<caster.level>`, `<caster.var.phase>` (a
variable), `<caster.l.x>` (`.y`, `.z`, `.w`), the same
for `target.` and `trigger.`, `<skill.power>` and `<skill.damage>` (the hit that
set it off). `{caster_hp}` is the same thing in the engine's spelling, and
MythicMobs' escapes work (`<&sc>` for `;`). A mob's `name:` may hold `{hp}`,
`{max_hp}`, `{hp%}`, `{stance}` and `{level}`, kept current until a name tag renames it.

#### Triggers

| Trigger | When | `@trigger` is |
|---|---|---|
| `~onSpawn` | it was spawned (a command, an egg, a plugin, natural spawning, `summon`) | - |
| `~onLoad` | it was found already standing: a chunk load, a restart, a reload | - |
| `~onSpawnOrLoad` | either | - |
| `~onAttack` | it hit something (not with a skill's own damage or shots) | what it hit |
| `~onDamaged` (`~onHurt`) | it was hurt; `cancelevent` and `modifydamage` work here | who hurt it |
| `~onDeath` | it died | its killer |
| `~onTimer:<ticks>` | every so many ticks while it is loaded | - |
| `~onInteract` | a player right-clicked it | the player |
| `~onCombat` | the default: attack, damaged, spawn and death | as those |
| `~onEnterCombat` | it took a target having had none | the target |
| `~onDropCombat` | it lost its target | - |
| `~onChangeTarget` (`~onTarget`) | its target changed | the new target |
| `~onKill` | it killed anything | the victim |
| `~onPlayerKill` (`~onKillPlayer`) | it killed a player | the player |
| `~onShoot` (`~onBowShoot`) | it fired a projectile of its own (a bow, `ranged:`), not a skill's | its target |
| `~onProjectileHit` | something it shot hit, a skill's `projectile` or `missile` included | what was hit |
| `~onSignal:<name>` | another mob's `signal{s=<name>}` reached it; no name hears every signal | the sender |

#### Targeters

Every targeter takes `limit=`, `sort=` (`NEAREST`, `FURTHEST`, `RANDOM`,
`LOWEST_HEALTH`, `HIGHEST_HEALTH`), `ignore=` (entity types, comma-separated),
`conditions=[ - isplayer - !stance{s=x} ]` (each target must pass), and, for
places, `xoffset`/`yoffset`/`zoffset` (`xo`, `yo`, `zo`), `forwardoffset` (`fo`)
and `sideoffset` (`so`). Radius ones leave out the mob itself unless
`targetself=true`, and spectators always.

| Targeter | Picks |
|---|---|
| `@self` (`@caster`, `@boss`, `@mob`) | the mob |
| `@target` (`@t`) | what it is fighting |
| `@trigger` | what set the skill off |
| `@NearestPlayer{r}` (`@NP`) | the nearest player within `r` (32) |
| `@parent` (`@summoner`) | the mob that summoned it |
| `@children` (`@summons`) | what it summoned |
| `@PlayersInRadius{r}` (`@PIR`) | players within `r` (5) |
| `@EntitiesInRadius{r}` (`@EIR`) | any entity within `r` |
| `@LivingInRadius{r}` (`@LIR`) | living things within `r` |
| `@MobsInRadius{r;types}` (`@MIR`) | mobs within `r`, of `types` (custom mob ids or vanilla types) |
| `@LivingInCone{angle;range}` (`@LIC`, `@EIC`) | living things in front of it |
| `@EntitiesInRing{min;max}` (`@EIRR`), `@PlayersInRing` (`@PIRR`) | between two radii |
| `@PlayersInWorld` (`@World`), `@PlayersOnServer` (`@Server`) | every player |
| `@ThreatTable` (`@TT`) | everybody on its threat table, most threatening first; without one, its target |
| `@RandomThreatTarget` (`@RTT`), `@RandomThreatTargetLocation` (`@RTTL`) | one of them at random; where they stand |
| `@selflocation` (`@casterLocation`), `@selfeyelocation` | where it stands, its eyes |
| `@forward{f;s;y}` | `f` blocks ahead of it, `s` to the right |
| `@targetlocation` (`@TL`), `@triggerlocation` | where they stand |
| `@location{c=x,y,z}` (`@loc`) | a fixed spot in its world |
| `@origin`, `@spawnlocation` | where it is; where it was spawned |
| `@Ring{r;points}`, `@Cone{angle;range;points}`, `@Sphere{r;points}` | spots round it |
| `@RandomLocationsNearCaster{a;r;minr}` (`@RLNC`), `@RLNT` | random spots near it, near its target |
| `@PlayerLocationsInRadius{r}` (`@PLIR`) | where the players near it stand |

#### Mechanics

Amounts are multiplied by the skill's power. A mechanic that needs an entity
skips a place; one that needs a place uses an entity's.

| Mechanic | Does |
|---|---|
| `damage{a;ignorearmor}` (`d`) | hurts the target, credited to the mob |
| `basedamage{m}` | `m` times the mob's own attack damage |
| `percentdamage{p}` | a share of the target's max health |
| `heal{a;overheal}`, `healpercent{m}` | heals (overheal becomes absorption) |
| `sethealth{a}`, `setmaxhealth{a;sethealth}` | sets health, max health |
| `shield{a}` | absorption hearts |
| `modifydamage{a;action=multiply/add/set}` | changes the hit, in `~onDamaged` and `~onAttack` |
| `potion{type;duration;level;hasparticles;hasicon}` | a potion effect; old Bukkit names (`SLOW`, `INCREASE_DAMAGE`) work |
| `potionclear{type}` (`removepotion`) | removes one, or all |
| `ignite{ticks}`, `extinguish`, `freeze{ticks}`, `glow{duration}` | fire, frost, the glowing outline |
| `speed{multiplier;duration}` (`setspeed`) | movement speed times `multiplier` for a while |
| `feed{amount}` | a player's hunger |
| `leap{velocity}` | the mob jumps to land on its target (`velocity` 100 to 200, as MythicMobs) |
| `lunge{velocity;velocityY}`, `disengage{velocity;velocityY}` | the mob lunges at, or springs back from, its target |
| `throw{velocity;velocityY}` | knocks the target away (MythicMobs' scale: `velocity=15` is a big throw) |
| `pull{velocity}`, `forcepull` | drags the target to the mob; teleports it there |
| `velocity{mode=set/add/multiply/remove;x;y;z}`, `jump{velocity}` | sets the target's motion |
| `teleport{spreadh;spreadv}` (`tp`) | the mob to its target |
| `teleportto{location=x,y,z}` | the target to a spot |
| `summon{type;amount;radius}` | a custom mob (its id, or a bare name in the same pack) or a vanilla one; remembers its parent, and takes up the mob's fight |
| `suicide`, `remove` | the mob dies; removes the target (never a player) |
| `shoot{type;velocity;damage}` | arrow, snowball, egg, trident, small_fireball, fireball, wither_skull at the target |
| `shootfireball{yield;incendiary}`, `shootskull`, `arrowvolley{amount;spread}` | the same, by MythicMobs' names |
| `explosion{power;fire;breakblocks}` | an explosion; **breaks no blocks** unless `breakblocks=true` |
| `fakeexplosion`, `lightning{damage}`, `fakelightning` (`effect:lightning`) | the look, or the real thing; `lightning` with `damage` hurts the target only |
| `particles{p;a;hs;vs;speed;y;color;size;material}` (`effect:particles`) | particles; MythicMobs' and old Bukkit names (`reddust`, `largeexplode`, `mobspell`) work on every version |
| `particlering{particle;radius;points}`, `particlesphere`, `particleline` | shapes |
| `sound{s;v;p}` (`effect:sound`) | a pack's sound (`zoo:roar`) or a vanilla one, by key or old constant name |
| `vfx{id;scale;speed;loop;follow;tag}` | a VFX of a pack or Studio (1.21.4+) |
| `dropitem{item;amount}` | drops a pack's or a vanilla item |
| `message{m}`, `actionmessage{m}`, `sendtitle{title;subtitle;fadein;stay;fadeout}`, `speak{m;r}` | text to player targets (`&` colours, `<fx:...>`) |
| `command{c;astarget}` | as the console, or as the player target; **never as op** (`asop` runs it as the console) |
| `skill{s}`, `randomskill{skills=a,b,c}` | a metaskill, at this line's targets |
| `cancelevent` | cancels the hit or click that set it off |
| `setstance{stance}` | the mob's stance, read by `?stance{s=...}` |
| `settarget`, `cleartarget`, `setai{ai}` | who it fights; whether it thinks |
| `aura{auraName;duration;interval;onStart;onTick;onEnd;charges}` | skills on the target every `interval` ticks for `duration`, damage over time; one per name per target, refreshed when cast again. `onTick=[ - damage{a=1} - particles{p=flame} ]` or a metaskill's name |
| `animate{a;duration}` (`state`, `anim`) | plays one of its model's animations, or a state (`attack`) |
| `tint{color;duration}` | tints its model, the way the hurt flash does |
| `bonevisible{bone;visible}` (`partvisibility`) | hides or shows a bone of its model and everything inside it (a bone that moves in some animation; still bones are merged) |
| `swapmodel{model}` (`model`) | wears another model, an item id as `model:` is, at its own scale and turn; hitbox and health stay |
| `defaultstate{state;animation}` | plays `animation` for a state from now on (`defaultstate{state=walk;animation=limp}`); no animation puts its own back. Kept across a restart |
| `projectile{v;i;md;hR;vR;g;onStart;onTick;onHit;onEnd}` (`proj`) | a projectile at the target, see below |
| `missile{...;inertia}` | the same, turning toward its target entity as it flies |
| `totem{md;i;hR;vR;charges;onTick;onHit;onEnd}` | stands at the target place for `md` ticks, running `onHit` on whoever comes within reach |
| `chain{bounces;radius;bounceDelay;onBounce}` | `onBounce` on the target, then on the nearest living thing within `radius` it has not touched, `bounces` times |
| `signal{s}` | `~onSignal:s` on the target mobs (`@children`, `@parent`, `@MIR`) |
| `threat{amount;mode=add/set/remove/multiply/reset}` | the target's threat on this mob's table |
| `taunt{amount}` | target mobs turn on this one: top of their threat tables, and their target now |
| `clearthreat` | empties its threat table |
| `barcreate{name;display;color;style;value}`, `barset{...}`, `barremove{name}` | a boss bar of its own, shown to the player targets (no targeter: players within 32); `value` 0 to 1, a percentage, or a placeholder such as `<caster.php>`; removed when the mob goes |
| `setvariable{var;value}` (`setvar`), `variableadd{var;amount}`, `variablesubtract`, `variableunset` | the mob's variables, see below |

#### Conditions

In `Conditions:` lists a condition may carry an action: `true` (must pass, the
default), `false` (must fail), `power 2` (raises the skill's power when it
passes), `cast Other`, `castInstead Other` and `orElseCast Other`.

| Condition | Passes when |
|---|---|
| `health{h}`, `healthpercent{h}` | health in a range: `h=<50%`, `h=0.5to1` |
| `distance{d}` | the target is within `d` of the mob (`d=<6`, `d=4to16`) |
| `targetwithin{d}`, `targetnotwithin{d}` | its target is within `d` |
| `playerwithin{d}`, `playernotwithin{d}`, `playersinradius{r;amount}` | players nearby |
| `chance{c}` | at random |
| `stance{s}` | the mob's stance is one of `s` |
| `day`, `night`, `dusk`, `dawn`, `worldtime{t}`, `raining`, `thundering` | the world |
| `biome{b}`, `world{w}`, `height{h}` | where; biomes take `*` as `spawning:` does |
| `onground`, `inblock{m}`, `inwater`, `outside`, `inside` | what it stands in |
| `haspotioneffect{type}`, `burning`, `lineofsight` | its state; the mob can see it |
| `entitytype{t}`, `mobtype{t}`, `isplayer`, `ismonster`, `isliving` | what it is |
| `incombat` (`hastarget`) | it has a target |
| `skilloncooldown{s}` | that metaskill is cooling down |
| `hastag{tag}`, `haspermission{p}`, `holding{m}`, `gamemode{m}`, `sneaking`, `sprinting`, `flying`, `blocking`, `mounted` | a player's state |
| `variableequals{var;value}`, `variableinrange{var;value=1to5}`, `variableisset{var}` | a variable of the mob tested (`var=caster.x` for the caster's) |
| `level{l}`, `faction{f}`, `samefaction` | its level; its faction; whether it is of the caster's faction |
| `threat{a}` | the subject's threat on the caster's table is in range |

#### Projectiles

`projectile` fires a point the engine moves (not a Minecraft entity), so it can
carry skills: `onStart` where it leaves, `onTick` at every step, `onHit` on each
living thing within `hR` across and `vR` up of it, `onEnd` where it stops. It
flies at `v` blocks a second (5), steps every `i` ticks (1), goes `md` blocks
(40) and falls with `g`; it stops at a solid block (`sb=false` goes through)
and at its first hit (`se=false` pierces). It hits players (`hp`), and other
mobs only with `hnp=true`, apart from whatever it was fired at. It is invisible
unless `onTick` draws it (`particles{p=flame}`, MythicMobs' way) or it is given
a look: `bullettype=item;item=minecraft:fire_charge` (any pack's item, with
`bulletscale`), or `bullettype=vfx;vfx=zoo:fireball` (a looping VFX, 1.21.4+).
`missile` turns toward the entity it was fired at, more sharply the lower its
`inertia` (1.5). At most 256 fly at once, server-wide, and none outlives a
minute or a reload.

#### Threat tables

`threat-table: true` on a mob (MythicMobs' `Modules: {ThreatTable: true}` reads
the same) makes it fight whoever has hurt it most: damage dealt to it is
threat, and it turns to a new top only when that one holds more than 110% of
its current target's threat, so two players trading hits do not spin it round.
Somebody who dies, leaves, goes into creative or out of twice its follow range
drops off the table, and an empty table is a mob out of combat
(`~onDropCombat`).

#### Variables

A mob can keep variables: `variables: {phase: 1}` on the mob sets them as it
spawns, `setvariable`/`variableadd` change them, `<caster.var.phase>` (or
`{caster_var_phase}`) prints one and `variableequals`/`variableinrange` test
one. They live on the mob (`var=phase` or `var=caster.phase`), or on a target
mob with `var=target.phase`. MythicMobs' skill, global and world scopes and its
variable maths are not supported, on purpose; a variable is kept while the
server runs, not across a restart.

#### Porting from MythicMobs

Copy the `Skills:` block into the mob's file and its metaskills into
`skills/`. What changes:

- **The mob file around them is RP Engine's** (`type`, `model`, `health`...
  as above, not `Type`/`Display`/`Options`), and models are `model:`, so drop
  ModelEngine's `model{mid=...}` line. `state{mid=...;s=attack}` runs as
  `animate`.
- **The mob's options map across** as below; `Options.MovementSpeed` and the
  like are RP Engine's own keys rather than copied numbers, because ours are a
  multiple of the type's speed.

  | MythicMobs | RP Engine |
  |---|---|
  | `Type`, `Display`, `Health`, `Damage`, `Armor` | `type`, `name`, `health`, `damage`, `armor` |
  | `Template:` | `extends:` (`template:` and `Template:` read the same) |
  | `Equipment:` | `equipment:` (the list form copies across) |
  | `DamageModifiers:` | `damage-modifiers:` (the list form copies across) |
  | `Faction:` | `faction:` |
  | `Options.Despawn` | `despawn:` |
  | `Options.Invincible`, `Collidable`, `NoGravity` | `invincible:`, `collidable:`, `gravity:` |
  | `Options.PreventLeashing`, `PreventRenaming` | `prevent: [leash, rename]` |
  | `Options.MovementSpeed`, `FollowRange`, `KnockbackResistance` | `speed:` (a multiple), `follow-range:`, `knockback-resistance:` |
  | `Level`, `LevelModifiers` | `level:`, `per-level:` (`LevelModifiers` reads the same) |
  | `KillMessages:` | `kill-messages:` |
  | `Mount:` | `mount:` |
  | `BossBar:` | `boss-bar:` |
  | `Drops:`, `DropTables/` | `drops:` (line form copies across), `drop-tables/` |
  | `Spawners/` | `spawners/` |
  | `Modules.ThreatTable` | `threat-table: true` (the MythicMobs spelling reads the same) |
  | `Variables:` | `variables:` |
  | `Skills:` | `skills:` (`Skills:` reads the same) |

- **Not supported**, and a load warning says so for each line: variable maths
  and scopes other than the mob's (`variableMath`, `skill.`/`global.`
  variables), `switch`, `foreach`, custom AI goals (`AIGoalSelectors`: pick
  `type` for behaviour; movement is the mechanics), `disguise`, `onHear`,
  composite conditions (`a && b`), riding a mob as a player (`mountmodel`),
  `ImmunityTables`, `Trades`, and `command{asop=true}` as an op player.
- `=50%` fires once per mob as in MythicMobs; it is remembered while the
  server runs, so a restart lets a phase fire once more.
- Plugins add mechanics, targeters and conditions through the API (see API.md),
  as MythicMobs' add-ons do.

## Putting a model on a mob

Any entity on the server can wear a model — one MythicMobs spawned, a Citizens
NPC, a shopkeeper, a mob another plugin owns. It is **not replaced**: it keeps
its AI, its loot, its health and its hitbox, and every plugin holding a
reference to it still has the same entity. Its vanilla body is just made
invisible.

Look at one and:

```
/rp bind mypack:golem
/rp unbind
```

From MythicMobs, which is where this is usually wanted:

```yaml
Skills:
- rpmodel{model=mypack:golem} @self ~onSpawn
- rpanimate{animation=roar} @self ~onDamaged
- rpunmodel @self ~onDeath
```

From a plugin, `Models.bind(entity, id)`, `unbind`, `animate` and
`modelOn`.

The model is an **item ID** — the same ID a `place:` block names — so one model
can be stood in a world and worn by a mob without being written twice. If it
animates, the bound copy animates: it faces wherever its host is facing, and
`rpanimate` plays an animation by name. Draw the model facing North (-Z) in
Blockbench, as for ModelEngine; its bottom stands on the ground under the mob.

The difference from `entities:` above is who spawns the thing. That defines a
mob **we** spawn, with a model, from a content file. This puts a model on a mob
that already exists and belongs to somebody else.

## Vehicles

A model people ride, with somewhere for up to eight of them to sit.

```yaml
# vehicles/cars.yml
hatchback:
  model: mypack:hatchback_item  # an item id, whose model it wears - not this id, which is taken
  name: "&bHatchback"
  medium: land              # land | water | air
  handling: car             # optional - car | boat. See "Boat handling" below
  speed: 18                 # top speed, blocks per second
  acceleration: 7.5         # how fast it gets there
  turn-speed: 140           # degrees per second the body swings round
  turn-in-place: false      # optional - can it turn while standing still?
  weight: 14                # 1-100. Slower to get going, and harder to shove
  scale: 1                  # how many times its built size it is drawn
  jump: false               # land and water: space jumps instead of braking
  hitbox:                   # what players click to get in, in blocks
    width: 1.4              # side to side
    height: 1.2             # up from the base
    length: 3.0             # front to back
  seats:
    - {role: driver,    x: -0.4, y: 0.6, z: 0.6}
    - {role: passenger, x:  0.4, y: 0.6, z: 0.6}
    - {role: passenger, x: -0.4, y: 0.6, z: -0.5}
    - {role: passenger, x:  0.4, y: 0.6, z: -0.5}
  capes: true               # optional — is a rider's cape drawn in it?
  speedometer: true         # optional — does its driver see their speed?
  animations:               # optional — which animation plays when
    idle: parked
    moving: drive
  sounds:                   # optional — what it sounds like, and when
    idle: mypack:tickover
    moving: mypack:engine
  particles:                # optional — what it throws, and when
    - effect: smoke
      states: [moving, reversing]
      x: 0
      y: 0.3
      z: -1.5
      count: 2
      interval: 2
  addons:                   # optional - configuration owned by installed addons
    vehicle-status:
      enabled: true
      max-health: 100
      durability: 1          # 2 takes half damage; 0.5 takes double damage
      damage-multiplier: 0.45
      minimum-collision-severity: 3.5
      disabled-health-percent: 0
      disable-at-threshold: true
      detachable-parts: [hood, left_door, front_left_wheel]
      wheel-parts: [front_left_wheel]
      part-detach-severity: 12
      part-despawn-seconds: 30
      crash-force-multiplier: 1
      wheel-detach-severity: 18
      mechanical-damage: 1
      region-damage-multiplier: 1
      water-damage-per-second: 35   # water wrecks anything whose medium is not water
      crash-effects: true           # sparks and a bang where the hit landed
      damage-smoke: true            # smoke, then flame, from a wreck's worst corner
      occupant-damage: 0.45         # per point of severity, to the people aboard
      explode-when-destroyed: false # burns for a moment and then goes up
      explosion-power: 2.5
      status:
        enabled: false
        interval-seconds: 1
        format: "&cHealth {health}/{max_health} &7({health_percent}%) {state}"
```

`addons:` is deliberately opaque to RP Engine. Each child key belongs to that
installed addon and is also carried through Studio pushes and `/rp edit`
round-trips. An absent addon still means nothing: the engine does not fail a
vehicle because a block names a plugin the server has not installed.

**Right-click the body to get in** and you take the first free seat — the
driver seat first, so whoever gets in first is driving. Right-click a
particular seat to take that one instead. Without a `hitbox:` a vehicle is a
one-block cube, which is clickable but much smaller than most vehicles look.

`/rp vehicle mypack:hatchback` parks one where you stand,
`/rp vehicle remove` takes away the nearest, and `/rp vehicles` lists them.
**Getting in is a right-click on a seat**, not a command.

**The vehicle's item parks it too.** Right-click the ground holding the item
named by `model:` and the vehicle appears there, facing the way you face, and
the item is used up (not in creative). That is what makes a vehicle a thing a
shop can sell and a plugin can hand out: `/rp give mypack:hatchback`, and the
player parks it themselves.

### Driving one

How you drive depends on your server:

- **Paper 1.21.4 and up** — W and S to move, **A and D to steer**, space for
  the handbrake on land and water. A land vehicle with `jump: true` — a dirt
  bike, a skateboard — **jumps on space instead**, about a block and a half,
  and has no handbrake: S already brakes before it reverses. A water vehicle
  with `jump: true` pops off the surface the same way — a surfboard's air off
  the lip — once per press, from its float line.

  In the **air** the vertical controls are their own: **space climbs, S
  descends**, and S only reverses once you are back on the ground — there is
  nothing to reverse against in mid-air. Your look does not fly it, so you can
  look around while flying. An aircraft with a `takeoff-speed` will not leave
  the ground until it is going fast enough — see Aeroplanes and helicopters
  below.
- **Anything else** — right-click speeds up a notch, left-click slows down and
  then reverses, and you steer by **looking where you want to go**. An air
  vehicle climbs and dives with your look too, since there is no key to read.

**S is the brake before it is reverse.** Holding it at speed stops the vehicle
the way a brake does, and only engages reverse once it is actually stationary
— the same order a gearbox makes you use.

Sneak gets out, as it does for a boat. That is also why sneak is not the
brake: a driver braking would step off at speed.

`turn-speed` is the most the body will swing round, in degrees a second — a
low number is a lorry, a high one is a go-kart. How fast it actually turns at
any moment comes from the front wheels and the speed (see below); this is the
ceiling on that.

### How it drives

A vehicle has **grip**, and it can lose it. Steering turns the front wheels, the
wheels and the speed decide how hard the body comes round, and the tyres hold
the car to that line up to a limit. Corner harder than they can hold and the
car goes wide; hold it there and the tail gradually steps out. **Space is the
handbrake, and the handbrake is the drift button**: pull it in a corner and the
rear lets go, the car swings, and it comes back as you ease off and get back on
the power. A bike (anything under a block wide) leans into its corners; a car
rolls out of them.

The body follows the ground. Drive onto a kerb and the nose comes up, then the
whole car climbs and settles; drive along a slab road with two wheels on the
slabs and it leans. It dips under braking, squats when you floor it, and
bounces on landing. None of that moves the collision box — a tilted car still
fits where a level one does.

Hills are hills: slower going up, faster coming down, and a car left standing
on one holds where it is. A wall you clip at an angle scrapes you along it
rather than stopping you dead; a wall you hit square still does.

The driver sees their speed above the hotbar while moving, in km/h, yellow
while the tyres are sliding. `vehicles.speedometer: false` in `config.yml`
turns it off.

**A vehicle only turns while it is moving.** Steering is something you do to a
vehicle that is going somewhere: a parked one holds its heading however far
its driver turns their head, which is what lets you park it where you meant
to. Set `turn-in-place: true` for the things that genuinely pivot on the spot
— a tank, a hovercraft, an excavator — and they will turn at their full
`turn-speed` from a standstill. An aircraft that is off the ground always
steers, whatever this says, because a hovering helicopter has nothing to push
against and pointing itself is the whole of its steering.

### Boat handling

`handling: boat` makes a vehicle move like a Minecraft boat instead of a car,
on land or on water: an ice-racing kart, or a boat of your own that behaves
exactly like the game's.

- **It keeps going the way it was going.** Nothing pulls a slide back in line
  with the nose, so turning changes where it points and the old momentum
  carries on underneath until the surface wears it off.
- **Left and right spin it**, standing still as well, and the spin carries
  too. Forward pushes it along the nose; back pushes it backwards, an eighth
  as hard. There is no brake.
- **The block under it decides how far a slide carries**, using the game's own
  slipperiness: water and most blocks hold it, ice lets it run five times
  faster than on water, and blue ice nine times (up to the 60 blocks a second
  every vehicle is held to). On ordinary ground it crawls at a quarter of its
  water speed, as a boat does on grass.
- **`speed` is its top speed on water and `turn-speed` its fastest spin on
  water.** A vanilla boat is `speed: 8` and `turn-speed: 200`, which gives 40
  on ice and 60 on blue ice. `acceleration` is not read: how quickly it gets
  going is the surface's to decide, as it is for a boat. `turn-in-place` is
  not needed.

`medium` still decides what holds it up: a `land` vehicle with boat handling
drives on blocks and floods in water, a `water` one floats. In the air it falls
like any other vehicle and keeps its momentum.

```yaml
ice_kart:
  model: mypack:kart_item
  medium: land
  handling: boat
  speed: 8          # 40 on ice, 60 on blue ice
  turn-speed: 200
  seats:
    - {role: driver, y: 0.4}
```

### Making something bigger than three blocks

**A block model stops at three blocks on an axis.** The format bounds an
element to -16..32, so 48 units is the whole ceiling, and no amount of
redrawing geometry gets you a bus, a cargo ship or an airliner.

`scale` is the way past it. It grows the drawn model — 0.125 to 8, and 1
(the default) is the size it was built at — so a 3-block hull at `scale: 4`
stands twelve blocks long.

It moves the **seats and the particle emitters with the art**, because both
are positions quoted against the model: on a bus at `scale: 2` the driver is
twice as far forward and twice as high, which is where they were always
drawn relative to the bodywork.

It deliberately does **not** touch two things:

- **`hitbox`** — that is stated in blocks and is what players collide with
  and click. Scaling the art up and leaving the box alone is a legitimate
  thing to want (an airship you walk under), so growing it is a separate
  edit you make on purpose.
- **`speed`, `acceleration`, `weight`, `turn-speed`** — a bigger lorry is a
  bigger lorry, not a faster or heavier one. Tying handling to size would
  make one number quietly into two.

So a scaled vehicle usually wants its `hitbox` raised in the same breath, or
players will be clicking a box the size of the original around something four
times as big.

**Steering by look costs the driver their head**, and that is the real reason
to be on Paper for this. A player's body follows their head, so if steering is
looking then the driver swings round on every corner and cannot look at
anything except where they are going. With A and D their head is their own.

### Seats

**The order of the list is the order people are put in them.** The driver is
first — write it wherever you like and it is moved to the front — and the rest
are passenger 1, 2, 3 in exactly the order you wrote them. Somebody who
right-clicks the third seat gets the third seat. Reordering the list moves
where people sit, not just how the file reads.

`x` is to the vehicle's **right**, `z` is in **front** of it, both in blocks
and both negative the other way. They turn with the vehicle, so a bench seats
people along itself however it is parked — the same reading `place: seat:`
uses for furniture.

`yaw` turns the occupant, in degrees clockwise from the vehicle's own heading,
and it aims them **as they sit down** rather than holding them there. A
rear-facing bench writes `yaw: 180` and the passenger is turned round on
arrival; where they look after that is up to them.

`pose` is `sitting` (the default) or `standing`, and it decides what the
position **means**: a sitting seat's point is where the occupant's backside
goes, a standing one's is where their feet go. That is about a metre, so it is
worth getting right.

```yaml
    - {role: passenger, x: 0, y: 1.2, z: -1.4, pose: standing, yaw: 180, name: "Gunner"}
```

`hidden: true` draws **nobody** in the seat. Not "no pose" — no person: the
occupant is taken off every screen including their own, and wears no rig at
all. It is for a vehicle whose model already has its rider built into it, an
enclosed cockpit or a tank, where any body is a second person inside the
fuselage.

```yaml
    - {role: driver, y: 0.9, hidden: true}
```

Their own view is covered with an invisibility effect while they are in the
seat, so pressing F5 shows an empty cockpit too. If it shows a **see-through**
copy of them instead, that is your scoreboard: a team with
`canSeeFriendlyInvisibles` on — which is the default, and which most tab-list
and name-colour plugins set up — makes a client draw a friendly invisible as a
ghost rather than as nothing. The console says so once, naming the team. This
plugin will not turn that flag off for you; it is a PvP setting and it belongs
to whichever plugin owns the team.

Somebody who was **already** invisible when they sat down keeps their own
effect, and nothing is taken off them when they get out.

`/rp vehicles` lists how many hidden seats each vehicle has, which is the way
to check that a Studio sync actually carried the flag.

**A vehicle with no driver seat does not load at all**, and says so naming the
file. One that did would be a model claiming to be a vehicle with no way to
move, and there would be nothing to go on but it not working.

### Water vehicles need water

`medium: water` is a hull, and a hull out of water **crawls**: it does about a
seventh of its top speed, which is a shade slower than walking. It keeps its
full turning rate, and the driver is told once above their hotbar.

It is not stopped dead, deliberately. A boat that could not move at all on land
would beach itself on the first shore and be stuck there for ever — the driver
would have no way back to the water and nothing to do but log off. Crawling is
slow enough to be unmistakably wrong and fast enough to get you off the sand.

**And the other way round: a vehicle that is not a hull cannot drive in
water.** Its engine floods and it wallows to a stop, more the deeper it is, and
it sinks. Nothing happens in a ford — the edge of a river is drawn an eighth of
a block deep, and a car that died in a puddle would be a car that died in the
rain — but a lake is the end of the journey. It used to drive along the bottom,
which is what a car does in no game anybody has played.

Whether it is also WRECKED by that is a plugin's decision rather than the
engine's, on the same footing as every other kind of damage: the engine has no
opinion about how much punishment a vehicle takes. The `vehicle-status` addon's
`water-damage-per-second` is that decision, and with it a car driven into deep
water is scrap in about three seconds.

### Aeroplanes and helicopters

`medium: air` on its own is a **helicopter**: it lifts straight up from a
standstill, holds whatever height it is at, and never falls. That is what every
air vehicle here does unless you say otherwise, and for a flying saucer or a
hovering platform it is exactly right.

An **aeroplane** is the same medium with a `flight:` block:

```yaml
cessna:
  model: mypack:cessna
  medium: air
  speed: 30
  acceleration: 8
  flight:
    takeoff-speed: 12     # won't fly below this, blocks per second
    climb-rate: 7         # how fast space gains height
    dive-rate: 14         # how fast S loses it
    stall-sink: 6         # how fast it comes down when it's too slow
  seats:
    - {role: driver, y: 0.9}
```

**`takeoff-speed` is the whole of what makes it an aeroplane.** Below it the
climb key does nothing at all — the plane accelerates down the runway and that
is your takeoff run — and once you are up, dropping below it again is a stall:
the aircraft keeps the speed it has and sinks at `stall-sink` until you open
the throttle or reach the ground. Set it to `0` and you are back to a
helicopter.

**There is no takeoff *time*, and that is deliberate.** How long the run takes
is `takeoff-speed` and `acceleration` together — 12 blocks per second at 8
blocks per second squared is a second and a half, about nine blocks of runway.
A stated time would be a third number free to disagree with the other two, and
the only way to honour it would be to quietly override the acceleration you
set. Want a shorter run: raise the acceleration, or lower the takeoff speed.

**A dive keeps its momentum.** Pressing S in flight puts the nose down and
leaves the speed almost alone — an aircraft is not rolling on anything, so the
only thing slowing it is drag, which is small. This is different from letting
go on the ground, where a plane is a vehicle on wheels and stops like one.

Every number is blocks per second, and every one of them is ignored on a `land`
or `water` vehicle (the loader says so rather than pretending). `takeoff-speed`
above `speed` is an aircraft that can never leave the ground; that is a warning
in the console rather than a refusal, because the numbers are legal and it is
your vehicle.

### States

A vehicle is always doing something, and six words describe it:

| State | When |
|---|---|
| `airborne` | Off the ground with nothing holding it up — a jump, a fall, or an aircraft in flight |
| `reversing` | Travelling backwards |
| `moving` | Travelling forwards |
| `turning` | Swinging round faster than a nudge |
| `idle` | Stationary, or near enough |
| `submerged` | Its base is in water |

**It is in several of them at once.** A car coming down off a kerb mid-corner
is `moving`, `turning` and `airborne` together, and a boat under way is
`moving` and `submerged`. That is why `animations:` and `particles:` read the
list differently — see each below.

`turning` is measured against how fast the body **actually** came round, not
against how hard you are steering. A vehicle already pointing where you are
looking is not turning, and one held against a wall is not either.

### Animations

`animations:` maps a state to one of the model's own animations, authored the
usual way — bones and keyframes on the model itself. Nothing new is defined
here; this only says when each one plays.

**One animation at a time**, because a rig has one clock. The state is chosen
by the order in the table above, top first: an airborne car plays its jump
animation over its drive cycle.

**A state you leave out falls through to the next one down.** That is the part
worth internalising, because it is what makes a short answer a complete one:

```yaml
  animations:
    idle: parked
    moving: drive
```

is a finished vehicle. Cornering plays `drive`, because `turning` is unset and
falls through to `moving`. Going over a bump plays `drive` too. You only write
`turning:` if you have actually drawn a leaning animation, and you never have
to think about `submerged` at all.

**`idle` is where the fall-through stops.** Every state above it names
something the vehicle is *doing*, so a blank one carrying on with the next is
right. `idle` says it is doing nothing, and there is nothing quieter to fall
through to — so **leave `idle` blank and a vehicle standing still plays
nothing**, which is what makes clearing it a way to switch an animation off.

**A boat is always `submerged`**, which is exactly why that state is the last
one and sits *below* `idle`. A state that is permanently true describes
nothing, and while it sat above `idle` it took every quiet moment a boat had: a
rowing cycle mapped to `submerged` rowed at the mooring, and clearing `idle`
could not stop it. So a moored boat is `idle`, not `submerged` — put its
resting animation on `idle`, and reach for `submerged` only for a vehicle that
does something particular in water while the states above it are blank.

Whatever a state names **loops for as long as that state holds**, whether or
not the animation itself is authored as a loop. A state is a condition rather
than an event, so a rowing cycle written as a one-shot still rows continuously
while the boat is moving.

**Who may ride it** is `permission:`, and absent means anybody:

```yaml
  permission: mypack.ride.hovercar
```

Checked when somebody gets IN, which is the only moment that matters: a
vehicle is a thing standing in the world that anyone can walk up to and
right-click, so gating who was given the ITEM controls nothing once one is
parked in a public square. It is the same key, with the same meaning, as an
item's.

**How freely it rolls** is `coast:`, in blocks a second squared, and the
default is a car's:

```yaml
  coast: 0.15
```

A vehicle with nobody on the throttle slows at whatever the engine thinks a
car does, which is right for everything with an engine in it and wrong for
everything without one. Small numbers roll far - 0.15 is a skateboard on
smooth concrete, 0.6 a bicycle, 2 a shopping trolley with a bad wheel. It
replaces a floor rather than the whole of the drag, so a vehicle whose own
acceleration implies more still gets that.

**Landing badly** can throw the rider off, and is off unless you ask:

```yaml
  bail:
    from: 50          # degrees off the way it was travelling
    to: 130
    min-speed: 3.0    # slower than this is a stumble, not a fall
    damage: 1.0       # half a heart
```

`bail: true` on its own takes those numbers. The window has a far edge on
purpose: landing straight BACKWARDS is riding away fakie, which is a trick
rather than a crash, so only the sideways part of the range throws anybody.
A plugin can veto any individual one - see `VehicleBailEvent` in `API.md` -
which is how a server switch for it gets written without editing a pack.

**A vehicle that is WORN** rather than ridden hides its model while anybody is
in it:

```yaml
  worn: true
```

A pair of rollerskates, a jetpack, a horse costume: a vehicle whose art
belongs on the occupant's body rather than under it. The seat's emotes carry
the art instead - as props attached to the rig's bones, see "Emotes" below -
so it moves with the legs exactly the way the legs do, and the vehicle's own
model would only ever be a second copy standing on the floor. Empty, it is
drawn as normal: a pair of skates left in the road is a thing you can see and
step into. Off by default, because it is a decision about what the vehicle is.

**Riding a wall** is off unless you ask, for the same reason bailing is:

```yaml
  wall-ride: true
```

Jump at a wall fast enough and shallow enough, holding the jump key, and the
vehicle sticks to it - body and rider rolled right over onto it, sinking
gently, steering up and down it for as long as the key is held and there is
wall to ride. Letting go kicks you off. There is nothing to start or stop from
a command or a file: a ride begins on its own when the conditions are met and
ends when the speed or the wall does.

It belongs to the things that are RIDDEN rather than driven. A car that
climbed the side of a building the first time somebody clipped a wall would be
a bug, which is why this is a key rather than a default. A plugin can ask
whether a vehicle is riding one right now (`Vehicle.wallRiding()` in
`API.md`), which is what lets it pose the rider for it - the engine does the
physics and has no opinion about what the person on top should look like.

**A wheel turns because the vehicle MOVED, not because time passed.** By
default a cycle plays at the rate it was authored at, whatever the vehicle is
doing - which is a skateboard whose wheels spin at one speed from a crawl to a
tuck, and a milk float whose wheels race while it creeps. Say so and the
playhead is driven by the ground speed instead:

```yaml
  animation-follows-speed: true
```

At the vehicle's top speed the cycle runs at its authored rate; at half speed,
half of it; standing still it stops on the frame it reached. The phase carries
across a change of state, so braking out of `moving` into `reversing` picks the
wheels up where they were.

It is off by default because an animation on `moving` is not always a wheel - a
bobbing suspension, a flapping flag or an exhaust puff is authored at a rate
somebody chose, and slowing those down with the vehicle is not obviously right.
Turn it on for anything whose animation IS the motion.

### Steering

A vehicle has one `turning` state for turning either way, so an animation on it
can only ever steer one way. For front wheels that follow the steering, name an
animation as `steering` instead:

```yaml
kart:
  model: mypack:kart
  steering: steer
```

It is never played. Its first frame is full lock to the left, its middle is
straight ahead and its last frame full lock to the right, and every tick RP
Engine poses it at the angle the front wheels are really at: full lock is 38
degrees, less at speed. Draw it with the wheels at 38 degrees either side and
it matches what the vehicle does.

It goes on top of whatever else the vehicle is playing and only touches the
bones it moves. A wheel your `moving` animation spins on its axle keeps
spinning while it steers, and turns as a whole rather than wobbling. Steering
works going backwards too, and in the middle of a trick.

When both `moving` and `reversing` are mapped, RP Engine keeps their cycle
phase across a direction change instead of restarting the other animation at
frame zero. Author them as the same cycle in opposite directions (for example,
a wheel turning 0→360 in `moving` and 360→0 in `reversing`); the engine
mirrors their normalised playheads, so different animation lengths are fine and
the wheel stays at the angle already on screen.

A vehicle whose model has no animated parts can carry this map and it simply
never plays anything — the model is drawn as one still piece. That is a
half-finished vehicle rather than an error.

### What the occupant does

A seat can say what its OCCUPANT's body is doing, per state:

```yaml
  seats:
    - role: driver
      y: 0.6
      animations:
        idle: mypack:lean-on-door
        moving: mypack:steering
```

**These are emote ids, not a new kind of animation.** The engine already has a
rig that animates a player's body and an editor that authors one by hand, so a
driver hauling a wheel round is an emote like any other — you make it the way
you make any emote, and this only says when it is worn.

It is worn the way a movement set is: the rig follows its wearer, there is no
anchor, and getting out puts their own body back. The difference is only who
decides — a movement set reads your legs, and this reads the vehicle.

**A state you leave out is the seat's own stance, NOT a fall-through to another
state.** No fall-through, deliberately: it would leave a driver hauling an
imaginary wheel round while the car sat still. What a missing state gets
instead is the engine's own stance for the seat's `pose` — legs out at the hip
for `sitting`, the rig at rest for `standing` — so an occupant is drawn sitting
IN the thing rather than standing up to their waist in the hull, on a pack that
authored no emotes at all.

**A named emote is worn OVER the seat's stance, not instead of it.** Bone by
bone: one that only moves the arms keeps its occupant's legs seated, and one
that deliberately swings a leg out of a kayak keeps its own. Without that,
naming any emote at all stood the rider up — the emote's animators replaced the
seated legs, they fell back to rest, and a driver hauled the wheel round
standing.

That still needs the pack to carry a baked rig for that player; without one
they ride as themselves and the console says so once. Set
`vehicles.seat-rig: false` in `config.yml` for a server that would rather see
ordinary players — it costs a rig's worth of entities per occupant. A seat that
NAMES an emote is unaffected by any of this.

So the state is resolved once, as the highest one in the table that holds, and
looked up.

**`submerged` on a seat never fires at all**, and it is worth being blunt about
because the bodywork's table above is different. Every vehicle is always
`moving`, `reversing` or `idle` — one of the three, every tick, by construction
— and all three come above `submerged`. The bodywork can still reach it,
because a blank state there falls through to the next one down; a seat cannot,
because a seat has no fall-through. **A moored boat is `idle`**: put a rower's
resting pose there and their rowing cycle on `moving`.

If the occupant is already mid-emote of their own when they get in, theirs
wins and the seat dresses nobody — a vehicle should not interrupt somebody's
handshake.

**When a seat cannot dress somebody it says so in the console**, naming the
vehicle, the player and which of the reasons it was: the pack carries no rig
for that player, the emote id no longer exists, they are mid-emote of their
own. Every one of those looks identical from the seat — nothing happens — so
without the line there is nothing to go on.

It is the console rather than the rider's chat because every remedy belongs to
whoever owns the pack, and because it fires on a state change: a boat crossing
in and out of a mapping while somebody manoeuvres it would say the same
sentence at them over and over. Once per player per reason.

**A rig taken off by something else comes back.** `/emote stop`, a death, or
another plugin ending the session leaves the rider as themselves; the seat
notices on its next tick and puts it on again.

### Sounds

`sounds:` maps a state to one of your own sounds, by id — an engine note, the
wash of a hull, the rotor of a helicopter.

```yaml
  sounds:
    idle: mypack:tickover
    moving: mypack:engine
```

**It is read exactly like `animations:`**: one sound at a time, chosen by the
same order, and a state you leave out falls through to the next one down. So a
vehicle that names only `moving` keeps its engine running through a corner and
over a bump, and goes quiet when it stops. That is the opposite of the
`particles:` rule below, and for the same reason animations have it: an engine
has one note the way a rig has one clock, and two playing over each other is a
vehicle that sounds broken rather than busy.

**A sound loops for as long as the state holds.** Minecraft has no looping
sound — a sound event is a one-shot — so what happens here is that the engine
plays your file again the moment it ends, which it can only do knowing how long
it runs: read off the file, or `length:` (see Sounds, below). A sound with
neither plays **once**, when the vehicle enters that state. That is deliberate:
a two-second engine looped on a guessed half-second is four engines. Use a
**mono** file; a stereo one cannot come from the vehicle and is warned about.

The sound is played **from the vehicle's chassis**, so everybody nearby hears
it, it fades with distance, and its position follows the vehicle throughout
each repeat while it drives and turns.

A sound that does not exist on this server is silence, not an error: it may
belong to a pack that has not loaded, and a vehicle is worth more than a
refusal.

### Capes

`capes: false` stops a rider's cape being drawn while they are in this vehicle.
The default is `true`, because a cape is somebody's own and taking it off them
is the surprising direction.

It is worth setting for anything a rider sits **inside** — a car's cabin, an
aeroplane's fuselage, a tank. A cape hangs off the back of the rider's rig, and
in a cabin it hangs through the bodywork, which is not something you can fix
from the model. An open cart or a horse-drawn trap wants to keep it.

### The speedometer

`speedometer: false` stops this vehicle writing its driver's speed above their
hotbar. The default is `true`, which is what every vehicle did before the key
existed.

A car has a dashboard. A skateboard, a horse, a hang glider and a shopping
trolley do not, and a number counting up in the corner of the screen turns a
line you were riding into a stat you were watching. **Nothing takes its
place** — the readout is not moved to the chat, a boss bar or a title, it is
simply not written, and the action bar is left for whatever else wants it.

`vehicles.speedometer: false` in `config.yml` is the same switch for the whole
server at once. Either one off is off.

It takes away the CAPE and nothing else: the rider is still there, still posed,
still visible. `hidden: true` on a seat is the switch that removes the person.

### Particles

`particles:` is a list of emitters. Each one is a spot on the bodywork that
throws a particle effect while the vehicle is doing something.

```yaml
  particles:
    - effect: smoke           # a particle name
      states: [moving, reversing]
      x: 0                    # the same frame as a seat: right, up, forward
      y: 0.3
      z: -1.5
      count: 2                # particles per burst, at most 16
      interval: 2             # ticks between bursts; 1 is every tick
      spread: 0.1             # how far they scatter, in blocks
      speed: 0.02             # how fast they drift away
      enabled: true           # the default
    - effect: dust            # the one effect that takes a colour
      states: [idle]
      y: 1.2
      color: "#ff8800"
      size: 1
```

**An emitter fires if the vehicle is in ANY of its states**, which is the
opposite reading from `animations:` and is what makes one exhaust plume one
emitter rather than two. An emitter that lists no states never fires, and says
so at load rather than being guessed into meaning "always" — guessing would
turn a typo in the one state you wrote into a particle storm you did not ask
for.

`x`, `y` and `z` are **the same frame as a seat**: right, above the base, and
in front, in blocks, turning with the body. An exhaust pipe placed behind the
model stays behind it however the vehicle is parked.

`enabled: false` keeps the emitter and its settings and stops it firing, which
is what you want while tuning the other three.

**Particle names were renamed in 1.20.5** — `SMOKE_NORMAL` became `SMOKE`,
`REDSTONE` became `DUST`, and about twenty others. Write either; the engine
tries every spelling and uses whichever one your server has. What it cannot do
is invent one: a name no version has, or one that needs a block or an item to
draw itself with (`block`, `item`, `falling_dust`), is skipped with a line in
the console saying which and why. It says it once, not twenty times a second.

Keep `count` and `interval` modest. Every particle is drawn by every player in
range, so the cost of a generous emitter lands on other people's frame rates
rather than on the server that authored it.

### What a vehicle is, underneath

An invisible chassis that stays where you left it, wearing your model, with an
invisible seat for each entry in the list. It is **parked** rather than
conjured: it is there with nobody in it, it survives a restart, and only the
chassis is saved — the seats and the model are rebuilt whenever its chunk
loads.

Two honest limits:

- **It stops at a wall rather than sliding along it.** Driving into a building
  brings you to a halt. Land vehicles step up one block, like a player.
- **The hitbox is a shape, not a bounding box.** It decides what you click to
  get in, which blocks stop the vehicle, and — see below — where another
  vehicle hits this one. What it is NOT is a box the GAME knows about: a plugin
  cannot give an entity a bounding box of its own size, so a vehicle does not
  physically block an arrow, a minecart, or somebody walking into it.
- **A vehicle passes through players and shoves mobs.** Set
  `vehicles.push-players` in `config.yml` if you want it to shove people too;
  it is off because cars nudging each other's drivers about in a car park, and
  a passenger being flung as they get out, are both worse than driving through
  somebody. Nothing invisible ever blocks anybody — the seats have no collision
  at all.
- **Two vehicles DO collide with each other**, and that one is not a limit —
  it is worked out from the hitboxes above and `weight:`. What each comes away
  with depends on how fast they were closing, which way round they met, how far
  off centre the hit landed and what the two of them weigh, so a lorry shunts a
  hatchback out of the way and hardly slows, a clip on the corner spins you and
  a square rear-ending does not, and at a crawl it becomes pushing rather than
  bumping. `vehicles.collide: false` in `config.yml` turns it off for a server
  that would rather they passed through each other.
- **Speed above about 20 blocks a second stops looking right for passengers.**
  Their position is broadcast twenty times a second and their own client fills
  in the gaps, so past a point they lag the vehicle however fast the server
  is. The driver holds up better than the passengers, because steering is
  their own camera. `speed:` allows 60 because a hovercraft skimming a lake is
  not a car; treat anything above 20 as needing a look before you ship it.
- **Passengers are as smooth as vanilla riding.** The driver's view is the
  responsive one; everyone else sees the vehicle where the server last said it
  was. Nothing on this side changes that.

**If a seat is consistently a bit off from where the editor drew it**, that is
`vehicles.seat-offset` (up) and `vehicles.seat-forward` (along) in
`config.yml`, and `/rp reload`. Where a rider ends up is the chassis, plus the
seat, plus the game's own rule for placing a passenger — and only the first two
are ours. That last one cannot be read by a plugin and has changed between
versions before, so the two nudges close it on your server rather than waiting
for a release.

One server setting stops all of this working: `armor-stands-tick: false` in
Paper's config. A stand that does not tick never moves, so every vehicle sits
still. The engine notices and says so in the console rather than leaving you
to guess.

## Emotes

An emote is a player animation: the body cut into bones — head, body, arms,
legs, forearms and shins — with keyframes on each. `emotes/` holds them, one
file holding as many as you like, keyed by name:

```json
{
  "wave": {
    "name": "Wave",
    "length": 1.2,
    "loop": false,
    "animators": {
      "rightArm": { "rotation": [
        { "time": 0,   "value": [0, 0, 0] },
        { "time": 0.3, "value": [-160, 0, -20], "interpolation": "smooth" },
        { "time": 1.2, "value": [0, 0, 0] }
      ] }
    }
  }
}
```

**This is exactly what Studio's emote editor produces**, and the intended way
to write one is to make it there and paste the entry — the editor's export is
this JSON, and a Studio push carries the same shape. Hand-written is fine too,
and YAML works as well as JSON for anybody who prefers it. The bones are
`head`, `body`, `rightArm`, `leftArm`, `rightLeg`, `leftLeg`, `rightForearm`,
`leftForearm`, `rightShin`, `leftShin`; `root` moves the whole figure about the
hip. Channels are `rotation` (degrees), `position` (px) and `scale`. Times are
seconds; `length` is how long it runs and `loop` whether it repeats.

**Emote names are shared across the whole server**, not per pack. `/emote wave`,
a vehicle seat's `animations:` and a plugin all name an emote by its bare
name, so two packs both defining `wave` is an error rather than two emotes —
prefix yours (`mypack_wave`) if you ship a pack other people will install
beside theirs.

### Carrying a model

An emote can carry models - a chair to sit on, a sword to swing, a pair of
skates on the feet - as `props`, beside `animators`:

```json
{
  "rollerskates_glide": {
    "length": 2.0, "loop": true,
    "animators": { "...": "..." },
    "props": [
      { "id": "right", "modelId": "rollerskates:skate_right", "attach": "rightShin",
        "offset": [2, -16, 0], "scale": 1,
        "animator": { "rotation": [ { "time": 0, "value": [0, 0, 0] } ] } }
    ]
  }
}
```

`attach` is a bone (the same names as above), `root` for the whole body, or
`none` for a model that stands where it was put and does not follow the
player at all. `modelId` names what is drawn: **one of your own items**
(`namespace:path`, whatever wears the model you want) or, for a pushed pack,
a model's carrier string. `offset` is where the model's centre sits, in px,
measured from the rig's origin - which is a block above the feet, so a
skate whose sole is on the ground under the right foot is at `[2, -16, 0]` -
and moved by the bone it rides. `animator` is the prop's own motion on top of
that, the same channels as a bone's. `animation` names one of the prop
model's OWN animations to play while it is carried - a lantern that swings,
wheels that turn - on the emote's clock, or on a clock a plugin drives
(`Emotes.seekProp` in API.md). This is the shape Studio's emote editor
writes; the only difference for a hand-written one is that a model is reached
through an item, because that is how an authored pack addresses its models.

A prop rides its bone the way the bone's own geometry does, interpolated on
the same clock, which is what makes it the way to attach anything to a body.
A vehicle with `worn: true` (above) is the other half of that: its own model
is put away while somebody is in it, and the seat's emotes wear the art.

### The rig it plays on

An emote is drawn on a **rig**: a copy of the player's own skin, cut into
bones, baked into the resource pack. The engine bakes one for every player
who has joined this server (their skin is kept under `plugins/RPEngine/skins/`
the first time they do) and a shared default figure for everybody else, on
every `/rp reload` and restart. Somebody joining for the first time wears the
default until the next build bakes theirs; the console says so once.

That needs Minecraft 1.21.4 or newer. On an older server the emotes still
load and pushed rigs still work, but nothing is baked here and a hand-authored
emote plays on nobody. `emotes.rigs: false` in `config.yml` turns baking off.

## Custom blocks

A block you can place, mine and stand on — an ore, a machine, a crate.

```yaml
# blocks/ores.yml
ruby_ore:
  base: note_block     # note_block | mushroom_stem | tripwire (a plant)
  model: ruby_ore      # assets/models/ruby_ore.bbmodel
  hardness: 3.0        # stone is 1.5
  tool: pickaxe        # what has to be held for the drop
  drop: mypack:ruby    # default: itself. drops: (below) for more, or by state
  sound: minecraft:block.stone.place
```

Give the item that places it a name with `name:` and `lore:`, written as on an
item; without them it carries the base block's own name. `actions:` are written
as on an item too, and are that item's: see [Making an item do
something](#making-an-item-do-something) for `place`, `interact` and `remove`.

**A block is an item too.** `/rp give mypack:ruby_ore` hands you the thing that
places it; nothing declares that item, because a block you cannot obtain is not
a block anybody can use.

`hardness` and `tool` are real: the engine breaks the block itself, with the
ten-stage crack overlay, because hardness belongs to a block's TYPE in
Minecraft and every custom block is a note block underneath. The wrong tool
still breaks it and gives nothing, the way stone and a shovel do.

**`light:` (0-15) makes it glow**, with a real light block the engine keeps in
an empty space beside it - above it where it can - and takes away when the block
goes. Light belongs to a block's type and a note block's gives none, so that is
the honest way to do it; the glow is a level dimmer on the far side than a
lamp's own. `shape: bulb` below is the other: a block that lights up when
redstone switches it.

**A custom block cannot change its sound.** That belongs to the block's type
too. `sound:` plays something of yours *over* the base block's own.

### Turning, and states

A block can face the player, lie along an axis, or be in one of several states,
each drawn its own way:

```yaml
kiln:
  model: kiln
  rotate: horizontal   # horizontal (a furnace) | all (a dispenser) | axis (a log)

safe:
  model: safe
  properties:
    facing: facing        # facing | facing-all | axis | boolean | a list of values
    open: boolean
  appearances:            # a state, or part of one, and the model it wears
    "open=true": safe_open
    "facing=east": { y: 90 }               # the block's own model, turned
    "facing=east,open=true": { model: safe_open, y: 90 }
  click: open             # a right-click turns this property to its next value
```

`rotate:` is the short form, and turns the one model the way the game turns a
furnace, a dispenser or a log; the model should face north. The long form names
`properties:` and draws `appearances:` - the most specific appearance that
matches a state wins, and a state no appearance matches is the block's own
model. `facing`, `facing-all` and `axis` are decided when it is placed (facing
the player, or along the face it was put against); every other property starts
at its first value and changes by `click:`, by growing, or by an action.

**Every state is a state of the pool.** A block facing four ways is four of the
49; one that also opens is eight. That is the whole price, and `/rp blocks`
says what is left.

A block written with one state and given a property later keeps its number for
the state it was always in, so the ones already in a world are unchanged.

`random:` picks one look each time it is placed, the way vanilla turns flowers:

```yaml
cobbles:
  random:
    - cobbles_a
    - { model: cobbles_a, y: 90 }
    - cobbles_b
```

### Plants

`base: tripwire` (or `plant`) is cut string: no collision, broken at a touch,
which is what a flower, a fern or a pebble wants.

```yaml
daisy:
  base: plant
  model: daisy           # a cross model, usually: parent minecraft:block/cross
```

**How many depends on Paper.** A tripwire's connections follow the string beside
it in an update nothing can refuse, so on an ordinary server only two plants
fit. Paper's `block-updates.disable-tripwire-updates: true` in
`config/paper-global.yml` freezes them, and then thirty-two do - Nexo, Oraxen
and ItemsAdder all ask for the same setting. The engine reads it at start
(`blocks.tripwire-frozen` in the config overrides it). Only *disarmed* tripwire
is used, which no ordinary string is ever left as, so tripwire traps keep their
look.

### Growing

```yaml
tomato:
  base: plant
  stages: [tomato_0, tomato_1, tomato_2]   # an age property, one model per stage
  grow:
    every: 2m            # about this long a stage (30s, 5m, 600t)
    light: 9             # the least light it grows in
    bone-meal: true      # bone meal moves it a stage
```

`grow:` steps a property (`age`, or the one named by `property:`) to its next
value until the last. The engine keeps the list of blocks that can still grow in
each chunk's own data, so nothing is lost on a restart, and only loaded chunks
grow, as in vanilla.

### Drops by stage

`drop:` is one item whatever state the block is in. **`drops:`** says what each
stage gives, so a crop broken before it is ripe gives its seed back, or
nothing:

```yaml
tomato:
  base: plant
  stages: [tomato_0, tomato_1, tomato_2]
  grow: 2m
  drops:
    tomato_0: mypack:tomato_seeds          # a stage by its model's name...
    "1": mypack:tomato_seeds               # ...or by its number
    "2":                                   # ripe
      - mypack:tomato 1to3                 # item, amount (or a range), chance
      - {item: mypack:tomato_seeds, min: 1, max: 2, chance: 0.5}
```

A key is a stage's number or its model's name, or any state written the way
`appearances:` writes one (`age=2`, `facing=north,lit=true`, or just part of
one), or `default` for every state. When several match, the most specific wins.
A value is one drop or a list of them, written as a [mob's
drops](#entities) are (`minecraft:wheat_seeds`, `mypack:tomato 2`,
`mypack:tomato 1to3 0.5`, or `{item, min, max, chance}`), and `[]` gives
nothing. A bare name is the block's own pack's item if it has one, and a vanilla
item otherwise. A state no key matches gives `drop:`, or the block itself.
`drops:` written as a plain list is every state.

The wrong tool and creative mode still give nothing, and an explosion rolls its
own odds first, as for any block. Since 0.2.89.

### Stairs, slabs, doors and other shapes

A note block is a full cube to the game however it is painted. For anything
else, a custom block **takes over a whole vanilla block type**, and the game
itself does everything that kind of block does:

```yaml
ruby_stairs:
  shape: stairs          # stairs | slab | door | trapdoor | grate | bulb
  texture: block/ruby    # every face; or textures: { top, bottom, side }

oak_gate:
  shape: door
  textures: { top: block/gate_top, bottom: block/gate_bottom }
  item-texture: item/gate   # a door's item is a flat picture
```

The parts are made from your textures exactly as the game makes its own - a
stair's straight run and both corners, a door's eight halves - so a stair joins
its neighbours into corners, a slab stacks into a double slab, and a door opens
by hand and by redstone. Name your own models for the parts with
`models: { straight: ..., inner: ..., outer: ... }` instead.

| Shape | What it is | Parts |
|---|---|---|
| `stairs` | A stair | `straight`, `inner`, `outer` |
| `slab` | A slab, and two of them stacked | `bottom`, `top`, `double` |
| `door` | A two-high door | `bottom_left`, `bottom_left_open`, `bottom_right`, ... `top_right_open` |
| `trapdoor` | A trapdoor | `bottom`, `top`, `open` |
| `grate` | A solid block you can see through: leaves, glass | `block` |
| `bulb` | A block that lights up when redstone switches it | `off`, `on` |

**What it costs is that kind of vanilla block.** The kinds taken are waxed copper,
because it never changes on its own and is rarely built with - the same pool
Oraxen's and CraftEngine's packs take - and slabs first take the petrified oak
slab, which no survival player can get at all. So each shape holds **four** (five
for slabs), handed out in the order weathered, exposed, oxidized, fresh. Doors,
trapdoors, grates and bulbs exist from 1.21. A bulb's light is its age's: 15,
12, 8 or 4.

A builder's own waxed copper of a kind that was taken keeps working: placed, it
goes down as the same copper without wax, which looks identical, marked waxed in
the chunk so it never ages, and gives back the waxed item. Honeycomb and an axe
wax and unwax it as usual, and waxed copper in a newly generated chunk (trial
chambers) is turned into twins too. **Waxed copper already standing in a world
from before the kind was taken takes the custom look**, because nothing can tell
it apart from a custom block.

`base: minecraft:spruce_stairs` takes a kind you name instead of being handed
one - every spruce stair on the server becomes yours, so name one nobody uses.

### What else a block does

```yaml
palm_log:
  rotate: axis
  strip: { into: stripped_palm_log, drop: bark }   # what an axe makes of it
lamp_off:
  click-into: lamp_on      # a right-click turns it into another block
ash:
  falls: true              # falls like sand
vault_door:
  blast-resistant: true    # explosions leave it standing
crate:
  storage: { type: chest, rows: 3, title: Crate }  # as a placed model's
```

`storage:` takes the same kinds a placed model does (see [Storing things in
one](#storing-things-in-one)), kept in the chunk under the block's position;
breaking it, or blowing it up, spills what is inside, and a `shulker` keeps it
inside the item instead.

An explosion gives back a custom block rather than the note block underneath,
and a piston will not push a custom door or plant, which it would otherwise
break into the vanilla item.


### What a custom block really is

The game has no way to add a block, so this is **a real vanilla block in a
state nothing else uses, wearing your model**. Every plugin doing this uses the
same trick, and it brings the same three costs — worth reading before building
a hundred of them.

**The pool is finite, and smaller than you would guess.** A note block gives
**49** blocks, a mushroom stem **63**. Not eight hundred: a note block's
instrument is recomputed from whatever is underneath it, and nothing can stop
that — so the instrument cannot be part of what identifies a block, and only
the note and the powered flag are. Every instrument for a given note points at
the same model, which is what makes the game changing it invisible.

`/rp blocks` says how many are left.

**The mapping has to be kept.** A block in your world is a note block in a
particular state, and `blocks.json` in the plugin folder is what says which id
that was. **Back it up.** Lose it and every custom block on the server becomes
a different block — not missing, not broken, but visibly the wrong thing, and
no reload repairs it. Ids are appended in the order they are first seen and
never renumbered, so adding a pack cannot disturb one already placed.

**Vanilla note blocks are hijacked.** On a server with note-block-based custom
blocks, the pack has repainted every state, so a plain note block still looks
right but a custom one does not play a note. A plain note block still works:
right-click tunes it, a left-click or redstone plays it, and the plugin keeps
its note for it, because the tuned states are the ones your blocks live in. One
tuned BEFORE the server had custom blocks is whatever block now owns that note.
`mushroom_stem` has none of this — nothing in vanilla ever changes one — which
makes it the better base for anything that does not need the bigger pool.

**A placed model is still the right answer for furniture.** It has no pool, no
limit, no mapping to lose, and any shape you like. A custom block is for the
things a display entity cannot be: something you mine, something that holds
you up, something a piston should refuse to move.

## Liquids

Minecraft has two fluids and a server cannot add a third. A custom liquid is
**real water or lava with your rules applied to whoever is in it** — it swims,
flows, floats boats and is seen as water by every other plugin, because it is
water. What tells acid from ocean is a volume somebody marked out, not the
blocks in it.

```yaml
acid:
  base: water          # water | lava
  color: "#3FBF4A"     # optional; quote it, or YAML reads # as a comment
  effect: POISON
  amplifier: 1
  damage: 1.0          # per second
  fireproof: false
```

`color:` takes `"#3FBF4A"`, `0x3FBF4A`, `3FBF4A` or one of the sixteen dye
names (`RED`, `LIGHT_BLUE`, …). Leave it out and the liquid is whatever colour
the water there already was.

### Two ways to make a pool

Mark out water that is already there: `/rp liquid corner`, walk to the opposite
corner, `/rp liquid fill mypack:acid`. Or build the pond in the first place with
a bucket:

```yaml
acid_bucket:
  material: BUCKET
  liquid: mypack:acid
```

Right-clicking with that puts one source block down and makes the place count
as that liquid. A block placed against an existing pool of the same liquid
**joins it** rather than starting a second, so a pond built click by click
carries one rule, not fifty.

Pools are saved to `liquids.json` beside the other stores, in the order they
were made, and the first one containing a point wins — so a small pool drawn
inside a big one only counts if it was drawn first.

Boxes rather than a record of every block: a lake is thousands of blocks that
change shape as it flows, and a per-block record would be wrong within a second
of somebody breaking a bank.

### What a colour costs

The game tints water **by biome**, which is the only knob it has for this and
brings three things with it:

- **A colour needs a restart.** The engine writes one biome per tinted liquid
  into a datapack in your world folder (`datapacks/rpengine_liquids`) on every
  load, and biomes are registered when the server starts. Until you restart,
  the pool works and is the wrong colour. **Below Minecraft 1.21.6 there is no
  colour at all**: the biome format is not the older game's, so nothing is
  written and the pool keeps vanilla water's colour.
- **It lands on a 4×4×4 grid.** Painting one block paints its neighbours, so a
  tinted pool has a rim of tinted water around it.
- **It fades at the edges.** The client blends biome colours over several
  blocks, so a pool under about 8 blocks across never reaches its full colour.
  A player with biome blend turned up sees less colour again.
- **It is multiplied by the water texture**, which is a dark blue-grey, so a
  saturated hex still lands muted. This is the ceiling of the mechanism rather
  than something to tune: ItemsAdder tints the same texture the same way and
  has the same limit. A pack CAN ship a paler `water_still` through
  `overrides/` and get vivid colours — at the price of every ocean on the
  server going pale too, which is why the engine will not do it for you.

Clearing a pool paints it back to the biome that was there when it was made —
one biome for the whole box, which is all `liquids.json` records.

## An ItemsAdder pack

**Drop it in and it loads.** A folder from somebody's ItemsAdder
`contents/` — configs at the root, `textures/` and `models/` beside them, no
`pack.yml` — is read where it lies. A file is recognised by its own shape (an
`info:` block beside `items:` or `font_images:`), so there is nothing to turn
on and no conversion step, and one of their files works inside a pack of yours
just as well.

What comes across:

| Theirs | Ours |
|---|---|
| `items.<id>` | an item |
| `resource.material` · `textures` · `model_path` | `material` · `texture` · `model` |
| `display_name` or `name` · `lore` · `permission` | the same |
| `enchants` · `attribute_modifiers.mainhand` · `durability` · `max_stack_size` | `enchantments` · `attributes` · `durability` · `stack` |
| `specific_properties.armor` (`slot`, `custom_armor`) · `equipment` (`id`, `slot`) | `armor`, with the set's `layer_1`/`layer_2` as `armor-art`; `hat` for a head piece with no set |
| `equipments.<id>` · `armors_rendering.<id>` · `legacy_armor_renderings.<id>` | the layer art those name, from any file in the pack |
| `behaviours.liquid_bucket` | `liquid` |
| `behaviours.furniture` | `place:`, with its light, solidity and seat |
| `behaviours.block` (or `specific_properties.block`) on an item | a custom block, with its name, lore, model (or the cube generated from its textures), hardness, tool and place sound |
| `placed_model.type` `REAL_NOTE` · `REAL` · `REAL_WIRE` · `REAL_TRANSPARENT` | a note block · `base: mushroom_stem` · a plant (`base: tripwire`) · `shape: grate` |
| `directional_mode` `LOG` · `FURNACE` · `DROPPER`/`ALL`, and `<id>_<face>` items | `rotate: axis` · `horizontal` · `all`, each face's item model as that direction's look |
| `custom_variants` (with `weight`) · `no_explosion` | `random:` · `blast-resistant` |
| `placed_block.interact.replace_block` (`to`) | `click-into`, so on/off pairs switch |
| `loots.blocks.<name>`, in any file of the pack | the block's `drop`, when the table's first item is one of the pack's and certain |
| `item_flags` | `flags` |
| `events` | `actions` (below) |
| `font_images.<id>` | an icon |
| `sounds.<id>` (`path`, and `settings`' subtitle, volume, pitch and stream) | a sound, its subtitle key looked up in the pack's `minecraft_lang_overwrite` |
| `resourcepack/assets/<namespace>/sounds.json` (before 4.0.12) | a sound per event, the audio left where it is |
| `recipes.crafting_table` · `cooking` · `campfire_cooking` · `stonecutter` | `shaped`, the cookers (one per `machines` entry), `campfire`, `stonecutting` |
| `recipes.smithing` | `smithing` |
| `recipes.anvil_repair` (`item` mended with `ingredient`) | `anvil` with `repair: 25%`, which is how theirs repairs |
| `recipes.brewing` (ItemsAdderAdditions'; `base`, `ingredient`, `result`) | `brewing`, with `minecraft:awkward_potion` read as `potion/awkward` |
| `tooltip_style` (pictures in `textures/tooltip/`) | `tooltip-style`, the pictures copied to where the game reads them |
| `enabled: false` | skipped, as theirs is |

A bare lowercase id in a recipe (`base: my_sword`) is the file's own, as theirs
reads it; anything with a capital is a vanilla material.

**Events become actions.** `interact.right` and `.left` are `right_click` and
`left_click` (a bare `interact` is both), `attack`, `eat`/`drink` (`consume`),
`drop`, `pickup`, `item_break` (`break`), `block_break` and `bow_shot`
(`shoot`) keep their meaning, and `placed_block` and `placed_furniture` with
`interact`, `break` and `place` are the block's or furniture's own `interact`,
`remove` and `place`. Inside them, `play_sound`, `execute_commands`
(`as_console` is `console`, otherwise `run`), `potion_effect`, `give_item`
(a vanilla item is handed over with the game's own `give`),
`decrement_amount` (`take`), `cancel`, and ItemsAdderAdditions' `message` and
`actionbar` come across, and `play_particle` and `shoot_particle` are a
`particle` step (a shot particle as a puff where it happens). A permission every
action in an event shares becomes
a `permission` step at its front.

What does not, each of them a warning naming the id rather than a silence: their
**entities** and **recipes** beyond what the tables above say, which are a
different feature rather than a different spelling; a brewing recipe's
`brew_time`, `fuel_cost` and `on_complete`; events with no trigger
here (holding, wearing, fishing, a sneaking click, their guns and books);
actions with no step (damage, dropping experience,
anything with a `delay`, a permission only some actions ask for); loot by
chance, mob and fishing loot; and an item's own `drop`. Of their armour, an
animated layer (a strip of frames, which a worn layer cannot play) is not
carried, `use_color` tints and emissive layers are dropped, and colour-only
armour, which has no art, is worn as plain leather. Of their sounds, one that
picks between several files keeps the first, and `weight`,
`attenuation_distance`, `preload` and `jukebox` are dropped. A block's
`light_level` becomes its `light`, and `TILE` and `FIRE` blocks, which draw with an entity, come across as
full blocks.

**The folder name is still the namespace.** A file whose `info.namespace` says
something else is loaded under the folder's name and warns, because the folder
is what this engine claimed and ids written elsewhere have to resolve. Its art
is still found where ItemsAdder keeps it: when the pack has no
`resourcepack/assets/<folder name>/` but does have
`resourcepack/assets/<declared namespace>/`, its models, textures, armour layers
and font images are read from there.

### The items players already have

**An ItemsAdder, Nexo or Oraxen item somebody already owns becomes the RP Engine
item loaded from that plugin's files.** What a player carries (and their ender
chest) is converted when they join, a container when it is opened, and an item on
the ground when it is picked up. `/rp convert` (`rpengine.convert`) does everybody
online at once. Minecraft 1.20.5 and newer.

- **Kept:** the amount, enchantments, wear, repair cost, armour trim, what is
  inside it (a shulker box, a bundle, a book), a name given on an anvil or lore
  another plugin added, and every other plugin's data on it. Everything else comes
  from the definition. An item nothing had happened to is exactly a new one, so
  the two stack.
- **Left alone:** an item no pack here has; every item of a plugin that is still
  running on the server; and a Nexo or Oraxen id that two packs both use, since
  those ids have no namespace to tell them apart.
- **Not converted:** blocks and furniture already placed in the world, and the
  custom durability ItemsAdder counts for itself.

An ItemsAdder item is matched by the namespace its file declares (`info.namespace`),
so a renamed folder still finds its items, and an item of yours with the same
`namespace:id` counts too. A Nexo or Oraxen item has to have been loaded from their
own file.

It rewrites items for good, so back up the world and its `playerdata` first.
`items.convert-old-items: false` in `config.yml` turns it off; `/rp convert` still
works.

## A plain resource pack

**A folder with `pack.mcmeta` and `assets/` at the top and no `pack.yml` is an
ordinary resource pack**, and it is copied into the built pack as written,
exactly as a pack's `resourcepack/` folder is (below): every namespace,
`minecraft` included, its `pack.png`, and the overlay directories its
`pack.mcmeta` lists. Its `filter` and `language` sections go into the built
`pack.mcmeta` too, from this and from any `resourcepack/pack.mcmeta`: every
pack's filter patterns are kept, and a language code two packs declare
differently keeps the first and warns. It defines nothing. `pack.yml` is not demanded of it
because `pack.mcmeta` beside `assets/` already says what the folder is, and a
stray directory does not look like that.

**A `.zip` of one dropped into `content/` is unpacked** on the next load into a
folder named after it (lower-cased, anything a namespace cannot hold turned
into `_`), and the zip is moved to `plugins/RPEngine/unpacked-zips/`. A zip
holding everything inside one folder is unwrapped. A zip is never unpacked over
a folder that exists, since that folder may have been edited: delete it to
replace it. A zip that is not a resource pack is left where it is, with a
warning.

**A pack exported from ResourcePack AI Studio carries `studio-content.json`** at
its root, where the game never looks: which of the pack's characters are a
shader object, a screen or a dialog, and its sounds, vehicles and VFX, which
the art alone cannot say. The engine reads it on every load, so that pack's
content is named `studio:<id>` exactly as a synced pack's is (`/rp shaders`,
`/rp shader studio:<id>`, `/rp dialog studio:<id>`), and its rules (Always, On
join...) apply. It is shown to every player, since its art is in the pack the
engine builds for all of them. A synced pack wins an id it shares with one.

## A CraftEngine pack

**Drop it in and it loads.** A pack folder out of CraftEngine's
`resources/` - `pack.yml`, `configuration/`, `resourcepack/` - is read where it
lies, and so is one of their YAML files inside a pack of yours. A file is
recognised by its own shape: top-level sections (`items:`, `blocks:`,
`furniture:`, `images:`, ...) holding namespaced ids, so there is nothing to turn
on.

**The `resourcepack/` folder is copied into the built pack as written**, every
namespace in it, `minecraft` included. CraftEngine art is named by resource
location (`minecraft:item/custom/ruby`), so that is where it has to land; a
collision with another pack is warned about as `overrides/` collisions are.

**It may carry version overlays too.** A `resourcepack/pack.mcmeta` declaring
`overlays.entries`, written exactly as a resource pack's own, has each listed
directory beside it (`resourcepack/<directory>/...`) copied to the root of the
built pack, and its entries added to the built pack's `pack.mcmeta`. This is
how a pack ships a file that must only reach some versions of the game, such
as a core shader whose GLSL would stop older or newer clients loading the pack
at all. A directory name is lower-case letters, digits, `_` and `-`; anything
else is skipped with a warning.

**Every pack is read before any is translated**, because CraftEngine's own
content depends on that: templates are defined in one pack (its
`default_templates`) and used in another, and an item's `<lang:...>` name is
written in a third file. A template no loaded pack defines skips that
definition with a warning naming it.

Read as CraftEngine reads it: `$$>=1.21.2` / `$$<1.21.2` / `$$1.21.2~1.21.4` /
`$$fallback` keys against the server's version, `a::b` deep keys, `#suffix` on
section names, and `template` / `arguments` / `overrides` / `merges` with
`${arg}`, `${arg:-default}`, `${arg^}` and `${arg^^}`.

| Theirs | Ours |
|---|---|
| `items.<id>` | an item |
| `material` · `data.item_name`/`custom_name` · `lore` | `material` · `name` · `lore` (MiniMessage, gradients included; `<lang:>` as the pack's English text) |
| `data.enchantments` · `attribute_modifiers` · `max_damage` · `max_stack_size` · `food` · `unbreakable` · `enchantment_glint_override` | `enchantments` · `attributes` · `durability` · `stack` · `food` · `unbreakable` · `glow` |
| `texture(s)` · `model` (a path, or `generation:`) | `texture` · `model` (a resource location, or written inline) |
| `equippable` / `settings.equipment` + `equipments.<id>` | `armor` + `armor-texture`, or `hat` |
| `settings.keep_on_death_chance: 1` | `keep-on-death` |
| `blocks.<id>`, or `block_item` with the block inline | a custom block, carrying the item's name and lore |
| `state.auto_state` · `texture(s)`/`model` · `settings.hardness` · `correct_tools`/`required_break_power` · `sounds.place` · `loot` | `base` · `model` · `hardness` · `tool` · `sound` · `drop` |
| `states.properties` · `appearances` · `variants` | `properties` · `appearances`, state for state, each appearance's turn (`x`, `y`, `uvlock`) kept |
| a block whose appearances are a stair's, slab's, door's or trapdoor's `state:` (`stairs_block`, `slab_block`, `door_block`, `trapdoor_block`) | that `shape:`, on **the same vanilla block** the pack took, so those already in a world stay |
| `auto_state` `tripwire`/`sugar_cane`/`sapling`/..., or a plant behaviour | a plant (`base: tripwire`) |
| `leaves_block`, or a leaves `auto_state` | `shape: grate` |
| `crop_block` · `stem_block` · `sapling_block` (`grow_speed`, `light_requirement`) | `grow:` on `age` / `stage` |
| `falling_block` · `strippable_block` (`stripped`) · `simple_storage_block` · `lamp_block` | `falls` · `strip` · `storage` · `shape: bulb` |
| a right-click `cycle_block_property` | `click:` |
| `furniture`, or `furniture_item` with it inline | `place:`, with its surface, facing, hitbox, solidity, seat, light, scale and drop |
| `images.<id>` (a grid is one icon per cell, `<id>_<row>_<column>`) | an icon |
| `emoji.<id>` keywords written `:word:` | an icon called `word` |
| `recipes.<id>` shaped, shapeless, smelting, blasting, smoking, campfire_cooking, stonecutting | a recipe |
| `recipes.<id>` smithing_transform (`template_type`, `base`, `addition`, `merge_components`) · smithing_trim (`pattern`) · brewing (`container`, `ingredient`, `result`) | `smithing` (`copy-data`) · `smithing_trim` · `brewing` |
| `recipes.<id>` shaped_transform · shapeless_transform | `shaped` · `shapeless`, the result made fresh rather than inheriting the source's data, with a warning |
| `events` on an item, block or furniture, in either of CraftEngine's shapes | `actions` (below) |
| `sounds.<id>` | a sound |
| `enable: false` (pack or entry) | skipped, as theirs is |

**Events become actions.** On an item, `right_click` (and `use`, `use_on`,
`use_item_on`), `left_click`, `attack`, `consume`, `block_break`, `break`,
`pick_up`, `shoot` and, on one that places something, `place` keep their
meaning; on a block or furniture, `right_click` is its `interact`, `break` its
`remove` and `place` its `place`. The functions `command` (`as_player` is
`run`, otherwise `console`; `<arg:player.name>` is `{player}`), `message`
(`overlay` is the action bar), `actionbar`, `play_sound`, `potion_effect`,
`cancel_event`, `particle`, `set_count` taking from the stack, and a `run` with
no delay come across. A `permission` condition is a `permission` step; any other
condition is a branch, which actions do not have, so what it guards is skipped.
An entity entry is attribute values and tags for an existing mob type, with no
model or spawn, so there is no RP Engine entity in it, and the load says so.

What does not come across is named in a warning with the id, with the reason:
anything that changes a vanilla item or block, the block behaviours with no
equivalent (fences, fence gates, buttons, pressure plates, spreading, drawers,
seats on blocks, particles), what a sapling or stem becomes when it has grown,
a state's own settings (a different light per state), events and functions with
no trigger or step here, entities, item model definitions that switch between models (the default one is
worn), extra furniture elements, hitboxes and seats, dye recipes, smithing recipes
missing their template or addition, recipes with a tag or a choice of
ingredients, categories, jukebox
songs, and the sections that are not content (loot tables on their own,
paintings, advancements, features).

**The folder name is still the namespace.** A CraftEngine pack's ids carry their
own (`default:topaz`); when that is not the folder's, they are loaded under the
folder's and a warning says to rename the folder.

## A Model Engine blueprints folder

**Drop it in and it loads.** A `blueprints/` folder of `.bbmodel` files —
Model Engine's layout — gives one item per blueprint, named after the file, that
wears it:

```
mypack/
  pack.yml
  blueprints/
    golem.bbmodel        ->  mypack:golem
    bosses/dragon.bbmodel ->  mypack:dragon
```

There is nothing to convert, because their content format IS the save files,
and **the bone names already mean the same thing here** — `h_`, `hi_`, `b_`,
`ob_`, `p_seat`, `mount` and `tag_name` are Model Engine's, adopted on purpose
so a rig somebody already has works without being re-authored.

The generated item is a plain one on paper. An `items/` definition under the
same id beats it, which is how a blueprint gains a material, a name, a
`place:` block or anything else. A blueprint in a subfolder is found where it
is; its id is still its file's name.

**Their plugin folder needs no `pack.yml`.** A folder of `.bbmodel` files is
plainly Model Engine's or BetterModel's, and loads as one.

## A BetterModel folder

**Drop it in and it loads.** BetterModel's plugin folder - `models/`,
`players/`, its `config.yml` and the `build/` it generated - is read where it
lies:

```
bettermodel/
  models/knight.bbmodel       ->  bettermodel:knight, an item wearing it
  players/steve.bbmodel       ->  every animation in it, an emote: /emote roll
  players/dance.bbmodel       ->  dance_<animation>
```

`models/` are blueprints exactly as Model Engine's are: BetterModel's bone tags
are Model Engine's (`h_`, `hi_`, `b_`, `ob_`, `p_`, `tag_`), which are this
engine's. `build/` is its output and is ignored.

**`players/` animations become emotes.** BetterModel's player rig faces the way
the emote rig does and its keyframes mean what an emote's do, so the numbers
carry over; its bone tags map to the emote bones (`ph` head, `pra`/`prfa` the
right arm and forearm, `pll`/`plfl` the left leg and shin, `player_root` the
whole figure). Two things differ and the load says so: their torso is three
bones (hip, waist, chest) where the emote rig has one, so the most specific that
moves is the body; and their arms and head ride the torso, where ours stand on
their own. Held-item and cape bones, and Molang in a keyframe, are not carried.
Emotes from `steve.bbmodel` are named after the animation, any other file's are
prefixed with its name, because emote names are shared by the whole server.

## pack.yml

```yaml
name: My Pack              # display only, may contain anything
author: Steve
version: 1.0.0
bundles: [main]            # which bundles this namespace ships in
enabled: true
```

Every field is optional. With no `bundles`, the namespace ships in `main`.
Everybody is sent `default-bundle` from `config.yml`; `bundles:` there stacks
others on it for players in some worlds or with a permission.
With `enabled: false` the whole folder is skipped, which is the supported way
to park a pack without deleting it.

Bundle names follow the same character rules as a namespace.

`pack.yml` is the one file whose absence is an error: a folder without it is
not a content pack, and treating it as one is how a stray directory becomes a
namespace nobody meant to claim.

## A definition file

Top-level keys are **ID paths**. The kind comes from the folder, so nesting
under a `items:` key would be saying the same thing twice.

`items/gems.yml`:

```yaml
ruby:
  material: DIAMOND
  name: "Ruby"

sapphire:
  material: DIAMOND
  name: "Sapphire"
```

That declares `mypack:ruby` and `mypack:sapphire`.

Slashes are allowed in an ID path, and they are how you get a hierarchy:

```yaml
weapons/ruby_sword:
  material: DIAMOND_SWORD
```

is `mypack:weapons/ruby_sword`, regardless of which file or subfolder it was
written in.

### YAML or TOML

A definition file may be `.yml`, `.yaml` or `.toml`, and both spellings can sit
in one folder. They produce exactly the same thing; nothing downstream knows
which one it came from.

```toml
[ruby]
material = "DIAMOND"
name = "&cRuby"
lore = ["Shiny."]

[chair]
material = "PAPER"
model = "chair"

[chair.place]
facing = "cardinal"
seat = 0.5
```

**An ID with a `/` or a `.` in it has to be quoted** — `["weapons/sword"]` —
because both mean something to TOML. That is the one thing that catches people,
and the error message says so when it happens.

**One file may declare many, and many files may declare into one prefix.**
The file name means nothing. This is deliberate: a format that ties IDs to
file names forces a choice between one file per item and one enormous file
per category, and both are unpleasant at the sizes real packs reach.

The body of a definition is whatever the layer for that kind understands, and
is not the loader's business. The loader validates the ID and the kind, and
hands the body along untouched.

## Sounds

```yaml
# sounds/ambient.yml
chime:
  file: bells/chime    # assets/sounds/bells/chime.ogg. Defaults to the id.
  category: ambient    # which volume slider it answers to
  subtitle: "A chime rings"
  volume: 1.0
  pitch: 1.0
  stream: false        # true for anything long
  length: 2.4          # seconds. Read from the file if you leave it out
```

Play it with `/rp sound mypack:chime`, or from another plugin through the
`Sounds` API. The ID **is** the sound event name, so
`playSound(loc, "mypack:chime", ...)` works from anywhere without asking us.

A `file` with a namespace is a resource location: `minecraft:custom/boom` is
`assets/minecraft/sounds/custom/boom.ogg`.

**Ogg Vorbis only.** Minecraft plays nothing else, and an mp3 renamed to `.ogg`
is silence with nothing in game to say why. Missing audio is a build error that
names the path.

`category` decides which volume slider it obeys: `master`, `music`, `record`,
`weather`, `block`, `hostile`, `neutral`, `player`, `ambient`, `voice`. Getting
it wrong means somebody who turned music down still hears you.

**Write a subtitle.** It becomes a language entry automatically, and without
one your sound does not exist for anybody playing with subtitles instead of
audio — which is more people than most server owners expect.

`stream: true` for anything long. A file loaded whole keeps its decompressed
audio in memory for the session.

**Mono or stereo is the file's choice, and it changes how the sound is heard.**
Minecraft only places a mono sound in the world: it comes from a direction and
fades with distance. A stereo file keeps its left and right and plays at full
volume to everybody in range, wherever it was played from. So export music,
menu clicks and anything that should sound the same everywhere in stereo, and
anything that comes from a spot (a block, a vehicle's engine, a creature) in
mono. The engine ships the file as it is and changes neither.

`/rp sound stop mypack:theme` ends a sound early for you (`all` ends every
custom sound, and a player name does it for somebody else); `Sounds.stop` does
the same from a plugin. Without it a track plays to the end.

The build writes one `sounds.json` and one `lang/en_us.json` per namespace. A
pack that also ships its own at the same path (in `assets/`, or a
`resourcepack/` folder) has the two merged rather than replaced; where both name
the same key, the definition here wins.

**`length` is how long the file runs, in seconds**, and it exists for one
reason: Minecraft has no looping sound. A sound event is a one-shot, so
anything that plays continuously is the server re-playing a short file on a
timer — a vehicle's engine note, today — and the only way to do that without a
gap or an overlap is to know how long the file is. **The engine reads it off
the file's own headers**, so you only write `length:` to override that (to
trim a tail of silence off a loop, say); a written figure always wins. A sound
whose file cannot be read keeps no length, and a vehicle plays it once when it
enters that state.

The same read gives each sound's channel count, which `/rp sounds` shows beside
its length. A vehicle whose sound is a stereo file is warned about on load,
since a stereo file cannot come from the vehicle. A file that is not Ogg Vorbis
(an mp3 or Opus renamed to `.ogg`) is warned about too: it plays as silence.

## Music

A piece of music is a playlist of your sounds, played to each player while
they are somewhere it belongs, or when a command or plugin starts it.

```yaml
# music/lobby.yml
lobby:
  tracks: [theme, calm]      # sounds; a bare name is this pack's
  shuffle: false             # a new order each time round, never a repeat back to back
  loop: true                 # start again after the last track
  gap: 2                     # seconds between tracks, 0 to 600. Default 1
  vanilla-music: false       # true lets Minecraft's own music play over it
  priority: 0                # the higher wins where two places overlap
  where:                     # leave it out and it only plays when started
    worlds: [lobby]
    regions: [spawn]         # WorldGuard
    areas:
      - { world: world, from: [0, 0, 0], to: [100, 255, 100] }
```

**A player hears one piece at a time**: what `/rp music play` or
`Music.play` started for them, otherwise their place's music (highest
`priority`, then the id that sorts first), otherwise nothing. Walking between
places changes it within half a second. `/rp music stop` ends started music and
the place's comes back; with nothing started, it quiets the place's music until
they leave it. `/rp music skip` moves to the next track.

**Each track starts when the one before ends**, because Minecraft cannot queue a
sound. That takes its length, which the engine reads off the file (see
`length`, above); a track with none plays once and the music stops there, and
the load warns about it. A track the server has no sound for is passed over.

A track is played from the player, so it follows them: a mono track does not
fade as they walk. Stereo is still the right export for music, since it plays
the same whatever the listener does.

**Minecraft's own music is stopped while yours plays**, by name and never by
category, which would stop yours too: as each track starts and every ten
seconds after, because the client starts its own on a timer. `vanilla-music:
true` leaves it alone.

Each verb has its own node: `rpengine.music` (the list, and parent of the
rest), `rpengine.music.play`, `.stop` and `.skip`, and `rpengine.music.others`
to aim any of them at somebody else. All op by default, so a server can grant
players `stop` and `skip` without `play`.

## Icons

An icon is a picture that behaves like a letter.

Icons (with screens, HUDs and scoreboards) are given characters from U+E000 in
id order. `glyphs.first` in config.yml moves the start, which is for Bedrock
players: Bedrock draws its own controller and keyboard buttons with U+E000 to
U+E1FF, so a server with Bedrock players sets it to `E200`.

```yaml
# fonts/icons.yml
sword:
  file: sword     # assets/textures/font/sword.png. Defaults to the id.
  height: 10      # 8 is the height of a capital letter
  ascent: 8       # how far above the baseline. Never more than height.
```

A sheet of pictures in one PNG is cut into equal cells, and an icon can be one
of them:

```yaml
smile:
  file: emotes                            # assets/textures/font/emotes.png
  grid: { rows: 2, columns: 4, cell: 3 }  # cells count from 1, left to right, then down
```

A `file` with a namespace is a resource location under `textures/`, so
`file: minecraft:font/image/emojis` is
`assets/minecraft/textures/font/image/emojis.png`, wherever in the bundle that
came from.

Nothing is cropped: the sheet ships once and the game's own font cuts it, so a
cell is exactly what was drawn. `height` and `ascent` are the cell's, not the
sheet's. The PNG's width has to divide by the columns and its height by the
rows, as for any font sheet.

Icons cut from the same sheet with the same `height` and `ascent` cost a player
the sheet once between them when the pack loads, so a set of pictures that are
the same size is cheapest as one sheet. An icon in a file of its own, or at a
height or ascent of its own, costs a whole one each, and a few thousand of those
is a pack that takes the game most of a minute to load.

Put one into any piece of text with `:namespace:id:`:

```
/rp say Cheers :mypack:beer:
```

An item's `name:` and `lore:` take them too, and there an icon is drawn in its
own colours rather than tinted by the line around it (lore is purple until told
otherwise, and a picture in purple text is a purple picture).

The engine's `Icons.format(text)` does that substitution, so a plugin can run
config text through it and let server owners write icons into their own
messages. An ID that names nothing is **left exactly as written** rather than
removed, because text that silently loses a chunk of itself is much harder to
diagnose than text that still says `:mypack:sword:`.

**Icons go into the game's default font**, so one renders in chat, an item name
typed in an anvil, a sign, a scoreboard — anywhere the game draws text. A font
of our own would only work where a plugin can set the font of a component,
which is far less of the game than it sounds.

That makes `assets/minecraft/font/default.json` a file every pack would want to
write, so it is generated once per bundle from every namespace's icons at once.
A pack that ships its own anyway (a plain resource pack or a Studio pack in
`content/`, or a copy in `overrides/`) is **merged**: the engine's providers
come first and the pack's after them, and the engine's codepoints are
allocated around every character that pack's file declares, so neither hides
the other. Only a file that is not a readable font is refused with an error.
Until 0.2.51 every such file was refused, which with a Studio pack beside any
content drew every icon and HUD in the bundle as boxes.

**Never store the character, store the ID.** Codepoints are handed out in ID
order, so adding an icon whose ID sorts earlier shifts the ones after it. That
is invisible to anything resolving the ID as it writes the text, and wrong for
anything that saved the character — a glyph written into a sign or a book is a
different picture after the next reload. Stable codepoints would need a file
mapping ID to number that must never be lost or reordered, which is exactly the
problem the item scheme was designed to delete.

### Animated icons

An icon can have frames. Draw them as a **strip**, stacked top to bottom, every
frame the same size:

```yaml
loading:
  file: loading            # assets/textures/font/loading.png, 8 frames tall
  height: 9
  ascent: 8
  animation:
    frames: 8              # the PNG's height has to divide by this, as for a grid's rows
    fps: 10                # 10 if left out; 1 to 20
    loop: true             # true if left out
```

Or hand it a **GIF**, and the build draws the strip for you:

```yaml
dance:
  gif: dance.gif           # assets/textures/font/dance.gif
  height: 11
  ascent: 9
```

A GIF plays at its own speed (the average of its frame delays) unless
`animation.fps` says otherwise, and `animation.frames` can keep only the first
few of its frames. It is read the way a browser plays it: each frame drawn onto
the one before at its offset, and cleared or put back as the file says. A frame
larger than 256 pixels on a side is scaled down to fit, with a warning, because
the game draws nothing for a glyph bigger than that. The GIF itself does not
ship — the strip beside it, `dance.gif.png`, is what players download. A `gif:`
with a namespace is a resource location, like `file:`.

**An icon has at most 64 frames**, because every frame is a character of its
own out of the 6,400 that icons, screens and HUDs share. A longer GIF keeps its
first 64 and says so; a strip that claims more is drawn as its first frame.
`fps` goes no higher than 20, which is once a tick — nothing the server sends
changes faster than that. `animation:` is for a strip or a GIF, not a `grid:`
sheet.

**Where an animated icon moves, and where it does not.** This matters, so here
it is plainly. The server animates an icon by sending the next frame's
character, which means an icon moves only in text that is **sent again as time
passes**:

- a scoreboard, a tab list, a hologram or a menu that shows
  `%rpengine_icon_mypack:dance%` through PlaceholderAPI — each refresh asks
  again and gets the frame that is showing now, so it moves as fast as that
  plugin refreshes;
- a plugin's own text redrawn with `Icons.characterNow` or `Icons.formatNow`.

It does **not** move in anything sent once. A chat message, an item name, a
sign, a book, a dialog, `/rp say`: those are drawn once and show the **first
frame** for good. `:mypack:dance:` in chat is the first frame, and so is
`Icons.format`.

That is a choice, and this is why. Nexo and Oraxen animate a glyph in the
client instead, with a replacement for the game's text shader that recognises a
special colour and flips through the frames itself — which moves everywhere,
chat included. RP Engine does not ship a text shader, because a pack can carry
only one, and ResourcePack AI Studio's packs (which can be sent to the same
players) already replace that shader for their own overlays and player heads.
Whichever pack was on top would silently break the other's, and the one that
lost would look like a bug nobody could find. Picking frames on the server
cannot collide with anything.

A frame's width is how far the text after it moves along, and the game measures
it to the last pixel drawn in that frame. So a frame narrower than the others
nudges what follows it. Draw every frame across the same width — a pixel in the
far column at the lowest alpha you can save is enough — if that matters.

`loop: false` plays once and stays on the last frame, **timed from when the
server started**: there is no moment a frame-picking server can call "when you
looked", so a one-shot icon has played by the time most people see it. It is
there for the icon that should settle — a fill that ends full — rather than for
an effect.

### Glyphs from Nexo and Oraxen

Their glyph files load as they are, from `glyphs/`:

| Theirs | Ours |
|---|---|
| `texture` · `height` · `ascent` | `file` · `height` · `ascent` |
| `rows` · `columns` (multi-bitmap) | one icon per cell, `<id>_1` to `<id>_N` |
| `reference` · `index` | that cell of the sheet it names, in the same file |
| Oraxen `animation: {frames, fps}` | `animation`, the whole strip |
| Nexo `gif` · `frame_count` | `gif` · `animation.frames` |
| `placeholders`, Oraxen `chat.placeholders` | `aliases` |
| `permission`, Oraxen `chat.permission` | `permission` |

Their animated glyphs move where ours do and not in chat — see above for why.
What is not carried is named in a warning: tab completion, a fixed `char`, a
font of their own, `is_emoji`, a GIF's `offset`, and placeholders on a
multi-bitmap glyph (it became several icons, and a placeholder cannot type all
of them).

### Rank tags

A rank tag is the badge in front of a player's name — a rounded red OWNER, a
gold VIP — for a chat prefix. It is an icon whose picture the build **draws**
from a `tag:` block instead of reading a PNG:

```yaml
# fonts/ranks.yml
owner:
  priority: 100            # who wins when a player holds several; see below
  tag:
    text: OWNER
    background: "#e53935"  # quote it: a bare # starts a YAML comment
    face: gloss
    icon: crown
    animation: glint
```

Everything else about it is an icon's: one codepoint (one per frame when it is
animated), `:mypack:owner:`, `%rpengine_icon_mypack:owner%`, `aliases`,
`permission`. Its size is the drawing's, so `file`, `gif`, `grid`, `animation`
and `height` beside `tag:` are ignored with a warning; `ascent` still wins over
the centred one it takes by default.

A tag is a kit of parts rather than one layout: a shape, a face, a frame round
it, an effect on the words, an icon, and an animation, each a choice.

| `tag.` field | Default | What it does |
|---|---|---|
| `text` | required | The words, at most 24 characters, set in five-pixel block capitals (lower case is set as capitals). A character the font has not got is left out, with a warning |
| `shape` | `round` | `rect`, `round`, `pill`, `chamfer` (cut corners), `arrow` (pointed right end), `ribbon` (notched ends) or `slant` |
| `face` | `flat` | `flat`, `gloss` (a lit top half), `panel` (dark inside a bright frame: give it a `rim`), `stripes`, `dither` or `sparkle` |
| `background` | `"#d9413b"` | The tag |
| `background-2` · `background-3` | none | Stops of a top-to-bottom gradient after the background |
| `border` | the background, darker | The outline; `none` for no outline |
| `rim` | none | A second ring just inside the border |
| `lip` | `false` | A darker bottom edge, so the tag stands up off the line |
| `text-color` | `"#ffffff"` | The letters |
| `text-fade` | none | A colour the letters fade into, top to bottom |
| `accent` | none | Everything from the first `+` on, in this colour: VIP+ |
| `effect` | `shadow` | On the letters: `shadow` (under them), `drop` (under and right), `outline`, `outline+shadow` or `none` |
| `effect-color` | the background, darker | The outline's or the shadow's colour |
| `icon` | none | An icon of the tag set, by name: `crown`, `star`, `shield`, `hammer`, `chat`, `dot-red` and over a hundred more |
| `icon-style` | `cell` | `cell` (its own square inside the tag), `inline` (beside the words) or `tile` (a square of its own before the tag) |
| `icon-fill` | the background, darker | The cell's or the tile's colour |
| `padding` | `2` | Columns of face either side of the words, up to 12 |
| `animation` | `none` | `glint` (a shine sweeps across), `rainbow` (the letters cycle colours), `twinkle` (stars on the face) or `pulse` (the border breathes) |
| `scale` | `1` | 1 to 4: every pixel drawn that many times over |
| `offset` | `0` | Pixels above (negative: below) centred on a chat line, in the game's own GUI pixels whatever the `scale` |

A colour is `"#rrggbb"`, `"#rgb"` or one of the game's sixteen names (`red`,
`dark_red`, `gold`...). A mistake costs the field rather than the tag: it is a
warning and the default. Only a tag with no `text`, or one too big for a glyph
(256 pixels either way), is refused.

**The default tag is 9 pixels tall, exactly one line of chat** — an outline, a
row of face and five-pixel capitals each side — so it never overlaps the lines
around it. An outline effect or a lip makes it taller.

**An animated tag is sixteen frames at ten a second, played by the server**, as
every animated icon is (see above): the tab list, a scoreboard or anything else
that redraws shows it play, and a chat line, sent once, shows its first frame.
A pulse with no border has nothing to light and is a still tag.

**The drawing is ResourcePack AI Studio's rank tag kit, pixel for pixel**, so a
tag designed there comes out the same written here. Studio can also set a tag
in the game's own font or an uploaded one, and make its face of a block
texture; a tag like that reaches a server from Studio already drawn (and plays
its animation everywhere, chat included), and written here it is told, and
drawn in the block capitals or a flat face instead.

**Wearing one.** Codepoints move when content is added (see above), so a
prefix that stores a tag's character breaks on some later reload. Every tag has
a permission instead, `rpengine.tag.<namespace>.<id>` (a `/` in the ID is a
`.`), which nobody holds by default — ops included. Give it to a group in your
permissions plugin, and print `%rpengine_tag%` where the prefix goes: it is the
character of the tag the player wears, the one with the highest `priority`
among those they hold (an ID breaks a tie), and empty for none.
`%rpengine_tag_id%` is which one.

**Several at once.** `slot: badge` (letters, digits and `_`, not `id`) puts a
tag in a slot of its own, with its own winner: `%rpengine_tag_badge%` and
`%rpengine_tag_id_badge%`. A tag with no slot is in the main slot, which is
what `%rpengine_tag%` prints, so a rank can sit before the name and a badge
after it. `%rpengine_tags%` is every slot's winner, highest priority first,
a space between. A slot no tag names prints the placeholder as typed.

## Screens and HUDs

A custom GUI and a HUD overlay are the same trick as an icon, scaled up: the
picture is one enormous glyph, drawn into text the game already renders, with
negative space in front to slide it into place.

```yaml
# screens/menus.yml
shop:
  file: shop           # assets/textures/gui/shop.png
  container: chest_9x6 # which real container it opens as
  # height, ascent and offset are worked out from the container. State them
  # only for art that is not laid out the usual way.
```

**Draw your sheet 256×256 with the vanilla window art centred on it**, and say
which container it was drawn for. That is the whole contract, and everything
else follows from it: a five-row chest window is 176×204, so it is inset 40
across and 26 down, so the backdrop needs an ascent of 39 and a shift of 48.
Nothing to state and nothing to tune.

**`container:` has to be the one the art was drawn for.** It is not just how
many slots the screen has — it is what positions the picture. Declaring a
five-row sheet as a six-row chest puts the whole screen 9 pixels out.

**Draw outside the window freely.** A title plate above it, a border around it,
a character leaning on it: the placement keys off the window region, not off
where your ink happens to reach, so decoration outside the window does not move
the window.

**The word "Inventory" disappears** from every container screen while a bundle
holds any custom GUI. The client draws that label itself and draws it *after*
the title, so a backdrop cannot cover it, and the open-screen packet carries
nothing that would move it. Blanking `container.inventory` in a language file is
the only lever, and it is global: the player's own inventory loses the word too.
That is a property of the key rather than a choice.

```yaml
# huds/overlays.yml
mana:
  file: mana
  slot: action_bar     # action_bar | boss_bar
  height: 64
  ascent: 32
  offset: 0
```

`/rp screen mypack:shop` and `/rp hud mypack:mana` open and draw them.

**A HUD drawn in ResourcePack AI Studio** (a shader object, with labels, bars
and live values) ships as the JSON Studio exports, named by `json:` instead of
a picture:

```yaml
# huds/huds.yml
hud:
  json: mypack/huds/hud.json   # under the content folder, like a dialog's json:
```

The file is the overlay exactly as a Studio push carries it, so it is drawn the
same way: its runs, their colours, its `{placeholders}`. Its glyphs and its core
shader are in the pack's `resourcepack/` folder (with the version overlays the
shader needs), and Studio's exporter writes both. A value can carry icons from
the pack (`engine.icons().character(...)`): the engine measures every icon at
its real width, so the runs after it still land where they were drawn. Draw an
icon's rightmost column, even with one barely visible pixel, because the game
measures a glyph to its last inked column and the engine measures the cell.

Such a HUD can go on either surface, and its `slot` is chosen in Studio. A boss
bar HUD needs **Paper** when its picture lives in a font of its own (the JSON's
`font`): Spigot's boss bar takes only legacy text, which cannot name a font, so
there the picture goes missing and the spacing characters draw as boxes. The
action bar works on both.

**A run can go without its drop shadow.** The game draws every line of text a
second time, first, a quarter as bright and one GUI pixel down and to the right,
which smears flat art and pixel lettering. `"shadow": false` on an entry of the
JSON's `runs` sends that run with `shadow_color: 0`, which the client draws
transparent. Absent (or `true`) keeps the shadow, so nothing written before
changes. It needs Minecraft 1.21.4 (where `shadow_color` arrived) and Paper,
because Spigot's chat components have no field for it: a HUD with such a run is
sent through Adventure as JSON, on either surface. Anywhere else the run keeps
its shadow.

**A GUI is a real container wearing a picture.** The rows and the slots are
vanilla's; only the backdrop is yours, so `container:` has to name one the game
actually has. Anything else is refused at load with the list in the message,
rather than becoming a command that silently does nothing.

**Icons, screens and HUDs share one number line.** They are one mechanism with
three names, so allocating per kind would hand the same codepoint to an icon
and a screen — and that failure is a chat message drawing a full-screen GUI
across somebody's view.

The `offset:` is negative space, built from powers of two, so any shift is at
most nine characters rather than one per pixel. Without it a backdrop starts
where the title text starts, which is not where the window is.

## Scoreboards

A scoreboard is the sidebar on the right of the screen: a title, up to fifteen
lines, and if you ask for one, a background of your own behind them.

```yaml
# scoreboards/main.yml
main:
  title: "&a&lSURVIVAL"
  lines:
    - "%rpengine_tag% &f{name}"
    - ""
    - "&7Balance"
    - ":mypack:coin: &e{coins}"
    - ""
    - "&7Players online"
    - "&f{online}&7/{max_online}"
    - ""
    - { text: "&8play.example.com", align: center }   # or right
  background:                # leave it out for the game's own grey box
    color: "#10121a"
    opacity: 78              # percent
    radius: 3                # rounded corners, 0 to 16, smoothed
    padding: 5               # room round the text; or [top, right, bottom, left]
    border: "#3b82f6"        # an outline, with border-width: and border-opacity:
    header: "#1d4ed8"        # a band of another colour behind the title
    stripe: "#3b82f6"        # a stripe down the left edge, with stripe-width:
  update: 20                 # ticks between fills, 1 to 1200. Default 20
  width: 0                   # the narrowest the text may be, in pixels
  worlds: [lobby]            # leave it out for every world
  permission: myserver.vip   # leave it out for everybody
  priority: 0                # the higher wins where a player could see several
  auto: true                 # false shows it only by command or plugin
```

**A line is ordinary text.** `&` colour codes, `&#rrggbb`, the tags
`<red>`, `<#fa4943>`, `<bold>` and `<gradient:#9055FF:#13E2DA>`, a Text
Effect (`<fx:fire>`), an icon or rank tag as `:pack:name:`, and placeholders:
the built-in `{name}`, `{world}`, `{online}`, `{max_online}`, `{ping}`,
`{health}` and the rest, anything a plugin publishes with `Overlays.set`, and
PlaceholderAPI's as `%placeholder%` when the server has it. Each player's is
filled in for them, every `update` ticks; an animated icon moves at that rate.
An empty line is a gap.

**A player sees one scoreboard at a time**: what `/rp scoreboard show` or
`Scoreboards.show` set for them, otherwise the highest-`priority` one that
shows in their world and whose `permission` they hold, otherwise none.
`/rp scoreboard auto` ends what `show` set. `/rp scoreboard toggle` hides a
player's own, and it stays hidden across worlds and restarts until they bring
it back.

**It is sent to that player alone**, as packets, so your server's own
scoreboard, its teams and other plugins' name tags are left as they were. Two
plugins both drawing a sidebar still fight over the one sidebar a screen has.

**The background is drawn by the pack**, so players need it loaded. It grows
and shrinks with the text, and its right edge is the game's own, a pixel in
from the edge of the screen. Its width comes from measuring each line: exact
for Minecraft's own letters and for this server's icons, an estimate for other
alphabets and for another pack's glyphs, and a line measured short leaves the
panel that far out of place. A translucent background comes out as the colour
you wrote for a player on default settings; one who has set Text Background to
Everywhere sees the game's own box through it.

For the game's own gray box with rounded corners and nothing else, write
`color: "#000000"`, `opacity: 50` and a `radius`. A big radius wants more
`padding`; the panel keeps at least six tenths of the radius clear above and
below the text whatever the padding says, so the game's own box stays inside
the curve.

Your own picture works too. It is cut into nine, corners kept and the rest
stretched, so one small PNG fits any size:

```yaml
quests:
  title: "&6&lQUESTS"
  lines: ["&fDaily", " &7Mine 64 stone"]
  background:
    texture: board           # assets/textures/gui/board.png
    slice: 5                 # how much of each edge is corner; or [top, right, bottom, left]
    padding: 7
```

A logo is an icon in the title: give the icon a `height:` taller than a line
and an `ascent:` that lifts it, and it stands above the panel.

**Minecraft 1.20.3 and newer** for the background and for hiding the numbers.
On an older server a scoreboard is shown in the game's own box with the red
numbers down its right, and everything else works. A Bedrock player is sent
the lines without the background.

Each verb has its own node: `rpengine.scoreboard` (the list, and parent of the
rest), `rpengine.scoreboard.show`, `.hide`, `.auto` and `.toggle`, and
`rpengine.scoreboard.others` to aim one at somebody else. All op by default
except `toggle`, which every player has.

## Boss bars

A boss bar is a line of text at the top of the screen with a bar under it.
Here it is not tied to a mob: it is text of your own, filled in for each
player, with a bar that follows any number you give it.

```yaml
# bossbars/main.yml
event:
  text: "<gradient:#9055FF:#13E2DA>Mining Festival</gradient> &7ends in &f{festival_left}"
  progress: "{festival_progress}"   # 0 to 1, 75%, or a fraction like {health}/{health_max}
  color: purple              # pink, blue, red, green, yellow, purple, white. Default white
  style: solid               # solid, or 6, 10, 12 or 20 notches. Default solid
  bar: true                  # false draws the text and no bar
  update: 20                 # ticks between fills, 1 to 1200. Default 20
  worlds: [lobby]            # leave it out for every world
  permission: myserver.vip   # leave it out for everybody
  priority: 0                # the higher sits nearer the top
  auto: true                 # false shows it only by command or plugin
  background: "#10121a"      # a box behind the words. A scoreboard's fields
  if: "{level} >= 10"        # shown only while this holds
```

**The text is ordinary text**, everything a scoreboard line can hold: `&`
color codes, `&#rrggbb`, `<gradient:...>`, a Text Effect, an icon or rank tag
as `:pack:name:`, the built-in placeholders, anything a plugin publishes with
`Overlays.set`, and PlaceholderAPI's as `%placeholder%`. The game centers it.

**`progress:` is how full the bar is**, read again every `update` ticks after
its placeholders are filled in: a number from 0 to 1, a percentage (`75%`), or
a fraction (`{health}/{health_max}`, `%quest_done%/%quest_total%`). While it
is not a number (a placeholder nobody has set yet) the bar stays where it was.
Leave it out for a full bar.

**`bar: false` is the text alone**, for a row of counters or a timer at the
top of the screen. The game always draws a boss bar's bar, so the pack blanks
the white bar's art and a text-only boss bar is sent white. That is every
white boss bar a player with your pack sees, another plugin's included, so
give those another color. It needs Minecraft 1.20.2 or newer; on an older
server the bar is drawn, white and empty.

**`background:` is a box behind the words**, as wide as they are for each
player. It is written as a scoreboard's is (`color`, `opacity`, `radius`,
`padding`, `border`, `stripe`, `texture`, `slice`; `header` is a scoreboard's
only). `padding` is 5 at the sides, and 3 above and below the letters, or 2
when the bar is drawn, which starts right under them. The top boss bar has
three pixels above its letters before the edge of the screen. The box is part
of the pack, so a player without it sees missing characters, as with an icon.
On a 1.19.4 server the words are sent with no box, which that game drew over
them.

**`boxes:` is several side by side**, in place of `text:`, `gap:` pixels apart
(4). Each is text, or `text:` with its own `background:` and `if:`. One with no
`background:` wears the boss bar's; `background: false` gives it none. One
whose text comes out empty is left out, and the row stays centered.

```yaml
mine:
  bar: false
  background: "#141019"
  boxes:
    - ":mypack:pick: &fDepth &#ffd45e{y}"
    - { text: ":mypack:lamp: &cLamp low", if: "{lamp} < 20", background: "#3a1016" }
```

**`rotate:` is several that take turns**, in place of either: a list of text,
`text:` with `ticks:` and `if:`, or `boxes:` with the same. Each is up for
`rotate-every:` ticks (100) unless it says, and one whose `if:` does not hold
is skipped.

**`if:` is a dialog's condition language** (`{level} >= 30`,
`perm:my.node`, `&&`, `||`, `!`), read again every `update` ticks. A boss
bar's own holds for one shown by command too, unlike `worlds:` and
`permission:`.

**One can be shown for a time**: `/rp bossbar show <id> [player] <seconds>`, or
`/rp bossbar announce <id> <seconds>` for everybody, whoever joins meanwhile
included (`stop` ends it). While it runs, its text and `progress:` print
`{time_left}` (seconds), `{time_clock}` (`1:30`) and `{time_progress}` (1 down
to 0).

**A player sees several at once**, stacked, unlike a scoreboard: every boss
bar that shows in their world and whose `permission` they hold, the highest
`priority` at the top, plus the ones `/rp bossbar show` or `BossBars.show`
added and less the ones `hide` took away. `/rp bossbar auto` ends both.
`/rp bossbar toggle` hides all of a player's own, and they stay hidden across
worlds and restarts until they bring them back.

**Each is that player's own boss bar**, so a mob's `boss-bar:`, a skill's
`barcreate` and other plugins' boss bars are left as they were and sit in the
same stack. For a layout or text placed anywhere on the screen, draw a HUD in
Studio and give it the `boss_bar` slot instead (see above). It takes the top
row, and a player's boss bars step down under it.

Each verb has its own node: `rpengine.bossbar` (the list, and parent of the
rest), `rpengine.bossbar.show`, `.announce`, `.hide`, `.auto` and `.toggle`, and
`rpengine.bossbar.others` to aim one at somebody else. All op by default
except `toggle`, which every player has.

## Dialogs

A dialog is the screen a server opens on a player — 1.21.6 and newer. Unlike a
screen above, it is not a container wearing a picture: it is a real menu the
client draws, with real buttons that run real commands.

```yaml
# dialogs/menus.yml
welcome:
  title: Welcome                   # drawn at the top
  body:                            # lines under it
    - Glad you made it.
    - Pick somewhere to start.
  columns: 2                       # how many buttons sit side by side
  can_close_with_escape: true
  after: seamless                  # seamless (the default) | close | none | wait_for_response
  buttons:
    - label: Spawn
      command: spawn               # the PLAYER runs it, with their permissions
      tooltip: Back to the middle
      width: 150
    - label: Shop
      console: warp shop {player}  # the CONSOLE runs it (0.2.41+)
    - label: The wiki
      url: https://example.com
```

`/rp dialogs` lists them and `/rp dialog mypack:welcome` opens one.

**`/rp edit mypack:welcome`** (0.3.22+) opens one in Studio's dialog editor,
laid out from what is written here. What you send back is kept in
`dialogs/welcome.studio/`: the editor's document, each page's JSON and, in
`pack/`, the art, which is added to your pack. The entry becomes a `json:` one
pointing there, with what you wrote kept above it as comments. The folder is
replaced on every send, so change it in the editor rather than by hand.

The title, the body, and a button's label and tooltip take MiniMessage
(0.3.19+): `title: "<gradient:#9055FF:#13E2DA>Welcome, {player}</gradient>"`, or
a body line with a `<click:>` and a `<hover:>` in it.

**A `console:` button** runs its command as the console, with the dialog's
placeholders filled for whoever clicked (`{player}` is them). It is for a
command the dialog should give and the chat should not: the button sends
`/rp click <key>`, never the command, and the engine runs the command that key
names only for a player whose shown dialog holds exactly that click
(`rpengine.click`, which everybody has, gates nothing else). A `json:` dialog
names its keys under `console-commands:`, which is what Studio's export writes
for its **Run as console** action:

```yaml
shop:
  json: mypack/dialogs/shop.json   # a click in it runs "rp click f56969d3"
  console-commands:
    "f56969d3": "warp spawn {player}"
```

The key is any lower-case letters and digits; Studio's is a hash of the
command, so a dialog left open across a reload runs what it showed or nothing.

**Several commands on one button** (0.2.51+): a list under `console:` or
`command:`, up to 16, run in order and stopping at the first that fails. A
`command:` list sends `/rp run <key>` (`rpengine.run`, which everybody has),
and the engine runs each command as that player, with their own permissions,
under the same check as `/rp click`. Under `console-commands:` a key's value
holds its commands one per line (`"give {player} bread\ngive {player} torch"`);
whether they run as the console or the player is the click's to say
(`rp click` or `rp run`), never the key's.

**What a dialog does after a click** is `after:`. `seamless`, the default since
0.2.6, keeps it on the screen exactly as it is until the engine has answered
the click: a dialog the click opens (`rp dialog`, `rp page`, a dialog's own
command, another plugin's) takes its place with nothing in between, and when
none comes the engine closes it. A command that belongs to another plugin is
answered before it runs, so whatever that command opens arrives after the
close rather than being shut by it. `close` closes at once, so a dialog the
click opens comes after a glimpse of the world; `none` stays open, and is
drawn again once a `console:` button or a `command:` list has run (0.2.57+), so
its placeholders and `if:` pieces show what the commands changed; and
`wait_for_response` shows the game's "Waiting for Server" screen until the
engine answers, which it does for every click it hears.

A seamless dialog does not pause a single-player game (`pause: true` wants
`close` or `wait_for_response`), and a click the server never hears (`url:`,
or a command a proxy handles itself, such as `/server`) leaves it open; Escape
closes it. A notice with no button gets a Done that closes it. A `json:` dialog
whose file says `"after_action": "none"` can be closed the same way with
`close-after-click: true` beside `json:`.

**Hide button** (0.2.93+): `hide-button: true` hides the button at the bottom of
a dialog with one button or none (the hidden one then closes it, as Done
would). **It is still there**: the game opens no dialog without one, so it is
sent two pixels wide with no words and the pack's sprite shader throws it away.
Esc still presses it, so does a click on those two pixels at the bottom middle,
the empty strip it sat in stays, and a player without the pack sees a sliver.
With two or more buttons it does nothing and is warned about; on a `json:`
dialog it is warned about too (give the file's button an empty label and a
width of 2). The shader goes into a bundle only when one of its dialogs asks,
in the `rpai_dialog_v*` overlays, as Studio ships it for a dialog whose footer
is "None".

**A dialog can have a command of its own**, so players open it themselves:

```yaml
shop:
  command: shop                    # /shop opens it on whoever types it
  permission: myserver.shop        # optional: only for players who have it
  title: Shop
  ...
```

`/shop` opens the dialog on the player who typed it, and `/shop Steve` opens it
about Steve — the word after the command is `{target}` (below). Nobody needs
`/rp dialog` for it, which is a staff command. A command is one word: `a-z`,
`0-9`, `_` and `-`, up to 32. A name the server already has — another plugin's
command or alias — is left to that plugin: the dialog goes without, the console
says so once, and `/rp dialogs` shows it. A dialog pushed from Studio carries
the command it was given there.

**A dialog can be about somebody.** Write `{target}` — or any name — anywhere a
dialog has words or a command, and say what it is when you open it:

```yaml
punish:
  title: Punish {target}
  buttons:
    - label: Mute 1h
      command: mute {target} 1h
      tooltip: Mute {target} for an hour
```

```
/rp dialog mypack:punish target=Steve Admin
```

opens it for Admin, titled "Punish Steve", with a button that runs
`mute Steve 1h`. The player goes last; leave it out and it opens for whoever
typed it: `/rp dialog mypack:punish target=Steve`. (Before 0.1.71 the player
came straight after the id, and that order is still read.) A name the command did not give is
filled the way an overlay's is — `{player}` and the other built-ins describe
the player the dialog is SHOWN to, and PlaceholderAPI answers the rest when it
is installed. A name nothing knows is left as written.

**A placeholder can choose.** `{mode?off:Disabled|on:Enabled}` becomes the words
after the value `mode` has — `Enabled` when it is `on` — and the LAST entry when
it matches none of them or has no value at all, so write the default last. The
entries are `value:words`, split by `|`; the words may be anything but a brace.

**A dialog can keep settings for each player.** Declare them under `vars:`, each
with every value it may take, and a button can set one with `/rp var`:

```yaml
settings:
  title: "Sidebar: {show_sidebar?off:Hidden|on:Shown}"
  vars:
    show_sidebar: ["on", "off"]
  buttons:
    - label: "Turn it {show_sidebar?off:on|on:off}"
      command: "rp var show_sidebar {show_sidebar?off:on|on:off}"
```

`/rp var <name> <value>` sets the value for whoever runs it and opens the dialog
they were looking at again, now showing it — so that button flips the setting
and the screen updates in place. Every player may run it (a click on a dialog is
theirs), but it only accepts a name the dialog they were last shown declares,
and only one of the values that dialog lists: a setting some other dialog on the
server declares cannot be set from this one. Settings are kept on the player and
survive restarts. Your other plugins read them as `%rpengine_var_show_sidebar%`,
and a dialog as `{show_sidebar}` like any other placeholder.

**A setting never stands in for a real value.** A placeholder is answered by the
values the dialog was opened with, then by what plugins published, the built-ins
and PlaceholderAPI, and only then by the player's own settings. So a player
cannot make `{level}` read 99 by setting `level`, and a piece hidden behind it
stays hidden. Give a setting a name of its own: one called `level`, `world` or
the name of a PlaceholderAPI placeholder always shows that value instead.

Quote `on`, `off`, `yes` and `no`: unquoted, YAML reads them as true and false.
Under `vars:` an unquoted one is read back as `on` or `off`, which is nearly
always what was meant; in a command or a label it is not.

Studio does all of this for you when you give a switch, slider, stepper,
checkbox, segmented control or dropdown a **player setting**: it draws every
state of the control and puts all of them in a choice, so each player sees
theirs.

**A piece of a Studio dialog can be there only for some players.** Give it
conditions in Studio ("Show when") — a player setting or any placeholder
compared with a value, or a permission the player has or lacks — and RP Engine
0.2.2 leaves it out for anybody they do not hold for: its picture, its words,
its items and its clicks, which a player cannot run by typing them either. Two
vaults behind a segmented control, the second also behind `vaults.vip`, is the
shape it was made for.

**A click on a dialog's picture has a sound you choose.** The game makes no
sound for a click on a dialog's text (only its buttons click), so RP Engine
plays `dialogs.click-sound` from config.yml when one reaches the server. A
dialog can ask for its own, and for its own per command:

```yaml
shop:
  json: shop.json
  click-sound: { sound: block.note_block.chime, volume: 0.5, pitch: 1.5 }
  click-sounds:
    - { command: "rp page mypack:shop.ranks", sound: entity.experience_orb.pickup }
    - { command: "buy {item}", sound: "" }        # this click is silent
```

`click-sound: ""` silences the whole dialog. A sound is any sound event, the
game's or one a pack adds; volume is 0 to 1 and pitch 0.5 to 2, and each is the
game's click (0.25 and 1) when left out. A command in `click-sounds:` is
matched the way a page link is: whole, with or without its slash, and a
`{placeholder}` in it stands for whatever was filled in. Footer buttons are the
game's own and always click by themselves. Studio's **Click sound** fields
write exactly this.

**A dialog can have pages.** Make each page a dialog of its own and turn
between them with `/rp page`:

```yaml
# dialogs/settings.yml
settings:
  title: Settings
  after: none                      # stay up until the next page replaces it
  body: [Pick what to change.]
  buttons:
    - label: Audio
      command: rp page mypack:settings_audio
    - label: Close
      command: rp page close       # what closes it, now that a click does not
settings_audio:
  title: Settings - Audio
  after: none
  body: [Music and sounds.]
  buttons:
    - label: Back
      command: rp page mypack:settings
```

`after: none` is what makes the turn smooth. Under the default, `close`, the
game shuts the dialog the moment the button is pressed, and the player sees the
world — and their cursor jump to the middle — until the next page arrives.
Under `none` the page they were on stays up until the next one takes its place.
The cost is that a button no longer closes the dialog by being pressed, so give
the one that should `command: rp page close`; Escape still closes it at once.
A dialog under `after: none` does not pause the game either: the game refuses
one that pauses and stays open, so `pause:` is off there unless you say
otherwise — and saying otherwise is warned about and ignored.

`/rp page <id>` opens that dialog for whoever runs it, with the values the one
they were looking at was opened with — so `{target}` survives the turn — but
only when that one has a button, or a click in its body, running exactly that
command: a player reaches a page the way the dialog lets them and no other.
Every player may run it, for the reason they may run `/rp var`. Prefer it to a
`dialog:` button between your own dialogs, which names the next one by its
registry id: until the next restart that id does not exist, and the game refuses
the whole dialog holding the button over it.

A dialog made in Studio with pages arrives the same way: its first page is
`studio:<id>` and every other page `studio:<id>.<page>`.

**After a restart, those page turns stop asking the server.** A server gives
every player its dialogs as it starts, and a page the player already has opens
on the client at once. So when the server has started since a dialog was last
loaded, the engine sends its `rp page` links as the game's own
`minecraft:show_dialog` by id instead, and the datapack it writes carries them
that way too. It does this only for pages with nothing per-player in them
(nothing in `{braces}`, which only the engine can fill as a page opens), and
only while every page the player could reach that way is exactly the copy the
server started with; anything else stays an `rp page`, which always works.
`/rp dialogs` says which dialogs' pages turn instantly. You write `rp page`
either way.

**One button is a notice, two are a yes/no, three or more are a grid.** You do
not choose which; the count does, because those are the only three shapes the
game has and they differ in nothing else.

A button does exactly one thing, and it is named by the key rather than by an
`action:` beside a `value:` — `command:`, `suggest:`, `url:`, `copy:` or
`dialog:` (another dialog's id). A button with none of them still closes the
screen, which is what an Ok button is.

**A dialog needs Minecraft 1.21.6.** Below it the definitions still load and
`/rp dialogs` still lists them, and it says why nothing opens. A screen —
a container wearing a picture, above — is the older way to do the same job and
works everywhere.

**Opening a dialog does not normally need a restart.** On supported
Mojang-mapped servers the engine decodes the JSON with the game's own codec and
sends a direct dialog, including multiline text. Other servers use an inline
command, with a registered id as a last fallback for content that cannot be
carried inline. `/rp reload` reads edited definitions before you open them.

The engine also writes a datapack in the level folder. A restart registers its
ids for references from other datapacks and `show_dialog` actions by name.

`/minecraft:reload` does not register these ids. A reload rebuilds the reloadable half of a
datapack — recipes, advancements, loot tables, tags — and the dialog registry
is not in that half; it is built with the world, like biomes. A dialog added to
a pack the server has already read and enabled is still missing after a reload,
and the game says `Can't find element ... in registry 'minecraft:dialog'` until
the next start. Nothing reloads on your behalf either, and it would not help if
it did.

### The Quick Actions key

Minecraft 1.21.6 added a Quick Actions key, G unless a player rebinds it.
`quick-action:` puts a dialog on it; with several on it, G shows a list.

```yaml
hub:
  title: "Hub for {player}"
  quick-action: true             # G opens the dialog itself
warps:
  title: Warps
  quick-action:
    mode: launcher               # G opens a button that opens it fresh
    label: Warps                 # the name in the key's list (default: name)
```

The key is the client's: pressing it opens a copy of the dialog the player was
sent as they joined, and the server is never told. **`direct`** (the default,
and `true`) draws each player's copy for them as they join, so `{player}`, a
live head and PlaceholderAPI values show what was true then, until they join
again; the player is not in a world yet, so a placeholder about where they are
is empty and a `perm:` condition is false. Its clicks work as usual. Paper
only. **`launcher`** puts a one-button screen on the key whose button runs
`/rp quick <id>`, which opens the dialog drawn fresh. A dialog with a
`permission:` or the player's own items in it, and every dialog on Spigot, uses
the launcher. The key is a datapack (`world/datapacks/rpengine_quick`), so a
change takes a restart; the console says when one is owed.

### Anything this format does not have

Minecraft's dialog format is bigger than the keys above — inputs, item bodies,
five types, more every release — and re-declaring all of it here would be a
second copy of somebody else's schema, out of date on the first snapshot. So
there is a door out:

```yaml
# dialogs/menus.yml
future:
  json: mypack/dialogs/raw.json    # a path inside the content folder
```

The file is the `minecraft:dialog` object, written as the game documents it,
and the engine transports it without reading a field of it. Use it for anything
the keys above cannot say.

A dialog exported from Studio as a file can go here as it is, and opened this
way it gets everything a synced one does: its `{placeholders}` filled, its live
heads, bars and inventory slots. The file is read once as it loads and sent on
one line with its escapes written out, which is the same JSON to the game.
Studio's ItemsAdder export writes these files for you, ready to copy in.

### Drawing one

The buttons are the game's own widgets and the pack cannot move them — but a
dialog's title, its body lines and every button's label are TEXT, and text can
be a font glyph. So a pack can put a full picture in the body and a piece of
drawn art in each button's label, and what comes back is a screen that looks
nothing like Minecraft with buttons that still work. That is what a dialog built
in Studio is: the picture rides the resource pack, the JSON rides here.

**A Studio dialog can show the player's own inventory.** Its slots arrive empty,
and as the engine opens the dialog it puts in what that player is holding: each
item's picture (from an icon font the pack carries), its count, and its own
tooltip — on Paper the whole item, on Spigot its name and lore. An item of the
pushed pack's own is drawn as itself — the pack carries its picture, and the
dialog says which one is whose by the stack's `custom_model_data` string — and
any other item wearing a model of its own (another plugin's) is drawn as a
question mark, with its real tooltip. The
inventory is the one at the moment the dialog opens. Nothing has to be declared
for this; it is in the dialog Studio sends. It can show their ender chest the
same way.

**And the items in it can move.** When Studio's "Players can move items" is on,
every slot's click runs `/rp slot <slot>` as the player — `inv/0`-`inv/35` their
inventory (0-8 the hotbar), `ender/0`-`ender/26` their ender chest. The first
click picks a stack up and lights its slot, the second puts it down there
(merging with the same item, swapping with a different one), and the engine
opens the dialog again with the items moved. Every player may run it, and it
moves only their own items and only between slots the dialog they were shown has
that exact click for. A plugin can refuse a move with `DialogSlotMoveEvent`.

**A Studio dialog can show three more containers**, each at the size of its
grid, up to 104 slots:

- `item` — **a backpack**: the item the dialog was opened from with a `dialog:`
  action. What is put in it is kept on the item, so it goes where the item
  goes. Only one at a time opens (a stack of five would copy one set of contents
  five times), nothing that has been a backpack goes inside one, and the open
  one cannot leave the player's inventory until it closes.

  ```yaml
  backpack:
    material: PAPER
    model: backpack
    actions:
      right_click:
        - dialog: studio:backpack
        - cancel: true
  ```

- `player.<name>` — storage kept on each player, their own, across restarts: a
  vault. Every dialog naming the same storage shows the same items.

  Neither of these two takes a container: no shulker box or bundle (even an
  empty one), no item carrying a block's inventory, no backpack and no storage
  piece picked up full. And each holds at most 256 KiB of items as the engine
  stores them, which is the whole grid of named, enchanted items with lore and
  room to spare; a move that would go past it does nothing. Both keep one
  container from holding a whole server's worth of items, which is big enough
  to disconnect whoever is sent it.
- `api.<name>` — a plugin's own, registered with `dialogs().container(name, …)`
  (see `API.md`).

The engine also takes out any item tooltip naming an item this server's version
of Minecraft does not have, which the game would otherwise refuse the whole
dialog over. A hand-written dialog gets the same protection.

## 3D shader objects

A 3D shader object is a picture a core shader draws in the world: a black hole,
a portal, a ball of fire, a bomb that goes off. Its code lives in a resource
pack (Studio builds one; any pack that draws objects through an item model the
same way works), and RP Engine places it as an item display and **drives** it:
which state it shows, where it is, how it is turned and how big it is. Every
one of those is animated smoothly by the client. Needs Minecraft 1.21.4 or
newer on the server and a client on a version the pack draws objects for.

An object pushed from Studio is already known as `studio:<id>`. A file here
either defines one, or adds sequences to one:

```yaml
# objects/bombs.yml
nuke:
  model: rpai:shader3d_0       # the item model that draws it
  size: 3                      # diameter in blocks, as placed
  states: [idle, detonate]     # state 0, 1, ... as the object's code numbers them
  sequences:
    drop:
      - state: idle
      - move: {by: [0, 22, 0]}                     # no `over`: at once
      - wait: 10                                   # ticks; or 0.5s
      - move: {by: [0, -22, 0], over: 2.5s, ease: in}
      - sound: {name: entity.generic.explode, volume: 16, pitch: 0.5}
      - size: {to: 40, over: 2s}
      - move: {by: [0, 17, 0], over: 2s}
      - state: detonate
      - wait: 45s
      - remove

extras:
  for: studio:portal           # adds sequences to an object that exists already
  sequences:
    open:
      - state: opening
      - turn: {yaw: 90, by: true, over: 2s, async: true}
      - size: {times: 2, over: 2s}
```

**States** are the object's looks. Entering one starts its clock, so a
one-shot (an explosion, a portal opening) plays once from its start for
everybody watching, and the code can blend out of the state before it. A state
left alone for three minutes is shown as finished.

**Steps** run in order:

| Step | Does |
|---|---|
| `state: name` | enter a state (nothing if it is already in it) |
| `replay: name` | enter it, or start it again if it is already in it |
| `seed: 0-15` | a number the code may use to vary its look |
| `move: {to: [x,y,z] \| by: [x,y,z], over, ease, async}` | `to` is measured from where the object was when the sequence began, `by` from where it is |
| `turn: {yaw, pitch, roll, by, over, ease, async}` | degrees; a missing axis stays; `by: true` adds |
| `size: {to \| times, over, ease, async}` | diameter in blocks, or a multiple |
| `wait: time` | ticks (`40`) or seconds (`2s`) |
| `sound: {name, volume, pitch}` | played at the object |
| `command: "..."` | run by the console; `{x} {y} {z} {world} {size}` are the object's |
| `settle` | show the current state as finished |
| `remove` | take it away |
| `restart` | back to the first step (once a tick at most) |

A move, turn or resize holds the sequence until it is done, unless it says
`async: true`. `ease` is `linear`, `in`, `out` or `in_out` (the default).

Commands: `/rp objects` lists them; `/rp object spawn <id> [size] [x y z]`
puts one down in front of you, or at those coordinates (the only form the
console can use; a command block can use every verb); `state`, `replay`, `play`, `stop`, `move`, `turn`,
`size`, `seed` and `remove [all]` act on the one nearest you (for `state` and `play`, the nearest that has
that state or sequence), and `move` and
`turn` take `~` for "where it is". Each verb has its own permission,
`rpengine.object.<verb>`, all granted by `rpengine.object`.

## Recipes

```yaml
# recipes/gems.yml
ruby_cube:
  type: shaped              # the default
  result: mypack:ruby_cube  # a content id, or a vanilla material
  amount: 1
  pattern:
    - "RRR"
    - "RRR"
    - "RRR"
  keys:
    R: mypack:ruby          # a space in the pattern means an empty slot

ruby_from_cube:
  type: shapeless
  result: mypack:ruby
  amount: 9
  ingredients: [mypack:ruby_cube]

sapphire_from_lapis:
  type: smelting            # blasting | smoking | campfire | stonecutting
                            # (smithing, brewing and anvil are below)
  result: mypack:sapphire
  ingredient: LAPIS_LAZULI
  experience: 0.5
  time: 100                 # ticks; defaults to vanilla's own per type
```

**Ingredients and results can be either.** A content ID matches that exact item
— an ordinary diamond will not satisfy a recipe calling for `mypack:ruby`, even
though a ruby is a diamond underneath. A vanilla material name matches loosely,
the way a vanilla ingredient should. `minecraft:diamond` is the material too.
A third spelling, **a vanilla potion**, is the material, a slash and the potion
type: `potion/awkward`, `splash_potion/healing`. It is what a brewing recipe
usually starts from.

**An ingredient may be several items**, any of which will do: `"mypack:iron_head
| mypack:gold_head"` (quoted). Shaped and shapeless recipes only. When the
result is an item made of `parts:`, each ingredient that is one of a slot's
options fills that slot, so one recipe makes every combination.

### Smithing, brewing and anvils

```yaml
ruby_sword:
  type: smithing
  template: NETHERITE_UPGRADE_SMITHING_TEMPLATE
  base: mypack:obsidian_sword
  addition: mypack:ruby
  result: mypack:ruby_sword
  copy-data: true           # the default: carry the base's enchantments, wear and trim

ruby_trim:
  type: smithing_trim       # no result: the base comes out trimmed
  template: mypack:ruby_template
  base: mypack:ruby_chestplate
  addition: AMETHYST_SHARD
  pattern: minecraft:silence

ruby_tonic:
  type: brewing
  base: potion/awkward      # the bottle slots
  ingredient: mypack:ruby_dust
  result: mypack:ruby_tonic

sharpen:
  type: anvil
  base: mypack:dull_blade   # the left slot; one is used
  addition: mypack:whetstone  # optional; without it the right slot must be empty
  addition-amount: 1
  result: mypack:sharp_blade
  cost: 3                   # levels; defaults to 1

mend_ruby_sword:
  type: anvil
  base: mypack:ruby_sword
  addition: mypack:ruby
  repair: 25%               # per ruby, or a number of durability points
```

**A smithing recipe matches the item, not its condition.** The base of an
upgrade is usually something somebody has been using, so a worn or enchanted
`mypack:obsidian_sword` still counts — an exact match would refuse it. The
result is always the recipe's own item, with the base's enchantments, wear and
trim carried across unless `copy-data: false`. Before 1.20 the smithing table
has two slots, so the template is not asked for; trim recipes need 1.20.

**A trim's pattern** is needed from 1.21.5, where the recipe names it. Leave it
out and a vanilla trim template stands for its own (`SENTRY_ARMOR_TRIM_...` is
`minecraft:sentry`); a custom template needs one written. Before 1.21.5 the
game takes the pattern from the template, so only a vanilla trim template
trims anything there and `pattern` is ignored.

**Brewing needs Paper.** Bukkit has no brewing recipe; Paper adds yours to the
game's own brewing table, so it brews exactly as vanilla brewing does. On
Spigot the load says how many brewing recipes were left out.

**An anvil recipe is the engine's own** — there is no anvil recipe in the game.
It costs `cost` levels, uses one of the base and `addition-amount` of the
addition, and wears the anvil the way vanilla use does. A repair mends the base
by `repair` for every `addition-amount` of the addition, using as many as it
takes, as a vanilla material repair does. Take the result with the mouse; the
number keys and dropping do nothing on an anvil recipe.

### Replacing a vanilla recipe

```yaml
better_sticks:
  type: shapeless
  result: STICK
  amount: 8
  ingredients: [OAK_PLANKS]
  replaces: minecraft:stick   # or a list; a bare name means minecraft:
```

**`replaces:` takes the named recipes off the server while yours is
registered**, and puts them back when it goes (a reload, or the plugin
stopping). Without it, a recipe with the same grid as a vanilla one does not
win: both match, and the game picks one. Any recipe type can replace any
recipe, so a shaped recipe can stand in for a smelting one.

The id is the one `/recipe give` lists and the recipe book uses, which is not
always the item's name: `minecraft:iron_ingot_from_smelting_raw_iron`, and a
few change between versions. An id the server has no recipe for is a warning
at load, naming it. A recipe that fails to register replaces nothing, so the
vanilla one keeps working.

**A recipe ID is not a content ID.** It lives outside the ID space, so a recipe
may be called `ruby_cube` while an item is called `ruby_cube` — which is the
first thing anybody writes. Two recipes still cannot share a name.

Recipes are removed from the server when the plugin unloads and before every
reload. A recipe deleted from a content pack stops working immediately, rather
than lingering until a restart.

## Errors

Two levels, because they have different blast radii:

- A bad **definition** is skipped, with an error naming the file and the key.
  The rest of the namespace still loads. One typo in one item should not cost
  a server everything else in the pack.
- A bad **namespace** aborts that folder whole: no `pack.yml`, a folder name
  that is not a legal namespace, a `pack.yml` that is not a YAML map, or a
  namespace already claimed by another source. Nothing from it is registered.

Other packs are unaffected either way. A failing pack never stops a working
one loading.

**Errors are collected, not thrown.** A load returns a report of everything
that went wrong across every pack, so a server owner fixes ten problems in one
pass rather than restarting ten times.

## Text Effects

A Text Effect makes text move, burn or shine. It is a function in the pack's
text shader keyed to ONE exact colour, so any text drawn in that colour wears
it, whoever sent it. The engine builds the shader into each bundle whose
namespaces have effects, for every Minecraft version it has a shader for (the
server's own version in the base, the rest in overlays), and writes nothing at
all for a bundle without any.

```yaml
# text-effects/effects.yml
fire:
  preset: blaze                 # one of the 32 ready-made ones: /rp effects presets
rainbow:
  name: Rainbow                 # what /rp effects calls it; the key if absent
  preset: spectrum
wobble:
  pad: [0, 3, 0, 3]             # room to draw outside the letter: left, top, right, bottom (0-12)
  glsl: |
    vec4 effect(Fx f) {
        float y = sin(f.t * 4.0 - f.o.x * 0.4) * 1.5;
        return inkShadow(vec3(1.0, 0.9, 0.3), G(f.p - vec2(0.0, y)), G(f.p - vec2(1.0, 1.0 + y)));
    }
shimmer:
  file: mypack/text-effects/shimmer.glsl   # the same, from a file; the path is from the content folder
```

Write one into text with `<fx:fire>Flame Sword</fx>`: in an item's `name:` and
`lore:`, an action's messages, a mob's name, a storage title, `/rp say`, and in
chat for players with `rpengine.chat.effects.all` or
`rpengine.chat.effects.<name>`. A bare name is a content folder's effect
before a Studio one; `<fx:mypack:fire>` and `<fx:studio:fire>` choose. Without
`</fx>` an effect runs to the end of the text, and a second tag ends the
first. A tag that names no effect is left as written.

**The colour is the effect**, which is what makes it work from any plugin
(`/rp effects` lists each one's), and also its two catches: a colour code
inside an effect (`&c`) is that colour and no effect, and a player whose pack
lacks the effect sees near-white text.

**Each effect keeps its colour for good**, in
`plugins/RPEngine/text-effect-ids.properties`, because an item named in it
carries the colour for as long as the item exists. Colours are handed out from
the top of the space down (Studio's go from the bottom up, and are avoided).
A pack can tell 32 apart.

**Code is held to the rules and nothing more.** The function gets `Fx f`
(`f.p` the pixel in the letter, 0-8; `f.q` its pixel centre; `f.o` the
letter's place; `f.g` the pixel's place on screen; `f.t` seconds; `f.w` the
letter's ink width) and may call `G(p)`, `N4`, `N8`, `inkDist`, `h1`-`h3`,
`vnoise`, `fbm`, `hsv`, `over` and `inkShadow`. No uniforms, textures,
`#define`, `while` or `discard`, every `for` bounded at 48 or less, 8000
characters at most: code that breaks a rule is left out with the reason. There
is no compiler on a server, and a text shader that does not compile makes the
game refuse the whole pack, so try code in Studio first, which compiles it.

**One text shader per screen.** A player's game draws one pack's text shader.
A Studio pack with its own shader objects or Text Effects, stacked over the
server's bundle for one player, wins for that player, and the other way round.
Another plugin's text shader is merged as usual (`shaders.merge`).

Text standing in the world (holograms, text displays, signs, name tags) wears
the effect too, inside its letters only: an effect that draws outside its
letters, like flames, is cut off at their edge there.

## VFX

A VFX is a spell or ability effect drawn in the world out of glowing sprites,
played where a player stands, facing the way they face. Needs Minecraft 1.21.4
or newer; below that nothing plays and the pack carries none of it.

```yaml
# vfx/spells.yml
frost:
  preset: frost_nova            # one of Studio's ten: /rp vfx presets
  name: Frost Nova              # what /rp vfx calls it; the preset's name if absent
burst:
  file: mypack/vfx/burst.json   # a Studio recipe; the path is from the content folder
spark:
  recipe: { duration: 30, layers: [ { type: motes, kind: streak, start: 0, end: 20, burst: 40 } ] }
```

A `.json` file in `vfx/` that is a recipe on its own (it has `layers`) is one
effect named after the file, which is what downloading a VFX's recipe from
Studio gives you. Play one with `/rp cast <name> [player] [options]` (loops, conditions, speed,
scale, follow and the rest are on the VFX docs page), end them all with
`/rp cast stop`. A recipe's optional `loop: [start, end]` is the stretch of
ticks a loop repeats.

**A recipe is cleaned by Studio's rules**, a port of Studio's cleaner, and what
it changed is reported at load. The player and the sprite painter are ports of
Studio's too, held to Studio's output by a test, so an effect plays in game as
it plays in Studio's preview. The engine paints every sprite a bundle's effects
draw into that bundle, under `rpai_vfx:` (the same names a Studio pack uses), so
there are no image files to ship.

A sprite is an item display. An effect stops starting new motes once it has
240 sprites alive (its layers are not held to that), and
`vfx.max-sprites` in config.yml (4,000 by default, 0 for no limit) caps how
many are alive across the server: past it the oldest effects end. Nothing is
persistent.

## Transitions

A Transition covers a player's screen, holds while the server does something
(a teleport, a match starting), and uncovers it. There is no `transitions/`
folder: a Transition is drawn by shader code only Studio writes, so they come
from Studio packs (a sync, a Studio zip in `content/`, or the pack this server
publishes), named `studio:<id>`. `/rp transitions` lists them and
`/rp transition <name> [player|@a] [holdTicks]` plays one
(`rpengine.transitions`, `rpengine.transition`, and
`rpengine.transition.others` to play one on somebody else). It plays only for a
player holding the pack it came in. To run something while the screen is
covered, use the API (`engine.transitions()`, API.md).

## Reserved

`minecraft` and `realms` cannot be namespaces. Content there would write an
`item_model` that resolves to vanilla assets and fail as a missing texture,
which is untraceable back to here.
