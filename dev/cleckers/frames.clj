(ns cleckers.frames
  "How smoothly a piece slides in the real window:

    clojure -Srepro -M:dev -m cleckers.frames

  Opens the window, plays a few moves by dispatching clicks, and for each
  slide prints how many frames were painted and the longest gap between
  them. The design accepts a 220 ms slide that draws at least ten frames
  with none more than 40 ms apart."
  (:require [cleckers.harness :as harness]
            [cleckers.logic :as logic]
            [cleckers.main :as main]
            [io.github.humbleui.app :as app]
            [io.github.humbleui.window :as window])
  (:import [io.github.humbleui.jwm EventMouseButton EventMouseMove Window]))

(def ^:private paints (atom []))

(defn- click! [cell]
  (main/dispatch! {:event :square-clicked :cell cell}))

(defn- wait-for-turn!
  "Blocks until it is the human's turn again with nothing sliding."
  []
  (loop [n 0]
    (let [s @main/*state]
      (when (and (< n 400)
                 (or (:anim s) (:thinking? s)
                     (not= "Your move" (:text (logic/status s)))))
        (Thread/sleep 25)
        (recur (inc n))))))

(defn- slide-report
  "Frames painted between `from` and `to` (nanoseconds)."
  [label from to]
  (let [frames (filterv #(<= from % to) @paints)
        gaps (map #(/ (- %2 %1) 1e6) frames (rest frames))]
    (println (format "%-28s %2d frames, longest gap %5.1f ms, mean %5.1f ms"
                     label (count frames)
                     (if (seq gaps) (apply max gaps) 0.0)
                     (if (seq gaps) (/ (reduce + gaps) (count gaps)) 0.0)))))

(defn- timed-move!
  "Clicks `from` then `to`, and reports the slide of the human's move and
  of the computer's reply."
  [from to]
  (click! from)
  (let [t0 (System/nanoTime)
        hop (* logic/hop-ms 1e6)]
    (click! to)
    (Thread/sleep (long (+ logic/hop-ms 60)))
    (slide-report (str "human " from " to " to) t0 (+ t0 hop))
    ;; The reply starts sliding when the search answers.
    (loop [n 0]
      (when (and (< n 400) (not (and (:anim @main/*state) (:auto? (:anim @main/*state)))))
        (Thread/sleep 2)
        (recur (inc n))))
    (let [t1 (System/nanoTime)]
      (wait-for-turn!)
      (slide-report "computer's reply" t1 (+ t1 hop)))))

(defn- post!
  "Hands a JWM event to the real window, as the system would."
  [event]
  (app/doui-async (.accept ^Window @main/*window event)))

(defn- real-drag!
  "Drags a piece in the real window with real JWM mouse events: down on
  `from`, across in 25 steps of 12 ms, up on `to`. Reports the frames
  painted while it is carried and whether the move was made. Squares are
  found with the headless tree at the window's own size, so this needs a
  display scale of 2."
  [from to]
  (let [w @main/*window
        scale (window/scale w)
        rect (window/content-rect w)]
    (if (not= 2.0 (double scale))
      (println "real drag skipped: the display scale is" scale "and the harness draws at 2")
      (let [session (harness/session @main/*state (/ (:width rect) 2.0) (/ (:height rect) 2.0))
            _ (harness/draw! session)
            [x0 y0] (harness/cell-point session from)
            [x1 y1] (harness/cell-point session to)
            before (:pos @main/*state)
            t0 (System/nanoTime)]
        (post! (EventMouseMove. (int x0) (int y0) 0 0 0 0))
        (post! (EventMouseButton. 1 true (int x0) (int y0) 0))
        (doseq [i (range 1 26)]
          (Thread/sleep 12)
          (let [t (/ i 25.0)]
            (post! (EventMouseMove. (int (+ x0 (* t (- x1 x0)))) (int (+ y0 (* t (- y1 y0)))) 0 0 1 0))))
        (Thread/sleep 30)
        (let [carried (logic/carried @main/*state)
              drag @main/*drag
              t1 (System/nanoTime)]
          (post! (EventMouseButton. 1 false (int x1) (int y1) 0))
          (Thread/sleep 60)
          (slide-report (str "real drag " from " to " to) t0 t1)
          (println "  carried before letting go:" carried
                   "moved" (format "%.0f, %.0f points" (double (:dx drag)) (double (:dy drag))))
          (println "  after letting go: slid?" (some? (:anim @main/*state))
                   "moved?" (not= before (:pos @main/*state))
                   "piece on" to ":" (get-in @main/*state [:pos :board to])))))))

(defn -main [& _]
  (main/start! {:on-paint (fn [_ _] (swap! paints conj (System/nanoTime)))})
  (Thread/sleep 2500)
  (main/dispatch! {:event :new-game})
  (timed-move! 40 33)
  (timed-move! 42 35)
  (timed-move! 44 37)
  (main/dispatch! {:event :new-game})
  (Thread/sleep 300)
  (real-drag! 40 33)
  (wait-for-turn!)
  (println "paints in all:" (count @paints))
  (System/exit 0))
