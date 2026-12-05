(ns cleckers.frames
  "How smoothly a piece slides in the real window:

    clojure -Srepro -M:dev -m cleckers.frames

  Opens the window, plays a few moves by dispatching clicks, and for each
  slide prints how many frames were painted and the longest gap between
  them. The design accepts a 220 ms slide that draws at least ten frames
  with none more than 40 ms apart."
  (:require [cleckers.logic :as logic]
            [cleckers.main :as main]))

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

(defn -main [& _]
  (main/start! {:on-paint (fn [_ _] (swap! paints conj (System/nanoTime)))})
  (Thread/sleep 2500)
  (main/dispatch! {:event :new-game})
  (timed-move! 40 33)
  (timed-move! 42 35)
  (timed-move! 44 37)
  (println "paints in all:" (count @paints))
  (System/exit 0))
