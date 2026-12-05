# Cleckers: Checkers in Clojure and Humble UI (design)

2026-12-04

## Intent

An experiment: build a real Mac app with Clojure on the JVM and Humble UI, to see how that stack
compares with the ones Jonathan has already tried (cljfx/JavaFX in `../clechecs`, Tauri +
ClojureScript in `../desdemona`, Racket in `../iago`, jank + SDL3 in `../jankwins`). The game is
Checkers, which he has not built before. Where there is a choice, do it the Humble UI way and write
down how it went: the comparison is the point.

## Goals

- A playable game of American checkers in a real window, human against computer.
- The interface built from Humble UI's own components, not drawn by hand.
- The board in black and gold, the pieces in the Cordoba Dark and Light, text in gold, markers in
  blue.
- A written record of the stack: `docs/risk-check.md` kept from the first day, and
  `docs/humble-ui-notes.md` comparing Humble UI with the earlier stacks at the end.
- A signed, notarised `Cleckers.app`, its size recorded next to Cléchecs (91 MB) and Desdemona
  (10 MB).

## Non-goals

- A rules variant. Everything that could vary sits behind the rules interface; none is designed.
- Sound, saved games, a move list or notation, redo, an opening book, an endgame database.
- A native menu bar. JWM 0.4.25 has no menu API (checked in its jar); controls live in the window
  and on keys.
- Windows or Linux builds. A Fedora trial through XWayland is a later task on Jonathan's ThinkPad.
- Publishing: no GitHub repository, push or release until Jonathan asks.

## Anti-goals

- A window that freezes while the computer thinks.
- Humble UI's old API (nested function calls, `ui/dynamic`, a theme passed by hand). If code looks
  like a 2022 blog post, it is wrong for this commit.
- Canvas creep: reaching for `ui/canvas` where a component does the job. Each use of a canvas is
  written down in the risk check with the reason.
- The search or the view looking past the rules interface at how a variant would differ.
- Changing stack, or patching Humble UI's source in place, without telling Jonathan. Work around
  locally, write it down, and stop and say so if the library blocks the project.
- Credentials, the team identifier, a certificate hash or a home-directory path in a committed
  file.

## Constraints

- This Mac: macOS 27.2 arm64, OpenJDK 27.0.1, Clojure CLI 1.12.7. Every `clojure` command takes
  `-Srepro`, because the user-level `deps.edn` adds ClojureScript and rebel-readline otherwise.
- Humble UI is pinned by commit: `io.github.humbleui/humbleui {:git/sha
  "ebb540a915420fc9d5c65fc6715424c6c2bbc6ab"}`. It brings Clojure 1.12.5, JWM 0.4.25 and Skija
  0.143.17. There is no manual; the reference is the source under `~/.gitlibs`.
- Checked on 4 December 2026 with throwaway code outside the project:
  - A window opens and repaints when a signal changes, with no `-XstartOnFirstThread`.
    `--enable-native-access=ALL-UNNAMED` silences a JDK warning and goes in every alias.
  - A component tree draws into an off-screen Skija surface and saves as a PNG, with no window:
    build the node with the private `ui/app-node`, call `protocols/-draw` with a context of
    `{:window nil :scale 2.0 :mouse-pos (util/ipoint 0 0)}`. So screenshots of scripted states are
    possible.
  - Scripted clicks work the same way: `protocols/-event` with `:mouse-move`, then
    `:mouse-button` pressed and released at a point (in pixels) fires a `ui/clickable`'s
    `:on-click`. With no window, `ui/force-render` throws on the nil window, so dev and test code
    wraps the calls in `with-redefs` to make it only mark the node dirty. Never in `src/`.
  - Humble UI's own animated components (`ui/switch`) read the clock while drawing and call
    `window/request-frame` until done. `ui/translate` takes `:dx` and `:dy` as numbers or as
    functions of the container size.
- JVM only: source files are `.clj`.
- The repository will be public and MIT-licensed like its siblings.

## Approaches considered

For how the board is built:

1. **Humble UI components (chosen by Jonathan).** The squares are a `ui/grid` of `ui/rect` inside
   `ui/clickable`, as in Humble UI's Wordle example. A piece is a small component of its own. A
   piece in motion is drawn on a layer above the grid (`ui/stack`), placed with `ui/translate`.
   This exercises the most of the library, which is what the experiment is for. The uncertain
   part is the sliding piece.
2. **One canvas.** The whole board drawn with Skija in a `ui/canvas`, clicks found by arithmetic.
   Full control and the least risk, but it would use Humble UI for little more than the window.
3. **Grid for squares, canvas for every piece.** Rejected: two ways of drawing with the costs of
   both.

Fallback agreed with approach 1: if the piece layer cannot be made to slide smoothly with
components, that layer alone becomes a canvas. The squares, clicks and controls stay components.

## Design

### Rules of the game

American checkers (English draughts), confirmed by Jonathan:

- 8 x 8 board, play on the dark squares, twelve men each, Dark moves first.
- Men move one square diagonally forward. Kings move one square diagonally in any direction.
- Captures are by jumping an adjacent enemy piece into the empty square beyond. Capturing is
  compulsory, and a multiple jump must be carried through to its end. Where there is a choice of
  captures, any may be taken; the longest is not required. Men capture forward only.
- A man that reaches the far row is crowned and the move ends there, even if a further jump
  would be possible as a king.
- A player with no legal move (no pieces, or all blocked) loses.
- Draws, applied automatically with no claim:
  - the same position (board and side to move) occurring for the third time;
  - 40 moves by each side (80 plies) with no capture and no move by a man.

### Behaviour

- One window, about 720 x 860, resizable; the board stays square and scales to fit. Black page.
- Above the board, a status line in gold: whose turn it is, "thinking", "you must capture", the
  result and why. Beside it, the number of pieces each side has.
- Jonathan plays Dark by default, so he moves first. The human's side is at the bottom of the
  board. A setting switches sides; changing it starts a new game.
- Moving: click one of your pieces that has a legal move to select it, then click the square to
  move to. Clicking the selected piece again, or anywhere that is not one of its destinations,
  deselects it; clicking another of your movable pieces selects that one instead.
- Multiple jumps are entered one hop at a time. After the first hop the piece stays selected, its
  next landing squares are shown, and nothing else can be selected until the move is finished.
  When a piece has only one way to continue, it still waits for the click.
- When a capture is compulsory, only pieces that can capture can be selected, and the status line
  says so.
- Show Moves (a setting, on by default): the selected piece's landing squares get a blue dot, and
  when a capture is compulsory the pieces that can capture get a blue ring. With it off, moves
  work the same, without the markers. The selected piece is always outlined in blue.
- The squares the computer's last move left and landed on are marked, so its move can be read
  after the animation.
- Pieces slide from square to square, one hop at a time; a jumped piece disappears as it is
  jumped; a crown appears when a man is crowned. The computer's reply never starts before the
  human's move has finished animating, and never arrives instantly.
- Strength: five levels, set in the window, kept between runs. The top level takes no more than
  about two seconds a move.
- Undo takes back the human's last move together with the computer's reply, and can be repeated
  back to the start. In the middle of a multiple jump it returns to the start of that move. While
  the computer is thinking it cancels the search and takes back the human's move.
- New Game starts at once, with no confirmation.
- Keys: `N` new game, `U` undo, `M` Show Moves, with Command-N and Command-Z as well.
- Settings (level, side, Show Moves) are saved when changed and restored at launch.
- The window never blocks: the search runs on its own thread, and a reply that arrives after an
  undo or a new game is dropped.

### Look

- Page: black. Text: `cordobaGold` `#b3825c`.
- Board (option B, chosen by Jonathan from `docs/mockups/board-b-black-gold.png`): playing
  squares near-black (`#161616`), the squares between them gold `#b3825c`, a thin dark frame.
- Pieces: Dark `#87421f` and Light `#e0c299`, flat discs with concentric grooves in a darker
  shade of their own colour and a soft shadow. Dark pieces carry a thin gold rim so they read
  against the black. Kings carry a crown: gold on Dark, Dark on Light.
- Markers: `cordobaBlue` `#264db3`: outline of the selected piece's square, dots on landing
  squares, rings on pieces that must capture, the last-move marks.
- Controls sit under the board in gold text: New Game, Undo, Level, You play, Show Moves. They use
  Humble UI's `ui/clickable` (and `ui/button`, `ui/switch` or `ui/checkbox` if they can be styled
  to the colours; plain clickable labels if not).
- The mockups in `docs/mockups/` show the intended look. They were drawn straight on a Skija
  canvas; the app builds the same picture from components.

### Files

```
deps.edn                 :run, :dev, :test, :shots, :build aliases
build.clj                uberjar, icon, jpackage, signing, notarising
src/cleckers/rules.clj   the Rules protocol, American rules, by-id
src/cleckers/search.clj  the computer player
src/cleckers/logic.clj   (step state event) -> [state effects], prefs
src/cleckers/view.clj    state -> Humble UI elements
src/cleckers/main.clj    the state signal, dispatch, effects, keys, the window, -main
test/cleckers/           rules_test, search_test, logic_test, view_test, boards.clj
dev/user.clj             the dev loop: window, reload, socket REPL
dev/cleckers/shots.clj   scripted states drawn to PNGs in docs/screenshots/
dev/cleckers/bench.clj   search speed
resources/               the icon
docs/                    this design, the plan, risk-check.md, humble-ui-notes.md, mockups,
                         screenshots, the old handoff
CLAUDE.md, README.md, LICENSE, .gitignore
```

### rules

Pure. One protocol, so that a variant is a second implementation:

```clj
(defprotocol Rules
  (start [r]            "The opening position.")
  (legal-moves [r pos]  "A vector of moves; empty when the side to move cannot move.")
  (play [r pos move]    "The next position, the opponent to move; nil when the move is not legal.")
  (result [r pos]       "nil while the game goes on; {:winner side} or {:draw reason}.")
  (board-after [r pos move n]
    "The board as it stands after the first n hops of a legal move: for display only."))
```

- `board-after` is there because a move is entered and animated one hop at a time, and what the
  board looks like between hops (when a jumped piece leaves, when a crown appears) is exactly
  what differs between variants. `logic` asks the rules for it and never works it out from
  `:path` and `:captures` itself. The anti-goal about looking past the interface covers `logic`
  as well as the search and the view.

- A position is a map: `:board` (64 cells, index = row * 8 + column, row 0 at the top, Dark
  starting on rows 5 to 7 and moving up), `:to-move`, and what the draw rules need (a count of
  plies since the last capture or man move, and how often each position has occurred since then).
  Keeping the draw bookkeeping in the position lets the search see draws through `result`.
- A move is a map: `:from` a cell, `:path` the cells landed on in order (one for a plain move, one
  per hop for a capture), `:captures` the cells jumped, in the same order. This is the part of the
  interface that says a move can be several jumps.
- A cell is nil or one of four keywords for Dark man, Dark king, Light man, Light king; helpers
  give a piece's side and whether it is a king.
- `test/cleckers/boards.clj` builds positions from eight rows of text, as Desdemona's does.

### search

Pure, and sees the game only through `Rules` plus an evaluation function for the rules in use.

- Negamax with alpha-beta and iterative deepening, adapted from
  `../desdemona/src/desdemona/search.cljc`: the caller's `stop?` for time, the caller's ordering
  for variety among equal moves, no clock and no randomness inside.
- What changes from Desdemona: moves are maps, not cells; a finished game is scored from `result`
  (a win sooner is better than a win later, a draw is zero); a position where the side to move
  must capture is never judged by the evaluation, the search goes on until it is quiet.
- Evaluation for American rules: material with kings worth more than men, plus small terms for
  advancement, the back row and the centre. The weights are the builder's to tune.

### logic

Pure. `(step state event)` returns `[state effects]`.

- State: rules id, position, history for undo, players (`{:dark :human :light :computer}`), level,
  Show Moves, the selection and the hops already made in a move being entered, the last move, the
  move being animated, and ids (`:game-id`, `:search-id`, `:anim-id`) for dropping stale replies.
- Events: a square clicked, new game, undo, set level, set side, toggle Show Moves, search done,
  animation step done, a timer firing, prefs loaded.
- Effects: start a search, cancel a search, `[:after ms event]`, save prefs. Time is always an
  effect, as in Desdemona.
- The five levels are a table of depth and time budget here.
- A function from the state to the 64 squares as plain data (piece, selected, landing, must
  capture, last move) lives beside `step`, so the view has no rules knowledge and that data can
  be tested without Humble UI.

### view

A pure function from the state (and a `dispatch` function) to Humble UI elements.

- Layout with `ui/column`, `ui/row`, `ui/align`, `ui/padding`, `ui/label`.
- Board: `ui/grid` of 64 squares, each a `ui/clickable` around a `ui/rect`; pieces and markers
  from `ui/rect` with a radius and `ui/stack`. The crown is an `ui/svg` or, failing that, a small
  `ui/canvas` (recorded in the risk check).
- The piece in motion is not in its square: it is drawn on a layer over the grid and placed with
  `ui/translate`. How its position advances with time is the builder's to work out and record;
  in order of preference: a signal ticked while an animation runs, a small custom node that reads
  the clock as `ui/switch` does, a canvas for that layer only.
- "Smooth" is judged by measurement, not by stopping for Jonathan: log the intervals between
  frames in the real window while a piece slides, and accept a way of driving it when a 200 ms
  slide draws at least ten frames with none more than 40 ms apart. The builder picks the first
  way in the order above that passes, alone, and records the numbers in the risk check. How it
  looks to the eye goes on the end-of-project list for Jonathan. The build does not pause for it.

### main

The only impure namespace.

- The state is one `ui/signal`; the view reads it, so a change redraws the window.
- `dispatch` applies `logic/step` and runs the effects. The search runs in a `future`; its
  `stop?` reads a deadline and a cancel flag; the reply is dispatched back with its ids.
- Keys through Humble UI's key listener.
- Prefs are an EDN file: `~/Library/Application Support/Cleckers/prefs.edn` on the Mac,
  `$XDG_CONFIG_HOME/cleckers/prefs.edn` (or `~/.config/...`) elsewhere. A missing or unreadable
  file means defaults.
- `-main` opens the window titled "Cleckers".

### Dev loop

`clojure -Srepro -M:dev` opens the window from a var, so a redefined component shows without a
restart, and starts a socket REPL, following Humble UI's own `dev/user.clj` (`clj-reload`).

### Build

- `clojure -Srepro -T:build package`: an uberjar holding only the macOS arm64 Skija natives, then
  `jpackage --type app-image` with a `jlink`-trimmed runtime, name `Cleckers`, identifier
  `com.jonathanhuston.cleckers`, version 0.1.0, an `.icns` icon. Follow `../clechecs/build.clj`.
- `clojure -Srepro -T:build release :identity ... :notary-profile ...`: sign with the hardened
  runtime (including the native libraries inside the jars, as Cléchecs had to), notarise with the
  stored `notarytool` profile, staple, zip. The identity and profile name are passed on the
  command line and never committed.
- The icon is drawn by the project itself (a Dark king on the board colours) with Skija.

### Tests and checks

- `clojure -Srepro -M:test` runs `clojure.test` over `rules`, `search`, `logic` and the view's
  square data. Run before every commit.
- `rules` gets the most: every rule above has a test, including the crowning stop, the choice
  among captures, both draws, and a count of positions reachable from the opening to a few plies
  checked against published figures for English draughts.
- `clojure -Srepro -M:shots` draws scripted states (opening, a selection, a forced capture, a
  multiple jump under way, kings, each ending) to `docs/screenshots/`, which is also how the look
  is checked without a window.
- A scripted game through the real component tree with synthetic clicks (see Constraints), and
  computer against computer games at each level to completion as a soak test.
- What cannot be checked from a program (the real window's feel, the animation's smoothness, the
  packaged app opening from Finder) goes into a list for Jonathan, saying exactly what to look
  for.

## Left to the builder

- The board representation's details, evaluation weights, level depths and budgets, animation
  timings, the exact layout and wording of the controls, the icon's drawing.
- How the moving piece is driven (see view), and which Humble UI controls can take the colours.
- Whether `view` needs a small helper namespace for geometry.

## Calls made by Claude, not yet confirmed by Jonathan

- Jonathan plays Dark by default, with his side at the bottom; switching sides starts a new game.
- Draws are automatic, not claimed, and the 40-move count is 40 moves by each side.
- Multiple jumps are clicked hop by hop, and a forced single continuation still waits for a click.
  This is the costliest call here to change later: it shapes the logic state, the events, the
  tests and the screenshots. The alternative is clicking only the final square, with the app
  asking only when two routes end on the same square.
- The rules interface has a fifth method, `board-after`, for the board between hops.
- Whether the animation is smooth enough is decided by measured frame intervals, with Jonathan's
  look at the end rather than in the middle.
- Five levels; undo takes back a full turn; New Game does not ask.
- The last computer move is marked in blue, and the marks do not depend on Show Moves.
- Controls in the window and on keys, because JWM has no menu bar.
- Prefs in an EDN file rather than `java.util.prefs`.
- Version 0.1.0, MIT licence, `com.jonathanhuston.cleckers`.
- `docs/humble-ui-notes.md` as the place for the stack comparison.

## Confirmed by Jonathan, 4 December 2026

- American checkers with the usual draws (threefold repetition, 40 moves).
- Board B, black and gold.
- The board built from Humble UI components, with a canvas only as a fallback for the piece layer.
- The build runs through to a signed, notarised app. Creating a GitHub repository, pushing and
  releasing remain his call each time.

## Changed by Jonathan after playing, 5 December 2026

- The marks on the computer's last move depend on Show Moves after all: with it off the
  computer just moves and nothing is outlined. (The piece in the human's hand is still outlined
  until the move is complete.) This replaces the call above that the marks do not depend on
  Show Moves.
- With Show Moves on, the marks stay only until the human picks up one of their own pieces,
  not until the human's move is finished.
- Drag and drop as well as click and click. A piece that can move is picked up by pressing on
  it and follows the pointer; let go on a landing square, it is moved there at once with no
  slide; let go anywhere else, it returns to its square, still in hand. A multiple jump is
  dragged or clicked hop by hop, mixed freely. Clicking works as before.
