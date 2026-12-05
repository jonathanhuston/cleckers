(ns cleckers.shots
  "Screenshots of scripted states, drawn with no window:

    clojure -Srepro -M:dev -m cleckers.shots            into docs/screenshots/
    clojure -Srepro -M:dev -m cleckers.shots some/dir   somewhere else

  This is how the look is checked from a program."
  (:require [cleckers.boards :as boards]
            [cleckers.harness :as harness]
            [cleckers.logic :as logic]))

(def empty-row ". . . . . . . .")

(defn- fresh
  ([] (fresh logic/default-prefs))
  ([prefs] (first (logic/init prefs))))

(defn- at [state rows to-move]
  (assoc state :pos (boards/position rows to-move)))

(defn- click [state cell]
  (first (logic/step state {:event :square-clicked :cell cell})))

(defn- finish-hop [state]
  (first (logic/step state {:event :anim-done :anim-id (:id (:anim state))})))

(def midgame
  [". l . l . . . l"
   "l . . . l . l ."
   ". . . l . . . ."
   ". . D . . . l ."
   ". . . d . . . L"
   "d . . . d . d ."
   ". d . . . d . ."
   "d . d . . . d ."])

(def forced
  [". l . l . . . l"
   "l . . . . . l ."
   ". . . l . . . ."
   ". . l . . . . ."
   ". d . . . l . ."
   "d . . . d . d ."
   ". d . . . . . ."
   "d . d . . . d ."])

(def double-jump
  [". . . l . . . l"
   ". . l . . . . ."
   ". . . l . . . ."
   empty-row
   ". l . . . l . ."
   "d . . . . . d ."
   ". . . d . . . ."
   "d . . . . . . ."])

(def blocked
  [". . . . . . . l"
   ". . . . . . D ."
   ". . . . . D . ."
   empty-row
   empty-row
   ". . d . . . . ."
   empty-row
   empty-row])

(def kings-only
  [". . . . . . . L"
   empty-row empty-row empty-row empty-row empty-row empty-row
   "D . . . . . . ."])

(defn scenes
  "name -> [state w h opts]"
  []
  (let [mid-jump (-> (fresh) (at double-jump :dark) (click 40) (click 26))]
    {"opening" [(fresh) 720 860]
     "selected" [(-> (fresh) (at midgame :dark) (click 44)) 720 860]
     "must-capture" [(-> (fresh) (at forced :dark)) 720 860]
     "jump-sliding-1" [mid-jump 720 860 {:progress 0.2}]
     "jump-sliding-2" [mid-jump 720 860 {:progress 0.6}]
     "jump-sliding-3" [mid-jump 720 860 {:progress 0.95}]
     "jump-between-hops" [(finish-hop mid-jump) 720 860]
     "carrying" [(-> (fresh) (at midgame :dark)
                     (logic/step {:event :square-pressed :cell 44}) first)
                 720 860 {:drag [38 -52]}]
     "show-moves-off" [(-> (fresh (assoc logic/default-prefs :show-moves? false))
                           (at forced :dark) (click 44))
                       720 860]
     "playing-light" [(-> (fresh {:players {:dark :computer :light :human} :level 5 :show-moves? true})
                          (assoc :thinking? false)
                          (at midgame :light) (click 19))
                      720 860]
     "thinking" [(-> (fresh) (at midgame :light) (assoc :thinking? true)) 720 860]
     "last-move" [(-> (fresh) (at midgame :dark)
                      (assoc :last-move {:from 12 :path [19] :captures []}))
                  720 860]
     "won" [(-> (fresh) (at blocked :light)) 720 860]
     "lost" [(-> (fresh {:players {:dark :computer :light :human} :level 3 :show-moves? true})
                 (assoc :thinking? false)
                 (at blocked :light))
             720 860]
     "draw-repetition" [(let [s (-> (fresh) (at kings-only :dark))]
                          (assoc-in s [:pos :seen] {[(get-in s [:pos :board]) :dark] 3}))
                        720 860]
     "draw-forty" [(-> (fresh) (at kings-only :dark) (assoc-in [:pos :quiet] 80)) 720 860]
     "small" [(-> (fresh) (at midgame :dark)) 200 200]
     "wide" [(-> (fresh) (at midgame :dark)) 1200 400]
     "tall" [(-> (fresh) (at midgame :dark)) 420 1000]}))

(defn -main [& [dir]]
  (let [dir (or dir "docs/screenshots")]
    (doseq [[name [state w h opts]] (sort-by key (scenes))]
      (harness/render-png! (str dir "/" name ".png") state w h (or opts {}))
      (println "wrote" (str dir "/" name ".png")))
    (shutdown-agents)))
