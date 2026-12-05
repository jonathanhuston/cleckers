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
