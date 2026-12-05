# Humble UI, as found

Notes from building Cleckers on 4 December 2026 with Humble UI at commit `ebb540a` (17 June
2026), Clojure 1.12.5 and OpenJDK 27 on macOS 27.2, Apple silicon. Cleckers is the fifth of
Jonathan's stack experiments; this file is the comparison the project was for. The detail behind
each point is in `risk-check.md`.

## In one paragraph

Humble UI is a small, readable library that draws a whole interface with Skia from hiccup-style
vectors and signals. It ran first time on this Mac, a checkers board built entirely from its
components came to 230 lines, and it animates at the display's 60 frames a second. Its best
surprise is that a component tree can be drawn and clicked with no window, which made the
interface as testable as the game logic. Its costs are that there is no documentation at all,
that the layout model has to be learned from the source, and that what a Mac app expects around
its window (a menu bar, a minimum size, native controls) is missing. Upstream has been quiet
since June. It is a good way to build a game-like window in Clojure today, and a risky base for
an application that has to feel native.

## What went well

- **Starting.** One git dependency, and a window in ten lines. No `-XstartOnFirstThread`, no
  toolkit to initialise, nothing to install. The handoff's two launch risks (JDK 27's native
  access, the Mac's main thread) did not happen.
- **The model.** Components are functions returning vectors; state is a signal; a component
  that reads a signal is drawn again when it changes, and only that component. A pure
  `logic/step` and a pure view fitted it with no adapter. `main` is under 200 lines.
- **Composition did the whole board.** `ui/grid`, `ui/stack`, `ui/rect` with a radius,
  `ui/mouse-listener`, `ui/draggable`, `ui/padding`, `ui/translate` and `ui/svg` were enough for squares, pieces with
  grooves and rims, crowns, markers and a sliding piece. No canvas, which the design had kept in
  reserve.
- **Drawing and clicking with no window.** `ui/window` does nothing magic: it builds a node and
  calls `-draw` and `-event` on it. The same calls work against an off-screen surface. So the
  tests draw every screen, click the real squares and buttons, and play whole games through the
  real component tree; the screenshots in `docs/screenshots/` and the app icon come from the
  same code. None of the earlier stacks allowed this without a running toolkit or a browser.
- **Speed.** The window opens in about a second. A slide draws 13 frames in 220 ms.
- **Reading it.** The library is a few thousand lines of plain Clojure, one file per component.
  Every question this project had was answered by a file of under 200 lines.

## What was hard

- **No documentation.** Not a tutorial, not a reference. The README says so. Everything here
  was read from the source, and the examples found on the web are for an API that no longer
  exists.
- **The container size.** Dimension functions are given a size that is handed down the tree
  and is not the parent's size, and `ui/grid` lays itself out from it. Nothing says which nodes
  change it. The first sliding piece was drawn at eight times the intended margin because of
  it. Once understood it is workable, but it is the main thing a newcomer will trip on.
- **No animation helper.** Built-in components animate by reading the clock while drawing. For
  an application the way that worked was a signal advanced by a timer, with care that a new
  animation never shows a frame of the old one.
- **Signals are not thread-safe.** A reset from another thread while a frame renders can lose
  its repaint, and nothing says so but a `TODO` in the source. An independent review found it,
  not the tests. Everything that changes state now goes through the window's thread.
- **Errors are swallowed.** A component that throws is replaced by a red box and a log line.
  Good in a window, a trap in a headless test, which has to capture the log.
- **Not themeable.** `ui/switch`, `ui/checkbox` and `ui/button` have their colours built in.
  The controls here are made from `ui/clickable`, which is easy, but it means building a small
  widget set for any app with a look of its own.
- **Missing around the window.** JWM has no menu bar, no minimum window size, and in
  development the Dock says `java`. A checkers game can live without them. Cléchecs and
  Desdemona both have real Mac menus.
- **Packaging is the JVM's.** `jpackage`, a `jlink` runtime, native libraries to sign inside
  the jar, entitlements for the JIT. The same work as Cléchecs, with one find: Clojure's unused
  Swing helpers make `jdeps` ask for `java.desktop`, and leaving it out takes the app
  from 91 MB to 70.
- **A quiet upstream.** No commit since June 2026, no releases. Nothing was broken at this
  commit, so nothing needed patching, but there would be no one to ask.

## Compared with the earlier stacks

| | Cleckers | Cléchecs | Desdemona |
|---|---|---|---|
| Stack | Clojure, Humble UI (Skia) | Clojure, cljfx, JavaFX | ClojureScript, Replicant, Tauri 2 |
| Game | Checkers | Chess, 3D pieces | Reversi |
| Finished app | 70 MB (32 MB zipped) | 91 MB | 10 MB |
| Interface drawn by | Skia, by the library | JavaFX | WebKit |
| Native menu bar | No | Yes | Yes |
| Documentation | None | Good (JavaFX), fair (cljfx) | Good |
| Testing the interface | In-process, no window: draw, click, play games | Scripted scenarios in a running JavaFX | Playwright against WebKit |
| Launch flags needed | None (one to silence a warning) | Two, one to work around a rendering bug | None |
| Hot reload | `clj-reload`, window redraws | REPL | shadow-cljs |
| Other platforms | Windows, Linux X11 (not tried) | Wherever JavaFX runs | Wherever Tauri runs |

Against **cljfx and JavaFX**: Humble UI is far lighter to think in. There is no scene graph of
mutable nodes behind the description, no CSS, no property bindings, no rendering-pipeline flag.
JavaFX gives real controls, menus, 3D and twenty years of answers on the web; Humble UI gives a
blank surface and a dozen layout components. For a board game the blank surface was enough and
pleasanter. For forms, tables or anything with text editing, JavaFX is the safer choice.

Against **Tauri and ClojureScript**: the browser brings layout, text, accessibility and
animation for nothing, with documentation, and a far smaller app. Humble UI brings one language
and one process: the search runs on a JVM thread instead of a Web Worker speaking EDN, the tests
need no browser, and there is no Rust, npm or second build tool. The pure parts of the two games
are nearly the same code.

Against **Racket** (Iago): not compared in numbers here. Racket's GUI is the opposite trade:
native controls and menus with little effort, and less control over drawing.

## Would it do for the next one?

For another board game, yes: it was the quickest of the stacks to get a good-looking, animated,
well-tested window from. For an app with menus, preferences windows, text fields and system
integration, not yet.

Not checked here: Windows and Linux (the Fedora trial is still to do), accessibility (nothing
suggests Humble UI exposes any), text input, scrolling, and how the library behaves over hours.
