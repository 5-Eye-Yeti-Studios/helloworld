# Rigs and animation: 5IY Builder → 5IY Pocket → the game

A character made once in 3D can be posed, turned and animated as 2D art on a phone, then used
in the game. This page covers the whole path, the tools, and the file format.

## 3D models: GLB, FBX and USDZ (e.g. from Meshy)

Pocket brings in a rigged 3D model whole and **draws the model itself, live, in every pose**: real 3D,
seen from any angle, with its own pictures and colours, a depth buffer, and light from the upper
left. Nothing is cut into pieces, so there are no seams, no gaps at the joints and no missing angles.

- **The three formats Meshy exports a rigged, animated character in all work:**
  - **GLB** (also `.gltf`, with its files in a zip);
  - **FBX** (binary FBX 7.x, with pictures inside it or beside it in a zip);
  - **USDZ** (with a binary `.usdc` or a text `.usda` scene inside), plus a lone `.usdc` or `.usda`.

  Blender, Mixamo, Sketchfab and most 3D tools write these too. A zip holding one model and its
  pictures works: the model's base-colour picture is found by name.
- **What's read:** meshes, normals, picture coordinates, base colours and base-colour pictures, the
  skeleton, how the mesh is skinned to it (up to 4 joints a point), and the model's animations
  (each becomes a move). Units and axes are sorted out: centimetres → metres, z-up → y-up. Each
  joint rests where the mesh was bound to it (its T- or A-pose).
- **Not read:** Draco-compressed GLB (export again without it), ASCII FBX (export as binary), blend
  shapes, and the PBR extras (normal, roughness and metal maps): the model is lit simply, as 2D
  art usually is.
- **Bring it in:** in a drawing, **Rig ✥ › A 3D model: GLB, FBX or USDZ…**, or share the file to
  5IY Pocket from Meshy or a file manager. It's kept in Pocket for every drawing.
- **Pose and animate it** exactly as any rig:
  - drag joints, and use the joint sliders (forwards/back, up/down, twist, size);
  - turn, tilt, resize and rotate the figure;
  - key frames;
  - use **Poses…** for the standard poses and moves, and the model's own animations under Kept.
- **No skeleton?** It can still be turned, tilted, sized and moved as a whole. Rig it first
  (Meshy's Rig, Mixamo or Blender) to pose it.
- **Speed:** it draws as a quick draft while a finger drags, then smoothly. On a computer a
  1,300-pixel-tall figure takes about 15 ms as a draft and 30–55 ms smooth, even with 100,000
  triangles. A phone is a few times slower.

The wooden mannequin that comes with Pocket is now a 3D model too. Drawings made with the older,
flat 2D mannequin keep it.

**5IY Builder › 3D ➜ RIG** also takes GLB, FBX and USDZ. Its default makes a 3D rig (a `.5rig`
holding `rig.json`, `model.bin` and the model's pictures, in `tex/`) to pose, keep poses with and
send to Pocket. The older flat 2D pieces (below) can still be made, from GLB only.

## Flat 2D rigs (the older way)

A **2D rig** is a character cut into pieces: one per bone (upper arm, forearm, head, and so on).
Each piece is drawn ahead of time from many angles: turned all the way round, and seen from a
little above and below.

When you pose it, each bone turns in 3D. When it's drawn, each piece uses its picture from the
nearest angle and is rotated and squashed to match exactly. Each picture is laid over a fine
**skin** whose points near a joint follow both bones, the way a 3D model's skin does, so a bent
elbow or knee stays joined instead of opening up. Where two bones meet, the skin turns part of
the way round the joint (their turns are blended, not their positions), so a twisted or sharply
bent joint keeps its thickness instead of pinching thin. Under every joint sits an **underlay**: the
body either side of the joint drawn as one piece, so even a deep bend never shows a gap. Lines
are drawn only where the body really has an edge, never where a piece was cut from its
neighbour, so there's no crack at the joints when it stands still either. So the figure can:

- turn round and tilt, like Live2D's head-turn parameters but for the whole body;
- bend at every joint;
- grow or shrink at any joint;

while staying flat, hand-drawn-looking 2D art that's light enough for a phone and a game.

## 1. Make a rig: 5IY Builder › 3D ➜ RIG

- **Bring in a model.** Put a rigged 3D model in the world folder's `models/` folder, or pick one
  anywhere on the phone.
  - Format: glTF 2.0 (`.glb` is easiest). This is what Blender, Mixamo, Sketchfab, VRoid and most
    3D tools export.
  - Turn Draco compression off.
- **No model?** Pick **the wooden mannequin**, which comes with the apps.
- **Choose the options:**
  - **Look:** cel-shaded (the game's style), smooth, or pixel art.
  - **Angles:** every piece is drawn from all round: 8 turns × 5 heights and from straight above
    and below (the default), a lighter 8 × 3, or 16 × 5 for the smoothest turning. Drawing from
    above and below is what lets an arm held out twist palm up, or a leg kick up, and still look
    right: there's a picture from close to every angle a bone can face.
  - **Detail:** 256, 512 or 1024 px tall.
  - **Real height:** worked out automatically (models made in centimetres are brought down to
    metres), or typed in.
  - **Moves:** whether to bring in the model's own animations (walk, run…).
- **What the Builder does:**
  - Keeps the bones that matter, about 30 at most; fingers, eyes and so on ride with the hand or
    head.
  - Gives each triangle to the bone that holds it, with a little overlap at the joints.
  - Gives each piece a skin: a fine mesh over its pictures, weighted to the bones from the
    model's own skinning, so the art bends at the joints. Where a skin runs past its piece's
    cut, it takes its depth and weights from the body that's really there, so the two pieces
    either side of a cut move together.
  - Draws every piece from every angle. Lines go only on real edges (the body's outline, an arm
    in front of the chest), not on cuts.
  - Draws an underlay for every joint, laid under the two pieces it joins.
  - Turns the model's animations into poses.
- **Result:** a `.5rig` file in `rigs/`. Look at it turned and tilted, play its moves, then
  **SEND TO POCKET**.

Rigs made by an older Builder show a line or a gap at the joints, or look wrong when a limb is
twisted or raised: make them again from the model to get clean cuts, skins, underlays and
pictures from all round. The Builder says so under a rig that needs it.
Pocket's wooden mannequin updates itself.

### Look at it, pose it, keep poses and moves with it

The Builder's rig screen shows the rig turned and tilted (sliders), and:

| Button | Does |
|---|---|
| POSES & MOVES | The standard poses and moves (below), each with sliders and a live preview. SHOW ON THE RIG puts it on the rig; KEEP WITH THE RIG saves it inside the rig, by name. |
| ✥ POSE IT | Joints show: drag a blue joint to swing the bone to it, a red end (hand, foot, head) to reach with the limb. Tap a joint for its sliders: forwards/back, up/down (out/in), twist and size. |
| KEEP POSE | Saves the pose on screen inside the rig, by name. |
| KEPT… | The poses and moves kept with the rig: show, rename or take off. |
| ▶ MOVE / ■ STILL | Plays the moves kept with the rig (the model's own, and any kept here). |

Whatever is kept travels inside the `.5rig`: SEND TO POCKET takes it along, and Pocket lists it
under **Poses… › Kept with this rig**. Sending the same rig again (same name and bones) updates
Pocket's copy, so drawings that use it carry on.

### Standard poses and moves

Worked out from the rig's own skeleton, so they fit any proportions. The Builder and Pocket find
the body parts from the skeleton's shape, whatever the bones are called (Mixamo, VRoid, Blender,
game rigs). Every one has sliders.

| For | Poses | Moves |
|---|---|---|
| People (two legs, two arms) | Stand, T-pose, Wave, Point, Hands on hips, Cheer, Think, Shrug, Crouch, Kneel, Sit on a chair, Sit on the floor, Run (one moment), Jump (in the air), Fighting stance, Bow, Lie down, Look | Idle (breathing), Walk, Run, Sneak, Jump, Wave, Nod, Shake, Clap, Dance, Punch, Kick, Sit down, Look around, Spin, Jumping jacks, Hop, Fall down, Bob, Sway, Wobble |
| Animals (four legs) | Sit, Lie down | Walk, Trot, Breathe, Bob, Sway, Spin, Wobble, Look around |
| Anything else | | Breathe, Bob, Sway, Spin, Wobble (tails, ears, hair swish one after another), Look around |

Examples of sliders: a walk has frames per step, steps, stride, arm swing, knee lift, lean,
extra bounce, and on the spot or moving forwards; a jump has crouch, height and arm swing; a
wave has which hand, arm height, wave width and how many. Every pose is stood on the ground by
its lowest point (feet, knee, or back when lying down); a jump's height is added on top.

Tested with the Khronos sample models (a textured walking man, an animated fox and a plain test
figure) and the mannequin. Each took 1–7 s on a computer; a phone will be slower.

## 2. Animate it: 5IY Pocket › a drawing › Rig ✥

Bring the rig into any drawing: **Rig ✥ › Bring in a rig**, or ☰ › Bring in a rig. It goes on
its own layer, above and below your drawn layers.

| Do this | To |
|---|---|
| Drag a blue joint | Swing the bone that leads to it (an elbow swings the upper arm) |
| Drag a red end (hand, foot, head) | Reach: the arm or leg bends to follow (inverse kinematics; can be turned off) |
| Drag the green square (hips), or anywhere off the bones | Move the whole figure |
| Drag a corner of the yellow box (nothing picked) | Resize the whole figure about its middle |
| Drag the ⟳ knob above the box | Rotate the whole figure in the picture (snaps upright, sideways and upside down) |
| Sliders, nothing picked | **Turn it round** (snaps to 45°), **Tilt** (+ from above), **Size** (shown in px and in your scale's units) |
| Sliders, a joint picked | That joint in its own terms: **Forwards / back**, **Up / down** (**Out / in** for a leg, **Left / right** for the back and neck), **Twist** (turning about its own length, like a forearm going palm up; **Turn left / right** for the head and back) and **Size** (everything below it grows with it). Any joint can point any way and twist. The colours make room for the four sliders while a joint is picked. |
| ◇ Key / ◆ Keyed | Keep this frame's pose as a key, or turn it back into an in-between |
| Poses… › Standard poses / Standard moves | The poses & moves screen: pick one, set its sliders (the preview plays it; drag the preview to turn it), then **Use**. A pose goes on this frame; a move is laid down as keys from this frame on (frames are added if needed). **Keep with the rig** saves it with the rig |
| Poses… › Kept with this rig | Poses and moves kept with the rig (in the Builder or here) and the model's own moves; ✕ takes one off |
| Ease… | How it moves to the next key: smooth, even, speed up, slow down, or hold then jump |
| Mirror | Swap left and right (LeftArm ↔ RightArm, arm.L ↔ arm.R, _l ↔ _r…) |
| Pose… › Copy / Paste | Put a pose on any frame |
| Reset… | Reset a joint, the whole pose, face front, or stand upright (no rotation) |
| Delete | Take the rig out of the drawing (asks first; Undo brings it back) |
| More › Bring in a move | The poses & moves screen on its moves |
| More › True scale | Size the figure from the drawing's scale (e.g. 1 m = 230 px), on every frame |
| More › Outline | The ink line round the whole body: thickness and colour |
| More › Copy this frame onto a drawing layer | Draw details over a posed frame |

**Every change keys the frame you're on.** Frames between keys are worked out for you (the
in-betweens), eased as you chose. Onion skins, playback and every export work with rigs: GIF,
MP4, WebM, PNG sequence and sprite sheet. Keys show as yellow diamonds on the timeline.

## 3. Measure: 5IY Pocket › Measure

- **Rulers:** drag to measure; drag an end to adjust. Each ruler shows its length and angle, and
  snaps level, upright or to 45° when close.
- **Set scale:** draw a ruler along something you know, then type its real size: "1.8 m",
  "6 ft", "16 tiles" or "1 head". After that every ruler, the grid and rig sizes read in that unit.
- **Units:** pixels, metres, centimetres, feet, inches, game tiles, or heads (the animator's
  "so many heads tall"). Lengths convert between each other.
- **Guides:** level and upright lines. Drag them to place them; drag one off the picture to take
  it away.
- **Grid:** one unit to a square.
- **Line-up:** level lines across the whole picture from every ruler's ends, to keep characters
  the same height across scenes. This is the model-sheet "line-up" that studios hand to every
  animator.
- **Safe areas:** action-safe 93%, title-safe 90%.
- **Use this scale in new drawings:** every drawing starts at the same scale.

Measurements are only for looking: they're never drawn into the picture or the exports.

## 4. The `.5rig` format (for the game and anything else)

A zip containing:

- `rig.json`:
  - the skeleton: each bone's name, parent, and joint / end / middle points in metres (y up,
    facing +z);
  - the angles each piece was drawn from (`views`);
  - for each bone and view, the picture's file, size and where the joint sits in it;
  - picture pixels per metre, height, the ground point, the look and the model's credit;
  - per bone, `patch` (its joint's underlay pictures, as `images`) and `hull` (a few points on
    its piece's surface, so a pose can be stood on the ground);
  - the moves (the model's own and any kept), one pose per frame, and the kept `poses`, by name;
  - `maker`: which Builder made it (3 = clean cuts and underlays, 4 = also drawn from all round,
    above and below).
- `parts/b<bone>_v<view>.png`: the pictures; `parts/j<bone>_v<view>.png`: the underlay at that
  bone's joint.
- `mesh.bin`: the skins. Per point: where it is in the picture (0–1), where it sits on the model
  at rest, and its two bones with their weights. Each picture's entry in `rig.json` says which
  points and triangles are its own. A rig without it still works, drawn as rigid pieces.
- `preview.png`: the turnaround.

A pose is, per joint, `turn`, `nod`, `bend` (degrees) and `size`, plus where the figure stands
(`x`, `y`), its `turn`, `tilt`, `roll` (rotated in the picture), `size` (px per metre) and
`lift` (hips moved, metres).

All of it lives in its own module, `android/rig/` (used by Pocket and the Builder only; the
music app doesn't include it). The game can use the same module to draw rigs exactly as Pocket
does:

- `RigSolver.solve(rig, pose)` works out the bones.
- `RigSolver.layout(...)` gives each piece's picture, its 2D matrix and its skinned points,
  back to front.
- `RigTrack.at(frame)` plays keyed animation.
- `RigMove` plays the model's moves.
- `Body(rig)` finds the body parts; `RigMoves` makes the standard poses and moves
  (`RigMoves.frames(rig, body, values)`).

## What other tools have, and what's here

Researched against Spine, DragonBones, Moho, Rive, Live2D and Toon Boom Harmony.

| Standard feature | Here |
|---|---|
| Bones, parent/child, forward kinematics | Yes |
| Inverse kinematics (reach) | Yes: two-bone reach on hands, feet and head |
| Keyframes with easing, auto-key, in-betweens | Yes (smooth, linear, ease in, ease out, stepped) |
| Onion skin / ghosting | Yes |
| Mirror / flip pose, copy/paste pose | Yes |
| Head and body turns (Live2D Angle X/Y) | Yes, from real 3D, for every joint |
| Per-bone scale | Yes |
| Import animation (mocap / model moves) | Yes, from glTF animations |
| Field guide, rulers, scale, guides, grid, line-up | Yes |
| Export video, GIF, PNG sequence, sprite sheet | Yes |
| Mesh deformation (bending art smoothly) | Yes: skins weighted from the 3D model, two bones per point, turns blended round each joint (no pinching), and an underlay at every joint |
| Twist (torsion) and full 3-axis joint rotation | Yes: every joint swings forwards/back and up/down and twists about its own length |
| Pose and motion library (presets) | Yes: 18 poses and 21 moves for people, 10 for animals, 6 for anything else, each with sliders |
| Skins / swapping a piece's drawing (hands, mouths) | Not yet: next for lip-sync and expressions |
| Draw-order keys | Not yet (order follows depth automatically) |
| Physics / follow-through (tails, hair, capes) | Not yet: planned as a "Wobble" on chosen bones |
| Pins (keep a foot planted) | Not yet |
| Events and state machines (for game logic) | For the game's next phase: "when walking, loop Walk; when hit, play Hurt" |
| Graph editor for curves | No: the five eases cover most needs on a phone |
