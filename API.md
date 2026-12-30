# Building against RP Engine

For plugin developers. If you are a server owner writing content, you want
[`FORMAT.md`](FORMAT.md) instead.

## Getting in

Everything hangs off the plugin instance.

```java
RPEnginePlugin engine = (RPEnginePlugin) Bukkit.getPluginManager().getPlugin("RPEngine");

engine.items();     // custom items
engine.models();    // studio models, and the rigs standing in your worlds
engine.blocks();    // custom blocks: which one stands somewhere, placing one
engine.liquids();   // custom liquids, and which one a player is in
engine.emotes();    // emotes and stances
engine.puppets();   // player figures with nobody behind them
engine.vehicles();  // vehicles, and the ones standing in your worlds
engine.mobs();      // custom mobs: spawn one, animate one, give an egg
engine.skills();    // mob skills: add a mechanic, condition or targeter; cast one
engine.shaderObjects(); // 3D shader objects: place them and drive them
engine.armor();     // 3D armour sets, and putting them on people
engine.cosmetics(); // hats, backpacks, wings: worn over armour, in slots of their own
engine.sounds();    // custom sounds
engine.music();     // background music
engine.scoreboards(); // scoreboards: show one, hide one
engine.bossBars();  // boss bars: text at the top of the screen, with a bar you move
engine.icons();     // icons, and putting one into a piece of text
engine.textEffects(); // Text Effects, and writing a piece of text in one
engine.vfx();       // VFX: play one where somebody stands
engine.transitions(); // Transitions: cover a screen, do something, uncover it
engine.overlays();  // HUD overlays: show one, hide one, feed it values
engine.dialogs();   // dialogs: open one, feed it values, read player settings
engine.packs();     // the built packs as files, and players who have them from elsewhere
engine.registry();  // everything this server holds, by id
engine.registration(); // and how to put content of your own into it
```

Add `softdepend: [RPEngine]` to your `plugin.yml` so you load after it.

**Everything in `ai.resourcepack.engine.api` is supported. Nothing in
`ai.resourcepack.engine.core` is**, and anything there may change in any
release, including a patch.

## IDs

One `namespace:path` ID for everything, and it is a Minecraft resource
location. `ContentId.parse` answers empty rather than throwing, so an ID out of
somebody's config is a message rather than a stack trace.

```java
ContentId ruby = ContentId.parse("mypack:ruby").orElseThrow();
```

**Store IDs, never the things they resolve to.** An icon's codepoint moves when
content changes, and an item's model is derived from its ID — the ID is the
only stable reference in the system, and everything else is derived from it at
the moment it is needed.

## Items

```java
Optional<ItemStack> stack = engine.items().create(ruby);
Optional<ContentId> what = engine.items().idOf(player.getInventory().getItemInMainHand());
boolean isRuby = engine.items().is(stack, ruby);
```

Identity lives in the stack's persistent data, not its name or model — an item
renamed in an anvil is still itself, and a vanilla diamond somebody called
"Ruby" is still not one.

`create` is main thread only, like everything that touches an `ItemStack`.
`ids()` and `info()` are safe from any thread.

### Items made of parts

```java
Items items = engine.items();
ItemStack pick = items.create(ContentId.of("tools", "pickaxe").orElseThrow()).orElseThrow();
pick = items.withParts(pick, Map.of(
        "head", ContentId.of("tools", "gold_head").orElseThrow(),
        "handle", ContentId.of("tools", "birch_handle").orElseThrow())).orElseThrow();
Map<String, ContentId> parts = items.partsOf(pick);   // {handle=tools:birch_handle, head=tools:gold_head}
```

For an item with `parts:` in its definition. `withParts` returns a changed
copy (slots you leave out keep what they had), or empty when the stack is not
an item made of parts, the slot is not one of its own, or the part is not one
of that slot's options. `partsOf` always answers every slot, with the first
option for a slot never set. `ItemInfo.parts()` lists the slots and their
options. Only the look and the record change; name, lore and stats are yours.

### Tooltips from code

```java
ItemStack ticket = new ItemStack(Material.PAPER);
ticket = engine.items().withTooltip(ticket, "golden_ticket").orElse(ticket);
```

Puts a Studio Tooltip (`golden_ticket` or `studio:golden_ticket`) on any stack,
not only a custom item's, so a plugin decides which stacks wear which picture:
two papers with different `custom_model_data` can wear two Tooltips. A changed
copy, with the Tooltip in place of the name and lore and the game's own lines
hidden; the rest of the stack is kept. Empty below Minecraft 1.21.5, when no
Studio pack the server holds has that Tooltip, or when the server's item
parser refuses the result. Main thread only.

### A tooltip's values

```java
ItemStack sword = player.getInventory().getItemInMainHand();
engine.items().withTooltipValues(sword, Map.of("damage", "14", "level", "3"))
        .ifPresent(player.getInventory()::setItemInMainHand);
```

A Tooltip drawn in Studio with `Damage: {damage}` in its words shows each
stack's own `damage`. `withTooltipValues` returns a changed copy that says the
values given: the ones it already carried are kept, and a `null` value takes
one off again, back to the item's `tooltip-values:` or the value typed in
Studio. It works on a custom item whose definition names a Tooltip and on any
stack dressed by `withTooltip`. Empty when the stack wears no Tooltip the
server still holds, below Minecraft 1.21.5, or when the server's item parser
refuses the result.

`tooltipValues(stack)` reads back what that stack carries: only the values set
on it, not the item's or the Tooltip's defaults.

A value is plain text in the Tooltip's own color: formatting codes are dropped,
a character Minecraft's default font lacks is drawn as `?`, and a value too
long for its line is cut short with an ellipsis. Main thread only. RP Engine
0.3.11 or newer.

## Models

```java
engine.models().place(location, "golem", PlaceOptions.defaults());
engine.models().itemFor("golem", ItemOptions.defaults());
engine.models().near(location, 16);      // what is standing around here
engine.models().at(entity);              // is this entity part of a rig?
engine.models().at(entity).ifPresent(model -> model.play("wave", true)); // play on a placed model
```

`place(Location, String, ...)` stands up a Studio model. A content folder's
model is an item's `place:` block, and is put down by naming the item:

```java
ContentId tree = ContentId.parse("christmas:tree").orElseThrow();
engine.models().place(location, tree, PlaceOptions.defaults().placer(player));
```

That is exactly what a player placing the item does: the hitbox, seat, light,
solid block, storage, states, an animated rig if the model has animations, and
the item's `place` actions (run as the placer, when there is one). It stands in
the block containing the location and is saved with the chunk. The yaw is used
as given rather than snapped by the piece's `facing`, and `scale()` multiplies
the item's own `place: scale`, so 1 is the size the pack asked for. A placer
fires `ModelPlaceEvent` first. Empty comes back when the item has no `place:`
block, the block is not empty or already holds a model, or a listener
cancelled it. `remove` on the placement takes it apart the way a punch does,
dropping the item (or the pack's `drop:`) when asked to.

A `Placement` is a handle on a rig that is standing in a world: it can be
asked what it is, told to play an animation, and removed. `playhead()` is
how far into its animation it is, for keeping something else on its clock.

`bind(entity, model)` puts a model on an entity that is not ours, such as an
NPC, and `animate(entity, name)` plays on a model put on that way. **`animate`
answers false for a model standing in the world**, because nothing is wearing
it: for one of those, including the hitbox a right-click hands you, it is
`at(entity)` and `play` on the placement, as above. `play(name, true)` starts
the animation over even if it is already running.

`bind(entity, model, scale, audience)` (0.2.92) spawns every part hidden and
shows it only to those players, for a scene staged for some of them; hide the
host yourself with `setVisibleByDefault(false)`. `move(host, to, glideTicks)`
moves a host and the model it wears exactly, keeping the parts on (they ride
it as passengers, and a plain teleport of a ridden entity is refused on some
servers); with an invisible display as the host and a move every tick, it is a
model you can fly along a path.
`animationLength(model, name)` and `animationLoops(model, name)` describe a
model's animations for a timeline, and `seek(host, seconds)` moves a bound
model's playhead without restarting what it plays.

What a pack's `place:` block said is a `ModelInfo`, read-only. Beside the
facing, scale, seat, light and the rest, `storage()` is the container the piece
is, as a `StorageSpec` (type, rows, title, sounds), or empty; `jukebox()` the
disc player it is (volume, pitch, permission, the model it wears while playing);
and `states()` the looks a click cycles it through, with `nextState`, `lightIn`
and `solidIn` answering what each index means. The engine handles all of them
on a right-click; a `ModelInteractEvent` cancelled before that leaves the piece
as it was. `grow()` is what it turns into over time; growing fires neither
`ModelBreakEvent` nor `ModelPlaceEvent`, because nobody broke or placed
anything.

### Sitting somebody down

```java
engine.models().sit(player, bench);     // false if they are already sitting or riding
engine.models().isSeated(player);       // on a chair, a seat bone, or sit()
engine.models().stand(player);          // get them up
```

`sit` sits a player at a place the way a chair does, with no model needed: a
`/sit` command, a bench that is only blocks, a cutscene. The location is the
surface they sit on and its yaw is the way they face. It asks `ModelSeatEvent`
like any other seat, and they get up by sneaking. A vehicle's seat is not one
of these. Since 0.2.82.

## Custom blocks

A custom block is a real block in the world, so Bukkit's own `BlockPlaceEvent`
and `BlockBreakEvent` fire for it like any other. What the API adds is the
question those events cannot answer: is this block one of the pack's, and
which one.

```java
Blocks blocks = engine.blocks();
ContentId ruby = ContentId.parse("mypack:ruby_ore").orElseThrow();

blocks.at(block);                 // Optional<BlockInfo>: the custom block standing here
blocks.idAt(block);               // just its id
blocks.is(block, ruby);           // is it this one?
blocks.stateAt(block);            // "facing=north,lit=true", or "" for a block with one state
blocks.place(block, ruby);        // put one here, replacing what stands there
blocks.setProperty(block, "lit", "true");   // change one property, keep the rest

@EventHandler
public void onBreak(BlockBreakEvent event) {
    if (engine.blocks().is(event.getBlock(), ruby)) {
        quests.mined(event.getPlayer(), "ruby");
    }
}
```

`place` is a plain set: no event fires, no item is taken, no sound plays and
the neighbours are not updated. It returns false when there is no such block or
the pack has no state left for it. `setState` and `setProperty` return false
for a shaped block (a stair, a slab, a door), whose state is the game's own
block data. `BlockInfo.with(state, property, value)` works a state out without
touching the world. Since 0.2.82.

A block's `drops:` are on its `BlockInfo`: `info.dropsIn(blocks.stateAt(block).orElse(""))`
is what breaking it there would roll (each an `EntityDrop`: item, min, max,
chance), empty when its `drops:` do not cover that state and it gives `drop()`
or itself. `stateDrops()` is every entry as written. Since 0.2.89.

## Liquids

```java
engine.liquids().ids();               // every liquid
engine.liquids().info(id);            // its base, effect and damage
engine.liquids().at(location);        // the liquid whose pool this place is in
engine.liquids().of(player);          // the liquid this player is in right now
```

`at` asks about the pool, so a bridge over the acid answers too. `of` is
stricter: in a pool and actually wet, as the engine last saw it (it looks once
a second). `PlayerLiquidEvent` reports the moment that changes. Since 0.2.82.

## Emotes

```java
engine.emotes().play(player, "wave", List.of());   // solo
engine.emotes().play(lead, "hug", List.of(other)); // with a cast
engine.emotes().stop(player);
engine.emotes().isEmoting(player.getUniqueId());
engine.emotes().playing(player);                   // Optional<String>: which one (0.2.82)
```

**An emote with a cast moves the people it names.** If your plugin plays one,
it is your job to have asked them — the engine's own `/emote` command does
that through an invitation, and `play` does not.

`EmoteResult` carries a typed reason rather than a sentence, so you write the
words in your own palette and your own language.

### Putting a rig on somebody yourself

```java
engine.emotes().wear(player, "rowing");  // and again to swap, null to take off
engine.emotes().face(player, 90f);       // point the body; null follows their look
```

`wear` is the movement-set machinery with the movement taken out: the rig
follows its wearer, moving does not end it, and **you** decide what it wears
rather than their legs deciding. Calling it again swaps without restarting the
session. `Emotes.BUILT_IN_SITTING` and `BUILT_IN_STANDING` are two stances
every pack has without authoring one, so a seat can dress somebody on a pack
that ships no emotes at all — it still needs a baked rig for that player,
because a rig is their skin.

`seek(player, seconds)` moves a worn rig's clock. Called every tick with a
`Placement.playhead()`, it keeps the rig posed at the same moment as that
model's animation, which is how a vehicle keeps its paddler's arms on the
paddle: the two are written as one animation and would drift apart on two
clocks.

An emote can come from a content folder now, not only from a push
(`FORMAT.md`, "Emotes"), and the engine bakes the rigs it plays on itself, so a
plugin that ships emotes in its own content folder gets them played on every
player's own skin with no Studio in the picture. The rig for somebody who has
never joined before is the default figure until the next build.

`face` exists because a carried body and a carried camera are different
questions. A worn rig normally turns with its wearer's look, which is right for
somebody walking; it is wrong for a passenger, whose body belongs to whatever
they are riding while their head is their own. Pass the direction the seat
points, **every tick** — a vehicle turns — and `null` to hand the rig back to
their look. It only moves a rig that arrived through your `wear`, so somebody
who was already mid-emote when they sat down keeps it.

### Puppets: a rig with nobody behind it (0.2.92)

`engine.puppets()` stands up player-shaped figures that a plugin owns
outright: a cutscene's actors, a quest-giver, a statue that waves. A puppet is
the same rig an emote uses, posed by the same arithmetic from the same
keyframes, but nothing moves it except you.

```java
Puppets puppets = engine.puppets();
String skin = puppets.skin("guard", pngBytes, false).orElse(null); // kept and always baked
puppets.bake();                       // once, after registering a batch: rebuilds the rigs pack

Puppet guard = puppets.spawn(feet, PuppetOptions.builder()
        .skin(skin)                   // or puppets.skinOf(player.getUniqueId())
        .audience(List.of(viewer))    // only these players see it; leave out for everyone
        .name("§eGuard")
        .build()).orElseThrow();
guard.play("wave", 0, 1, null, 4);    // an emote by name, from 0 s, speed 1, own loop, 4-tick blend
guard.move(next, 2);                  // every tick for a walk: glides over 2 ticks
guard.look(30f, 10f);                 // head on top of the animation: right 30, down 10
guard.hold(false, new ItemStack(Material.IRON_SWORD));
guard.remove();
```

`glow(true)` outlines it; `anchor()` is an entity that moves with it, for
`VfxOptions.follow` and the like. `engine.emotes().keyframes(name)` hands back
any emote's keyframes in the same shape, for showing it elsewhere exactly as it
plays.

`play(PuppetAnimation, ...)` takes keyframes instead of a name, in an emote
file's own shape (`animators` by bone, plus `root`), so a pose drawn in Studio
plays without being installed. **A skin is baked, so a new one waits for
`bake()`**; until then the puppet wears the default rig, and `ready(key)` says
which. Needs baked rigs (1.21.4+, `emotes.rigs` on): `available()`. Puppets
draw no cape, shadow or props.

### A prop that turns because its wearer moved

An emote can carry models (`props` in FORMAT.md), and a prop that names one
of the model's animations plays it on the emote's clock. A wheel should not:
it turns because the wearer moved, not because time passed. So a plugin may
drive one prop's clock itself, by distance:

```java
clock += board.groundSpeed() / topSpeed * TURNS_AT_TOP / 20.0;   // seconds of a one-turn-a-second `roll`
engine.emotes().seekProp(rider, "skate_right", clock);
engine.emotes().seekProp(rider, "skate_left", clock);
```

`seekProp` moves that prop's animation to exactly that time every tick, loop
wrap included, and holds it off the emote's clock from then on. It survives a
swap to another emote carrying the same prop id, so the wheel does not jump
because the wearer changed pose. It is `animation-follows-speed` for a thing
that is worn rather than ridden, and the rollerskates are what it was written
for.

### Carrying a rig on a seat of your own

A worn rig follows its wearer by being teleported every tick, which the client
glides toward. For a rider moving fast on something the engine does not own —
a ride, a vehicle of your own — that glide is a rig trailing its seat. The
alternative is to mount the rig's displays on the seat, so the client draws
them wherever the seat is:

```java
int[] ids = engine.emotes().passengerEntityIds(rider);   // bones, carried models, hands
double lift = engine.emotes().rigOriginOffset();         // blocks above the feet
```

Every one of those displays is anchored at one point, `rigOriginOffset()`
above the rider's feet, so put your seat's passenger position there. Read the
number rather than copying it: it follows the size the engine draws a player
at, and a copy is a rider who floats or sinks after an update.

**Mount them with a passengers packet, not `addPassenger`.** The engine goes
on teleporting every display every tick, and a Bukkit teleport of a passenger
dismounts it first. A client-side mount is unaffected: a client that got the
packet draws the rig on the seat, and one that did not sees it where the
engine put it. A passengers packet is the vehicle's WHOLE list, so include
whoever really sits there, send it again when the server sends its own
(somebody getting on or off), and send it to a player who starts seeing the
seat. A client skips an id it does not have, so one list is safe for
everybody — the wearer is never sent their own hands.

**The list changes.** Putting a rig on spawns every display, and a swap to an
emote carrying different models spawns those again. `EmoteRigSpawnEvent` fires
each time, once the change is complete, with the new ids:

```java
@EventHandler
public void onRig(EmoteRigSpawnEvent event) {
    Seat seat = seats.of(event.getPlayer());
    if (seat != null) seat.mount(event.getPassengerEntityIds());
}
```

It fires for every rig, not only the ones you put on, so check the player is
yours. When the rig comes off, `EmoteEndEvent` fires and the displays are gone.

## 3D armour

```java
ContentId santa = ContentId.parse("christmas:santa").orElseThrow();

engine.armor().ids();                                 // every set: content folders' and Studio pushes'
engine.armor().info(santa);                           // its name and which pieces it has
engine.armor().create(santa, ArmorPiece.HELMET);      // one piece, as an item
ArmorResult result = engine.armor().wear(player, santa); // the whole set, now
engine.armor().wearing(player);                       // which set each worn piece belongs to
engine.armor().strip(player);                         // every 3D piece off
```

A set from a content folder is named `namespace:path`; one a Studio push
brought is `studio:<id>`. Both are worn the same way.

**A piece is an item, and wearing it is all it takes.** Each piece is paper
carrying the piece's art and an `equippable` naming its slot, so it goes on by
hand like armour, and the engine draws whatever anybody has on. `wear` is a
convenience for putting all four on at once; it is the same code
`/rp armor wear` runs. What was in a slot is handed back to the player, into
their inventory or at their feet when it is full, and
`ArmorResult.displaced()` lists it, so a plugin that wants to keep somebody's
own armour while they are in a costume can take it back out. A slot the set has
no piece for is left alone. `strip` takes off only 3D armour, and the pieces it
returns are not given to anybody.

`ArmorResult` carries a reason (`WORN`, `UNKNOWN_SET`, `UNSUPPORTED`) rather
than a sentence. 3D armour needs Minecraft 1.21.4 or newer; below that
`available()` is false and `wear` and `create` refuse.

The helmet is drawn by the game on the head and so is right on every client
with no help. The rest is display entities posed on the limbs by the engine,
which a viewer sees a moment behind the wearer's own movement, and which the
wearer does not see of themselves unless they ask (`/rp armor self`). A set
pushed from Studio has its art in that push's pack, so only somebody holding
that pack sees it drawn; a content folder's set is in the server's own pack.

Main thread only, except `available`, `ids` and `info`.

## Cosmetics

```java
ContentId hat = ContentId.parse("shop:top_hat").orElseThrow();

engine.cosmetics().ids();                    // every cosmetic the content folders define
engine.cosmetics().info(hat);                // its name and slot
engine.cosmetics().mayWear(player, hat);     // whether their permissions allow it
engine.cosmetics().wear(player, hat);        // on, replacing whatever was in its slot
engine.cosmetics().wearing(player);          // slot -> cosmetic
engine.cosmetics().remove(player, "head");   // one slot off; returns what was there
engine.cosmetics().clear(player);            // everything off
```

A cosmetic is worn, not held: nothing goes into an armour slot or the
inventory, and what somebody wears is kept on the player across rejoins.
`wear` does not check permissions, so a shop or wardrobe plugin decides who may
have what and asks `mayWear` when it wants the engine's answer
(`rpengine.cosmetic.wear.<namespace>.<path>`, or `rpengine.cosmetic.all`).
One cosmetic per slot; slots are whatever names the content uses.

Drawn the way 3D armour is drawn for a client the shaders do not cover:
display entities posed on the limbs. Needs Minecraft 1.21.4 or newer; below
that `available()` is false and `wear` refuses.

Main thread only, except `available`, `ids` and `info`.

## Sounds

```java
engine.sounds().play(player, id);       // only this player hears it
engine.sounds().playAt(location, id);   // everybody nearby hears it here
engine.sounds().playFrom(entity, id);   // everybody nearby hears it follow this entity
engine.sounds().stop(player, id);       // end it early for this player
```

All three use the sound's declared category, volume and pitch; overloads let
you replace volume and pitch. `playFrom` is the moving-source form for engines,
creatures and anything else where a fixed coordinate would leave the sound
behind. `stop` ends a sound for one player however it was played, which is how
a track gives way to the next. Playing and stopping are main thread only;
`ids()` and `info()` are safe from any thread.

A stereo file plays in stereo, at full volume, wherever it was played from:
Minecraft only places a mono sound in the world. So music and interface sounds
suit `play`, and anything heard from a spot suits a mono file. See FORMAT.md.

## Music

```java
Music music = engine.music();
music.play(player, id);     // a piece from its first track, until stopped
music.skip(player);         // on to the next track
music.stop(player);         // end it; the player's place music comes back
music.playing(player);      // the piece playing for them, if any
music.track(player);        // and the track
```

`play` beats the music of wherever the player is standing, so a boss fight can
start its own and `stop` it when the boss dies, and the area's music picks up
again. `ids()` and `info()` are safe from any thread; the rest are main thread
only. See FORMAT.md for how a piece is written and where it plays by itself.

## Scoreboards

```java
Scoreboards scoreboards = engine.scoreboards();
scoreboards.show(player, id);          // this one, wherever they are, until reset
scoreboards.reset(player);             // back to the scoreboard of where they are
scoreboards.setHidden(player, true);   // none at all, until shown again
scoreboards.showing(player);           // the one they are being shown, if any
```

A scoreboard's lines print the values you publish with `Overlays.set`, as a
HUD's do: `engine.overlays().set(player, "coins", "1,250")` fills `{coins}`
the next time that player's scoreboard is filled in. `ids()` and `info()` are
safe from any thread; the rest are main thread only. See FORMAT.md for how one
is written.

## Boss bars

```java
BossBars bossBars = engine.bossBars();           // 0.3.9+
bossBars.show(player, id);            // this one too, wherever they are, until hide or reset
bossBars.show(player, id, 600);       // for 600 ticks, then it goes by itself (0.3.17+)
bossBars.announce(id, 600);           // to everybody for a time, joiners included (0.3.17+)
bossBars.hide(player, id);            // take one away, even one that shows itself
bossBars.reset(player);               // back to the boss bars of where they are
bossBars.setHidden(player, true);     // none at all, until shown again
bossBars.showing(player);             // the ones they are being shown, top to bottom
```

A player can have several at once. A boss bar's text and its `progress:` print
the values you publish with `Overlays.set`, so that is how a plugin moves one:
a boss bar written with `progress: "{wave_progress}"` follows
`engine.overlays().set(player, "wave_progress", "0.4")` the next time it is
filled in (its `update:`, a second by default). One shown for a time prints it
as `{time_left}`, `{time_clock}` and `{time_progress}`. `ids()`, `info()` and
`announce()` are safe from any thread; the rest are main thread only. See
FORMAT.md for how one is written.

## Vehicles

```java
engine.vehicles().spawn(location, id);       // park one, ready to get into
engine.vehicles().of(player);                // the vehicle they are in
engine.vehicles().at(entity);                // is this thing part of a vehicle?
engine.vehicles().near(location, 16);        // nearest first
engine.vehicles().loaded();                  // every one in a loaded chunk
engine.vehicles().isRiding(uuid);            // safe from any thread
```

`spawn` asks `VehicleSpawnEvent` first and answers empty when a plugin cancels
it; `Vehicle.remove()` fires `VehicleRemoveEvent` while the vehicle is still
whole, which is the moment to read what you kept in its `data()` (both 0.2.82).

A `Vehicle` is a handle on one standing in a world, occupied or not: what it
is, where it is going, who is aboard, and the switches a plugin turns.

```java
Vehicle car = engine.vehicles().of(player).orElseThrow();
car.speed();                    // blocks per second, negative in reverse
car.states();                   // MOVING, TURNING, AIRBORNE, IDLE ...
car.driver();                   // Optional<Player>
car.occupants();                // driver first, then in seat order
car.seat(other, 1);             // put somebody in seat 1
car.eject(other);               // and take them out
```

**Fuel, breakdowns, ignition keys, pit lanes — anything that stops a vehicle
going — is `setEnabled`.** A disabled vehicle ignores its driver, coasts to a
halt where it is and stays there; it still falls if it was in the air and
still floats if it was on water, and people get in and out of it as normal.
The flag is written on the chassis, so a car that ran dry is still dry after
a restart.

```java
NamespacedKey fuel = car.key(this, "fuel");

@EventHandler
public void onState(VehicleStateEvent event) {
    // Burn only while it is actually going somewhere.
    if (event.entered(VehicleState.MOVING)) burners.add(event.vehicle());
    if (event.left(VehicleState.MOVING)) burners.remove(event.vehicle());
}

// once a second
for (Vehicle vehicle : burners) {
    int left = vehicle.data().getOrDefault(fuel, PersistentDataType.INTEGER, 0) - 1;
    vehicle.data().set(fuel, PersistentDataType.INTEGER, Math.max(0, left));
    vehicle.setEnabled(left > 0);
}
```

`data()` is the chassis's persistent data — the tank, the owner, the price
paid — and it survives everything the vehicle survives. `uniqueId()` is the
chassis's id and is the one stable key: seats and the model are rebuilt on
every chunk load with new ids each time.

`setSpeedLimit` is the softer version, for a damaged engine or a road with a
limit: a lower top speed, with braking and reversing scaled to match, and an
aircraft limited below its takeoff speed cannot take off. Deliberately not
remembered — keep it in `data()` yourself if it should be. `stop()` is a
wall: dead this tick, throttle reset, still answering its driver afterwards.

`submersion()` is how far the water's surface stands above the vehicle's base,
in blocks, and zero out of water. It is a different question from
`VehicleState.SUBMERGED`, which is only "standing in a water block" and is
therefore also what a puddle on a road answers: the edge of a river is drawn an
eighth of a block deep. **A vehicle whose `medium` is not `water` cannot drive
in water** — its engine floods and it wallows to a stop, which is the handling
model's half of that. Whether the machine survives it is yours: the engine has
no opinion about how much punishment a vehicle takes, on exactly the argument
that keeps health out of `setDamage`, and this is the number to decide on.

### Collisions, impulses and detachable model parts

`VehicleImpactEvent` fires once when the authoritative solver resolves a
meaningful vehicle/vehicle, vehicle/world or landing impact. A vehicle pair is
one event with `first()` and `second()` outcomes; world impacts have only the
first. Each outcome carries the pre-impact velocity, actual velocity change,
contact normal, closing speed, normal impulse, spin change and contacted body
area. Resting overlap and contacts already moving apart do not fire.

`contactOffset()` says **where on the vehicle** it landed, in that vehicle's own
frame and in blocks (`x` right, `y` up, `z` forward) — the same frame and units
as `partOffset`, so the two compare directly and `VehicleCorner.of(x, z)` names
the corner. `area()` is which of four sides took it; this is where along that
side, which is the difference between "the front" and "the front left".

How exact it is depends on the cause, and a listener that treats the three
alike will invent detail the engine does not have:

| Cause | What the offset is |
|---|---|
| `VEHICLE` | The real contact point the impulse solver clipped out of the two boxes — the same point the spin was computed about |
| `WORLD` | A **face**, not a point: block collision is resolved per world axis, so nothing knows where along the wing it touched. The height is the middle of the panel, because a wall is as tall as the thing that hit it |
| `LANDING` | The corner that reached the ground first, or zero when it came down flat |

A zero vector means "somewhere on it, and the engine cannot say where", not
"dead centre".

Use `applyImpulse(worldDeltaVelocity, spinDelta)` when an addon needs to alter
the physical reaction. It accepts world blocks/second and degrees/second and
passes through the engine's finite-value and magnitude bounds. An upward part
lifts a land vehicle off the ground (since 0.2.45; before, a grounded vehicle
dropped it), so a jump pad is one call. `velocity()` is the matching read side.

`drive(keys)` (0.2.51) drives a vehicle as though its driver held those keys,
with nobody in it: a computer racer, a demo lap. Same handling as a player,
`setEnabled` still applies, and `input()` reports the keys; `drive(null)` hands
it back. `carry(entity, seat)` sits a non-player figure, a mannequin, in a seat
for show; it is no occupant, and a rebuilt seat drops it. `showStatus(text)` uses the vehicle's action-bar status
surface and yields the built-in speedometer briefly.

`scuff(area, contact, amount)` adds a persistent scrape to the bodywork, in
body-frame blocks, with amount from 0 to 1. It keeps at most ten marks, one
display each, drawn about the same pivot and at the same ride height as the
model itself and rebuilt after a chunk load. A mark's length and its colour —
bare metal through to a black gouge — come from `amount`, and **a second
contact in the same place deepens the mark that is there** rather than spending
another display on it, so a corner somebody keeps putting into a wall ends up
visibly ruined.

Two things to know. The `y` of the contact is measured **up from the vehicle's
base**, so a zero means "the engine had no height to report" rather than "on
the floor" — a mark with no height lands on the waistline. And these are shell
decals, not edits to the model's texture: each reaches a couple of pixels into
the collision shell and a hair outside it, which covers the ordinary gap between
a hitbox stated in blocks and art drawn in pixels, but a hitbox that is a long
way off the bodywork is a decal hanging in the air beside it. Marks are hidden
after part loss, so nothing is left floating across a missing panel.

An animated model is already split into named bone displays. `parts()` exposes
those model-derived names; `detachPart` removes one whole named bone, remembers
that fact on the chassis, gives its displays a temporary vanilla-physics host,
keeps their centred item-model origin above the host's feet so they rest on the
surface, and cleans both up after the supplied lifetime. `detachedParts()` is
the persistent read side. A single-display model has no supported detachable
parts.

A display is filed under **every** bone in its lineage, so a grouping bone — a
`hood` over a left and a right half — is a name `parts()` offers and
`detachPart` accepts, taking everything beneath it. `partOffset(name)` says
where a part sits on the body in blocks, in the vehicle's own frame (`x` right,
`y` up, `z` forward), which is what lets an addon ask which part is nearest the
corner that was hit rather than reading the answer out of the part's name. It
keeps answering after that part has been detached.

`setPosture(pitch, roll)` adds a standing lean to whatever attitude the physics
computed, for showing that something structural has gone; it is drawn, not
driven, so a leaning vehicle does not slide. `setHandling(speedFactor,
turnFactor)` scales what the vehicle can do as fractions of its definition,
applied through the same path as `setSpeedLimit`. Neither is persisted — an
addon re-asserts them from whatever it does persist.

### Driving a damaged machine

`setDamage(VehicleDamage)` tells the handling model what state the machine is
in, and is the asymmetric counterpart to `setHandling`. That one scales what a
vehicle may do and leaves it driving straight; this one describes a vehicle with
a corner missing, and what follows is the ordinary physics reading the ordinary
tyres rather than an effect drawn on top.

```java
vehicle.setDamage(VehicleDamage.builder()
        .wheel(VehicleCorner.FRONT_LEFT, 0)     // torn off
        .wheel(VehicleCorner.REAR_LEFT, 0.45)   // buckled
        .enginePower(0.7)
        .steeringPull(-3)                       // bent steering, pulling left
        .build());
```

A wheel's condition runs from 1 (sound) to 0 (gone), and it is a number rather
than a set of named states because where you draw the line between "damaged"
and "critical" is yours to decide. Most of the effect arrives in the last
quarter of a wheel's life: a soft tyre is not half a missing one.

It reaches the handling model in six places and nowhere else — the steering,
each axle's grip, the drive, the drag and the body's attitude. So a vehicle on
three wheels leans onto the corner it lost, drags round toward it, understeers
where the tyre is gone, and eventually has more drag than drive and stops. None
of that is special-cased; it falls out of the same model every vehicle runs on,
which is why a rider is thrown about by it, a slope still tilts it, and one that
can no longer turn genuinely cannot.

Two things it deliberately is not. It is **not health** — the engine has no
opinion about how much punishment a vehicle takes or whether any of this is
remembered; that is your model, and `data()` is where it goes. And it **never
touches the art**: `detachPart` is that, and they are separate so a vehicle can
limp with all four wheels bolted on (a bent axle) or throw one without the
handling being told (a cosmetic one).

Like `setSpeedLimit` and unlike `setEnabled` it is **not persisted**, so
re-assert it when you adopt a vehicle — a rebuilt rig comes back sound. Calling
it every tick with the same value is free.

`VehicleDamage.NONE` is a vehicle exactly as its pack defines it, and is not
merely "undamaged enough to ignore": the physics takes a different path for it,
so a server running nothing that sets damage drives identically to one built
before any of this existed.

Vehicle definitions can carry opaque `addons:` blocks. Read one with
`vehicle.info().addon("my-addon")`; the engine transports it unchanged through
authored YAML, Studio pushes and temporary edit round-trips but does not
interpret addon policy.

### Building a vehicle the engine does not have

A skateboard is pushed rather than throttled, tucks for speed and flicks round
in the air. None of that is in the format, and it does not need to be: the
handle exposes the pieces.

```java
Vehicle board = engine.vehicles().of(player).orElseThrow();
VehicleInput keys = board.input();       // what the driver is pressing, this tick
if (keys.forward() && board.groundSpeed() < 7) {
    board.nudge(2.2);                    // a kick: +2.2 blocks/s along the heading
    board.dress(player, "myplugin_push"); // wear this emote over the seat's states
}
if (keys.sprint()) board.setSpeedLimit(0); // no limit: tucked
if (board.is(VehicleState.AIRBORNE) && keys.left()) board.spin(-360);
board.undress(player);                   // back to the seat's own table
```

`turnOccupant(player, 270.0)` turns one rider to face a different way from
their seat — a goofy skater on a seat drawn for a regular one — with the rig,
the camera and the seat's hitbox following; `null` hands them back to the
seat. `input()` is the same demand the physics read, so your idea of "the driver
pressed forward" and the engine's are on one tick; where the keys cannot be
read (Spigot, or before 1.21.4) `keys()` is false and only `throttle()` means
anything. `nudge` adds to the speed along the heading and `spin` to the yaw
rate; both are then subject to everything the physics does. `dress` beats the
seat's `animations:` table until `undress` or they get out, and is worn over
the seat's stance the way a state's emote is. The sprint key reaches you and
nothing in the engine acts on it: it is yours to give a meaning.

#### The sneak key, and keeping a rider on

`keys.sneak()` reaches you too, but it is not free the way sprint is: **sneak
is Minecraft's dismount.** Read it on its own and you see it on the tick the
rider is also stepping off, which makes it useless for a trick. So ask to keep
them:

```java
board.holdOccupant(player, true);   // when they get on
...
if (keys.sneak() && board.groundSpeed() > 2) board.dress(player, "myplugin_coffin");
```

**Ask once, when they mount.** The dismount happens on the tick the key goes
down — earlier than your next tick task — so a hold applied after you first
read `sneak()` is applied to somebody already standing in the road.

**A held rider is never trapped.** The hold only bites while the vehicle is
moving; below half a block a second the sneak dismount goes through exactly as
it always did. "Stop, then step off" is the whole of what a rider has to
learn, and a plugin that sets the hold and then crashes, unloads or forgets
cannot strand anybody. It is dropped when they leave, so it never outlives the
ride.

Tell the rider what the key does now, somewhere they will read it. A vehicle
whose shift key silently stopped working is a bug report.

`Placement.seek(seconds)` is the write half of `playhead()`: it moves what is
already playing without restarting it or fading anything, so a clock you
advance yourself — by distance travelled, by fuel burnt, by anything
continuous — drives the animation. Grow it slower than real time and the cycle
runs slow; stop growing it and the cycle stops. A vehicle gets this off one
line of YAML (`animation-follows-speed`, see FORMAT.md); this is for the cases
that are not a vehicle. Advance it every tick from something smooth rather than
jumping it about: a rig has one clock, and every bone on it reads that clock.

#### Moving the vehicle's own model

`dress` is for the rider's body. `perform` is the same door for the vehicle's:
it plays one of the MODEL's animations instead of whatever its `animations:`
table says.

```java
bike.perform("wheelie");   // the whole bike tips back about the rear axle
...
bike.rest();               // back to the state table, wheels where they were
```

A bike's wheelie, a barspin, a digger's arm coming down: motion that belongs
to the model and is decided by a plugin rather than by which of six words
describes how fast the thing is going. A vehicle with no `animations:` at all
can be given one this way, so a pack need not have anticipated your trick.

**It loops for as long as it is set**, exactly as a state's animation does,
whatever the animation was authored as — so the length of a trick is yours to
time: set it, count your ticks, `rest()`. That is the same shape as wearing a
push emote for the length of a kick, and it is deliberately not a one-shot
with a callback: there is no tick you could be told about that you were not
already having.

**A performed animation runs on real time**, even on a vehicle with
`animation-follows-speed`. That link exists so a wheel turns because the
vehicle moved, and a trick is not a wheel — a barspin that ran at a quarter
speed because the rider was braking into it would be the mechanism showing
through. The speed-driven playhead is put aside while it holds and picked up
where it was on `rest()`, so the wheels do not jump when the trick ends.

One animation at a time, because a rig has one clock — the same rule the state
table lives under. An animation that has to keep the wheels turning while it
plays has to turn them itself.

#### Coming down

An aircraft's height is its own — held once it is fast enough, climbed and
dived on the keys, sunk at its `stall-sink` when it is too slow. `setDescent`
replaces all of that with one number for as long as it is set:

```java
Vehicle chute = engine.vehicles().spawn(player.getLocation(), PARACHUTE).orElseThrow();
chute.seat(player);
chute.setDescent(45);                      // freefall: down at 45 blocks/s, whatever the speed
...
chute.setDescent(keys.jump() ? 1.5 : 5.5); // under the canopy: a flare, or full flight
```

The vehicle comes down at that rate whatever it is doing, the climb and dive
keys do nothing to its height, and it lands where it reaches the ground and
sits there. Throttle and steering are untouched, so it still goes where it is
pointed — a glide, not a drop. It is the door for anything that comes down at
a rate the PLUGIN decides: a parachute, whose canopy sinks at one rate, brakes
at another and flares at a third; a glider; a helicopter you have just run out
of fuel. Call it every tick from something smooth when the rate changes, and
note that it is **not clamped** to the editor's flight bounds — a freefall is
allowed — and, like `setSpeedLimit`, not remembered across a chunk unload.
Zero holds the height; a negative number clears it. A vehicle under a descent
keeps its nose level rather than pitching into the dive, and still banks into
its turns.

`dressVariant(player, "goofy")` makes one rider wear a VARIANT of whatever
their seat's state table says - `moving` becomes `moving_goofy`, falling back
to the plain one where no such emote exists. For a per-person fact a seat
cannot know, a skater's stance being the case it was written for. Without it a
plugin has to take over the whole state table and re-implement its
fall-through rules to get back what the seat was already doing.

A vehicle that bails (`bail:` in its YAML, see FORMAT.md) fires
`VehicleBailEvent` before it throws anybody, and it is cancellable. That is
how a server-side switch for it is written: the pack states the rule, your
plugin's config decides whether it applies. Cancelling leaves the rider
aboard and takes nothing off them.

Every handle is main thread only, like everything that touches an entity.
`ids`, `info` and `isRiding` are safe anywhere.

## 3D shader objects

`engine.shaderObjects()` places and drives 3D shader objects (see FORMAT.md):

```java
ShaderObjects objects = engine.shaderObjects();
if (!objects.supported()) return;                       // 1.21.4+
ContentId nuke = ContentId.parse("studio:nuke").orElseThrow();
ShaderObject bomb = objects.spawn(location, nuke).orElseThrow();

bomb.moveBy(new Vector(0, -20, 0), 50, Easing.IN);      // ticks
bomb.turnTo(90, 0, 0, 40, Easing.IN_OUT);               // yaw, pitch, roll
bomb.resize(40, 2, Easing.LINEAR);                      // diameter in blocks
bomb.state("detonate");                                 // starts its clock
bomb.play("drop");                                      // a sequence from content/objects/
```

`at(entity)`, `near(location, radius)` and `loaded()` find the ones already
standing; a handle survives as long as its entity, and what it was last told
is kept on the entity, so an object outlives a restart. A sequence or a move
in progress does not. Main thread only.

## HUD overlays

An overlay is a picture the engine keeps on a player's screen — a stat block, a
health bar, a crouch indicator. Server owners draw them (in Studio, or by hand);
your job is deciding who sees one and what numbers are in it.

```java
engine.overlays().show(player, "studio:health");  // and it stays until hidden
engine.overlays().hide(player, "studio:health");
engine.overlays().hideAll(player);
engine.overlays().showing(player);                // what they are wearing
```

Held rather than sent, so there is a `hide` rather than a duration: a caller who
wants one for five seconds schedules the hide, and one who wants it until a
fight ends hides it when the fight ends.

A player can wear several at once. Every boss-bar overlay they wear is drawn,
together on the one boss bar, each where it would be on its own (since 0.3.2).
The action bar holds one line, so there the last one shown is drawn and hiding
it uncovers the one before.

### Feeding it values

An overlay's text and its progress bars can print `{name}` placeholders. **Any
name at all works, and yours wins.**

```java
engine.overlays().set(player, "speed", "83");
engine.overlays().set(player, "stamina", "40");
engine.overlays().set(player, "stamina", null);   // remove it
engine.overlays().value(player, "speed");         // what you last set
```

Three sources are asked, in this order:

1. **Whatever you set**, because a plugin that took the trouble to publish a
   number means that number and must not be overruled by a built-in that
   happens to share its name.
2. **The engine's built-ins** — `player`, `health`, `health_max`,
   `health_percent`, `food`, `level`, `xp`, `xp_points`, `xp_needed`, `ping`,
   `world`, `x`, `y`, `z`, `direction`, `time`, `day`, `gamemode`, `online`,
   `max_online`, `air`, `uuid`, `displayname`, `name`. These are the questions the server can already answer
   about a player, so an overlay using them works with no code at all.
   (`name` is a second spelling of `player`.)
3. **PlaceholderAPI**, if it is installed.

Anything none of the three answers draws as nothing, rather than as a leftover
brace: a gap reads as "no value yet" where `{speed}` reads as a broken pack.

**Per player, not per overlay.** A number called `speed` means the same thing to
everything on that player's screen, which is what stops two overlays disagreeing
about it. A changed value is drawn on the next tick rather than immediately, so
setting several in a row costs one draw rather than one each, and setting one to
what it already was costs nothing.

A **progress bar** reads the same names. Its `max` is either another placeholder
or a plain number the author typed, so a stamina bar out of 100 needs one call:

```java
engine.overlays().set(player, "stamina", String.valueOf(current));
```

**The same values drive more than words** (0.2.19). Each piece of a Studio
overlay can carry, in its "From code" settings: a **condition** (Dialog
Engine's `if:` language, `{rank} == "vip" && perm:hud.extra`) and the engine
sends nothing for it while that is false; **named colours** and the value that
picks one (`set(player, "status", "poisoned")`); and, on a bar, a **length** and
**thresholds** read from values. Nothing here reaches the shader as a number,
because nothing can: each named colour is a mark the pack already declared a
vertex branch for, and the engine only chooses which to send. `OverlayRun.live`
and `Bar.withLength` are where they live on `OverlayInfo`.

**`set` and `value` are safe from any thread**, and are the one part of this
that is: they write into a concurrent map and draw nothing, precisely so a
caller updating six values in a row costs one redraw rather than six. The next
tick picks them up. `show`, `hide` and `hideAll`
draw, so those are main thread only.

**Dialogs print the same values.** `dialogs().set` writes this same map, so a
number published for a HUD is already in every dialog that asks for it, and the
other way round — see Dialogs below.

### Laying a value out

A value can carry icons (`engine.icons().character(id)`) as well as words, and a
plugin that builds a line out of several (a kill feed: a name, a weapon, a name,
on a panel) needs to know where each ends. Two calls give it the engine's own
measurements, the same ones the engine places a HUD's runs with:

```java
Overlays o = engine.overlays();
int nameWidth = o.width("Steve");            // pixels the cursor moves, gap included
String gap = o.space(5);                     // five pixels of nothing
String back = o.space(-12);                  // twelve pixels back, to draw over
```

`width` knows vanilla's letters, every icon in the pack at its real size, and
the spaces `space` makes; `space` is made of the default font's own space and
the engine's negative spaces, so it works in any text the game draws in the
default font. A value starting with `space(n)` is a run of words that starts
`n` pixels along, which is how one HUD run can be lined up against another.

A value can carry a player's face too, eight pixels square (since 0.2.88):

```java
String face = o.head("\"Notch\"", "#ffffff");   // a profile as the game reads one, in JSON
o.set(player, "leader", face + " Notch");
```

The profile is a name in JSON quotes, an object with `name`, `id` and the
skin's `properties` (an online player's profile, so the client looks nothing
up), or `{"texture":"entity/player/wide/steve"}` for one of the game's own
skins. The colour tints the face, so a pack shader that places a run by its
colour can read it; `#ffffff` is the skin as it is. The game draws faces from
1.21.9 and only in a line sent as JSON, which on Paper is every overlay; on
Spigot, on an older client and on Bedrock the face is a space as wide, so
nothing after it moves. `width` measures it as 8. What `head` returns is only
read as a face on the server that made it, so keep the string rather than
storing it, and a player typing the same characters gets no face.

## Dialogs

A dialog is the screen a server opens on a player — Minecraft 1.21.6 and newer.
Server owners declare them (in a `dialogs/` folder, or in Studio); your job is
deciding when one appears.

```java
engine.dialogs().show(player, "mypack:welcome");
engine.dialogs().close(player);
engine.dialogs().ids();                    // what this server has
engine.dialogs().info(id);                 // what a pack said one is
engine.dialogs().canShow(player, id);      // would show get as far as the client?
engine.dialogs().showing(player);          // the dialog they were last shown, if it still counts
engine.dialogs().opening(player);          // this one time it was opened: see Openings, below
engine.dialogs().info(id).flatMap(DialogInfo::command);   // "shop" when players open it with /shop
```

`showing` is the dialog a player was last shown, until the server closes it or
ten minutes pass with no click in it. A player who presses Escape tells nobody,
so read it as "may still be clicking in it", not "is on their screen" (0.2.82).

### Opening and clicking, as events

A button runs a command, so the usual way to react to one is to own that
command. Two events (0.2.82) are for rules that sit on top of a dialog that is
not yours:

```java
@EventHandler
public void onOpen(DialogOpenEvent event) {
    if (combat.isTagged(event.getPlayer())) {
        event.setCancelled(true);            // their screen stays as it is
    }
}

@EventHandler
public void onClick(DialogClickEvent event) {
    // event.dialog() is the dialog, event.command() what the click runs ("buy sword")
    if (event.command().startsWith("buy ") && !bank.canAfford(event.getPlayer())) {
        event.setCancelled(true);            // the command never runs
    }
}
```

`DialogOpenEvent` fires every time a dialog is drawn, and a dialog is drawn
again when a page turns, an item moves or a setting changes; `followed()` is
true for those. `DialogClickEvent` is a click that reaches the server as a
command, recognised because the dialog the player was shown holds exactly it. A
click the client answers by itself (a URL, a copy, a page it already holds, a
plain Close) never reaches the server and has no event. A refused click on a
dialog the client is waiting on closes that dialog; any other stays as it was.
`outdated()` (0.3.23) is true for a click made on an earlier drawing than the
one last sent, such as the second of two quick clicks.

`DialogPageChangeEvent` (0.3.23) is a click about to turn a paged dialog's page
or open a dropdown's list: `from()`, `to()`, and cancelling stays on the page.
After a restart the client can turn some pages by itself; while any plugin
listens to this event, every turn goes through the server so that it is heard.

### Openings: an answer that comes back late

A plugin that fetches a price and then calls `reopen` can put it on the wrong
screen: by the time it arrives the player may have closed the dialog, or opened
the same one about something else. `DialogOpening` (0.3.23) is one time a dialog
was opened for one player, and it only ever draws on that screen:

```java
engine.dialogs().show(player, "shop:item", Map.of("item", id));
DialogOpening opening = engine.dialogs().opening(player).orElseThrow();
prices.fetch(id).thenAccept(price ->
        opening.refresh(Map.of("price", price)));   // false, and nothing drawn, if they moved on
```

Opening the same dialog again is a new opening. Turning a page, opening a
dropdown, changing a setting, `reopen` and `refresh` stay in the same one, and
each adds one to `revision()`.

| | |
|---|---|
| `isCurrent()` | Whether it is still what the player has open |
| `page()`, `openDropdown()` | The page on the screen, and the dropdown whose list is open, if one is |
| `refresh(changes)` | Draws it again where it is, with some values changed |
| `turnTo(page, changes)` | The same, on another of its pages |
| `replace(dialog, values)` | Opens another dialog in its place, as a new opening |
| `close()` | Closes it, and nothing else the player may have open |

Every method is safe from any thread, and the last four do nothing and answer
false once the opening is over. The dialog events carry it as `opening()`.

The engine applies the same rule to its own clicks: a page turn, setting or
item move clicked in an earlier opening is dropped, even when the new one is the
same dialog.

### Answering a control yourself

A click on a switch, slider, stepper or dropdown fires `DialogControlEvent`
(0.3.23) before the engine does anything, the option already picked included:
`name()`, `previous()`, `selected()`, `repeated()`, `nextPage()`. Leave it alone
and the value is kept as the player's setting. Call `setHandled(true)` and the
engine keeps nothing, turns no page and draws nothing; the dialog stays up until
you answer:

```java
engine.dialogs().show(player, "shop:list", Map.of("sort", "price"));

@EventHandler
public void onControl(DialogControlEvent event) {
    if (!event.name().equals("sort")) return;
    event.setHandled(true);
    // nextPage() is the page under the dropdown's list, so this closes the list too
    event.opening().turnTo(event.nextPage(), Map.of("sort", event.selected()));
}
```

A control shows the value the dialog was opened with before the player's own
setting, which is why handing it back in `turnTo` is all it takes to move it.

A dialog may name a command players open it with themselves (`command:` in
its file, or set in Studio); the engine registers it on the server and takes it
back out when the dialog goes. `DialogInfo.command()` and `permission()` say
what it is. `DialogInfo.quickAction()` says whether it is on the Quick Actions
key (G) and whether that opens the dialog or a launcher.

### Values on it

A dialog's words can print `{name}` placeholders — its title, a tooltip, a
button's label, the command a click runs, and, on a dialog drawn in Studio, the
words on its screen. **A dialog about somebody** says so with one, and you say
who as you open it:

```java
engine.dialogs().show(staff, "mypack:punish", Map.of("target", suspect.getName()));
// "Punish {target}" opens as "Punish Steve", the name and the face on its card are Steve's,
// and a reason that runs "mute {target} 1h" runs "mute Steve 1h".
```

Or publish a value once, for every dialog and every HUD that prints it — these
are the same values `overlays().set` publishes, one set per player:

```java
engine.dialogs().set(player, "coins", String.valueOf(balance));
engine.dialogs().set(player, "coins", null);   // remove it
engine.dialogs().value(player, "coins");       // what you last set
```

A LIST — rows drawn in Studio, one per item, row k reading `{warps_k}` — is
filled all at once. Rows past the end are hidden, their clicks with them:

```java
engine.dialogs().list(player, "warps", List.of("Spawn", "Shop", "Arena"));
engine.dialogs().listRows(player, "warps", List.of(Map.of("", "Spawn", "note", "Where you start")));
```

`list` sets `warps_1`… and `warps_count` through `set`, and removes the items a
longer list set before. The command that opens a dialog can give a whole list
too, `warps=Spawn,Shop,Arena`, for that opening alone.

A placeholder is looked up in five places, and the first answer wins:

1. **What you handed to `show`**, matched without regard to case.
2. **What you published with `set`** (or `overlays().set`).
3. **The engine's built-ins**, the same ones an overlay has — `{player}`,
   `{ping}`, `{world}`… all about the player it is shown to.
4. **PlaceholderAPI**, if it is installed.
5. **The player's own settings** — see below. Last on purpose: a player sets
   these themselves, with a command every player has, so a setting must never
   be able to answer for a real value. A dialog that shows a piece only at
   `{level} >= 30` keeps it hidden from a player who sets `level` to 99. The
   cost is that a setting sharing a name with one of the four above shows that
   value instead, so give your settings names of their own.

A name nothing answers is left as it was written, so a dialog that happens to
say `{VIP}` is not rewritten. Formatting codes are taken out of a value (a
command carrying one is refused by the game, and takes its whole dialog with
it), and a value is inserted once and never read again.

**Words on a Studio dialog's screen are drawn by the game**, not baked into its
picture, when they hold a placeholder: the pack sets them into the dialog's body
as text in the game's own font, followed by the same words in a font of negative
spaces, so the line they are on comes to the same width whatever they say. A
value there is kept to the characters the game's bitmap font draws — anything
else becomes `?` — and is cut short with an ellipsis when it would run past the
end of its line. Words drawn in a heavy display face are pixels, and stay as they
were drawn.

A placeholder can also choose — `{mode?off:Disabled|on:Enabled}` keeps the entry
whose value `mode` has, and the last one when it has none of them. That is how a
Studio dialog's bound switch or slider is drawn in each player's own state.

**A dialog is drawn once, as it opens**, so a value that changes while it is on
screen shows the next time it opens. `reopen` opens the dialog a player was last
shown again, with the values it was opened with — what to call after a click on
it changed something:

```java
// A Buy button on the store runs /buy sword. In your command:
economy.withdraw(player, price);
engine.dialogs().set(player, "coins", String.valueOf(economy.getBalance(player)));
engine.dialogs().reopen(player);   // the store again, with the new balance on it
```

The server is not told when a player closes a dialog, so `reopen` opens it
whether it is still on their screen or not: call it in answer to a click, not on
a timer.

### Player settings

A dialog may declare settings (`DialogInfo.variables()`: a name to the values it
may take). A player sets one by clicking the dialog — which runs `/rp var <name>
<value>` as them — and the value is kept on the player, across restarts, read by
every dialog opened for them after that. Read or change one from your plugin:

```java
engine.dialogs().setting(player, "show_sidebar");            // Optional: "on" or "off"
engine.dialogs().setSetting(player, "show_sidebar", "off");  // as if they clicked it
engine.dialogs().setSetting(player, "show_sidebar", null);   // back to the default

Map<String, List<String>> settings = engine.dialogs().info(id)
        .map(DialogInfo::variables)
        .orElse(Map.of());
// {"show_sidebar": ["on", "off"], "opacity": ["0", "10", …]}
```

PlaceholderAPI reads the same value as `%rpengine_var_<name>%`. Your plugin may
set any name, not only one a dialog declares — a name is lower-case letters,
digits and `_` (32 at most), a value letters, digits and `_ . -` (32 at most),
and a player keeps 64; `setSetting` answers false for anything outside that.
Nothing reopens on its own.

`show` returns false rather than throwing, and `canShow` says why before you try:

```java
if (!engine.dialogs().supported()) {
    // Older than 1.21.6. The game has no dialog screen at all and there is
    // nothing to substitute — use an overlay or a screen instead.
}
if (!engine.dialogs().canShow(player, id)) {
    // No such dialog, the player is offline, or they are not holding the pack
    // its picture is in. What it cannot promise is that the game accepts the
    // dialog's JSON: that is only known by sending it, and a refusal is logged.
}
```

A dialog loaded, pushed or edited a moment ago opens straight away — the engine
sends the whole dialog rather than naming it, so nothing waits for a restart.
`pending()` only says whether its `namespace:id` is in the server's registry
yet, which matters to a datapack or a command block of your own that names it.

**The content of a dialog is not API.** `DialogInfo.json()` is the game's own
`minecraft:dialog` object as text, transported rather than modelled — the engine
does not parse a field of it, and neither should you beyond reading it. There is
no builder here for the same reason there is no schema: the format is Mojang's
and moves with the game, and an addon that wants a dialog of its own ships the
JSON in its content folder (see `FORMAT.md`) rather than assembling one in Java.

**A dialog drawn in Studio needs its pack.** The picture on it is a font glyph
that exists only in the pack that was pushed, so `show` answers false for a
player who is not holding it — the same rule an overlay follows, and for the
same reason.

`set`, `value` and everything on a `DialogOpening` are safe from any thread.
Everything else here touches a player and is main thread only.

### Your own container in a dialog

A Studio dialog can have a grid of item slots set to show a container "from a
plugin" by a name. Register one under that name, and the grid shows what your
inventory holds for whoever opens the dialog — each item's picture, count and
own tooltip — and, where the grid lets items move, lets them move items between
your container and their own inventory with two clicks:

```java
engine.dialogs().container("bank", new DialogContainer() {
    @Override
    public Inventory inventory(Player viewer) {
        return banks.of(viewer);          // yours: kept live while it can be shown
    }

    @Override
    public boolean mayPlace(Player viewer, int slot, ItemStack stack) {
        return !stack.getType().name().endsWith("SHULKER_BOX");
    }

    @Override
    public void changed(Player viewer) {
        banks.save(viewer);               // after every move that touched it
    }
});
```

The engine reads your inventory as each dialog opens and writes to it as each
move happens, on the main thread, and never keeps it. A move reads both slots at
that moment rather than the picture the player clicked, so a stale screen cannot
duplicate anything. `DialogSlotMoveEvent` (below) is asked before every move, in
any container.

## Icons in your own text

```java
String line = engine.icons().format(config.getString("welcome"));
```

Every `:namespace:id:` becomes its picture. An ID that names nothing is left
exactly as written, so text never silently loses a chunk of itself.

**An icon comes out in its own colours.** The game tints a glyph with the colour
of the text it sits in, so an icon in item lore with no colour of its own is
lore's purple, and one after `§7` is grey. `format` writes each icon in white
and puts the text's colour back after it (`§r` when it had none), and does the
same to icon characters already in the text. `character(id)` is the bare
character: give it white yourself (`ChatColor.WHITE + c`, or a component of its
own coloured white).

**An animated icon is animated by you redrawing it.** Each frame is a character
of its own, and the engine does not run a shader that flips between them, so
`format` and `character` give the FIRST frame — right for anything you send
once, and stable, so a saved message keeps its picture. For text you send again
and again, ask for the frame that is showing now:

```java
// Once a tick, or as often as your scoreboard redraws.
sidebar.setLine(0, engine.icons().formatNow(":mypack:loading: Loading"));
engine.icons().characterNow(id).ifPresent(frame -> bar.setTitle(frame + " Boss"));
```

`IconInfo` says what an icon is: `frames()` (1 for a still picture),
`animated()`, `fps()`, `loops()`, `frameAt(elapsedMillis)` for the arithmetic,
and `character(frame)` / `codepoint(frame)` for one frame (from 0, each the
codepoint after the last). A frame lasts `1000 / fps` milliseconds, so redrawing
once a tick shows every frame of anything up to 20 fps. A looping icon is timed
from the epoch and a one-shot from server start. The PlaceholderAPI form is
`%rpengine_icon_<namespace:id>%`, which is always the current frame.

`IconInfo.aliases()` and `permission()` are what the pack said about typing the
icon in chat. The engine's own chat handling honours both; `format` does not,
because a config file is not somebody typing.

## Text Effects in your own text

A Text Effect is a colour: text drawn in exactly that colour wears the effect,
whatever sent it. So `engine.textEffects()` hands you the colour, and two ways
to write text in it.

```java
TextEffects effects = engine.textEffects();

// <fx:name>...</fx> tags in your own config, as RP Engine's files take them.
player.sendMessage(effects.format(config.getString("welcome")));

effects.find("fire").ifPresent(fire -> {
    meta.setDisplayName(effects.apply(fire.id(), "Flame Sword"));
    // Adventure on Paper: the colour is all it takes.
    player.sendMessage(Component.text("Hot!", TextColor.color(fire.rgb())));
});
```

`ids()` lists both sources sorted, `info(id)` and `find(name)` (a bare name is
a content folder's before a Studio one) give a `TextEffectInfo`: `id()`,
`name()`, `color()` as `#rrggbb`, `rgb()`, `source()` (`CONTENT` or `STUDIO`)
and `preset()`. `apply` and `format` write legacy codes that reset after
themselves; a tag naming nothing is left as written. A colour code inside the
text ends the effect, bold and italic do not. Any thread.

## VFX

`engine.vfx()` is every VFX the server can play, from a content folder's `vfx/`
and from Studio pushes (`studio:<id>`), and playing one.

```java
Vfx vfx = engine.vfx();
vfx.find("frost_nova").ifPresent(info -> vfx.play(info.id(), player)); // at their feet, facing their way
vfx.play(id, location);   // facing the location's yaw
vfx.playing();            // every VfxPlay: id(), location(), running(), stop()
vfx.stopAll();
vfx.play(id, player, VfxOptions.builder().loop().until("{arena_state} == \"ended\"").follow(player).tag("aura").build());
vfx.stop("aura");          // by tag; vfx.stop(player) by caster
```

`VfxOptions` holds every `/rp cast` option (loop, loopFor, loopTimes, until,
whileTrue, stopWhen, checkEvery, end, speed, scale, turn, offset, follow, delay,
vary, seed, sounds, volume, viewers, audience, tag). `audience(players)` (0.2.92)
shows and plays it to exactly those players wherever they stand, for a scene
staged for some of them. A loop goes round the recipe's loop
section when it has one, the whole effect when not; `VfxPlay.finish()` plays
the fade, `stop()` ends now.

**On a vehicle, follow the vehicle**, not its driver and not an entity:

```java
vfx.play(id, vehicle.location(), driver, VfxOptions.builder().follow(vehicle).build());
```

`follow(Vehicle)` rides with it, turning with its heading rather than with
wherever its driver looks, so an effect made in front of the caster plays in
front of the vehicle and an exhaust stays at its tail through a turn; `turn`
and `offset` are measured from its nose. Cast at `vehicle.location()`, which
carries the heading, so the first frame faces the right way too.

`play` answers empty for an unknown id and below 1.21.4 (`Feature.VFX`). A
Studio VFX's displays are shown only to the players holding that push, and its
sounds are played to them alone; every sound an effect started is stopped when
it ends. At most `vfx.max-sprites` sprites (config.yml, 4,000 by default) are alive at
once across every effect; past it the oldest effects end, never the newest.
Main thread only.

## Transitions

`engine.transitions()` covers a player's screen with a Studio Transition, runs
your code once it is covered, and uncovers it. The pack draws it; the engine only
times it with titles, so there is nothing to place and nothing to clean up.

```java
Transitions transitions = engine.transitions();
ContentId arena = ContentId.parse("studio:arena").orElseThrow();

// In, then teleport while covered, then its own hold, then out.
transitions.play(player, arena, () -> player.teleport(lobby));

// Held until you say so: a world loading, a match filling.
transitions.cover(player, arena, () -> startLoading(player))
        .ifPresent(play -> whenLoaded(() -> play.release()));
```

`play(player, id, whenCovered)` holds for the transition's own hold,
`play(player, id, holdTicks, whenCovered)` for yours, and `cover` until
`TransitionPlay.release()`. A `TransitionPlay` has `release()`, `isCovered()`,
`isFinished()` and `cancel()`, which clears the title at once. `ids()`,
`info(id)` and `find(name)` give a `TransitionInfo`: `name()`, `inTicks()`,
`holdTicks()`, `outTicks()`, `soundIn()`, `soundOut()`.

Every play answers empty, and `whenCovered` is not run, for an unknown id or a
player whose pack does not hold the transition (`canPlay(player, id)` asks first):
its glyph and shader are only in the pack it came in. A new play on a player
replaces the one playing on them; a player leaving ends theirs quietly.
Any thread; `whenCovered` runs on the player's own thread (their region's on
Folia), so touch only them and their surroundings from it.

## Custom mobs

The mobs a content folder's `entities/` declares and the ones a Studio push
carries (`studio:<id>`) are one catalogue.

```java
Mobs mobs = engine.mobs();
ContentId rhino = ContentId.parse("zoo:rhino").orElseThrow();

mobs.info(rhino).ifPresent(info -> info.animations());   // state -> animation name
Entity spawned = mobs.spawn(location, rhino).orElseThrow();
mobs.spawn(location, rhino, 12);         // at level 12; 0 rolls its own level: range
mobs.idOf(entity);                       // which custom mob this is, if any
mobs.isMob(entity);                      // is it a custom mob at all?
mobs.level(entity);                      // its level, 1 unless spawned at another
mobs.near(location, 24);                 // every custom mob in reach, nearest first
mobs.state(entity);                      // what it is showing: MobState.WALK, ...
mobs.play(entity, MobState.ATTACK);      // as if it had happened: a one-shot, then back
mobs.play(entity, "roar", 0);            // any animation of its model, for its own length
ItemStack egg = mobs.egg(rhino, 1).orElseThrow();   // hatches that mob where used
```

**The states are `MobState`, and their order is their precedence**: `DEATH`,
`SPAWN`, `ATTACK`, `HURT` play once and only a higher one cuts them short;
`RUN`, `WALK` and `IDLE` loop and fall through to the next when the mob has no
animation for them. `play(entity, state)` is refused (false) when a higher
one-shot is playing or the mob has nothing mapped. `play(entity, name, seconds)`
holds the stage for that long (0 for the animation's own length), then the mob
goes back to what it is doing.

`EntityInfo` also says how a mob looks after itself (0.2.51): `hurtFlash()`,
`followRange()`, `glowing()`, `fireImmune()`, and three optional blocks:
`bossBar()` (`color()`, `style()`, `range()`), `ranged()` (`projectile()`,
`damage()`, `cooldown()`, `range()`) and `spawning()` (`worlds()`, `biomes()`,
`replaces()`, `chance()`, light, time, group and `maxPerChunk()`). The builder
takes each, so a mob registered from code can have them too. A projectile a
custom mob fired carries the damage it was given; setting a different damage
on it in your own `EntityDamageByEntityEvent` at a priority above NORMAL wins.

`MobSpawnEvent` (0.2.82, with `spawn(…, level)`, `isMob`, `level` and `near`)
fires before a custom mob spawns, however it came: an egg, a spawner, a
command, `spawn`, or the engine's own natural spawning (`natural()`). Cancel it
for "none in the safe zone", or `setLevel` to change the level it comes at. The
mob does not exist yet; it arrives a moment later in Bukkit's
`CreatureSpawnEvent`, where `idOf` already names it.

Listen for `MobStateChangeEvent` to follow it: it fires when what is PLAYING
changes, so a state the mob has no animation for never appears.
`EntityDeathEvent` (ours) still hands you the drops list, after the mob's own
`drops:` have replaced the vanilla loot.

Everything here touches an entity, so it is main thread only, or on Folia the
thread owning the mob or the place.

### Skills

A custom mob's `skills:` are MythicMobs' skill lines (FORMAT.md, Skills), and
the language is extended the way MythicMobs' is: register a mechanic, a
condition or a targeter by name and every mob file can use it.

```java
MobSkills skills = engine.skills();

// - myplugin:smite{damage=6} @target ~onAttack 0.2
skills.registerMechanic("myplugin:smite", cast -> {
    cast.target().ifPresent(target -> {
        target.getWorld().strikeLightningEffect(target.getLocation());
        if (target instanceof LivingEntity living) {
            living.damage(cast.number("damage", 4, "d") * cast.power(), cast.caster());
        }
    });
    return true;
}, "smite");

// ?myplugin:inarena{name=pit}
skills.registerCondition("myplugin:inarena", cast ->
        arenas.contains(cast.string("name", ""), cast.location()));

// @myplugin:team{team=red}
skills.registerTargeter("myplugin:team", new SkillTargeter() {
    @Override
    public Collection<Entity> entities(SkillCast cast) {
        return new ArrayList<>(teams.members(cast.string("team", "red")));
    }
});

skills.cast(boss, "bosses:GroundSlam", player);   // a metaskill, cooldown and conditions applying
skills.stance(boss);                             // Optional<String>
skills.stance(boss, "enraged");
```

**`SkillCast` is what each one is handed**: `caster()`, `mob()`, `trigger()`,
`target()` (the entity, when the target is one) and `location()` (always),
`power()`, `stance()`, and the line's options by any of their names, with
placeholders such as `<caster.hp>` filled and a range like `2to5` picked:
`string`, `number`, `integer`, `bool`, plus `fill(text)` for your own text. A
mechanic is called once per target, on the caster's thread. A targeter's own
options are read the same way; the shared ones (`limit`, `sort`, offsets,
`conditions`) are applied to what it returns.

**Names are looked up when a line runs**, so registering in `onEnable`, after
RP Engine has loaded its content, is in time. **Give yours a prefix**
(`myplugin:smite`): a prefixed name nobody has registered yet is kept at load
with a note ("is not registered yet") and runs from the moment you register
it, with no reload, where an unknown bare name is a typo and its line is
skipped. Registering a name that exists replaces it, the engine's own
included. Names are case-insensitive.

## Resource packs

`engine.packs()` is the packs this server builds, as files: for a plugin that
builds one pack out of several plugins' (a network pack, a pack manager).

```java
Packs packs = engine.packs();
packs.all();                       // every pack players are sent, bottom first
packs.get("main");                 // Optional<BuiltPack>: file(), sha1(), size()
packs.readable("main");            // the same pack before PackSquash: a zip any library opens
packs.defaultBundle();             // the bundle a join sends ("" for none)
```

`sha1()` is the hash players are told. With `pack.packsquash` on, the file they
are sent may be one only the game can open, so merge from `readable()`; with it
off the two are the same file. Where packs stack (1.20.3+) and the engine serves
its own packs, `all()` ends with the emote rigs pack (`rpengine-rigs`), which is
rebuilt whenever a new skin arrives; elsewhere the rigs are inside the bundle.

`PackBuildEvent` fires each time the packs are built again: startup, a reload,
the rigs rebaked on their own, another plugin's text shader merged in again.
`changed()` names the bundles whose SHA-1 moved, and is empty when a reload
built the same bytes. It fires before players online are sent the new build. A
plugin that enables after RP Engine misses the startup one, so read `all()` in
`onEnable`.

### A player who already has the pack

Once you send a player a pack with RP Engine's files merged into it, say so, and
RP Engine stops sending its own:

```java
@EventHandler(priority = EventPriority.LOWEST)
public void onJoin(PlayerJoinEvent event) {
    if (myPackHolders.contains(event.getPlayer().getUniqueId())) {
        engine.packs().markExternal(event.getPlayer().getUniqueId(), "main");
    }
}
```

A marked bundle is never sent to that player, and is taken off them if it
already was. Everything else still goes on top of your pack (the emote rigs, a
player's own rig, a Studio push), and every feature works as though RP Engine
had sent it. Mark before RP Engine sends at join: in `AsyncPlayerPreLoginEvent`,
or in `PlayerJoinEvent` at `LOWEST`, as above. A later mark works too, but the
player is sent the bundle first and then has it taken off. A mark lasts until
the player leaves; `unmarkExternal` sends them RP Engine's own again.
Keeping your pack current is yours to do: rebuild it on `PackBuildEvent`.
`%rpengine_holds_<bundle>%` still answers only for packs RP Engine sent. Since
0.2.90.

## Events

All cancellable unless the row says otherwise.

| Event | When |
|---|---|
| `ContentLoadEvent` | Content finished loading and the packs are built. **Listen to this before anything else** — a reload replaces every definition. Not cancellable |
| `BedrockExportEvent` | The Bedrock export (`bedrock-export` in config.yml) was written, after every build while it is on. `pack()` and `mappings()` are the files, empty when there was nothing to write; `version()` is the pack's version, one higher each time its contents change; `changed()` says whether either file changed and `mappingsChanged()` whether the item mappings did, which is what needs the proxy's Geyser restarted. Not cancellable |
| `PackSendEvent` | A pack went out to a player. `pack()` is the built pack: its `uuid()` is the id Bukkit's `PlayerResourcePackStatusEvent` reports (1.20.3+), so the two can be matched. Not cancellable |
| `RigPackBuildEvent` | The emote rigs (one per player skin) were baked again: on every content load, and on their own when a new skin arrives or a plugin calls `reloadRigs()`. `alone()` says no content was reloaded; `separate()` says the rigs are a pack of their own stacked on the bundle (1.20.3+). Not cancellable |
| `PackBuildEvent` | The packs were built again (startup, a reload, the rigs alone, a shader re-merge) and are on disk, before players online are sent them. `packs()` is `Packs.all()`; `changed()` the bundles whose SHA-1 moved. Not cancellable |
| `ItemUseEvent` | A custom item was right- or left-clicked. `block()` and `face()` say what was clicked, null in the air. Cancelling also cancels the vanilla use |
| `ModelPlaceEvent` | A model is about to be put down. `stack()` is the live stack in the player's hand it is placed from, to read what the item carries; null when a plugin placed it |
| `ModelPlacedEvent` | A model was put down and is standing. `placement()` is its handle, `stack()` the stack it came from before one was taken off: where to move what the item carries onto the placement's `data()`. Not cancellable |
| `ModelBreakEvent` | A model is about to be broken. `hitbox()` is its Interaction entity (the UUID that tells two copies of one model apart) and `placement()` its handle. Carries a drop flag separate from cancelling |
| `PieceCookEvent` | A placed model or custom block that works as a furnace finished cooking one item. `piece()`, `location()`, `hitbox()` (null for a block), `input()`, and `result()` with `setResult`. Cancelling leaves the input where it is and starts it cooking again |
| `PieceBrewEvent` | A placed model or custom block that works as a brewing stand finished a brew. `reagent()`, and `results()`, the three bottle slots in order with null where nothing changes; set an entry to change it. Cancelling leaves the bottles and the reagent as they are |
| `ModelInteractEvent` | A placed model was right-clicked, a content-folder piece or a Studio model. `hitbox()`, `placement()`, and `clickedPosition()` for where on the hitbox. Cancelling stops everything the engine would do with the click |
| `ModelAnimationEvent` | A rig is about to play an animation |
| `ModelAnimationEndEvent` | One ended — finished, replaced or stopped. Not cancellable |
| `ModelSeatEvent` | Somebody is about to sit on a chair, a seat bone, **or a vehicle seat**. `placement()` is the model it belongs to and `vehicle()` the vehicle, whichever applies. Cancelling leaves them standing |
| `VehicleSpawnEvent` | A vehicle is about to be put down, by `/rp vehicle spawn` or a plugin's `Vehicles.spawn`. `id()`, `info()` and `location()`; there is no `Vehicle` yet. Cancelling means no vehicle. A parked one loading with its chunk does not fire it |
| `VehicleRemoveEvent` | A vehicle is being removed for good, by `/rp vehicle remove` or `Vehicle.remove()`. Fires first, with its riders still seated and its `data()` readable. Not cancellable |
| `VehicleEnterEvent` | Somebody is about to get into a vehicle — fires after `ModelSeatEvent` for the same seat, with the vehicle and the seat attached. "Is this your car" lives here |
| `VehicleExitEvent` | Somebody got out, or was taken out. Carries why — dismounted, ejected, quit, reloaded, removed, unloaded, shutdown. Not cancellable: a player who cannot be let out is trapped. `RELOADED` is followed by them being put back a tick later, with no enter event |
| `VehicleMoveEvent` | A vehicle is about to move — once per tick, only while it is going somewhere. Cancelling stops it dead, like a wall. The event for a region it may not enter; **not** the event for fuel, which is `Vehicle.setEnabled` |
| `VehicleStateEvent` | What a vehicle is doing changed — set off, stopped, took off, went under. The same set that drives its animation, on the change rather than every tick. Not cancellable |
| `VehicleImpactEvent` | A vehicle hit another vehicle, the world, or the ground. Not cancellable |
| `VehicleBailEvent` | A bad landing is about to throw a rider off. Cancelling keeps them aboard |
| `ModelBindEvent` | A model is going on an entity, or coming off one — a boss, an NPC, anything that is not ours |
| `MobSpawnEvent` | A custom mob is about to spawn: an egg, a spawner, a command, a plugin, or naturally (`natural()`). `id()`, `info()`, `location()`, and `level()` with `setLevel`. There is no entity yet; it arrives in Bukkit's `CreatureSpawnEvent`, already marked. Cancelling means no mob |
| `MobStateChangeEvent` | A custom mob's animation state changed: `previous()` and `state()`, null for its rest pose. Not cancellable |
| `MobSkillEvent` | A custom mob is about to cast a skill: one of its own `skills:` lines its trigger set off (`skill()` is the line as written) or a metaskill (`skill()` is its id), with `trigger()` (`attack`, `timer`, `api`...) and `triggerEntity()`. Fires after the line's chance, health and conditions passed. Cancelling skips it and spends no cooldown |
| `EntityDeathEvent` | A custom entity died. Says what it was, `killer()`, and `drops()`, Bukkit's own live list, so changing it changes the loot. Not cancellable |
| `PlayerLiquidEvent` | Somebody went into one of your liquids, or came out. Fires on the crossing, not every second. Not cancellable |
| `EmoteStartEvent` | An emote is about to start |
| `EmoteEndEvent` | An emote ended. Carries why — finished, stopped, moved, damaged, quit, shutdown |
| `EmoteRigSpawnEvent` | A rig's displays were spawned — it was put on, or a swap replaced its carried models. Carries the new entity ids, for re-mounting them. Not cancellable |
| `DialogOpenEvent` | A dialog is about to be put on a player's screen. `dialog()`, `values()`, and `followed()`: true when they reached it from the dialog they were in (a page turned, an item moved, a setting changed), which a listener that greets or charges should ignore. Cancelling leaves their screen as it is |
| `DialogClickEvent` | A player clicked something in a dialog that runs a command: `dialog()`, `values()` and `command()` (no leading slash). Cancelling stops the command running. A click the client answers by itself (a URL, a copy, a page it already holds, a plain Close) never reaches the server |
| `DialogCloseEvent` | A dialog the engine showed has left the player's screen (0.3.8+). `dialog()`, `values()`, `settings()`, `reason()` (`EXIT` for its Close or Escape, `BUTTON` when a click closed it, `REPLACED` by `next()`, `PLUGIN`, `QUIT`). A close the client makes without a command (a link, Escape with no button) never reaches the server. Not cancellable |
| `DialogSettingChangeEvent` | A player's own click on a switch, slider or dropdown is about to change a setting (0.3.8+). `dialog()`, `name()`, `oldValue()` (null if never set), `newValue()`. Cancelling keeps the old value and draws the dialog again |
| `DialogControlEvent` | A player clicked a switch, slider, stepper or dropdown, the option already picked included (0.3.23+). `opening()`, `dialog()`, `name()`, `previous()`, `selected()`, `repeated()`, `nextPage()`, `turnsPage()`, `outdated()`. Fires before `DialogSettingChangeEvent`. `setHandled(true)` leaves it to you: no setting kept, no page turned, nothing drawn |
| `DialogPageChangeEvent` | A player's click is about to turn a dialog's page, or open or shut a dropdown's list (0.3.23+). `opening()`, `from()`, `to()`. Cancelling stays on the page |
| `DialogSlotMoveEvent` | A player is about to move a stack in a dialog whose items move — from one slot (`inv/5`, `ender/3`, `api.bank/0`) to another, onto an empty slot, the same item or a different one. Cancelling leaves both where they are |

**The engine decides whether something can physically happen, never whether it
is allowed to.** Region protection, plot ownership, an event world where
nothing may be built: those are rules about your server, which the engine
cannot see. That is what these events are for.

```java
@EventHandler
public void onPlace(ModelPlaceEvent event) {
    if (!myRegions.mayBuild(event.getPlayer(), event.block())) {
        event.setCancelled(true);
    }
}
```

```java
@EventHandler
public void onLoad(ContentLoadEvent event) {
    // Everything the API can answer is answerable by now, on a reload as
    // much as at startup. Anything cached and derived from content is
    // rebuilt here.
    menus.rebuild();
}
```

**A plugin that loads after RP Engine misses the STARTUP one** — the event has
been and gone before its listener exists. That is not a case to work around
with a delayed task: ask the API directly in `onEnable`, and use the event for
the reloads after it.

### Priority

Every one of these is read **after all handlers have run** — the engine calls
the event, then asks whether anything cancelled it. So priority does not order
you against the engine, only against other plugins listening to the same event.
Listen at `NORMAL` unless you are deliberately arbitrating with another plugin,
and treat `MONITOR` as read-only: a cancel there still counts, which makes it a
cancel nobody downstream can see coming.

Where priority does matter is vanilla's own events. The engine listens to those
at `LOW` with `ignoreCancelled = true`, so a plugin that cancels a
`PlayerInteractEvent` at `LOWEST` stops a custom item's use before RP Engine
ever sees the click — which is usually exactly what a protection plugin wants.

## Shipping content in your own jar

An addon carries its models, items, vehicles and emotes as an ordinary content
folder inside its jar, under `resources/content/<namespace>/`, and installs it
into the engine on enable:

```java
if (AddonContent.install(this, engine, "skateboards")) {
    engine.reload();   // only when something actually changed
}
```

A `.version` stamp beside the files says which build last wrote them, so
restarting on the same jar copies nothing and reloads nothing - a reload
rebuilds every pack on the server, which is not something to do on every boot
for files that have not changed. A new build writes its own files and only
its own: whatever the server owner added to the folder stays, because the
folder is theirs to extend. Files are written whole or not at all.

**A file the server owner has changed survives your update.** An `.installed`
file beside the content records a hash of each file as it was installed. On a
new build, a file still matching its hash is updated, a new file is added, and
a file that no longer matches (somebody fixed a typo in it, say) is kept as it
is, with a console line naming it and saying to delete it to take the new
version. A folder installed before this record existed has no hashes, so its
first update writes every shipped file as installs always did, then writes the
record; edits are protected from the update after that.

Catch the `IOException` and disable your plugin over it. Content that did not
install is items that do not exist, and failing at boot beats a command that
says nothing an hour later.

## Content of your own

A plugin can be a content source rather than shipping a folder. Claim a
namespace, define into the handle, release it when you disable.

```java
ClaimResult claim = engine.registration().claim("myplugin", ContentSource.EMBEDDED);
claim.namespace().ifPresent(ns -> ns.define(ContentKind.ITEM, "ruby"));
```

The handle is what proves ownership: holding `myplugin` cannot define
`otherpack:thing`, so two sources loading at once cannot corrupt each other's
half of the ID space. `EMBEDDED` content is not second class — same registry,
same ID rules, and the pack builder cannot tell it from a hand-written folder.

### Shipping a content folder in your jar

The usual way to ship content WITH a plugin — a skateboard addon, a furniture
set — is a content folder inside the jar, exactly as a server owner would
write it (`FORMAT.md`), unpacked into `plugins/RPEngine/content/<namespace>/`
on enable and reloaded once:

```java
Path content = engine.getDataFolder().toPath().resolve("content").resolve("myplugin");
if (!Files.exists(content.resolve(".version")) || !Files.readString(content.resolve(".version")).equals(version)) {
    unpackResources("content/myplugin", content);   // your own copy loop over the jar
    Files.writeString(content.resolve(".version"), version);
    engine.reload();                                 // rebuilds every bundle, re-sends to everybody
}
```

`reload()` is `/rp reload`: main thread, every bundle rebuilt and re-sent, so
call it once after your files are in place and only when they changed. The
content itself is replaced before it returns; once the server is running, the
zips are built off the main thread and `ContentLoadEvent` fires when they have
been sent. Called from your `onEnable`, before the first tick, all of it is done
before it returns. Use a
namespace nobody else would — your plugin's name — and put your plugin's name
in `depend` so you enable after the engine. The engine has already built its
packs by the time you enable; the reload is what folds yours in. Everything in
the folder is ordinary content: items, a vehicle, its emotes, its model, and
the server owner can read it, edit it, and see exactly what you installed.

### Rebuilding only the rigs

A player's emote rig wears their own skin, and it is pack content: somebody
who joined after you were sent your packs is the shared default (Steve) on your
screen until you are sent newer ones. The engine rebakes when a new skin
arrives but deliberately sends that build only to whoever joins next, because
every client that receives it reloads its resources. A plugin that needs
everybody to see everybody's skin *now* (a minigame dressing its players in
emotes) calls `engine.reloadRigs()`: main thread, every client sent the new
rigs. Where packs stack (1.20.3+) and the engine serves its own packs, the rigs
are a small pack stacked on top of the server's bundle, so this rebuilds and
re-sends only that pack, reloads no content and fires `RigPackBuildEvent`
rather than `ContentLoadEvent`; the bundle stays byte-identical and clients
keep it cached. Anywhere else the rigs are inside the bundle and `reloadRigs()`
is `reload()`.

On a server with `emotes.rig-skins: player` none of that is needed: a rig is
drawn from the player's own skin, which every client fetches itself, so a
newcomer's rig is there for everybody at once. `engine.rigSkinsInPack()`
answers `false` there; check it before calling `reloadRigs()`, which would
reload every client for nothing.

## Threading

Reads that ask what the server **holds** — `ids`, `info`, the whole of
`ContentRegistry` — are safe from any thread. Anything touching a player, an
entity or a world is main thread only, and says so on the method.

## What is not API

`core.*`, the content loader, the pack builder, and the sync client. If you
find yourself wanting one, that is the signal something belongs in `api` —
raise it rather than reaching in, because a patch release will move it.
