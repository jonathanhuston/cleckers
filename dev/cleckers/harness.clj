(ns cleckers.harness
  "The real component tree with no window: draw it to a PNG, click on it,
  and run a game's effects synchronously. For tests, screenshots and
  scripted games; never loaded by the app.

  A session is a map holding the state signal, the node tree and a queue of
  dispatched events. Sizes are in points; drawing is at scale 2, so pixels
  are twice that."
  (:require [cleckers.logic :as logic]
            [cleckers.rules :as r]
            [cleckers.search :as search]
            [cleckers.view :as view]
            [clojure.java.io :as io]
            [io.github.humbleui.protocols :as protocols]
            [io.github.humbleui.ui :as ui]
            [io.github.humbleui.util :as util])
  (:import [io.github.humbleui.skija ColorAlphaType EncodedImageFormat ImageInfo Surface]
           [java.util ArrayList Collections Random]))

(def scale 2.0)

(def errors
  "Throwables Humble UI logged while a session was in use. It catches a
  component's exception and draws an error box in its place, so a test has
  to look here to know."
  (atom []))

(defmacro headless
  "Humble UI asks its window for a frame whenever a node changes. With no
  window that call throws, so here it only marks the node dirty. Logged
  errors are kept in `errors` as well as printed."
  [& body]
  `(let [log-error# util/log-error]
     (with-redefs [ui/force-render (fn [node# _window#] (util/set!! node# :dirty? true))
                   util/log-error (fn [t#] (swap! errors conj t#) (log-error# t#))]
       ~@body)))

(defn session
  "A component tree showing `state` in a window of `w` by `h` points.
  opts: :seed for the search's shuffle (default 1), :progress for the
  sliding piece (default 0), :drag [dx dy] in points for a carried piece,
  :max-budget-ms to cap each search's time."
  ([state w h] (session state w h {}))
  ([state w h {:keys [seed progress drag max-budget-ms] :or {seed 1 progress 0 drag [0 0]}}]
   (headless
    (let [*state (ui/signal state)
          *progress (ui/signal {:id (:id (:anim state)) :t progress})
          signals {:*progress *progress
                   :*drag (ui/signal {:dx (first drag) :dy (second drag)})
                   :*over (atom nil)}
          mouse (atom (util/ipoint 0 0))
          queue (atom clojure.lang.PersistentQueue/EMPTY)
          dispatch (fn [event] (swap! queue conj event) nil)
          app (fn [] [view/screen @*state dispatch signals])]
      {:*state *state
       :*progress *progress
       :signals signals
       :mouse mouse
       :queue queue
       :dispatch dispatch
       :effects (atom [])
       :rng (Random. seed)
       :max-budget-ms max-budget-ms
       :node (#'ui/app-node nil app)
       :w w
       :h h}))))

(defn- ctx
  "The drawing and event context; the mouse is wherever the session's last
  mouse event left it."
  ([] (ctx nil))
  ([session]
   {:window nil :scale scale
    :mouse-pos (if session @(:mouse session) (util/ipoint 0 0))}))

(defn draw!
  "Draws the tree; with a path, saves the picture there as a PNG."
  ([session] (draw! session nil))
  ([{:keys [node w h] :as session} path]
   (headless
    (let [pw (int (* w scale)) ph (int (* h scale))
          bounds (util/irect-xywh 0 0 pw ph)]
      (with-open [surface (Surface/makeRaster (ImageInfo/makeS32 pw ph ColorAlphaType/PREMUL))]
        (protocols/-draw node (ctx session) bounds (util/ipoint pw ph) bounds (.getCanvas surface))
        (when path
          (io/make-parents path)
          (with-open [image (.makeImageSnapshot surface)]
            (io/copy (.getBytes (.encodeToData image EncodedImageFormat/PNG)) (io/file path)))))))
   nil))

(defn render-element!
  "Draws any element to a PNG of `w` by `h` points at `scale`, on a clear
  background. For the app icon."
  [path element w h scale]
  (headless
   (let [pw (int (* w scale)) ph (int (* h scale))
         bounds (util/irect-xywh 0 0 pw ph)
         node (#'ui/app-node nil (fn [] element))]
     (with-open [surface (Surface/makeRaster (ImageInfo/makeS32 pw ph ColorAlphaType/PREMUL))]
       (protocols/-draw node {:window nil :scale scale :mouse-pos (util/ipoint 0 0)}
                        bounds (util/ipoint pw ph) bounds (.getCanvas surface))
       (io/make-parents path)
       (with-open [image (.makeImageSnapshot surface)]
         (io/copy (.getBytes (.encodeToData image EncodedImageFormat/PNG)) (io/file path))))))
  nil)

(defn render-png!
  "Draws `state` in a `w` by `h` point window to `path`."
  ([path state w h] (render-png! path state w h {}))
  ([path state w h opts]
   (draw! (session state w h opts) path)))

(defn event!
  "Sends one Humble UI event map into the tree."
  [{:keys [node mouse] :as session} event]
  (when (and (:x event) (:y event))
    (reset! mouse (util/ipoint (:x event) (:y event))))
  (headless (protocols/-event node (ctx session) event)))

(defn click!
  "A mouse click at a point, in pixels. The tree must have been drawn."
  [session x y]
  (event! session {:event :mouse-move :x x :y y})
  (event! session {:event :mouse-button :button :primary :pressed? true :x x :y y})
  (event! session {:event :mouse-button :button :primary :pressed? false :x x :y y}))

(defn press!
  "The mouse button goes down at a point, in pixels."
  [session x y]
  (event! session {:event :mouse-move :x x :y y})
  (event! session {:event :mouse-button :button :primary :pressed? true :x x :y y}))

(defn move!
  "The mouse moves to a point, in pixels."
  [session x y]
  (event! session {:event :mouse-move :x x :y y}))

(defn release!
  "The mouse button comes up at a point, in pixels."
  [session x y]
  (event! session {:event :mouse-button :button :primary :pressed? false :x x :y y}))

(defn- nodes
  "Every node in the tree whose class has this simple name."
  [{:keys [node] :as session} simple-name]
  (let [found (atom [])]
    (headless
     (ui/iterate node (ctx session)
                 (fn [n]
                   (when (= simple-name (.getSimpleName (class n)))
                     (swap! found conj n))
                   nil)))
    @found))

(defn clickables
  "The clickable nodes in drawing order: the controls under the board."
  [session]
  (nodes session "Clickable"))

(defn click-node!
  "A mouse click in the middle of a node."
  [session node]
  (let [b (:bounds node)]
    (click! session (+ (:x b) (/ (:width b) 2.0)) (+ (:y b) (/ (:height b) 2.0)))))

(defn board-bounds
  "The grid's rectangle, in pixels: {:x :y :width :height}."
  [session]
  (let [b (:bounds (first (nodes session "Grid")))]
    {:x (:x b) :y (:y b) :width (:width b) :height (:height b)}))

(defn cell-point
  "The middle of a cell on screen, in pixels, from the grid's rectangle and
  which side is at the bottom."
  [session cell]
  (let [{:keys [x y width height]} (board-bounds session)
        flipped? (= :light (logic/bottom-side @(:*state session)))
        shown (if flipped? (- 63 cell) cell)
        row (quot shown 8) col (rem shown 8)]
    [(+ x (* (+ col 0.5) (/ width 8.0)))
     (+ y (* (+ row 0.5) (/ height 8.0)))]))

(defn click-cell!
  "A mouse click in the middle of a cell."
  [session cell]
  (draw! session)
  (let [[x y] (cell-point session cell)]
    (click! session x y)))

(defn drag-cell!
  "Presses in the middle of one cell, moves in three steps to the middle of
  another, and lets go there. `to` may also be a point [x y] in pixels."
  [session from to]
  (draw! session)
  (let [[x0 y0] (cell-point session from)
        [x1 y1] (if (vector? to) to (cell-point session to))]
    (press! session x0 y0)
    (doseq [t [0.3 0.7 1.0]]
      (move! session (+ x0 (* t (- x1 x0))) (+ y0 (* t (- y1 y0)))))
    (release! session x1 y1)))

(defn- shuffled [^Random rng coll]
  (let [list (ArrayList. ^java.util.Collection (vec coll))]
    (Collections/shuffle list rng)
    (vec list)))

(defn- run-effect!
  "Runs one effect at once: a search on this thread, a timer immediately."
  [{:keys [queue effects rng max-budget-ms]} [kind a b :as effect]]
  (swap! effects conj effect)
  (case kind
    :search
    (let [{:keys [rules-id pos max-depth budget-ms search-id game-id]} a
          budget-ms (if max-budget-ms (min budget-ms max-budget-ms) budget-ms)
          deadline (+ (System/currentTimeMillis) budget-ms)
          found (search/best-move (r/by-id rules-id) pos
                                  {:evaluate (search/evaluator rules-id)
                                   :max-depth max-depth
                                   :stop? #(> (System/currentTimeMillis) deadline)
                                   :order #(shuffled rng %)})]
      (swap! queue conj {:event :search-done :move (:move found)
                         :search-id search-id :game-id game-id}))
    :after (swap! queue conj b)
    nil))

(defn run-until-idle!
  "Steps the logic through every queued event, running effects as they
  come, until nothing is left to do. Returns the state."
  [{:keys [*state queue] :as session}]
  (headless
   (loop []
     (when-let [event (peek @queue)]
       (swap! queue pop)
       (let [[state effects] (logic/step @*state event)]
         (reset! *state state)
         (run! #(run-effect! session %) effects))
       (recur))))
  @*state)

(defn start!
  "Runs the effects that came with the state at launch (a search, when the
  computer moves first), then everything that follows."
  [session effects]
  (run! #(run-effect! session %) effects)
  (run-until-idle! session))
