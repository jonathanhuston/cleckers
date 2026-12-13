# Cleckers risk check

What was tried, what happened, and what it means, kept from the first day. The handoff
(`handoff-2026-12-04.md`) listed these as risks; nothing there had been run.

## Results

| Risk | Result | Date |
|---|---|---|
| Humble UI runs on this Mac with JDK 27 | Yes. A window opens and repaints when a signal changes. | 4 Dec 2026 |
| The Mac main thread | No `-XstartOnFirstThread` needed. `ui/start-app!` runs JWM's loop on a thread of its own and that works. | 4 Dec 2026 |
| Native access on JDK 27 | Works without a flag, with a warning on stderr. `--enable-native-access=ALL-UNNAMED` silences it; it is in every alias. | 4 Dec 2026 |
| Seeing the result without a window | Yes. A component tree draws into an off-screen Skija surface and saves as a PNG. | 4 Dec 2026 |
| Clicking without a window | Yes, with one stub (see below). | 4 Dec 2026 |
| Dev loop | Yes. A reload repaints the open window (paint count 2 to 3). | 4 Dec 2026 |
| A board built from components | Yes: `ui/grid`, `ui/rect`, `ui/clickable`, `ui/stack`, `ui/padding`, `ui/svg`, no canvas anywhere. | 4 Dec 2026 |
| Animation | Yes, with components: a signal ticked every 8 ms while a piece slides. 60 frames a second in the real window. | 4 Dec 2026 |
| Packaging | Yes: `jpackage` with a `jlink` runtime of three modules, 70 MB. | 4 Dec 2026 |
| Signing and notarising | Accepted first time, with the two native libraries signed inside the jar. | 4 Dec 2026 |
| Fedora | Yes: runs, packages and installs, after two changes for Linux (see "Fedora"). Jonathan has played it there. | 5 Dec 2026 |
| Menus | None. JWM 0.4.25 has no menu class in its jar. Controls are in the window and on keys. | 4 Dec 2026 |

## Notes

### The toolchain

- macOS 27.2 arm64, OpenJDK 27.0.1, Clojure CLI 1.12.7. Humble UI at `ebb540a` brings Clojure
  1.12.5, JWM 0.4.25, Skija 0.143.17. The first run downloads Skija's native jars for all four
  platforms (about 46 MB) because Humble UI's `deps.edn` lists them all.
- `clojure -Srepro` everywhere: the user-level `deps.edn` adds ClojureScript and rebel-readline.

### Drawing off screen

`ui/window` builds its node with the private `ui/app-node` and draws it with `protocols/-draw`.
The same two calls work against a raster surface:

```clj
(let [node (#'ui/app-node nil app)
      bounds (util/irect-xywh 0 0 w h)
      ctx {:window nil :scale 2.0 :mouse-pos (util/ipoint 0 0)}]
  (with-open [surface (Surface/makeRaster (ImageInfo/makeS32 w h ColorAlphaType/PREMUL))]
    (protocols/-draw node ctx bounds (util/ipoint w h) bounds (.getCanvas surface))
    ...encode (.makeImageSnapshot surface) as PNG...))
```

`w` and `h` are pixels; with `:scale 2.0` the layout is in half that many points.

### Clicking off screen

`protocols/-event` on the same node takes event maps. A click on a `ui/clickable` is three
events at a point in pixels: `{:event :mouse-move :x :y}`, then `{:event :mouse-button :button
:primary :pressed? true :x :y}`, then the same with `:pressed? false`. The node must have been
drawn once first, so it knows its bounds.

With no window, `ui/force-render` throws (`Window.requestFrame()` on null), and the exception
swallows the click. Dev and test code wraps the calls in
`(with-redefs [ui/force-render (fn [node _] (util/set!! node :dirty? true))] ...)`. Never in `src/`.

### The dev loop

Humble UI's `ui/window` redraws when the var or atom it was given changes. `clj-reload` unloads a
namespace and loads it again, which makes a new var, so a window given `#'app` would keep the old
one. Humble UI's own examples give the window a `defonce`'d atom and `reset!` it at the bottom of
the namespace; `clj-reload` keeps `defonce` values across reloads. `cleckers.main` does the same.

### Animation, as read in the source

Humble UI has no animation helper. Its own animated components (`ui/switch`, animated images)
read `util/now` while drawing and call `window/request-frame` until the animation is over.
`ui/translate` takes `:dx` and `:dy` as numbers or as functions of the container size.

## Search speed (Task 3)

`clojure -Srepro -M:dev -m cleckers.bench`, 4 December 2026, after a 1.5 s warm-up:

| Position | Budget | Depth reached | Nodes | Nodes/s |
|---|---|---|---|---|
| Opening | 0.5 s | 7 | 56,427 | 112,700 |
| Opening | 1 s | 8 | 113,517 | 113,400 |
| Opening | 2 s | 8 | 228,273 | 114,100 |
| Middlegame | 0.5 s | 10 | 62,244 | 124,300 |
| Middlegame | 1 s | 10 | 122,717 | 122,600 |
| Middlegame | 2 s | 11 | 246,629 | 123,300 |

The middlegame to a fixed depth: depth 4 in 2 ms, depth 6 in 13 ms, depth 8 in 82 ms.

Plain persistent vectors and maps, no bitboards, no transposition table: about 115,000 nodes a
second, which is plenty for checkers at these depths. Two things in `rules` keep `play` from
generating the moves a second time: each move carries the position it was generated for as
metadata, and the rules keep the last `legal-moves` answer by identity (the search asks for a
position's moves and then for its `result`).

The levels in `logic/levels` come from this: depths 1, 3, 5 and 8 for levels 1 to 4, and level 5
as deep as two seconds allow.

## The view (Tasks 5 and 6)

### What the board is made of

No `ui/canvas` anywhere. The 64 squares are a `ui/grid` with eight stretch columns and rows; each
square is a `ui/clickable` around a `ui/stack` of `ui/rect`s. A piece is a stack of rounded
`ui/rect`s (a radius far larger than the square makes a circle; Skia clamps it) with stroke
paints for the rim and grooves. The crown is a `ui/svg` given the SVG as a byte array made once:
`ui/svg` keeps its picture for as long as `:src` is the same object.

### Sizes are functions of the "container size", and that is not the parent's size

This is the thing to know about Humble UI's layout at this commit. `ui/size`, `ui/padding` and
`ui/gap` take numbers (points) or functions of a size. The size they are given is the
`container-size` handed down the tree while drawing, which starts as the window's content size
and changes only where a node changes it:

- `ui/padding` passes on the container less its padding (and, a bug, takes the left and right
  padding off the height too, which does not matter with equal padding all round);
- a `ui/column` passes a stretch child the height it gave it;
- `ui/size` with both dimensions passes on exactly that size;
- `ui/grid`, `ui/stack`, `ui/align`, `ui/rect` and `ui/clickable` pass it on unchanged, and
  `ui/grid` lays out its columns from it, not from the rectangle it was given.

`ui/translate` is the exception: its `:dx` and `:dy` functions get its own bounds.

So the board is `[ui/center [ui/size {:width side :height side} ...]]` with
`side = (fn [{:keys [width height]}] (min width height))`, inside the column's stretch child:
that makes the square and sets the container to the board for everything inside it. A piece's
margins are then fractions of a square written as `(/ width 8)`. On the layer where a piece
slides, a `ui/size` of one square has changed the container again, so the same piece is drawn
with `(/ width 1)`: `view/piece-view` takes that divisor as an argument. The first version did
not, and the sliding piece came out oversized with no rim.

`ui/with-bounds` sounds like the way to learn a size, but it too passes the container size, not
the node's rectangle.

### Re-rendering

A component function is called again whenever its element is not `identical?` to the last one,
so every state change re-renders all 64 squares. That is fast enough not to matter. A component
is also re-rendered when a signal it read changes, and only that component: the moving piece
reads the progress signal, so a tick during a slide re-renders one small component, not the
board.

Humble UI catches an exception thrown by a component and draws a red error box in its place
(`ui/make`), logging through `util/log-error`. A headless test therefore cannot rely on an
exception escaping: `cleckers.harness` collects what `util/log-error` is given.

### Animation

Humble UI has no animation helper for application code. Of the three ways the design listed, the
first worked and the other two were not needed:

- `main` keeps a signal `*progress` holding `{:id anim-id :t 0..1}` and, while a hop slides, a
  `util/schedule` timer every 8 ms sets `:t` from the clock. The timer only posts the tick to
  the window's thread (see "Signals are not thread-safe" below).
- The view's `moving-piece` reads it and places the piece with `ui/translate`, whose `:dx` and
  `:dy` are functions of the board's size.
- The signal carries the id of the hop it is for, and the view counts it only when the id
  matches. Otherwise the first frame of a new hop could be drawn with the old hop's `:t` of 1.

Measured in the real window with `clojure -Srepro -M:dev -m cleckers.frames` on 4 December 2026
(a 220 ms hop; the design asks for at least ten frames, none more than 40 ms apart):

| Slide | Frames | Longest gap | Mean gap |
|---|---|---|---|
| Human, first of the session | 11 | 33.3 ms | 18.3 ms |
| Computer's reply | 13 | 24.1 ms | 16.6 ms |
| Human | 13 | 18.4 ms | 16.7 ms |
| Computer's reply | 13 | 18.4 ms | 16.5 ms |
| Human | 13 | 18.3 ms | 16.6 ms |
| Computer's reply | 13 | 18.6 ms | 16.7 ms |

That is the display's 60 frames a second. The first slide after launch is a little rougher while
the JIT warms up.

### Signals are not thread-safe

Found by the final review, not by the build. Humble UI's signals and its rendering are not
synchronised (`signal.clj` has a `TODO synchronize`). A component is marked dirty when a signal
it read changes and marked clean after it renders; a reset arriving from another thread while
that render is in progress is lost, and the window keeps showing the old state until something
else redraws it. The reviewer reproduced it with this app's own tree: 379 lost repaints in
3,000 overlapping resets. Requesting a frame from another thread is safe (Humble UI's animated
images do it); resetting a signal is not.

In the first version `dispatch!` ran on whichever thread called it (the window's for clicks, a
timer's for the end of a slide, the search's for its answer) under a lock of its own. Now every
event is handed to the window's thread with `app/doui-async` and applied there, and so is every
tick of the slide's clock. There is no lock, and the ticker's start and stop cannot race.
Measured again afterwards: the slide still draws 13 frames in 220 ms.

A search that throws is reported on stderr and answered with the first legal move, so the game
cannot be left saying "Thinking…".

### Drag and drop (added 5 December 2026)

Asked for by Jonathan after playing. Built from components, with no hit-testing by arithmetic:

- Humble UI hands every mouse event to every node (containers pass events to all their
  children), and a `ui/mouse-listener` tracks whether the pointer is over it. So each square is
  one: its `:on-button` says the mouse went down on it, and its `:on-move` and `:on-out` keep an
  atom, `*over`, holding the cell the pointer is on. `:on-out` clears it with `compare-and-set!`,
  because the square the pointer has entered may be told before the one it has left.
- A `ui/event-listener` at the top of the tree, with `:capture? true`, hears the button come up
  anywhere in the window and dispatches `:pointer-released` with `@*over`. It has to capture:
  without it a listener is not called when a child (a button under the board) took the event.
- `ui/draggable` round the board reports `:delta-start`, how far the mouse has moved since it
  went down, in points. That goes into a signal, and the carried piece is drawn that far from
  its square with `ui/translate`, on the layer the sliding piece uses. The arglist in `ui.clj`
  for `ui/draggable` (`:pos :on-dragging :on-drop`) is out of date: the only option is
  `:on-drag`, and nothing reports a drop.
- `ui/clickable` is gone from the squares; a click is the mouse going down and coming up on one
  square, decided in `logic`.

Checked headless (drags through the real tree in both orientations, off the board, onto a
button; whole games played by dragging) and in the real window with real JWM events posted to
it (`cleckers.frames`): a piece carried one square diagonally moved the signal by 81 points
each way, 22 frames were painted during the drag with none more than 17 ms apart, and letting go
on the landing square moved the piece with no slide.

A `MouseButton` in a JWM `EventMouseButton` is a bit mask (1 for the primary button), not an
index.

Not possible to check from a program: what happens when the button is released outside the
window. If JWM does not deliver that release the piece stays carried until the next press,
which `logic` treats as a fresh press.

### Controls

`ui/switch` and `ui/checkbox` draw themselves in fixed colours (the switch's blue is a constant
in `switch.clj`), and `ui/button`'s styles are a fixed map, so none of them can take the Cordoba
colours. The controls are `ui/clickable` around a `ui/rect` and a `ui/label`, with the
clickable's child given as a function of its state for the hover colour.

### Keys

Letters arrive as `{:event :key :key :n :modifiers #{...} :pressed? true}`; Command is
`:mac-command`. `ui/key-listener` at the top of the tree sees every key the children do not
take.

### The window has no minimum size

JWM 0.4.25 has no call to set one. Below about 520 points wide the controls are clipped on the
right, and at 200 by 200 the status line and the piece counts overlap. Nothing throws and the
board stays square. Not fixed.

### Driving the real window from a script

`clojure -Srepro -M:dev -m cleckers.dev --port 5599` opens the window and a socket REPL;
`printf '(cleckers.main/dispatch! {:event :square-clicked :cell 40})\n' | nc -w 2 localhost 5599`
then plays in it, and `@cleckers.main/*state` can be read back. Checked this way: a move slides,
the search answers on its own thread, the reply slides, undo takes both back, and changing the
level writes the prefs file.

## Soak (Task 7)

`clojure -Srepro -M:dev -m cleckers.play`, 4 December 2026. Every game ran to a result and
Humble UI logged no error.

- Two games with the human's moves clicked in the real component tree (a random legal move each
  turn): as Dark against level 1, lost in 23 turns; as Light against level 3, lost in 22.
- Twenty games of the computer against itself, four at each level, each search capped at
  100 ms: fourteen wins (63 to 203 plies), four draws by repetition (118 to 338 plies) and two
  by the forty-move rule (168 and 301 plies). Both kinds of draw happen in real play, so both
  rules are exercised.

A level's two sides are the same player with a shuffled first choice among equal moves, so the
results say the game ends properly, not which side is better.

## Packaging (Task 8)

| Step | Result |
|---|---|
| Uberjar | 18 MB. AOT-compiled from `cleckers.main`; Humble UI's lazily loaded component files stay as source and load in about a second. |
| Other platforms' natives | Left out: the three other Skija jars are dropped from the basis, and JWM's `.dll`, `.so` and x64 `.dylib` are excluded from the jar by pattern. That leaves `libskija.dylib` (26 MB) and `libjwm_arm64.dylib`. |
| Runtime | `jlink` with `java.base,java.sql,jdk.unsupported`: 52 MB. With `java.desktop`, as `jdeps` asks, it is 72 MB. |
| `Cleckers.app` | **70 MB** (Cléchecs 91 MB, Desdemona 10 MB). The zip is 32 MB. |
| Signing | The two libraries are signed inside the jar, then `jpackage --mac-sign` with the hardened runtime and `package/entitlements.plist`. `codesign --verify --deep --strict` passes. |
| Notarising | `xcrun notarytool submit ... --wait` with the stored profile: **Accepted** on the first submission, in a few minutes. Stapled. |
| Gatekeeper | `spctl --assess --type execute -vv`: accepted, `source=Notarized Developer ID`. |
| Launch | The signed app starts, loads its components within a second and has a 720 by 860 window on screen (seen through `CGWindowListCopyWindowInfo`, owner `Cleckers`). |

### `java.desktop` is not needed

`jdeps` on the unpacked jar reports `java.base,java.desktop,java.sql,jdk.unsupported`. Listing
the classes that refer to `java.awt`, `java.beans` or `javax.swing` shows only Clojure's own
`clojure.inspector`, `clojure.java.browse-ui` and `bean`. Humble UI, JWM and Skija do not use
AWT at all. The whole test suite, which draws every screen and plays whole games, passes on a
JVM started with `--limit-modules=java.base,java.sql,jdk.unsupported`, and the bundle built
that way launches. Cléchecs could not do this: JavaFX needs `java.desktop`.

`jdeps` fails on the jar itself (`Module io.github.humbleui.types not found`), because Skija's
`module-info.class` makes it read the jar as a module. Unpack the jar, delete the
`module-info.class` files, and run it on the folder.

### Entitlements

The same three as Cléchecs: JIT, unsigned executable memory, and library validation off. Skija
and JWM unpack their library from the jar into a temporary folder and load it from there. The
libraries are signed with the same identity, so validation might pass without the third; that
was not tried.

### The icon

Drawn by the app's own components (`dev/cleckers/icon.clj`): a Dark king over four squares of
the board, clipped to a rounded square, rendered at 1024 pixels and turned into an `.icns` with
`sips` and `iconutil` by `clojure -Srepro -T:build icon`.

## Fedora (added 5 December 2026)

Fedora 45 on x64, GNOME 51.1 on Wayland, a 4608 by 2592 laptop display. JWM is an X11 library,
so the window runs under XWayland. `clojure -Srepro -M:run` ran on OpenJDK 25.0.5; the package
was built with the `jpackage` of OpenJDK 27.0.1. All 74 tests pass there.

| What | Result |
|---|---|
| The window | Opens, draws, takes clicks, drags and keys. Resize events arrive as on the Mac. |
| The display's scale | **3.75**, not the Mac's 2: JWM takes it from `Xft.dpi`, which GNOME sets to 360 here. The 720 by 860 point window was 2700 by 3225 pixels, taller than the screen, and in any window that fitted the controls were cut off, being a fixed size in points. |
| The fix | On `:x11` only, `main` opens the window no taller than 85% of the screen (`opening-size`) and draws the view inside `ui/with-context {:scale ...}`, the scale set from each `:window-resize` so that the 720 by 860 design fills the window (`zoom`, `root`). Board, text and controls now grow and shrink together. The Mac takes neither path. |
| Labels and a changed scale | A `ui/label` keeps the font it was first given when only the scale in its context changes: the pills rescaled and the captions did not. The zoomed element is therefore keyed on the scale, so Humble UI builds the tree afresh at each resize step. |
| Packaging | `clojure -Srepro -T:build package` makes `target/dist/Cleckers/` (85 MB) and `Cleckers-0.1.0-linux-x64.tar.gz` (41 MB), with `libskija.so` and `libjwm_x64.so` in the jar and the same three-module runtime. x64 only: Skija has no Linux arm64 library. Nothing is signed. |
| Fedora's JDK | It has no `jmods` folder, so `jlink` links from the running JDK, and refuses because Fedora has edited `conf/security/java.security`; `--ignore-modified-runtime` lets it. The copied file then `include`s `redhat/crypto-policies.properties`, which is not copied, and the bundled app threw `NoSuchFileException` on its first random UUID, leaving components unloaded. The build drops that line, which leaves the JDK's own file. |
| Installing | `install.sh` in the package copies the folder to `~/.local/share/cleckers` and writes a desktop entry; `--uninstall` removes both. No root access. |
| The window's class | JWM sets none, so GNOME could not tie the window to the entry. `main` sets it on `:x11` (`"cleckers", "Cleckers"`, read back with `xprop`), matching the entry's `StartupWMClass`. |

Seen by Jonathan: the window opens within the screen with both rows of controls whole, the
controls scale with the board on resizing, Cleckers is in GNOME's application grid with its
icon, and the running window sits under that icon in the dock.

Not tried: another distribution, a desktop other than GNOME, a plain X11 session, a display
with a scale of 1 or 2, and the Mac package since `build.clj` was split by platform.

### Linux on arm64 (added 13 December 2026)

The table above says Skija has no Linux arm64 library. It has: `skija-linux-arm64` is on Maven
Central at the version Humble UI pins (0.143.17), and JWM's jar already holds
`libjwm_arm64.so`. Humble UI's own `deps.edn` lists only the x64 one, so `deps.edn` here adds
the arm64 jar, and `build.clj` now keeps the Skija jar and the JWM library for the machine it
runs on and names the Linux package `Cleckers-<version>-linux-<x64 or arm64>.tar.gz`.

Checked on the Mac only:

| What | Result |
|---|---|
| The Mac jar | `clojure -Srepro -T:build uber`: `libskija.dylib` and `libjwm_arm64.dylib`, as before. |
| A Linux arm64 jar | The same with `-J-Dos.name=Linux -J-Dos.arch=aarch64`: `linux/arm64/libskija.so` and `libjwm_arm64.so`, nothing else native. With `-J-Dos.arch=amd64`: the two x64 libraries, as on the ThinkPad. |
| Page size | Both arm64 libraries are aarch64 ELF files whose loadable segments are aligned to 64 KB, so a kernel with 16 KB pages (Fedora Asahi Remix on an Apple-silicon Mac) can map them. |
| Tests | All 74 pass with the extra jar on the classpath. |

**Not tried then: anything on arm64 Linux.** That was done later the same day, below.

### Tried on arm64: Fedora Asahi Remix (13 December 2026)

On a Mac mini under Fedora Asahi Remix 45 (aarch64, a kernel with 16 KiB pages, KDE Plasma 6.8
on Wayland, so the window runs under XWayland), in the working folder at `e6be92b`, by a Claude
session there at Jonathan's word. Nothing in the source changed.

The toolchain: OpenJDK 25.0.5 to run on, and the `jlink` and `jpackage` of OpenJDK 27.0.1
(`java-latest-openjdk-devel`), both from `dnf`, as on the ThinkPad; the Clojure CLI 1.12.8 from
its Linux installer with `--prefix ~/.local`, because Fedora's `clojure` package is the
language jar without the command line tools.

| What | Result |
|---|---|
| `clojure -Srepro -M:test` | 74 tests, 462 assertions, no failures. The view's tests draw with `libskija.so`, so it loads and draws on the 16 KiB-page kernel. |
| `clojure -Srepro -M:run` | Stayed up for twenty seconds, until it was stopped, loading its components with no error printed. |
| `clojure -Srepro -T:build package` | `target/dist/Cleckers/`, 84 MB, and `Cleckers-0.1.0-linux-arm64.tar.gz`. The jar holds `linux/arm64/libskija.so` and `libjwm_arm64.so` and no other native library. One `include` was dropped from the runtime's `java.security`, as on x64. |
| The packaged app | Unpacked from the tar.gz somewhere else, `Cleckers/bin/Cleckers` ran for fifteen seconds on its own Java, until it was stopped, with no error printed. |
| `install.sh` | Run from that unpacked folder: `~/.local/share/cleckers` and `~/.local/share/applications/com.jonathanhuston.cleckers.desktop`, with the launcher's and the icon's paths filled in. |
| `install.sh`'s mode | In the working folder the file had lost its executable bit (the folder is synced between machines; git showed a change of mode only). `chmod +x` before packaging; in the package it is executable. |

Seen by Jonathan the same day, after the package was published, of the three apps installed
then (Cléchecs, Cleckers and Desdemona): "all three work like a charm", and then, asked about
the points still open, "all manual checks pass": the window opens within the screen with both
rows of controls whole, the icon is in KDE's launcher and task bar, and a game plays. The
display's scale under KDE was not noted. Not run on arm64:
`cleckers.play`, `cleckers.bench`, `cleckers.frames`.

At Jonathan's word the package was added to release 0.1.0 as
`Cleckers-0.1.0-linux-arm64.tar.gz` (41,648,020 bytes, SHA-256
`3be436c93d6d87c748a99032616dd3102c036eeccf40edf4b1da2091ef129ed1`); it is the one unpacked
and installed above. The release notes and the README now give both Linux packages. Its
source is later than the `v0.1.0` tag, as the x64 package's was: the Linux packaging came
after the tag.

## For Jonathan to check by eye

A program has checked everything it can: the tests draw and click the real components, the
screenshots in `docs/screenshots/` are those components drawn off screen, the real window was
driven through a socket and its frames timed, and the signed app was seen to open a window.
Nobody has yet looked at the real window. In `target/dist/Cleckers.app`:

1. **It opens from Finder** by double-click with no security warning, with the Dark king icon
   in the Dock and "Cleckers" in the menu bar.
2. **The look** matches `docs/screenshots/opening.png`: black page, black and gold board, text
   in gold, sharp on a Retina display.
3. **A move slides** smoothly from square to square, and the computer's reply comes a moment
   later, not instantly, outlined in blue afterwards.
4. **A multiple jump**: each hop waits for your click, the jumped piece vanishes as the jumper
   passes over it, and "Keep jumping" shows between hops.
5. **A crown** appears when a man reaches the far row.
6. **Hover**: the buttons brighten under the pointer.
7. **Keys**: N, U and M, and ⌘N and ⌘Z. ⌘Q quits (it should, through the system's own menu).
   Holding a key down probably repeats it: U would undo move after move, M would flicker.
   On a keyboard layout where Z is elsewhere, ⌘Z may follow the key's position, not its label.
8. **Undo while the computer thinks** on level 5 gives your move back at once.
9. **You play Light**: the board turns round and the computer moves first.
10. **Settings survive a relaunch**: level, side and Show moves.
11. **Resizing**: the board stays square and centred. Below about 520 points wide the controls
    are clipped; that is known.
12. **Level 5** feels strong and never takes much more than two seconds.
13. **Dragging** (added 5 December 2026): a piece follows the pointer smoothly from the point
    it was grabbed; dropped on a landing square it stays there with no slide; dropped anywhere
    else it goes back to its square, still outlined. Drag one off the window and let go
    outside it, then come back: the piece should not be stuck to the pointer. A multiple jump
    can be dragged hop by hop, or mixed with clicks.

Also not checked: the app on another Mac and on an Intel Mac (it is arm64 only). Fedora has
its own section above.
