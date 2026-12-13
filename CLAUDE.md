# Cleckers

American checkers for the Mac and Linux, human against computer, built to try Clojure with Humble UI. The
whole interface is Humble UI components; nothing is drawn on a canvas. The design is
`docs/superpowers/specs/2026-12-04-cleckers-design.md`; what was learned on the way is
`docs/risk-check.md`; how Humble UI compares with the earlier stacks is `docs/humble-ui-notes.md`;
the original handoff is `docs/handoff-2026-12-04.md`.

## Commands

```sh
clojure -Srepro -M:run                               # the window
clojure -Srepro -M:test                              # clojure.test, including the view drawn and clicked with no window
clojure -Srepro -M:dev -m cleckers.dev --port 5555   # the window, a socket REPL, (cleckers.dev/reload)
clojure -Srepro -M:dev -m cleckers.shots             # screenshots of scripted states into docs/screenshots/
clojure -Srepro -M:dev -m cleckers.play              # whole games: clicked, dragged, twenty computer against itself
clojure -Srepro -M:dev -m cleckers.bench             # search speed
clojure -Srepro -M:dev -m cleckers.frames            # frame intervals while a piece slides and is dragged, in the real window
clojure -Srepro -T:build package                     # Mac: target/dist/Cleckers.app, signed for this Mac only
                                                     # Linux: target/dist/Cleckers/ and Cleckers-<version>-linux-<x64|arm64>.tar.gz
clojure -Srepro -T:build icon                        # package/icon-1024.png and package/Cleckers.icns
clojure -Srepro -T:build release :identity '"Developer ID Application: ..."' :notary-profile '"..."'
```

Always `-Srepro`: the user-level `deps.edn` adds ClojureScript and rebel-readline otherwise.

## Layout

- `src/cleckers/rules.clj`: the `Rules` protocol, `american`, `by-id`. Pure.
- `src/cleckers/search.clj`: negamax with alpha-beta and iterative deepening; sees only `Rules`. Pure.
- `src/cleckers/logic.clj`: `(step state event)` → `[state effects]`, plus `squares`, `status`,
  `motion`, levels and prefs. Pure.
- `src/cleckers/view.clj`: state → Humble UI elements. No rules knowledge.
- `src/cleckers/main.clj`: the state signal, `dispatch!`, effects, the slide's clock, the prefs
  file, the window, `-main`.
- `test/cleckers/`: `boards.clj` builds positions from rows of `d D l L .`; one `*_test.clj` per
  namespace.
- `dev/cleckers/`: `harness.clj` (the component tree with no window: draw, click, run effects
  synchronously), `shots.clj`, `play.clj`, `bench.clj`, `frames.clj`, `icon.clj`, `dev.clj`.
- `package/`: the icon, `entitlements.plist`, `resources/Info.plist` (jpackage's template
  without the microphone entry), and `linux/` (`install.sh` and the desktop entry it fills in,
  both put in the Linux package; the entry's `StartupWMClass` is the window class `main` sets).
- `docs/`: the design and plan (`superpowers/`), the risk check, the Humble UI notes, mockups,
  screenshots, the old handoff.

## Conventions

- `rules`, `search` and `logic` are pure and tested. Run `clojure -Srepro -M:test` before every
  commit.
- A move is `{:from cell :path [cells] :captures [cells]}`. Cell = row * 8 + column, row 0 at the
  top; Dark starts at the bottom and moves up. Pieces are `:d :D :l :L`.
- `logic/step` returns `[state effects]`. Time is an effect (`[:after ms event]`); stale replies
  are dropped by `:search-id`, `:game-id` and `:anim-id`. A move is played into `:pos` only when
  its last hop has finished sliding.
- Only the rules know what the board looks like between the hops of a jump: `logic` asks
  `rules/board-after` and never works it out from a move.
- `view` draws what `logic/squares`, `logic/status`, `logic/motion` and `logic/carried` give it.
  `main` is the only impure namespace in `src/`.
- The mouse reaches `logic` as two events, `:square-pressed` and `:pointer-released` (with the
  cell the pointer is over, or nil). Down and up on one square is a click and goes through
  `:square-clicked`; down on a movable piece carries it, and up on a landing square makes the hop
  with no slide. Nothing works a cell out from coordinates: each square is a `ui/mouse-listener`
  and keeps the `*over` atom up to date.
- `view/screen` takes the state, `dispatch`, and a map of what the window keeps that is not game
  state: `:*progress` (the slide), `:*drag` (how far the mouse has moved, set by `ui/draggable`)
  and `:*over`.
- Humble UI components only. If a `ui/canvas` ever becomes necessary, record why in the risk
  check.
- `with-redefs` of `ui/force-render` and `util/log-error` lives in `cleckers.harness/headless`,
  under `dev/`. Never in `src/`.
- A rules variant on the 8 x 8 board touches three places: a second `Rules` implementation
  registered in `rules/by-id`, an evaluation for it in `search/evaluator`, and
  `logic/default-rules-id`. The view and `main` do not change.
- Git on `main`; `origin` is the public <https://github.com/jonathanhuston/cleckers>. Pushing
  and publishing a release are Jonathan's call each time: prepare, then ask. Commit messages end with a
  `Co-Authored-By:` trailer.
- The repository is public: no credentials, team identifier, certificate hash or
  home-directory paths in any committed file. The signing identity and notary profile are given
  on the command line.

## Gotchas met so far

- **Humble UI has no manual and its web examples are out of date.** The reference is the source
  at the pinned commit, under `~/.gitlibs/libs/io.github.humbleui/humbleui/<sha>/`: `dev/examples/`
  and `src/io/github/humbleui/ui/*.clj` (one file per component, loaded on first use).
- **Dimension functions get the "container size", not the parent's size.** It starts as the
  window and changes only at `ui/padding`, a `ui/column`'s stretch child and `ui/size`;
  `ui/grid` lays out from it. `view/piece-view` takes the number of squares across the current
  container for that reason. See the risk check, "Sizes are functions of the container size".
- **Humble UI swallows a component's exception** and draws a red box instead. In tests, look at
  `harness/errors`.
- **With no window, `ui/force-render` throws** and takes the click with it. Everything headless
  goes through `harness/headless`.
- **A test run auto-loads any `user.clj` on the classpath**, so the dev loop is `cleckers.dev`,
  not `user`.
- **Humble UI's signals are not thread-safe.** A signal reset off the window's thread while a
  frame renders can lose its repaint. `main/dispatch!` and the slide's ticks go through
  `main/on-ui`; keep it that way. `dispatch!` is therefore asynchronous: read `@*state` a moment
  later, not on the next line.
- **The window watches the `*app` atom, not a var**, because `clj-reload` makes new vars.
- **`ui/svg` re-reads its picture unless `:src` is the same object**: the crowns are byte arrays
  made once.
- **`ui/switch`, `ui/checkbox` and `ui/button` cannot be recoloured**: the controls are
  `ui/clickable` around `ui/rect` and `ui/label`.
- **JWM has no menu bar and no minimum window size.** Controls are in the window and on keys;
  a very small window clips them.
- **On Linux the display's scale can be far from the Mac's 2** (3.75 on a 4K laptop under
  GNOME: it comes from `Xft.dpi`), so the designed window may not fit the screen and the
  controls, a fixed size in points, are cut off in one that does. On `:x11` only, `main` opens
  the window at `opening-size` and draws the view inside `ui/with-context {:scale ...}`, set from
  each `:window-resize` (`main/zoom`, `main/root`). The element is keyed on the scale because a
  `ui/label` keeps its first font when only the scale in the context changes. The Mac takes
  neither path.
- **Linux on arm64 works as x64 does** (tried on Fedora Asahi Remix 45, a 16 KiB-page kernel,
  KDE Plasma, on 13 December 2026; the risk check has the record). That machine has OpenJDK 25
  to run on and OpenJDK 27's `jlink` and `jpackage` from `dnf`, and the Clojure CLI in
  `~/.local`, since Fedora's `clojure` package is not the CLI. Each Linux package is built on
  a machine of its own architecture.
- **`package/linux/install.sh` must stay executable.** The working folder is synced between
  machines and the bit was once lost on the way (git showed the file as changed, mode only);
  `chmod +x` put it back. The package copies the file as it is.
- **`jdeps` on the uberjar fails** on Skija's `module-info.class`; unpack the jar, delete those
  files and run it on the folder. It then names `java.desktop`, which only Clojure's unused
  Swing helpers want; the bundle leaves it out (`build/modules`).
- **Fedora's JDK has no `jmods` and an edited `java.security`.** jlink then links from the
  running JDK and needs `--ignore-modified-runtime`; the copied file `include`s a
  `conf/security/redhat` folder that is not copied, so the bundle throws on its first random
  UUID. `build/package-linux` passes the option and drops the line.
- **Notarising looks inside the jar.** The two native libraries the app loads (`libskija.dylib`,
  `libjwm_arm64.dylib`) are signed inside it; the other platforms' libraries are left out of it.
- **The native window cannot be seen from a program.** Check what a program can (the harness
  draws the same components to a PNG), then ask Jonathan to look, saying exactly what to look for.
