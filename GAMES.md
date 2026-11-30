# Making games and pixel art in 5IY Builder

Three tools in the Builder's top bar:

- **▦ PIXEL LAB** turns any picture into pixel art.
- **✂ CUT & STITCH** cuts sprites and tiles out of pictures, and stitches screenshots into long maps.
- **🎮 GAME MAKER** makes top-down, 3/4 and side-view (platformer) games, with maps, things and
  plain-word scripts, playable on the phone straight away.

Everything is saved in the Builder's folder, so you can also add and change files from a computer.

| Folder | What's in it |
| --- | --- |
| `sprites/<kind>/` | Sprites (as for the world builder). `name_f4.png` is 4 frames side by side; `name_4dir.png` is 4 rows: down, left, right, up. |
| `games/<name>.game.json` | A game (the format is below). |
| `games/tilesets/` | Tile sheets: equal squares, left to right, top to bottom. |
| `games/backgrounds/` | Backdrops: long stitched maps or pictures, any width. |
| `exports/` | Big copies of pixel art, to share. |

## Pixel lab

1. **PICTURE…** brings in a picture.
2. **SIZE** sets how many pixels wide the art is, and how it's shrunk:
   - **Smooth** averages the pixels.
   - **Crisp** keeps each edge on one side.
   - **Pick** gives the sharpest, jaggiest result.

   **Sharpen** helps small details survive the shrinking. **Take away the background** clears what's
   round the subject.
3. **COLOURS** come from one of three places:
   - the picture itself (you choose how many colours; they're found by median cut, then refined to
     sit where the picture's colours are);
   - one of 14 retro palettes;
   - your own palette.

   Brightness, contrast and colourfulness are adjusted before the colours are picked.
4. **DITHER**: pattern dithers (checker, ordered 4×4 and 8×8, lines, halftone dots) mix the two
   nearest palette colours in a fixed pattern, which is the cleanest retro look. Diffusion
   (Floyd–Steinberg, Atkinson, Sierra) scatters them instead. **How much** goes from none to full.
   You can also paint on the picture:
   - **+ DITHER HERE** and **− DITHER HERE** set more or less dithering in places;
   - **KEEP DETAIL** uses crisp shrinking where small things matter (eyes, letters).
5. **OUTLINE & TIDY** adds a dark line round the shape (and along strong edges inside it), and
   removes stray single pixels and pairs.
6. **TOUCH UP** has a pencil, an eraser, a dither brush (two colours in a pattern, at any mix),
   fill and a colour picker. Touch-ups stay put when you change the settings above.

Hold **COMPARE** to see the original. **SAVE…** gives three choices:
- keep it as a sprite;
- send it to Cut & stitch;
- save a 4× copy to `exports/`.

## Cut & stitch

**CUT:**
- **DRAW BOXES**: drag round a sprite and the box shrinks to fit it.
- **FIND THE SPRITES** finds every separate thing on a sheet (on a plain or see-through background).
- **GRID** slices equal cells: set the size, where it starts and any gap.
- **SEE-THROUGH** clears a background colour you tap.

**SAVE…** turns the boxes into one of these:
- separate sprites;
- one animation strip (`_fN`);
- a four-way character (boxes in order down, left, right, up);
- tiles for the world builder;
- a tile sheet for the game maker.

Tiles are found by cutting the area into squares and keeping each different square once.

**STITCH** builds one long map from screenshots:
1. Take screenshots as you scroll through a level, each overlapping the last by a good amount.
2. Add them in order. Each one is lined up with the one before automatically (a coarse search,
   then pixel-exact).
3. If one is off, tap it to nudge it or **LINE UP AGAIN**.
4. **Blend the seams** fades one into the next.
5. Save the map as a game backdrop, pixelate it in the lab, or cut it into tiles.

## Game maker

A game has these parts:
- **a view**:
  - **Top-down**: walk anywhere.
  - **3/4**: top-down, where the player passes behind walls and other things, drawn row by row.
  - **Side view**: a platformer with gravity, jumping, ladders, water and one-way platforms.
- **maps**: three tile layers (ground, middle, over) and a collision layer you paint (solid,
  platform, ladder, water, hurts), plus an optional backdrop (with parallax), a sky colour and music;
- **kinds of thing**: each has a role, a sprite, how it moves and a script:

  | Role | What it does |
  | --- | --- |
  | Player | The one you control. |
  | Enemy | Hurts on touch. In side view, land on it to beat it; B attacks it anywhere. |
  | Item | Picked up on touch. |
  | Person | Talks when you press A next to it. |
  | Door | Goes to a map, at a tile. |
  | Block | Solid. |
  | Decoration | Just there to look at. |
  | Trigger | An invisible area that fires `touch`. |

- **things**: kinds placed on maps;
- **numbers**: coins, hp, keys and so on, with the ones to show on screen;
- **a script** for the game, plus one for each kind.

**How the player moves:**
- **Top-down and 3/4:** walk with the stick; **A** uses what's in front; **B** attacks.
- **Side view:**
  - **A** jumps (hold it for higher, with a moment's grace after running off a ledge);
  - **B** uses or attacks;
  - **up** at a door goes through it;
  - climb ladders, swim in water, and land on enemies to beat them;
  - falling off the bottom hurts and puts you back on solid ground.

**How things move:** stay still, wander, walk back and forth (turning at walls and ledges), chase
the player when near, or fly.

**What happens by default:**
- **Hurt:** with no `when hurt` script, hurt takes 1 from `hp`, and at 0 the game is lost.
- **Items:** with no `when touch` script, an item adds 1 to the number with its kind's name.

### Scripts

Each part starts with a `when` line, and the lines under it say what to do. Indenting is only for
reading.

```
when start
  say "Find the key!"

when touch coin
  add coins 1
  sound coin
  remove it

when use door
  if keys >= 1
    go cave 2 5
  else
    say "It's locked. You have $coins coins."
  end

when every 2 seconds
  spawn slime random 20 3

when var coins >= 10
  say "Ten coins!"
  win
```

**Events:**

| Event | When it fires |
| --- | --- |
| `start` | The game starts. |
| `enter [map]` | The player arrives on a map (or a named one). |
| `touch KIND` | The player touches a thing of that kind. |
| `use KIND` | The player presses A at one. |
| `hit KIND` | The player's attack hits one. |
| `defeat KIND` | One runs out of hits. |
| `hurt` | The player is hurt. |
| `every N seconds` | Every N seconds. |
| `button a` / `button b` | A button is pressed. |
| `var NAME OP N` | A number reaches a value (fires once each time it becomes true). |

In a kind's own script the kind can be left out: `when touch` means touching this kind.

**Actions:**

| Action | What it does |
| --- | --- |
| `say "words"` | Shows words; `$name` puts a number in. |
| `ask "Question?" "Yes" "No"` | Asks; sets `answer` to 1 or 2. |
| `set NAME value` / `add NAME value` | Sets or adds to a number. |
| `if … else … end` | Conditions with `= != < > <= >=`, joined by `and` / `or`. |
| `go MAP [x y]` | Goes to a map by name or number, at tile x, y. |
| `sound NAME` / `music NAME` / `music off` | Plays from the world's `sounds/` and `music/`. |
| `remove it` / `remove KIND` | Takes a thing away. |
| `spawn KIND x y` | Makes a thing appear at a tile. |
| `move it dx dy` | Moves it by tiles. |
| `wait N` | Waits N seconds. |
| `jump` / `shake` | Bounces the player / shakes the screen. |
| `wall x y solid\|platform\|ladder\|water\|hurt\|clear` | Changes the collision at a tile. |
| `tile LAYER x y N\|none` | Changes a tile. |
| `win` / `lose` / `stop` | Ends the game, or stops this script. |

**Values** are numbers, names of numbers, `random N` (1 to N), `it.x`, `it.y`, `player.x` and
`player.y` (in tiles), joined with `+ - *`.

**CHECK** in the script editor lists any mistakes with their line numbers. A game plays even with
mistakes: the bad lines are left out.

### The file format (the API)

`games/<name>.game.json` is plain JSON, so other tools can make or read games:

```json
{
  "format": "5iy-game", "version": 1, "name": "My game",
  "view": "TOP | THREE_QUARTER | SIDE", "tile": 16, "screenW": 256, "screenH": 160,
  "startMap": 0, "startX": 2, "startY": 2, "speed": 70, "gravity": 520, "jump": 230,
  "tilesets": [ { "name": "forest", "file": "games/tilesets/forest.png", "size": 16 } ],
  "maps": [ {
    "id": 0, "name": "Start", "w": 32, "h": 20,
    "layers": [ [count, tile, count, tile, …], …3 layers… ],
    "hits":   [count, kind, …],
    "backdrop": "games/backgrounds/level1.png", "parallax": 1.0, "sky": -10844472, "music": "theme",
    "things": [ { "id": 7, "kind": "coin", "x": 104, "y": 224, "text": "", "flip": false } ]
  } ],
  "kinds": [ { "id": "coin", "name": "Coin", "role": "ITEM", "sprite": "items/coin_f4",
               "moves": "STILL", "speed": 40, "hp": 1, "solid": false,
               "toMap": -1, "toX": 0, "toY": 0, "text": "", "script": "", "color": -1062832 } ],
  "script": "when start\n  say \"Hi\"\n",
  "vars": { "coins": 0, "hp": 3 }, "hud": ["coins", "hp"]
}
```

**Layers and hits** are run-length encoded, row by row: pairs of `count, value`.

**A tile value** is `(tileset + 1) × 65536 + index`, or 0 for none. The index counts squares across
the sheet, then down.

**Hits** are 0 clear, 1 solid, 2 platform, 3 ladder, 4 water, 5 hurts.

**Positions:**
- A thing's `x`, `y` are game pixels at the middle of its feet.
- Door targets and script coordinates are in tiles.

**Roles:** PLAYER, ENEMY, ITEM, PERSON, DOOR, BLOCK, DECOR, TRIGGER.

**Moves:** STILL, WANDER, PATROL, CHASE, FLY.
