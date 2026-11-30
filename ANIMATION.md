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

### Standard poses on realistic characters

The standard poses and moves fit real-proportioned characters (Mixamo- and Meshy-style skeletons),
not only the mannequin:

- **Facing:** a model that faces away in its file is turned to face the front when it's brought in.
- **Finding the body:** collarbones, the head (never an eye or jaw bone) and every finger are found
  by name and by shape.
- **Elbows and knees** hinge the way they really bend: the upper arm or thigh turns about itself so
  the joint below never bends sideways. A raised arm lifts its collarbone too.
- **Hands** curl naturally. Every person's pose and move has a **Hands** slider, from open to fists;
  Point keeps the first finger straight.

These were checked on four realistic rigged humans (Mixamo and Ready Player Me rigs), from the front
and the side, in every pose and through the moves.

## Faces: eyes and mouths (3D rigs)

A 3D rig can have a **face**: eyes and a mouth laid on the body's own surface, like transfers that
follow the curve of the face. They turn, nod and hide behind the nose with the head.

- **Setting it up:** in the Builder (**☺ FACE**), or in Pocket (**Face ☺ › Set up…**).
- **Eyes**
  - Found on the head: two dark marks side by side, level, either side of the middle, with light
    round them. A missed eye is put opposite the one found.
  - Add (**+ EYE**, then tap the face), take away or drag any eye. There are two to begin with; any
    number works.
  - Set their size and height, the coloured ring, the whites, the lids and the lash line, and
    whether the model's own painted eye is covered with skin first.
- **Mouth's place:** drag a box across the face. Its skin can cover the model's painted mouth.
- **A mouth for every sound**
  - Every vowel and consonant of English speech (as dictionaries spell sounds: AA as in fAther, M,
    F, TH…), other sounds (a breath, hmm, uh, oh, a laugh, a sigh, a gasp, shh) and feelings
    (smile, grin, frown, sad, angry, surprised, scared, disgusted, smirk, kiss, tongue out).
  - Each starts with one of 27 standard mouths. Change any of them to a standard mouth, one made
    with sliders, one drawn by hand, one from another rig (or the Builder's `mouths/` folder), or a
    picture. Each mouth has its own size.
- **Eye expressions:** open, blink, happy, sad, angry, surprised, scared, sleepy, squint, worried,
  suspicious, and a wink with each eye. Change any with sliders (upper and lower lids, slant, the
  smiling lower lid, the coloured ring's size, which eyes, and where the brows go), make new ones, or
  draw one.
- **Parts that keep their shape:** each eye, brow and the mouth is a stiff card laid on a smooth fit
  of the face round it, not stretched over the face's own triangles. Moved or resized along the face,
  it keeps its shape and size and follows the face's curve.
  - **Stands out** sets how far it sits proud of the skin.
  - **Sinks into it** sets how far into the skin it may still show.
  - Between them, a part never flickers in and out of the face's polygons.
- **Each character's own style**
  - **Eyes:**
    - roundness, tilt, a lash line and a wing, a lower lash line, lashes standing up from the lid,
      an outline, and the shine;
    - the pupil: round, cat's slit, star, heart, none, or a button (all dark);
    - the coloured ring: smooth, fibres, rings, two-tone (with a second, inner colour), anime
      sparkle or flat toon, with an optional glow;
    - whites shaded at the corners, veins, and eyeshadow with its own colour;
    - colours for the coloured ring, the whites, the lids and the lashes.

    The lids take the skin colour from the model itself, so a blink is the character's own skin.
  - **Eyebrows:**
    - shown or not, bushiness, length, arch, tilt, taper, hairiness, height and how far in they
      start;
    - a shape (natural, straight, angled, round or tadpole);
    - drawn as hairs, solid, soft powder, sketched or dotted;
    - an outline;
    - their own colour (to begin with, the darkest colour above the eyes), optionally fading to a
      second colour at the outer end.

    They move with the expressions: raised, frowning (inner ends down and squeezed together) or
    worried (inner ends up).
  - **The mouth:**
    - **Inside:** from black to pink, and how dark the throat is.
    - **Lips:** smooth, glossy, matte, creased or flat toon, with their edge, shine and a liner in
      its own colour.
    - **Teeth:** how many top and bottom, their shape (round to pointed), the gaps between them,
      their length and fangs. They're drawn plain, shaded, outlined (toon) or with braces.
    - **Tooth by tooth:** take one out, change its length, or make it gold, silver, dark or
      diamond.
    - **Gums, tongue (with its groove and bumps) and uvula,** each with its own colour.
- **Drawing a mouth or an eye by hand:**
  - a **grid** over the picture (off, 4×4, 8×8 or 16×16, the middle lines strongest) keeps every
    mouth the same size and in the same place;
  - **MIRROR** draws both sides at once.

  The grid is only a guide: it isn't part of the picture.

### Zooming in, drawing on, and eyelid wrinkles

- **Pinch to zoom, drag with two fingers to move** on every 3D view in the Builder: the face screen, rigging, hands and the rig preview. The face finder's view is only a starting point. **RESET VIEW** goes back to it, and so does WHOLE / HEAD on the face screen.
- **Draw on the eyes** (Eyes tab › Drawn on by hand › DRAW ON THE EYES…): the eye shows faintly behind as a guide, and you draw over it (freckles, a scar, lid marks, glitter). **SHOWN** sets when the drawing appears: always, only when the eye is closed (marks on the lids), or only when it's open. A drawing made on one eye is mirrored for the other. CLEAR THE DRAWING takes it off.
- **Draw round the mouth** (Mouth tab › DRAW ROUND THE MOUTH…): the mouth at rest shows behind as a guide. Use it for dimples, stubble, smile lines or a scar. The drawing sits on the face around the mouth and moves with it.
- **Eyelids** have two new sliders in the eye style. **Lines on the lids** adds creases that follow the lid, from one soft fold to deep wrinkles, with a line under the eye at the strong end. **Lids' skin texture** adds fine grain and pores. Both show most when the eye is closed or half closed.

### In Pocket: Face ☺ on any frame

- **Mouth:** tap a mouth (A, E, O, OO, M B P, F V, smile…) or any sound to key it from this frame.
  It holds until the next mouth key, at a size of your choosing.
- **Mouth in-betweens** (0–4 frames; 1 to begin with): the mouth eases from one shape into the next
  over the frames just before each mouth key, and lands exactly on the key's frame, so it still
  meets the sound (anticipation). Mouths made from numbers (all the standard ones, and any made
  with sliders) turn into each other; a drawn mouth or a picture fades into the next. 0 snaps from
  shape to shape. This works for lip sync and hand-keyed mouths alike.
- **Eyes:**
  - Tap an expression, drag the dot to say where they look, and move or resize them along the face.
  - **Frames to change** sets how many frames the eyes take to get there. **Blink here** closes and
    opens them.
  - **All eyes** or **Eye 1, Eye 2…:** an eye picked on its own gets keys of its own (look, where it
    looks, size and place). It keeps them until **back with the others**, or until a key for all
    the eyes comes after them: the latest key always wins.
- **Brows:** up or down, and their inner ends (worried or cross), on any eye key.
- **Undo and copy/paste:** every change is a key, with undo. Copy/paste of several frames carries
  the mouths and eyes, and the rig's pose on every frame.

## Voice-overs and lip sync (Pocket)

**Face ☺ › Voice-over and lip sync…**

- **Who speaks:** pick the character, then record. Any number of characters can each record their
  own takes, at any time and on any frames of the same animation.
  - Recording one plays the others' takes, so they can answer each other.
  - **Every character's takes, in order…** lists them all, and mutes or unmutes a whole character.
  - The timeline shows a bar in each speaking character's colour under the frames where they speak.
- **Audio** (an audio interface or USB microphone):
  - **Input:** the interface or USB mic (through a USB-C adapter or hub), a headset, Bluetooth, or
    the phone's own microphone. **Output:** what you hear while recording.
  - **Sample rate:** 44.1 to 192 kHz, as the input allows.
  - **Bit depth:** 16-bit, 24-bit (Android 12 and later) or 32-bit float.
  - **Buffer size:** automatic, or 128 to 4096 frames, with the delay it means.
  - **Which input** of a two-input interface: input 1, input 2, or both mixed.
  - **Test the input:** a level meter.
  - Each take is kept at the quality recorded (**Share it as recorded** in the take's menu).
    Pocket mixes, lip-syncs and exports from a 48 kHz copy.
  - An unplugged device falls back to the phone's own, and a format the device can't do falls back
    step by step.
- **● Record a take from this frame:**
  1. Four rising beeps count in.
  2. The animation plays, with the takes already made (wear headphones), while the microphone
     records.
  3. Tap to stop, or it stops at the last frame.
- **Whisper,** built into Pocket and running on the phone itself (no Termux, no internet once set
  up), hears the words and when each was said. Pocket works out each word's sounds and puts the
  right mouth on each frame: closed lips for M, B, P and lip-on-teeth for F, V are never missed, and
  the mouth rests in the pauses.
- **The take's script** is kept with it (who speaks, each line with its time and frames). It can be
  read, shared, or exported with the others.
- **Takes:** play one, read its script, work its mouths out again, move it to another frame (its
  mouths move too), mute it, or delete it.
- **Playback and export:** takes play with the animation, and go into MP4 exports. **Export** also
  offers the voice-overs as a WAV and the scripts as text.
- **Without Whisper:** type the words (Pocket lines them up with your voice), or use rough mouths
  from loudness.
- **Eyes** are yours to key, on any frame.
- **Setting up Whisper** (**Whisper on this phone…**), once:
  - **Download** Whisper small (English, 190 MB, the most accurate here) or base (English, 60 MB,
    quicker). The download is checked, and picks up where it left off if it stops.
  - **Or choose a model file you have:** any whisper.cpp model, a `ggml-….bin` such as
    `ggml-small.en-q5_1.bin`.
    - A model inside another app's own folder can't be opened by other apps. Copy it to Downloads
      first, or download the same file here.
    - Several models can be kept, and you choose which is used.
- **Whisper in Termux** still works, if you'd rather: see `tools/pocket-whisper/README.md`. Pocket
  uses Whisper on the phone first, then Termux, then typed words or loudness.

### Sound levels (the mixer)

Open it from Voice-over › **Sound levels**, a take's menu, or a rig's menu.

- **The whole film**: one fader for everything.
- **Each character**: a fader for all of their takes.
- **Each take**: its own level, plus **fade in** and **fade out**.

Levels are in dB: 0 is as recorded, −6 is about half as loud, +6 about twice. Double-tap a fader to
put it back to 0.

Each fader's bar shows how loud it is (average, with a mark for the loudest moment), in red where it
would clip. The line at the top says how loud the whole film is and whether it clips.

The **limiter** is on by default. It brings the loudest moments under full scale (with 5 ms
look-ahead, so it doesn't crackle). **Mute** keeps a take's mouths but silences it.

The levels apply when you play, in MP4s, and in the shared voice WAV.

## Rigging (Builder › 3D ➜ RIG › 🦴 RIGGING)

- **The bones** show over the model. Tap a joint to pick it; what it moves turns orange.
- **Move a joint:** drag it. Turn the view to move it in depth.
- **+ BONE** (a jaw, a tail, ears, hair, more fingers…): tap the joint it hangs from, then drag from
  where it starts to where it ends. It takes over the part of the body round it from the bone above,
  fading at the edges.
- **− BONE:** what it moved goes to the bone above. **RENAME** renames the picked bone.
- **WORK OUT WEIGHTS** gives every point of the body to the nearest bones, on its own side for arms
  and legs.
- **RIG AS A PERSON** fits a whole skeleton to a model with none: hips, a back of three, neck, head,
  collarbones, arms, hands, legs and feet, placed from where the legs part and how far the arms
  reach. Then the weights are worked out.
- **RIG THE FINGERS** gives fingers to hands that came without them (a "mitten" model, or one made
  without finger bones). See **Hands** below.
- **Kept poses and moves carry on:** a new bone starts at rest in them, and a removed bone's turn
  passes to its children. UNDO steps back; SAVE keeps it in the `.5rig`.

## Hands (3D rigs)

**Builder › ✋ HANDS** · **Pocket › Poses… › Hands** (or **More… › Hands**)

- **Finding the fingers:** a hand's fingers and thumb are known by their bones' names, or by where
  they start from the hand.
- **Rigging fingers a model doesn't have** (**RIG THE FINGERS**, in Builder's rigging screen, on the
  hands screen, or Pocket's **More…**):
  - **The ends:** the hand's ends are the points farthest over the skin from the wrist.
  - **Each finger** is followed back from its end until its slices widen into the hand. A finger's
    joints go at its natural proportions along the middle of those slices, the first knuckle a
    little past where the finger meets the hand.
  - **The thumb** is the part that meets the hand nearest the wrist, reaches least far along it,
    points most off its line and is thickest.
  - **Mittens:** fingers joined in a mitten are shared out across its width.
  - **Weights:** the hand's hold on the skin passes along each finger, blending at every joint, and
    is smoothed over the skin so nothing tears between fingers or across a coarse joint.
  - **Robots:** a hand of separate pieces (a robot's finger segments) is joined where its pieces come
    closest, and each small piece moves whole.
  - Tried on hands of several kinds: dense skin, low-poly gloves, a cartoon hand and a robot's
    segments. The new bones sit within about a centimetre of an artist's own.
- **Hand poses that only move the hands:**
  - **The poses:** relaxed, open, spread wide, fist, point, thumbs up, peace, OK, pinch, grip,
    claw, flat, horns, call me and counting.
  - **Which hand:** its left, its right or both.
  - **Curl and Spread** bend the fingers more or less, and fan them apart or together.
  - **OK and Pinch** bend the thumb and first finger until their tips meet, whatever the hand's
    size.
  - The thumb curls across the palm towards the fingers, as a thumb does.

## Holding things (3D rigs)

On the hands screen, **HOLD:** puts something in the hand, and the hand closes round it.

- **The props:** a regulation baseball (7.3 cm, stitched along its figure-eight seam), a sword
  (diamond blade, cross guard, leather grip, pommel) and a yellow pencil (six-sided, sharpened, with
  its band and eraser).
- **Bringing one in:** **A MODEL…** brings in any GLB, FBX or USDZ as a prop. It's held as its
  shape suggests:
  - round: in the whole hand;
  - a handle or shaft: wrapped round its slimmest steady stretch, the other end forward;
  - thin like a pen: pinched a fifth of the way back from its point.

  A model made in centimetres or inches is brought to a size a hand can hold.
- **How each kind is held:**
  - **A ball** sits in the palm.
  - **A handle** crosses the base of the fingers, from the heel of the little finger out past the
    thumb.
  - **A pen** lies between the thumb and first-finger tips, resting back over the thumb's web.
- **Closing the hand:** each finger and the thumb bend, all their joints together. Where a part
  touches, it stops and the joints past it carry on, so the fingers wrap round whatever shape it is.
- **Adjusting:** sliders size it, slide it along and turn it in the hand. **LET GO** puts it down.
- **In Pocket,** a prop held is kept from that frame on: it moves with the hand, and the grip
  carries through the hand's later keys until it lets go on a later frame. It's drawn in the
  animation and in every export.
- A hand with no finger bones holds a prop against its palm.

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

**Marks: frames to come back to.**
- **Setting a mark:** tap **⚑ Mark** on the timeline at any time, even while the animation plays (it
  marks the frame showing). On a still frame that's already marked, **⚑ Unmark** takes the mark off.
- **Where they show:** orange flags on the frames, and ticks along the timeline for the whole
  animation.
- **Marks** lists them all:
  - go to one, or to the next or previous mark;
  - write a note on a mark (what to fix);
  - take one off, or clear them all.
- Marks move with their frames when frames are added, deleted or moved, and are saved with the
  drawing.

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

5IY's own format: a zip with a different ending (rename one to `.zip` to look inside). It holds a 3D
rig or a flat 2D one.

**A 3D rig** (`style` "3d" in `rig.json`):

- `rig.json`: the skeleton (each bone's name, parent, joint, end, middle and a few surface points, in
  metres, y up, facing +z), height, ground point, credit, the kept poses and moves, and its `face`
  (below).
- `model.bin`: the model. Every point at rest with its normal, picture coordinates and up to 4 bones
  holding it (and how much); the triangles by material; the materials (colour, picture,
  see-through).
- `tex/`: the model's pictures.
- `face/`: mouths and eyes drawn by hand or brought in as pictures.

**The `face` in `rig.json`:**

- `eyes`: each with its `spot` (bone, middle, the way out of the surface, up, width and height, and
  the surface's bulge round it as a 17 × 17 grid, so a moved or bigger eye still follows the face)
  and its colours.
- `mouth`: the mouth's spot.
- `mouths`: each made from numbers (`shape`) or a picture (`file`), with its size.
- `sounds`: sound → mouth.
- `looks`: the rig's own eye expressions.

**A flat 2D rig:**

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
| Swapping mouths and expressions (lip sync) | Yes: a mouth for every sound and feeling, eased between, put on frames from a voice-over |
| Face rigging: eyes, brows, mouth styles | Yes: eyes keyed together or one by one, articulated brows, teeth, gums, tongue and uvula, per character |
| Hand poses and finger rigging | Yes: 16 hand poses on the hands alone; fingers found and rigged on models without them |
| Props held in the hand (attach to a bone) | Yes: a ball, a sword, a pencil or any model, the fingers closed round it |
| Draw-order keys | Not yet (order follows depth automatically) |
| Physics / follow-through (tails, hair, capes) | Not yet: planned as a "Wobble" on chosen bones |
| Pins (keep a foot planted) | Not yet |
| Events and state machines (for game logic) | For the game's next phase: "when walking, loop Walk; when hit, play Hurt" |
| Graph editor for curves | No: the five eases cover most needs on a phone |
