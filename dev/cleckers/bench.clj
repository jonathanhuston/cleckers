(ns cleckers.bench
  "Search speed: clojure -Srepro -M:dev -m cleckers.bench

  For the opening and a middlegame, the depth reached and the nodes searched
  within each time budget."
  (:require [cleckers.boards :as boards]
            [cleckers.rules :as r]
            [cleckers.search :as search]))

(def middlegame
  (boards/position [". l . l . . . l"
                    "l . . . l . l ."
                    ". . . l . . . ."
                    ". . d . . . l ."
                    ". . . d . . . l"
                    "d . . . d . d ."
                    ". d . . . d . ."
                    "d . d . . . d ."] :dark))

(defn- timed [pos budget-ms]
  (let [deadline (+ (System/currentTimeMillis) budget-ms)
        t0 (System/nanoTime)
        result (search/best-move r/american pos
                                 {:evaluate search/american-eval
                                  :stop? #(> (System/currentTimeMillis) deadline)})
        ms (/ (- (System/nanoTime) t0) 1e6)]
    (assoc result :ms ms)))

(defn -main [& _]
  ;; Warm the JIT before measuring.
  (timed (r/start r/american) 1500)
  (doseq [[label pos] [["opening" (r/start r/american)] ["middlegame" middlegame]]
          budget [500 1000 2000]]
    (let [{:keys [depth nodes ms move]} (timed pos budget)]
      (println (format "%-10s %5d ms budget: depth %2d, %8d nodes, %7.0f nodes/s, %s"
                       label budget depth nodes (/ nodes (/ ms 1000.0)) (pr-str (dissoc move :captures))))))
  (doseq [depth [2 4 6 8]]
    (let [t0 (System/nanoTime)
          {:keys [nodes]} (search/best-move r/american middlegame
                                            {:evaluate search/american-eval :max-depth depth})]
      (println (format "middlegame to depth %d: %7d nodes, %6.0f ms"
                       depth nodes (/ (- (System/nanoTime) t0) 1e6)))))
  (shutdown-agents))
